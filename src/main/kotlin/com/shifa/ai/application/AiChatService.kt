package com.shifa.ai.application

import com.shifa.ai.domain.AiChatAudience
import com.shifa.ai.domain.AiChatConversation
import com.shifa.ai.domain.AiChatMessage
import com.shifa.ai.domain.AiChatRating
import com.shifa.ai.domain.AiChatRatingReason
import com.shifa.ai.domain.AiChatRole
import com.shifa.ai.domain.AiChatText
import com.shifa.ai.domain.AiTrainingConsent
import com.shifa.ai.infrastructure.AiChatConversationRepository
import com.shifa.ai.infrastructure.AiChatMessageRepository
import com.shifa.ai.infrastructure.AiTrainingConsentRepository
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.ObjectMapper

/**
 * The AI chats kept on the server (Shifa Intelligence for doctors, Shifa AI for patients): storing a finished turn,
 * the user's own list, rating an answer, and the one consent there is, to training Shifa's AI on these chats.
 *
 * Rules (the founder's decisions, 2026-12-08): keeping a chat is part of the service and needs no consent; training
 * does, it is off until the user says yes, and a yes covers only what is stored after it ([AiChatMessage.trainingAllowed]
 * is set when the message is stored and never changed). A chat stays until its user deletes it or the account.
 * Nothing here is readable by another account, and there is no admin route.
 */
@Service
class AiChatService(
    private val conversations: AiChatConversationRepository,
    private val messages: AiChatMessageRepository,
    private val consents: AiTrainingConsentRepository,
    private val objectMapper: ObjectMapper,
) {
    private val log = LoggerFactory.getLogger(AiChatService::class.java)

    /**
     * Stores one finished turn. Returns null, and stores nothing, when the app sent no conversation id (older app
     * versions) or the turn is empty. Only the last user message of the request and the server's own answer are
     * stored: the history the app sends along is not trusted and not copied.
     */
    @Transactional
    fun record(owner: AiChatOwner, turn: AiChatTurn): AiChatSaved? {
        val clientId = turn.conversationId?.trim().orEmpty()
        val question = turn.question.trim()
        val answer = turn.answer.trim()
        val storable = clientId.isNotEmpty() && clientId.length <= MAX_CLIENT_ID_CHARS &&
            question.isNotEmpty() && (answer.isNotEmpty() || turn.tools.isNotEmpty())
        if (!storable) return null

        val now = Instant.now()
        val allowed = currentConsent(owner)?.allowed == true
        val conversation = conversations.findFirstByUserIdAndAudienceAndClientId(owner.userId, owner.audience, clientId)
            ?: conversations.save(
                AiChatConversation(
                    userId = owner.userId,
                    audience = owner.audience,
                    clientId = clientId,
                    title = AiChatText.title(question),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        val requestId = turn.requestId?.take(MAX_REQUEST_ID_CHARS)
        val asked = messages.save(
            AiChatMessage(
                conversationId = conversation.id,
                role = AiChatRole.USER,
                content = question,
                requestId = requestId,
                trainingAllowed = allowed,
                createdAt = now,
            ),
        )
        val answered = messages.save(
            AiChatMessage(
                conversationId = conversation.id,
                role = AiChatRole.ASSISTANT,
                content = answer,
                tools = toolsJson(turn.tools),
                requestId = requestId,
                trainingAllowed = allowed,
                createdAt = now,
            ),
        )
        conversation.messageCount += 2
        conversation.preview = AiChatText.preview(answer.ifEmpty { question })
        conversation.language = turn.language?.take(MAX_LANGUAGE_CHARS) ?: conversation.language
        conversation.updatedAt = now
        conversations.save(conversation)
        return AiChatSaved(clientId, asked.id, answered.id)
    }

    /** The user's chats, the most recently used first; without their messages. */
    @Transactional(readOnly = true)
    fun list(owner: AiChatOwner): List<AiChatSummary> =
        conversations.findByUserIdAndAudienceOrderByUpdatedAtDescIdDesc(owner.userId, owner.audience).map(::summary)

    /** One chat with its messages in the order they were written. 404 for a chat that is not this user's. */
    @Transactional(readOnly = true)
    fun open(owner: AiChatOwner, conversationId: String): AiChatDetail {
        val conversation = owned(owner, conversationId)
        return AiChatDetail(
            conversationId = conversation.clientId,
            title = conversation.title.orEmpty(),
            titleCustom = conversation.titleCustom,
            language = conversation.language,
            createdAt = conversation.createdAt.toString(),
            updatedAt = conversation.updatedAt.toString(),
            messages = messages.findByConversationIdOrderByIdAsc(conversation.id).map(::view),
        )
    }

    @Transactional
    fun rename(owner: AiChatOwner, conversationId: String, title: String): AiChatSummary {
        val conversation = owned(owner, conversationId)
        conversation.title = title.trim().take(MAX_TITLE_CHARS)
        conversation.titleCustom = true
        return summary(conversations.save(conversation))
    }

    /** Deletes one chat and its messages for good. False when there is no such chat of this user. */
    @Transactional
    fun delete(owner: AiChatOwner, conversationId: String): Boolean {
        val conversation = conversations.findFirstByUserIdAndAudienceAndClientId(owner.userId, owner.audience, conversationId.trim())
            ?: return false
        conversations.delete(conversation)
        return true
    }

    /** Deletes every chat of this user on this app side; returns how many. */
    @Transactional
    fun deleteAll(owner: AiChatOwner): Int = conversations.deleteAllOf(owner.userId, owner.audience)

    /**
     * Thumbs up or down on an answer, or null to take the rating back. A reason and a comment are kept only with a
     * thumbs down. 404 for a message that is not this user's; only an answer can be rated.
     */
    @Transactional
    fun rate(owner: AiChatOwner, messageId: Long, rating: AiChatRating?, reason: AiChatRatingReason?, comment: String?): AiChatMessageView {
        val message = messages.findById(messageId).orElse(null)
        val mine = message
            ?.let { conversations.findById(it.conversationId).orElse(null) }
            ?.let { it.userId == owner.userId && it.audience == owner.audience } == true
        if (message == null || !mine) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found")
        require(message.role == AiChatRole.ASSISTANT) { "Only an answer can be rated" }

        val down = rating == AiChatRating.DOWN
        message.rating = rating
        message.ratingReason = reason.takeIf { down }
        message.ratingComment = comment?.trim()?.take(MAX_COMMENT_CHARS)?.takeIf { down && it.isNotEmpty() }
        message.ratedAt = rating?.let { Instant.now() }
        return view(messages.save(message))
    }

    @Transactional(readOnly = true)
    fun consent(owner: AiChatOwner): AiTrainingConsentState = state(currentConsent(owner))

    /** Records the user's answer. It is in force for messages stored from now on; older ones keep what they had. */
    @Transactional
    fun setConsent(owner: AiChatOwner, allowed: Boolean, textVersion: String, language: String?): AiTrainingConsentState {
        val saved = consents.save(
            AiTrainingConsent(
                userId = owner.userId,
                audience = owner.audience,
                allowed = allowed,
                textVersion = textVersion.trim().take(MAX_TEXT_VERSION_CHARS),
                language = language?.trim()?.take(MAX_LANGUAGE_CHARS)?.ifEmpty { null },
            ),
        )
        log.info("AI training consent set: userId={}, audience={}, allowed={}", owner.userId, owner.audience, allowed)
        return state(saved)
    }

    /**
     * Account deletion of one app side: its chats go, and a yes to training ends, so that an account whose other side
     * lives on (or a doctor who registers again) starts without it.
     */
    @Transactional
    fun forgetAccountSide(userId: Long, audience: AiChatAudience) {
        val owner = AiChatOwner(userId, audience)
        val deleted = conversations.deleteAllOf(userId, audience)
        if (currentConsent(owner)?.allowed == true) {
            consents.save(AiTrainingConsent(userId = userId, audience = audience, allowed = false, textVersion = ACCOUNT_DELETED))
        }
        log.info("AI chats deleted with the account side: userId={}, audience={}, chats={}", userId, audience, deleted)
    }

    private fun currentConsent(owner: AiChatOwner): AiTrainingConsent? =
        consents.findFirstByUserIdAndAudienceOrderByIdDesc(owner.userId, owner.audience)

    private fun state(consent: AiTrainingConsent?) = AiTrainingConsentState(
        decided = consent != null,
        allowed = consent?.allowed == true,
        decidedAt = consent?.createdAt?.toString(),
        textVersion = consent?.textVersion,
    )

    private fun owned(owner: AiChatOwner, conversationId: String): AiChatConversation =
        conversations.findFirstByUserIdAndAudienceAndClientId(owner.userId, owner.audience, conversationId.trim())
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Chat not found")

    private fun summary(c: AiChatConversation) = AiChatSummary(
        conversationId = c.clientId,
        title = c.title.orEmpty(),
        titleCustom = c.titleCustom,
        preview = c.preview,
        language = c.language,
        messageCount = c.messageCount,
        createdAt = c.createdAt.toString(),
        updatedAt = c.updatedAt.toString(),
    )

    private fun view(m: AiChatMessage) = AiChatMessageView(
        id = m.id,
        role = m.role.name.lowercase(),
        content = m.content,
        tools = tools(m.tools),
        rating = m.rating?.name,
        ratingReason = m.ratingReason?.name,
        ratingComment = m.ratingComment,
        createdAt = m.createdAt.toString(),
    )

    /** The cards as JSON; cards too large to keep are left out (the answer's text is still stored). */
    private fun toolsJson(tools: List<AiChatTool>): String? {
        if (tools.isEmpty()) return null
        val json = runCatching { objectMapper.writeValueAsString(tools) }.getOrNull()
        if (json == null || json.length > MAX_TOOLS_CHARS) {
            log.warn("AI chat cards not stored: {} cards, {} chars", tools.size, json?.length)
            return null
        }
        return json
    }

    private fun tools(json: String?): List<AiChatTool> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { objectMapper.readValue(json, Array<AiChatTool>::class.java).toList() }.getOrElse { emptyList() }
    }

    private companion object {
        const val MAX_CLIENT_ID_CHARS = 128
        const val MAX_REQUEST_ID_CHARS = 64
        const val MAX_LANGUAGE_CHARS = 8
        const val MAX_TITLE_CHARS = 160
        const val MAX_COMMENT_CHARS = 1000
        const val MAX_TEXT_VERSION_CHARS = 32
        const val MAX_TOOLS_CHARS = 200_000

        /** The wording version of the row that ends a consent when its account side is deleted. */
        const val ACCOUNT_DELETED = "account-deleted"
    }
}
