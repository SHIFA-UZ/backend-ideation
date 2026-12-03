package com.shifa.doctors.application

import com.shifa.appointments.domain.Appointment
import com.shifa.doctors.api.AppointmentTrendPointDto
import com.shifa.doctors.api.ConsultationTypesDto
import com.shifa.doctors.api.DoctorAnalyticsOverviewDto
import com.shifa.doctors.api.DoctorEngagementDto
import com.shifa.doctors.api.DoctorSmsUsageDto
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.notifications.application.DoctorSmsBillingService
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional


/**
 * Aggregated analytics for the logged-in doctor. No PII returned; doctor-scoped only.
 * "Today" and date grouping use doctor.timeZone (practice timezone).
 */
@Service
class DoctorAnalyticsService(
    private val appts: com.shifa.appointments.application.Appointments,
    private val patientDocs: com.shifa.documents.application.PatientDocumentService,
    private val doctorSmsBillingService: DoctorSmsBillingService,
) {
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    companion object {
        /** What counts as an appointment in the overview and the trend alike: not cancelled, missed, expired or unpaid. */
        private val COUNTED_STATUSES = setOf(
            Appointment.Status.REQUESTED,
            Appointment.Status.CONFIRMED,
            Appointment.Status.IN_PROGRESS,
            Appointment.Status.COMPLETED,
        )
        private const val MAX_TREND_DAYS = 90L
    }

    /** Today by default; with [from]/[to] (BE-19) the `…Today` counts cover that period instead. */
    @Transactional(readOnly = true)
    fun overview(doctor: DoctorProfile, from: LocalDate? = null, to: LocalDate? = null): DoctorAnalyticsOverviewDto {
        val doctorId = doctor.id
        val (dayStart, dayEnd) = periodRange(doctor, from, to) ?: todayRange(doctor)
        val byStatus = appts.countByStatusForDoctorBetween(doctorId, dayStart, dayEnd)
        fun count(vararg statuses: Appointment.Status) = statuses.sumOf { byStatus[it] ?: 0L }.toInt()
        val appointmentsToday = COUNTED_STATUSES.sumOf { byStatus[it] ?: 0L }.toInt()
        val completedToday = count(Appointment.Status.COMPLETED)
        val cancelledToday = count(Appointment.Status.CANCELLED)
        val newPatientsToday = appts.countNewPatientsToday(doctorId, dayStart, dayEnd).toInt()
        return DoctorAnalyticsOverviewDto(
            appointmentsToday = appointmentsToday,
            completedToday = completedToday,
            cancelledToday = cancelledToday,
            newPatientsToday = newPatientsToday
        )
    }

    /**
     * Last [days] days (inclusive of today), or [from]..[to] when both are given (the last [MAX_TREND_DAYS] days of
     * a longer period); one point per day, sorted by date, counting the same statuses as [overview].
     */
    @Transactional(readOnly = true)
    fun appointmentsTrend(
        doctor: DoctorProfile,
        days: Int,
        from: LocalDate? = null,
        to: LocalDate? = null,
    ): List<AppointmentTrendPointDto> {
        val doctorId = doctor.id
        val zone = java.time.ZoneId.of(doctor.timeZone)
        val period = periodRange(doctor, from, to) // both or neither, from <= to
        val lastDay = to ?: LocalDate.now(zone)
        val firstDay = if (period != null && from != null) {
            maxOf(from, lastDay.minusDays(MAX_TREND_DAYS - 1))
        } else {
            lastDay.minusDays((days - 1).toLong())
        }
        val rangeStart = firstDay.atStartOfDay(zone).toInstant()
        val rangeEnd = lastDay.plusDays(1).atStartOfDay(zone).toInstant()
        val byDate = appts.findStartTimesByDoctorIdAndStartAtBetween(doctorId, rangeStart, rangeEnd, COUNTED_STATUSES)
            .groupingBy { it.atZone(zone).toLocalDate() }
            .eachCount()
        return (0..java.time.temporal.ChronoUnit.DAYS.between(firstDay, lastDay)).map { i ->
            val d = firstDay.plusDays(i)
            AppointmentTrendPointDto(
                date = d.format(dateFormatter),
                count = byDate[d] ?: 0
            )
        }
    }

    /** Last 30 days: video vs in-person counts. */
    @Transactional(readOnly = true)
    fun consultationTypes(doctor: DoctorProfile, from: LocalDate? = null, to: LocalDate? = null): ConsultationTypesDto {
        val doctorId = doctor.id
        val (start, end) = periodRange(doctor, from, to) ?: last30DaysRange(doctor)
        val video = appts.countVideoByDoctorIdAndStartAtBetween(doctorId, start, end).toInt()
        val inPerson = appts.countInPersonByDoctorIdAndStartAtBetween(doctorId, start, end).toInt()
        return ConsultationTypesDto(video = video, inPerson = inPerson)
    }

    /** Active patients (distinct in last 30 days) and documents received (last 30 days) for those patients. */
    @Transactional(readOnly = true)
    fun engagement(doctor: DoctorProfile, from: LocalDate? = null, to: LocalDate? = null): DoctorEngagementDto {
        val doctorId = doctor.id
        val (start, end) = periodRange(doctor, from, to) ?: last30DaysRange(doctor)
        val zone = java.time.ZoneId.of(doctor.timeZone)
        val activePatients = appts.countDistinctPatientsByDoctorIdAndStartAtBetween(doctorId, start, end).toInt()
        val docStart = start.atZone(zone).toLocalDate()
        // `end` is exclusive (midnight after `to`, or just after now): the last day it covers, plus one.
        val docEnd = end.minusNanos(1).atZone(zone).toLocalDate().plusDays(1)
        val documentsReceived = patientDocs.countDocumentsByDoctorPatientsInDateRange(
            doctorId, start, end, docStart, docEnd
        ).toInt()
        return DoctorEngagementDto(
            activePatients = activePatients,
            documentsReceived = documentsReceived
        )
    }

    /** SMS reminders sent in optional date range (defaults to last 30 days in doctor TZ). */
    fun smsUsage(
        doctor: DoctorProfile,
        from: LocalDate?,
        toInclusive: LocalDate?,
    ): DoctorSmsUsageDto {
        val (fromDate, toDate) = when {
            from != null && toInclusive != null -> from to toInclusive
            else -> {
                val zone = java.time.ZoneId.of(doctor.timeZone)
                val today = LocalDate.now(zone)
                today.minusDays(29) to today
            }
        }
        val summary = doctorSmsBillingService.summaryForDoctor(doctor.id, fromDate, toDate)
        return DoctorSmsUsageDto(
            sentCount = summary.sentCount,
            totalCostMinor = summary.totalCostMinor,
            currency = summary.currency,
            pricePerSmsMinor = summary.pricePerSmsMinor,
            smsRemindersAllowed = doctor.smsRemindersAllowed,
        )
    }

    /**
     * [from]..[to] (dates in the doctor's time zone, both inclusive) as instants, end exclusive; null when neither is
     * given (the caller's default). Both or neither, and from ≤ to (400 otherwise).
     */
    private fun periodRange(doctor: DoctorProfile, from: LocalDate?, to: LocalDate?): Pair<Instant, Instant>? {
        require((from == null) == (to == null)) { "from and to must both be set or both omitted" }
        if (from == null || to == null) return null
        require(!from.isAfter(to)) { "from must not be after to" }
        val zone = java.time.ZoneId.of(doctor.timeZone)
        return from.atStartOfDay(zone).toInstant() to to.plusDays(1).atStartOfDay(zone).toInstant()
    }

    private fun todayRange(doctor: DoctorProfile): Pair<Instant, Instant> {
        val zone = java.time.ZoneId.of(doctor.timeZone)
        val today = LocalDate.now(zone)
        val dayStart = today.atStartOfDay(zone).toInstant()
        val dayEnd = today.plusDays(1).atStartOfDay(zone).toInstant()
        return Pair(dayStart, dayEnd)
    }

    private fun last30DaysRange(doctor: DoctorProfile): Pair<Instant, Instant> {
        val zone = java.time.ZoneId.of(doctor.timeZone)
        val now = ZonedDateTime.now(zone)
        val start = now.minusDays(30).toInstant()
        val end = now.plusSeconds(1).toInstant()
        return Pair(start, end)
    }
}
