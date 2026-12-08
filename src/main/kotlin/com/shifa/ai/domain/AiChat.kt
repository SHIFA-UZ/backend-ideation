package com.shifa.ai.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** Which app a chat was written in: Shifa Intelligence (doctor) or Shifa AI (patient). One account can have both. */
enum class AiChatAudience { DOCTOR, PATIENT }

enum class AiChatRole { USER, ASSISTANT }

enum class AiChatRating { UP, DOWN }

/** Why an answer got a thumbs down; fixed codes, so they can be counted. */
enum class AiChatRatingReason { WRONG, INCOMPLETE, NOT_WHAT_I_ASKED, WRONG_LANGUAGE, UNSAFE, OTHER }

/** One AI chat of one account, as the app's `conversationId` names it. */
@Entity
@Table(name = "ai_chat_conversations")
class AiChatConversation(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val audience: AiChatAudience,

    @Column(name = "client_id", nullable = false, length = 128)
    val clientId: String,

    @Column(length = 160)
    var title: String? = null,

    /** The user renamed the chat: [title] is kept as typed. */
    @Column(name = "title_custom", nullable = false)
    var titleCustom: Boolean = false,

    /** The start of the latest answer, for the chat list. */
    @Column(length = 200)
    var preview: String? = null,

    @Column(length = 8)
    var language: String? = null,

    @Column(name = "message_count", nullable = false)
    var messageCount: Int = 0,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)

/** One stored turn half: what the user wrote, or what the server answered (never text the app claims was answered). */
@Entity
@Table(name = "ai_chat_messages")
class AiChatMessage(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "conversation_id", nullable = false)
    val conversationId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val role: AiChatRole,

    @Column(nullable = false, columnDefinition = "TEXT")
    val content: String,

    /** The cards the answer came with: a JSON array of `{name, payload}`. */
    @Column(columnDefinition = "TEXT")
    val tools: String? = null,

    @Column(name = "request_id", length = 64)
    val requestId: String? = null,

    /** The user's training choice when this message was stored. */
    @Column(name = "training_allowed", nullable = false)
    val trainingAllowed: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    var rating: AiChatRating? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "rating_reason", length = 32)
    var ratingReason: AiChatRatingReason? = null,

    @Column(name = "rating_comment", length = 1000)
    var ratingComment: String? = null,

    @Column(name = "rated_at")
    var ratedAt: Instant? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)

/** One answer to "may Shifa train its AI on your chats". Rows are only added; the newest one is in force. */
@Entity
@Table(name = "ai_training_consents")
class AiTrainingConsent(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val audience: AiChatAudience,

    @Column(nullable = false)
    val allowed: Boolean,

    /** Which wording the app showed. */
    @Column(name = "text_version", nullable = false, length = 32)
    val textVersion: String,

    @Column(length = 8)
    val language: String? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)

/** The short texts of the chat list. */
object AiChatText {
    const val TITLE_CHARS = 80
    const val PREVIEW_CHARS = 160
    private val whitespace = Regex("\\s+")

    /** A chat's title: the first question on one line, cut at a word where one is near. */
    fun title(question: String): String = shorten(question, TITLE_CHARS)

    fun preview(text: String): String = shorten(text, PREVIEW_CHARS)

    private fun shorten(text: String, max: Int): String {
        val line = text.trim().replace(whitespace, " ")
        if (line.length <= max) return line
        val cut = line.substring(0, max)
        val space = cut.lastIndexOf(' ')
        return (if (space >= max / 2) cut.substring(0, space) else cut).trimEnd() + "…"
    }
}
