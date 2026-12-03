package com.shifa.documents.application

import com.shifa.auth.domain.User
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.documents.domain.PatientDocument
import com.shifa.documents.infrastructure.PatientDocumentRepository
import com.shifa.notifications.application.NotificationService
import com.shifa.notifications.domain.Notification
import com.shifa.patients.domain.PatientProfile
import java.time.LocalDate
import java.time.ZoneId
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockMultipartFile

/** Upload defaults and side effects (UIT B46, B88). */
class PatientDocumentServiceUploadTest {

    private val patient = PatientProfile(id = 7L, fullName = "Franco")
    private val doctor = DoctorProfile(id = 9, user = User(id = 2, passwordHash = "x"), firstName = "Aziza", lastName = "Karimova")
    private val docs = mock(PatientDocumentRepository::class.java).also {
        `when`(it.save(any() ?: PatientDocument())).thenAnswer { call -> (call.arguments[0] as PatientDocument).apply { id = 50 } }
    }
    private val storage = mock(PatientDocumentStorageService::class.java).also {
        `when`(it.saveDocument(anyLong(), any() ?: file(), anyString(), any() ?: com.shifa.shared.UploadPolicy.Kind.DOCUMENT))
            .thenReturn(PatientDocumentStorageService.SaveResult("patientdocuments/7/scan.pdf", "url"))
    }
    private val notifications = mock(NotificationService::class.java).also {
        `when`(it.save(any() ?: notification())).thenAnswer { call -> call.arguments[0] }
    }
    private val service = PatientDocumentService(
        mock(com.shifa.patients.application.PatientProfiles::class.java).also {
            `when`(it.findById(7L)).thenReturn(Optional.of(patient))
        },
        docs,
        storage,
        mock(com.shifa.doctors.application.DoctorProfiles::class.java).also {
            `when`(it.findById(9L)).thenReturn(Optional.of(doctor))
        },
        mock(com.shifa.documents.infrastructure.DocumentAccessGrantRepository::class.java),
        notifications,
    )

    private fun file() = MockMultipartFile("file", "scan.pdf", "application/pdf", byteArrayOf(1))
    private fun notification() = Notification(title = "", message = "", type = Notification.Type.GENERAL)

    private fun savedDate(): LocalDate {
        val captor = ArgumentCaptor.forClass(PatientDocument::class.java)
        verify(docs).save(captor.capture() ?: PatientDocument())
        return captor.value.date
    }

    // UTC+14 and UTC-11 are 25 hours apart, so their dates differ at every instant: the server's day matches at most one.
    @Test
    fun `a patient upload is dated with the patient's day (UIT B46)`() {
        patient.timeZone = "Pacific/Kiritimati"
        service.uploadByPatient(7L, file(), "Scan", date = null)
        assertEquals(LocalDate.now(ZoneId.of("Pacific/Kiritimati")), savedDate())
    }

    @Test
    fun `a doctor upload is dated with the doctor's day (UIT B46)`() {
        doctor.timeZone = "Pacific/Pago_Pago"
        service.upload(7L, 9L, file(), "Scan", date = null)
        assertEquals(LocalDate.now(ZoneId.of("Pacific/Pago_Pago")), savedDate())
    }

    @Test
    fun `a doctor upload tells the patient with a NEW_DOCUMENT notification (UIT B88)`() {
        service.upload(7L, 9L, file(), "Scan", date = LocalDate.of(2026, 12, 3), category = "MRI")

        val captor = ArgumentCaptor.forClass(Notification::class.java)
        verify(notifications).save(captor.capture() ?: notification())
        assertEquals(Notification.Type.NEW_DOCUMENT, captor.value.type)
        assertEquals(patient, captor.value.patient)
        assertEquals(50L, captor.value.documentId)
    }

    @Test
    fun `chat attachments and the visit summary do not (UIT B88)`() {
        service.upload(7L, 9L, file(), "Photo", date = null, isChatAttachment = true)
        service.upload(7L, 9L, file(), "Summary", date = null, category = "APPOINTMENT_NOTE")

        verify(notifications, never()).save(any() ?: notification())
    }
}
