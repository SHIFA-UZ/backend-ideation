package com.shifa.chat.application

import com.shifa.auth.application.Users
import com.shifa.auth.domain.Role
import com.shifa.auth.domain.User
import com.shifa.chat.domain.Conversation
import com.shifa.chat.domain.Message
import com.shifa.chat.infrastructure.ConversationRepository
import com.shifa.chat.infrastructure.MessageRepository
import com.shifa.doctors.application.DoctorProfiles
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.notifications.application.NotificationService
import com.shifa.patients.application.PatientProfiles
import com.shifa.patients.domain.PatientProfile
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class MessageServiceTest {

    private val doctorUser = User(id = 2, passwordHash = "x")
    private val doctor = DoctorProfile(id = 9, user = doctorUser, firstName = "Jasur", lastName = "Rakhimov")
    private val patient = mock(PatientProfile::class.java).also {
        `when`(it.id).thenReturn(7L)
        `when`(it.fullName).thenReturn("Franco")
    }
    private val conversation = Conversation(id = 5, doctorUser = doctorUser, patientParticipant = patient)

    private val conversations = mock(ConversationRepository::class.java).also {
        `when`(it.findById(5L)).thenReturn(Optional.of(conversation))
    }
    private val messages = mock(MessageRepository::class.java)
    private val notifications = mock(NotificationService::class.java)
    private val users = mock(Users::class.java)
    private val doctors = mock(DoctorProfiles::class.java).also {
        `when`(it.findByUserId(2L)).thenReturn(Optional.of(doctor))
    }
    private val patients = mock(PatientProfiles::class.java)
    private val service = MessageService(
        conversations,
        messages,
        notifications,
        users,
        doctors,
        patients,
        mock(com.shifa.shared.security.FileUrlSigner::class.java),
        mock(com.shifa.patients.application.PatientProfileMapper::class.java),
        mock(com.shifa.shared.PublicUrls::class.java),
    )

    @Test
    fun `a read message has status read, an unread one keeps sent (UIT B08)`() {
        `when`(messages.findByConversationIdOrderByCreatedAtAsc(5L)).thenReturn(
            listOf(
                Message(id = 1, conversation = conversation, senderUser = doctorUser, text = "a", isRead = true),
                Message(id = 2, conversation = conversation, senderUser = doctorUser, text = "b", isRead = false),
            ),
        )

        val read = service.getConversationWithMessages(5L, 2L)

        assertEquals(listOf("read", "sent"), read.messages.map { it.status })
    }

    @Test
    fun `reading a conversation reads its chat notifications on both sides (UIT B86)`() {
        service.markAsRead(5L, 2L)
        verify(notifications).markChatReadForDoctor(9L, 5L)

        service.markAsReadForPatient(5L, 7L)
        verify(notifications).markChatReadForPatient(7L, 5L)
    }

    @Test
    fun `a doctor and a patient with the same id are both found (UIT B01)`() {
        val otherDoctorUser = User(id = 7, passwordHash = "x")
        `when`(users.searchByRoleAndQuery(any() ?: 0L, any() ?: Role.DOCTOR, anyString(), any() ?: unpaged)).thenReturn(listOf(otherDoctorUser))
        `when`(doctors.findByUserId(7L)).thenReturn(Optional.of(DoctorProfile(id = 11, user = otherDoctorUser, firstName = "A", lastName = "B")))
        `when`(patients.searchByQuery(anyString(), any() ?: unpaged)).thenReturn(listOf(patient))

        val found = service.searchUsers(2L, "a")

        assertEquals(listOf(true to 7L, false to 7L), found.map { it.isDoctor to it.id })
    }

    @Test
    fun `a doctor's name reads first name first (UIT B174)`() {
        `when`(doctors.searchByQuery("ras")).thenReturn(listOf(doctor))

        assertEquals("Jasur Rakhimov", service.searchDoctorsForPatient("ras").single().name)
    }

    private val unpaged = org.springframework.data.domain.Pageable.unpaged()
}
