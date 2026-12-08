package com.shifa.ai.application

import com.shifa.ai.domain.AiChatAudience
import com.shifa.ai.domain.AiChatConversation
import com.shifa.ai.domain.AiChatMessage
import com.shifa.ai.domain.AiChatRating
import com.shifa.ai.domain.AiChatRatingReason
import com.shifa.ai.domain.AiChatRole
import com.shifa.ai.domain.AiTrainingConsent
import com.shifa.ai.infrastructure.AiChatConversationRepository
import com.shifa.ai.infrastructure.AiChatMessageRepository
import com.shifa.ai.infrastructure.AiTrainingConsentRepository
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import tools.jackson.module.kotlin.jacksonObjectMapper

class AiChatServiceTest {
    private val conversations = mock(AiChatConversationRepository::class.java)
    private val messages = mock(AiChatMessageRepository::class.java)
    private val consents = mock(AiTrainingConsentRepository::class.java)
    private val service = AiChatService(conversations, messages, consents, jacksonObjectMapper())

    private val owner = AiChatOwner(7, AiChatAudience.DOCTOR)
    private val storedMessages = ArrayList<AiChatMessage>()
    private val storedConsents = ArrayList<AiTrainingConsent>()

    private fun anyMessage(): AiChatMessage =
        any(AiChatMessage::class.java) ?: AiChatMessage(conversationId = 0, role = AiChatRole.USER, content = "")
    private fun anyConversation(): AiChatConversation =
        any(AiChatConversation::class.java) ?: AiChatConversation(userId = 0, audience = AiChatAudience.DOCTOR, clientId = "")
    private fun anyConsent(): AiTrainingConsent =
        any(AiTrainingConsent::class.java) ?: AiTrainingConsent(userId = 0, audience = AiChatAudience.DOCTOR, allowed = false, textVersion = "")

    init {
        `when`(messages.save(anyMessage())).thenAnswer { (it.arguments[0] as AiChatMessage).also { message -> storedMessages.add(message) } }
        `when`(conversations.save(anyConversation())).thenAnswer { it.arguments[0] }
        `when`(consents.save(anyConsent())).thenAnswer { (it.arguments[0] as AiTrainingConsent).also { consent -> storedConsents.add(consent) } }
    }

    private fun yes() = AiTrainingConsent(userId = 7, audience = AiChatAudience.DOCTOR, allowed = true, textVersion = "v1")

    private fun turn(conversationId: String? = "chat-1", answer: String = "Two visits.", tools: List<AiChatTool> = emptyList()) =
        AiChatTurn(conversationId, "en", "What is on today?", answer, tools)

    private fun answerOf(userId: Long): AiChatMessage {
        val message = AiChatMessage(id = 5, conversationId = 9, role = AiChatRole.ASSISTANT, content = "Two visits.")
        `when`(messages.findById(5L)).thenReturn(Optional.of(message))
        `when`(conversations.findById(9L))
            .thenReturn(Optional.of(AiChatConversation(id = 9, userId = userId, audience = AiChatAudience.DOCTOR, clientId = "chat-1")))
        return message
    }

    @Test
    fun `a finished turn is stored as the question and the answer, with the training choice of that moment`() {
        `when`(consents.findFirstByUserIdAndAudienceOrderByIdDesc(7L, AiChatAudience.DOCTOR)).thenReturn(yes())

        val saved = service.record(owner, turn(" chat-1 ", tools = listOf(AiChatTool("appointment_list", mapOf("count" to 2)))))

        assertNotNull(saved)
        assertEquals("chat-1", saved?.conversationId)
        assertEquals(listOf(AiChatRole.USER, AiChatRole.ASSISTANT), storedMessages.map { it.role })
        assertEquals(listOf("What is on today?", "Two visits."), storedMessages.map { it.content })
        assertTrue(storedMessages.all { it.trainingAllowed })
        assertNull(storedMessages[0].tools)
        assertTrue(storedMessages[1].tools.orEmpty().contains("appointment_list"))
    }

    @Test
    fun `without a yes nothing is marked for training`() {
        service.record(owner, turn())

        assertEquals(2, storedMessages.size)
        assertTrue(storedMessages.none { it.trainingAllowed })
    }

    @Test
    fun `a turn without a conversation id or without an answer is not stored`() {
        assertNull(service.record(owner, turn(conversationId = null)))
        assertNull(service.record(owner, turn(conversationId = "  ")))
        assertNull(service.record(owner, turn(answer = "  ")))

        verify(messages, never()).save(anyMessage())
    }

    @Test
    fun `an answer that is only a card is stored`() {
        val saved = service.record(owner, turn(answer = "", tools = listOf(AiChatTool("patient_brief", mapOf("patientId" to 3)))))

        assertNotNull(saved)
        assertEquals("", storedMessages[1].content)
    }

    @Test
    fun `another account's answer cannot be rated`() {
        answerOf(userId = 8)

        val refused = assertThrows(ResponseStatusException::class.java) {
            service.rate(owner, 5, AiChatRating.UP, null, null)
        }

        assertEquals(HttpStatus.NOT_FOUND, refused.statusCode)
        verify(messages, never()).save(anyMessage())
    }

    @Test
    fun `a thumbs down keeps its reason and comment, a thumbs up or no rating drops them`() {
        val message = answerOf(userId = 7)

        val down = service.rate(owner, 5, AiChatRating.DOWN, AiChatRatingReason.WRONG, "  not true ")
        assertEquals(listOf("DOWN", "WRONG", "not true"), listOf(down.rating, down.ratingReason, down.ratingComment))
        assertNotNull(message.ratedAt)

        val up = service.rate(owner, 5, AiChatRating.UP, AiChatRatingReason.WRONG, "still here")
        assertEquals(listOf("UP", null, null), listOf(up.rating, up.ratingReason, up.ratingComment))

        val none = service.rate(owner, 5, null, null, null)
        assertNull(none.rating)
        assertNull(message.ratedAt)
    }

    @Test
    fun `only an answer can be rated`() {
        val question = AiChatMessage(id = 4, conversationId = 9, role = AiChatRole.USER, content = "What is on today?")
        `when`(messages.findById(4L)).thenReturn(Optional.of(question))
        `when`(conversations.findById(9L))
            .thenReturn(Optional.of(AiChatConversation(id = 9, userId = 7, audience = AiChatAudience.DOCTOR, clientId = "chat-1")))

        assertThrows(IllegalArgumentException::class.java) { service.rate(owner, 4, AiChatRating.UP, null, null) }
    }

    @Test
    fun `the consent is undecided until the user answers`() {
        val before = service.consent(owner)
        assertFalse(before.decided)
        assertFalse(before.allowed)

        val after = service.setConsent(owner, true, " 2026-12-v1 ", "uz")
        assertTrue(after.decided)
        assertTrue(after.allowed)
        assertEquals("2026-12-v1", after.textVersion)
    }

    @Test
    fun `deleting the account side deletes its chats and ends a yes`() {
        `when`(consents.findFirstByUserIdAndAudienceOrderByIdDesc(7L, AiChatAudience.DOCTOR)).thenReturn(yes())

        service.forgetAccountSide(7, AiChatAudience.DOCTOR)

        verify(conversations).deleteAllOf(7L, AiChatAudience.DOCTOR)
        assertEquals(listOf(false), storedConsents.map { it.allowed })
    }
}
