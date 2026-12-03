package com.shifa.patients.api

import com.shifa.appointments.application.Appointments
import com.shifa.appointments.domain.Appointment
import com.shifa.auth.domain.User
import com.shifa.doctors.application.DoctorProfiles
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.notifications.application.NotificationService
import com.shifa.notifications.domain.Notification
import com.shifa.patients.application.CurrentPatientResolver
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.config.AppProperties
import com.shifa.shared.security.PatientPrincipal
import java.time.Duration
import java.time.Instant
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.security.core.authority.SimpleGrantedAuthority

/** Patient profile, cancel and reschedule in PatientController (UIT B04, B07, B102). */
class PatientControllerAppointmentsTest {

    private val principal = PatientPrincipal(User(id = 3, passwordHash = "x"), listOf(SimpleGrantedAuthority("ROLE_PATIENT")))
    private val patient = PatientProfile(id = 7L, fullName = "Franco")
    private val doctor = DoctorProfile(id = 9, user = User(id = 2, passwordHash = "x"), firstName = "Aziza", lastName = "Karimova")
    private val start = Instant.now().plus(Duration.ofDays(3))

    private val appointments = mock(Appointments::class.java).also {
        `when`(it.save(any() ?: visit())).thenAnswer { call -> call.arguments[0] }
    }
    private val doctors = mock(DoctorProfiles::class.java).also {
        `when`(it.findById(9L)).thenReturn(Optional.of(doctor))
        `when`(it.findByIdForUpdate(9L)).thenReturn(Optional.of(doctor))
    }
    private val notifications = mock(NotificationService::class.java).also {
        `when`(it.save(any() ?: Notification(title = "", message = "", type = Notification.Type.APPOINTMENT_CANCELLED)))
            .thenAnswer { call -> call.arguments[0] }
    }
    private val currentPatient = mock(CurrentPatientResolver::class.java).also {
        `when`(it.resolve(principal)).thenReturn(patient)
    }

    private val profiles = mock(com.shifa.patients.application.PatientProfiles::class.java).also {
        `when`(it.save(any() ?: patient)).thenAnswer { call -> call.arguments[0] }
    }
    private val tiers = mock(com.shifa.payments.application.SubscriptionTierService::class.java).also {
        `when`(it.tierOf(principal.user)).thenReturn(com.shifa.auth.domain.SubscriptionTier.BASIC)
    }

    private val services = mock(com.shifa.doctors.application.DoctorServices::class.java)
    private val prices = mock(com.shifa.doctors.application.DoctorServicePrices::class.java)
    private val payments = mock(com.shifa.payments.application.PaymentService::class.java)

    private val controller = PatientController(
        profiles,
        appointments,
        mock(com.shifa.patients.application.PatientProfileMapper::class.java),
        AppProperties().apply { publicBaseUrl = "https://api.shifa.uz"; storageRoot = "/tmp" },
        doctors,
        mock(com.shifa.doctors.application.DoctorLocations::class.java),
        services,
        prices,
        mock(com.shifa.documents.application.PatientDocumentService::class.java),
        mock(com.shifa.ai.application.AppointmentBriefingService::class.java),
        notifications,
        tiers,
        mock(com.shifa.appointments.application.SlotAvailabilityService::class.java),
        payments,
        mock(com.shifa.shared.config.PaymentProperties::class.java),
        mock(com.shifa.shared.security.FileUrlSigner::class.java),
        currentPatient,
        com.shifa.payments.application.AppointmentPaymentSettlement(
            appointments,
            mock(com.shifa.payments.infrastructure.PaymentRepository::class.java),
            notifications,
        ),
    )

    private fun visit(
        id: Long = 42,
        status: Appointment.Status = Appointment.Status.CONFIRMED,
        paymentStatus: Appointment.PaymentStatus = Appointment.PaymentStatus.NOT_REQUIRED,
    ) = Appointment(
        id = id, doctor = doctor, patient = patient, startAt = start, endAt = start.plus(Duration.ofMinutes(30)),
        location = "Clinic", status = status, paymentStatus = paymentStatus,
    )

    @Test
    fun `releasing an unpaid hold tells nobody (UIT B04)`() {
        val hold = visit(status = Appointment.Status.PENDING_PAYMENT, paymentStatus = Appointment.PaymentStatus.PENDING)
        `when`(appointments.findByIdForUpdate(42L)).thenReturn(Optional.of(hold))

        controller.cancelAppointment(principal, 42L)

        assertEquals(Appointment.Status.CANCELLED, hold.status)
        verify(notifications, never()).save(any() ?: Notification(title = "", message = "", type = Notification.Type.APPOINTMENT_CANCELLED))
    }

    @Test
    fun `cancelling a confirmed visit still tells the doctor and the patient (UIT B04)`() {
        `when`(appointments.findByIdForUpdate(42L)).thenReturn(Optional.of(visit()))

        controller.cancelAppointment(principal, 42L)

        verify(notifications, times(2)).save(any() ?: Notification(title = "", message = "", type = Notification.Type.APPOINTMENT_CANCELLED))
    }

    @Test
    fun `the visit a patient moves away from is cancelled with reason RESCHEDULED (UIT B102)`() {
        val old = visit(id = 40)
        `when`(appointments.findById(40L)).thenReturn(Optional.of(old))

        controller.bookAppointment(
            principal,
            com.shifa.patients.api.dto.BookAppointmentRequest(
                doctorId = 9L,
                startAt = start.plus(Duration.ofDays(1)).toString(),
                reason = null,
                rescheduleAppointmentId = 40L,
            ),
        )

        assertEquals(Appointment.Status.CANCELLED, old.status)
        assertEquals(Appointment.CancelReason.RESCHEDULED, old.cancelReasonCode)
    }

    private fun reschedule(paymentProvider: String? = null, serviceId: Long? = null) = controller.bookAppointment(
        principal,
        com.shifa.patients.api.dto.BookAppointmentRequest(
            doctorId = 9L,
            startAt = start.plus(Duration.ofDays(1)).toString(),
            reason = null,
            rescheduleAppointmentId = 40L,
            serviceId = serviceId,
            paymentProvider = paymentProvider,
        ),
    )

    private fun doctorRows(): List<Notification> {
        val saved = org.mockito.ArgumentCaptor.forClass(Notification::class.java)
        verify(notifications, org.mockito.Mockito.atLeast(0)).save(saved.capture() ?: Notification(title = "", message = "", type = Notification.Type.GENERAL))
        return saved.allValues.filter { it.doctor != null }
    }

    @Test
    fun `a reschedule tells the doctor the old time is cancelled and the new time (UIT B04)`() {
        `when`(appointments.findById(40L)).thenReturn(Optional.of(visit(id = 40)))

        reschedule()

        val rows = doctorRows()
        assertEquals(
            listOf(Notification.Type.APPOINTMENT_CANCELLED_BY_PATIENT to 40L, Notification.Type.APPOINTMENT_RESCHEDULED_BY_PATIENT to 0L),
            rows.map { it.type to it.appointmentId },
        )
        // The cancelled row stays in the inbox; only the reschedule row pushes. Both name the old and the new time.
        verify(notifications, times(1)).sendDoctorNotificationAfterCommit(any(), any() ?: rows[1], any() ?: emptyMap())
        val (oldDate, oldTime) = com.shifa.notifications.application.NotificationFormatting.appointmentDateTimeStrings(start, doctor.timeZone)
        val (newDate, newTime) = com.shifa.notifications.application.NotificationFormatting
            .appointmentDateTimeStrings(start.plus(Duration.ofDays(1)), doctor.timeZone)
        assertTrue(rows.all { "$oldDate at $oldTime" in it.message && "$newDate at $newTime" in it.message })
    }

    private fun payNowService() {
        val service = com.shifa.doctors.domain.DoctorService(id = 5, doctor = doctor, title = "Video consultation")
        `when`(services.findById(5L)).thenReturn(Optional.of(service))
        `when`(prices.findByService_IdOrderByCurrencyAsc(5L))
            .thenReturn(listOf(com.shifa.doctors.domain.DoctorServicePrice(service = service, amountMinor = 10_000_00, currency = "UZS")))
        `when`(payments.enabledConsultationProviders()).thenReturn(listOf(com.shifa.payments.domain.PaymentGatewayCode.CLICK))
    }

    private fun unpaidHold(id: Long) = visit(id = id, status = Appointment.Status.PENDING_PAYMENT, paymentStatus = Appointment.PaymentStatus.PENDING)

    @Test
    fun `moving an unpaid hold the doctor never saw into another hold tells nobody (UIT B04)`() {
        `when`(appointments.findById(40L)).thenReturn(Optional.of(unpaidHold(40)))
        payNowService()

        reschedule(paymentProvider = "CLICK", serviceId = 5L)

        assertEquals(emptyList<Notification>(), doctorRows())
    }

    @Test
    fun `moving an unpaid hold the doctor never saw into a confirmed visit is a new booking to them (UIT B04)`() {
        `when`(appointments.findById(40L)).thenReturn(Optional.of(unpaidHold(40)))

        reschedule()

        assertEquals(listOf(Notification.Type.APPOINTMENT_BOOKED_BY_PATIENT), doctorRows().map { it.type })
    }

    @Test
    fun `releasing a hold a reschedule announced tells the doctor, not the patient (UIT B04)`() {
        `when`(appointments.findByIdForUpdate(42L)).thenReturn(Optional.of(unpaidHold(42)))
        `when`(notifications.alreadyNotifiedDoctor(9L, 42L, Notification.Type.APPOINTMENT_RESCHEDULED_BY_PATIENT)).thenReturn(true)

        controller.cancelAppointment(principal, 42L)

        assertEquals(listOf(Notification.Type.APPOINTMENT_CANCELLED_BY_PATIENT to 42L), doctorRows().map { it.type to it.appointmentId })
        val anyRow = Notification(title = "", message = "", type = Notification.Type.GENERAL)
        verify(notifications, never()).sendPatientNotificationAfterCommit(any(), any() ?: anyRow, any() ?: emptyMap())
    }

    @Test
    fun `a reschedule into an unpaid pay-now hold still tells the doctor both (UIT B04)`() {
        `when`(appointments.findById(40L)).thenReturn(Optional.of(visit(id = 40)))
        payNowService()

        val booked = reschedule(paymentProvider = "CLICK", serviceId = 5L)

        assertEquals("PENDING_PAYMENT", booked.status)
        val rows = doctorRows()
        assertEquals(
            listOf(Notification.Type.APPOINTMENT_CANCELLED_BY_PATIENT, Notification.Type.APPOINTMENT_RESCHEDULED_BY_PATIENT),
            rows.map { it.type },
        )
        assertTrue(rows.all { "held until the online payment" in it.message })
    }

    @Test
    fun `an empty address clears it and an omitted one keeps it (UIT B07)`() {
        patient.address = "Old street 1"
        patient.locationStreetAddress = "Old street 1"
        patient.locationCity = "Tashkent"
        val clear = com.shifa.patients.api.dto.UpdateProfileRequest(
            firstName = null, lastName = null, birthDate = null, gender = null, address = " ", language = null,
            photoUrl = null, latitude = null, longitude = null, locationCountry = null, locationRegion = null,
            locationDistrict = null, locationCity = null, locationPostalCode = null, locationStreetAddress = "",
            timeZone = null,
        )

        val saved = controller.updateProfile(principal, clear)

        assertEquals(null, saved.address)
        assertEquals(null, saved.locationStreetAddress)
        assertEquals("Tashkent", saved.locationCity)
    }
}
