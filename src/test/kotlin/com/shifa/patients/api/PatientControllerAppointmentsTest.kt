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

    private val controller = PatientController(
        profiles,
        appointments,
        mock(com.shifa.patients.application.PatientProfileMapper::class.java),
        AppProperties().apply { publicBaseUrl = "https://api.shifa.uz"; storageRoot = "/tmp" },
        doctors,
        mock(com.shifa.doctors.application.DoctorLocations::class.java),
        mock(com.shifa.doctors.application.DoctorServices::class.java),
        mock(com.shifa.doctors.application.DoctorServicePrices::class.java),
        mock(com.shifa.documents.application.PatientDocumentService::class.java),
        mock(com.shifa.ai.application.AppointmentBriefingService::class.java),
        notifications,
        tiers,
        mock(com.shifa.appointments.application.SlotAvailabilityService::class.java),
        mock(com.shifa.payments.application.PaymentService::class.java),
        mock(com.shifa.shared.config.PaymentProperties::class.java),
        mock(com.shifa.shared.security.FileUrlSigner::class.java),
        currentPatient,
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
