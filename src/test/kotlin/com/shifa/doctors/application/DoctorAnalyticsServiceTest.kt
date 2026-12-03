package com.shifa.doctors.application

import com.shifa.appointments.application.Appointments
import com.shifa.appointments.domain.Appointment.Status
import com.shifa.doctors.domain.DoctorProfile
import org.junit.jupiter.api.Assertions.assertEquals
import java.time.Instant
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.Mockito.verify
import java.time.LocalDate
import java.time.ZoneId

class DoctorAnalyticsServiceTest {

    private fun anyInstant(): Instant = ArgumentMatchers.any(Instant::class.java) ?: Instant.EPOCH

    @Test
    fun `overview adds up the per-status counts the way the separate count queries did`() {
        val appts = mock(Appointments::class.java)
        val doctor = mock(DoctorProfile::class.java)
        `when`(doctor.id).thenReturn(7L)
        `when`(doctor.timeZone).thenReturn("Asia/Tashkent")
        `when`(appts.countByStatusForDoctorBetween(anyLong(), anyInstant(), anyInstant())).thenReturn(
            mapOf(
                Status.REQUESTED to 1L, Status.CONFIRMED to 2L, Status.IN_PROGRESS to 3L, Status.COMPLETED to 4L,
                Status.CANCELLED to 5L, Status.EXPIRED to 6L,
            ),
        )
        `when`(appts.countNewPatientsToday(anyLong(), anyInstant(), anyInstant())).thenReturn(2L)

        val overview = DoctorAnalyticsService(
            appts,
            mock(com.shifa.documents.application.PatientDocumentService::class.java),
            mock(com.shifa.notifications.application.DoctorSmsBillingService::class.java),
        ).overview(doctor)

        assertEquals(10, overview.appointmentsToday) // requested + confirmed + in progress + completed
        assertEquals(4, overview.completedToday)
        assertEquals(5, overview.cancelledToday)
        assertEquals(2, overview.newPatientsToday)
    }

    private val appts = mock(Appointments::class.java)
    private val doctor = mock(DoctorProfile::class.java).also {
        `when`(it.id).thenReturn(7L)
        `when`(it.timeZone).thenReturn("Asia/Tashkent")
    }
    private val service = DoctorAnalyticsService(
        appts,
        mock(com.shifa.documents.application.PatientDocumentService::class.java),
        mock(com.shifa.notifications.application.DoctorSmsBillingService::class.java),
    )
    private val counted = setOf(Status.REQUESTED, Status.CONFIRMED, Status.IN_PROGRESS, Status.COMPLETED)
    private val zone = ZoneId.of("Asia/Tashkent")

    @Test
    fun `the trend counts the same statuses as appointments today (UIT B73)`() {
        val today = LocalDate.now(zone)
        val noon = today.atTime(12, 0).atZone(zone).toInstant()
        `when`(appts.findStartTimesByDoctorIdAndStartAtBetween(anyLong(), anyInstant(), anyInstant(), ArgumentMatchers.eq(counted) ?: counted))
            .thenReturn(listOf(noon, noon, noon))

        val trend = service.appointmentsTrend(doctor, 7)

        assertEquals(7, trend.size)
        assertEquals(today.toString(), trend.last().date)
        assertEquals(3, trend.last().count)
    }

    @Test
    fun `a from-to period gives exactly its days, and at most the last 90 of a longer one (UIT B74)`() {
        val from = LocalDate.of(2026, 11, 10)
        val to = LocalDate.of(2026, 11, 16)

        val week = service.appointmentsTrend(doctor, 7, from, to)

        assertEquals((10..16).map { "2026-11-$it" }, week.map { it.date })
        verify(appts).findStartTimesByDoctorIdAndStartAtBetween(
            7L, from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant(), counted,
        )

        val long = service.appointmentsTrend(doctor, 7, to.minusDays(199), to)
        assertEquals(90, long.size)
        assertEquals(to.minusDays(89).toString(), long.first().date)
        assertEquals(to.toString(), long.last().date)
    }
}
