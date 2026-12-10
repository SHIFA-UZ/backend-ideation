package com.shifa.appointments.domain

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class WalkInVisitRulesTest {
    private val zone = ZoneId.of("Asia/Tashkent")

    // 14:00 in Tashkent on 7 December.
    private val now: Instant = Instant.parse("2026-12-07T09:00:00Z")

    private fun visit(id: Long, status: Appointment.Status, startsIn: Duration, video: Boolean = false): Appointment {
        val appointment = mock(Appointment::class.java)
        `when`(appointment.id).thenReturn(id)
        `when`(appointment.status).thenReturn(status)
        `when`(appointment.startAt).thenReturn(now.plus(startsIn))
        `when`(appointment.isVideoConsultation).thenReturn(video)
        return appointment
    }

    private fun pick(vararg visits: Appointment, recorded: Set<Long> = emptySet()) =
        WalkInVisitRules.todaysVisit(visits.toList(), now, zone) { it in recorded }?.id

    @Test
    fun `the visit in progress wins over a nearer one that is only confirmed`() {
        val result = pick(
            visit(1, Appointment.Status.CONFIRMED, Duration.ofMinutes(5)),
            visit(2, Appointment.Status.IN_PROGRESS, Duration.ofHours(-2)),
        )

        assertEquals(2L, result)
    }

    @Test
    fun `without one in progress the visit closest to now is taken`() {
        val result = pick(
            visit(1, Appointment.Status.CONFIRMED, Duration.ofHours(3)),
            visit(2, Appointment.Status.REQUESTED, Duration.ofMinutes(-20)),
        )

        assertEquals(2L, result)
    }

    @Test
    fun `finished, cancelled and video visits and other days are not used`() {
        val result = pick(
            visit(1, Appointment.Status.COMPLETED, Duration.ofMinutes(-30)),
            visit(2, Appointment.Status.CANCELLED, Duration.ofMinutes(10)),
            visit(3, Appointment.Status.CONFIRMED, Duration.ofMinutes(10), video = true),
            visit(4, Appointment.Status.CONFIRMED, Duration.ofHours(20)),
        )

        assertNull(result)
    }

    @Test
    fun `a recording filed later goes to the visit of the day it was made`() {
        // Recorded yesterday at 14:00, filed today: yesterday's visit is its visit, today's is not.
        val recordedAt = now.minus(Duration.ofDays(1))
        val visits = listOf(
            visit(1, Appointment.Status.CONFIRMED, Duration.ofMinutes(30)),
            visit(2, Appointment.Status.CONFIRMED, Duration.ofDays(-1).plusMinutes(20)),
        )

        assertEquals(2L, WalkInVisitRules.todaysVisit(visits, recordedAt, zone) { false }?.id)
        assertEquals(1L, WalkInVisitRules.todaysVisit(visits, now, zone) { false }?.id)
    }

    @Test
    fun `a visit that already has a recording is passed over`() {
        val result = pick(
            visit(1, Appointment.Status.IN_PROGRESS, Duration.ofMinutes(-10)),
            visit(2, Appointment.Status.CONFIRMED, Duration.ofHours(1)),
            recorded = setOf(1),
        )

        assertEquals(2L, result)
    }
}
