package com.shifa.payments.application

import com.shifa.appointments.domain.Appointment
import com.shifa.auth.domain.User
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.domain.PatientProfile
import com.shifa.payments.domain.OpenCheckoutPolicy
import com.shifa.payments.domain.Payment
import com.shifa.payments.domain.PaymentGatewayCode
import com.shifa.payments.domain.PaymentKind
import com.shifa.payments.domain.PaymentStatus
import com.shifa.payments.infrastructure.PaymentRepository
import java.time.Instant
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify

class AppointmentPaymentSettlementTest {
    private val appointments = mock(com.shifa.appointments.application.Appointments::class.java)
    private val payments = mock(PaymentRepository::class.java)
    private val notifications = mock(com.shifa.notifications.application.NotificationService::class.java)
    private val settlement = AppointmentPaymentSettlement(appointments, payments, notifications)
    private val doctor = DoctorProfile(
        id = 5,
        user = User(id = 1, passwordHash = "x"),
        firstName = "Ada",
        lastName = "Lovelace",
    )
    private val patient = PatientProfile(id = 3L, fullName = "Franco")

    private fun visit(status: Appointment.Status, id: Long = 7L) = Appointment(
        id = id,
        doctor = doctor,
        patient = patient,
        startAt = Instant.parse("2026-07-31T12:00:00Z"),
        endAt = Instant.parse("2026-07-31T12:30:00Z"),
        location = "Clinic",
        status = status,
        paymentStatus = Appointment.PaymentStatus.PENDING,
    )

    @Test
    fun `webhook success confirms a payment hold`() {
        val apt = visit(Appointment.Status.PENDING_PAYMENT)
        `when`(appointments.findByIdForUpdate(7L)).thenReturn(Optional.of(apt))
        `when`(appointments.save(any(Appointment::class.java) ?: apt)).thenAnswer { it.arguments[0] }

        settlement.onGatewayPaid(7L)

        assertEquals(Appointment.Status.CONFIRMED, apt.status)
        assertEquals(Appointment.PaymentStatus.PAID, apt.paymentStatus)
        assertFalse(apt.refundRequired)
    }

    @Test
    fun `late payment reconfirms when the slot is free and flags a refund when it is taken`() {
        val expired = visit(Appointment.Status.EXPIRED)
        expired.paymentStatus = Appointment.PaymentStatus.FAILED
        `when`(appointments.findByIdForUpdate(7L)).thenReturn(Optional.of(expired))
        `when`(appointments.findOverlapping(5L, expired.startAt, expired.endAt)).thenReturn(emptyList())
        `when`(appointments.save(any(Appointment::class.java) ?: expired)).thenAnswer { it.arguments[0] }

        settlement.onGatewayPaid(7L)
        assertEquals(Appointment.Status.CONFIRMED, expired.status)
        assertFalse(expired.refundRequired)

        expired.status = Appointment.Status.EXPIRED
        val other = visit(Appointment.Status.CONFIRMED, id = 8L)
        `when`(appointments.findOverlapping(5L, expired.startAt, expired.endAt)).thenReturn(listOf(other))
        settlement.onGatewayPaid(7L)
        assertEquals(Appointment.Status.EXPIRED, expired.status)
        assertTrue(expired.refundRequired)
        assertEquals(Appointment.PaymentStatus.PAID, expired.paymentStatus)
    }

    @Test
    fun `failure and hold expiry release the slot`() {
        val apt = visit(Appointment.Status.PENDING_PAYMENT)
        apt.holdExpiresAt = Instant.parse("2026-07-31T10:00:00Z")
        val payment = Payment(
            externalRef = "ref",
            gateway = PaymentGatewayCode.CLICK,
            kind = PaymentKind.CONSULTATION,
            amountMinor = 300000,
            currency = "UZS",
            appointment = apt,
        )
        `when`(appointments.findExpiredPaymentHolds(any(Instant::class.java) ?: Instant.EPOCH)).thenReturn(listOf(apt))
        `when`(appointments.findByIdForUpdate(7L)).thenReturn(Optional.of(apt))
        `when`(appointments.save(any(Appointment::class.java) ?: apt)).thenAnswer { it.arguments[0] }
        `when`(payments.findByAppointment_IdAndStatusInOrderByCreatedAtDesc(7L, OpenCheckoutPolicy.OPEN_STATUSES)).thenReturn(listOf(payment))
        `when`(payments.save(any(Payment::class.java) ?: payment)).thenAnswer { it.arguments[0] }

        val released = settlement.expireDueHolds(Instant.parse("2026-07-31T10:16:00Z"))

        assertEquals(1, released)
        assertEquals(Appointment.Status.EXPIRED, apt.status)
        assertEquals(Appointment.PaymentStatus.FAILED, apt.paymentStatus)
        assertEquals(PaymentStatus.CANCELLED, payment.status)
        verify(appointments, times(1)).save(apt)
    }

    @Test
    fun `an expiring hold the doctor never saw tells nobody, one a reschedule announced tells the doctor (UIT B04)`() {
        val notice = com.shifa.notifications.domain.Notification.Type.APPOINTMENT_RESCHEDULED_BY_PATIENT
        val anyRow = com.shifa.notifications.domain.Notification(title = "", message = "", type = notice)
        `when`(appointments.save(any(Appointment::class.java) ?: visit(Appointment.Status.PENDING_PAYMENT))).thenAnswer { it.arguments[0] }
        `when`(notifications.save(any() ?: anyRow)).thenAnswer { it.arguments[0] }

        `when`(appointments.findByIdForUpdate(7L)).thenReturn(Optional.of(visit(Appointment.Status.PENDING_PAYMENT)))
        settlement.onGatewayFailed(7L, expired = true)
        verify(notifications, org.mockito.Mockito.never()).save(any() ?: anyRow)

        val announced = visit(Appointment.Status.PENDING_PAYMENT, id = 8L)
        `when`(appointments.findByIdForUpdate(8L)).thenReturn(Optional.of(announced))
        `when`(notifications.alreadyNotifiedDoctor(5L, 8L, notice)).thenReturn(true)
        settlement.onGatewayFailed(8L, expired = true)

        assertEquals(Appointment.Status.EXPIRED, announced.status)
        val row = org.mockito.ArgumentCaptor.forClass(com.shifa.notifications.domain.Notification::class.java)
        verify(notifications).save(row.capture() ?: anyRow)
        assertEquals(com.shifa.notifications.domain.Notification.Type.APPOINTMENT_CANCELLED_BY_PATIENT, row.value.type)
        assertEquals(8L, row.value.appointmentId)
        verify(notifications).sendDoctorNotificationAfterCommit(any(), any() ?: anyRow, any() ?: emptyMap())
    }
}
