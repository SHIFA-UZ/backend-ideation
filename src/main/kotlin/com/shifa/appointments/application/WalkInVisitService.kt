package com.shifa.appointments.application

import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.WalkInVisitRules
import com.shifa.doctors.domain.DoctorProfile
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/**
 * Sevara's recording without an appointment: once the doctor has said whose visit it was, the recording goes to
 * today's visit with that patient, or to a walk-in visit opened for it. The visit is then in progress, so the
 * existing recording upload and the visit screen work on it unchanged.
 */
@Service
class WalkInVisitService(
    private val appointments: Appointments,
    private val patients: com.shifa.patients.application.PatientProfiles,
    private val locations: com.shifa.doctors.application.DoctorLocations,
) {
    data class Opened(val appointment: Appointment, val created: Boolean)

    @Transactional
    fun open(doctor: DoctorProfile, patientId: Long, alreadyRecorded: (Long) -> Boolean): Opened {
        val patient = patients.findById(patientId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found") }
        val now = Instant.now()
        val zone = runCatching { ZoneId.of(doctor.timeZone) }.getOrDefault(DEFAULT_ZONE)
        val existing = WalkInVisitRules.todaysVisit(
            appointments.findByPatientIdAndDoctorIdOrderByStartAtDesc(patientId, doctor.id),
            now,
            zone,
            alreadyRecorded,
        )
        if (existing != null) {
            if (existing.status != Appointment.Status.IN_PROGRESS) {
                existing.status = Appointment.Status.IN_PROGRESS
                appointments.save(existing)
            }
            return Opened(existing, created = false)
        }
        val location = locations.findByDoctorIdAndIsPrimaryTrue(doctor.id).orElse(null)
        val start = now.truncatedTo(ChronoUnit.MINUTES)
        val saved = appointments.save(
            Appointment(
                doctor = doctor,
                patient = patient,
                startAt = start,
                endAt = start.plus(WalkInVisitRules.DEFAULT_MINUTES, ChronoUnit.MINUTES),
                location = location?.label ?: doctor.clinic ?: WalkInVisitRules.REASON,
                locationRef = location,
                reason = WalkInVisitRules.REASON,
                status = Appointment.Status.IN_PROGRESS,
            ),
        )
        return Opened(saved, created = true)
    }

    private companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    }
}
