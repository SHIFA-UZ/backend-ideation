package com.shifa.ai.application

import com.shifa.ai.domain.AiChatAudience

/** Whose chats: the account and the app side. Always taken from the signed-in principal, never from the request. */
data class AiChatOwner(val userId: Long, val audience: AiChatAudience)

/** A card an answer came with (the stream's `tool` event). */
data class AiChatTool(val name: String, val payload: Map<String, Any?>)

/** One finished turn of a stream: the user's message and the answer the server itself produced. */
data class AiChatTurn(
    val conversationId: String?,
    val language: String?,
    val question: String,
    val answer: String,
    val tools: List<AiChatTool> = emptyList(),
    val requestId: String? = null,
)

/** What the stream's `saved` event carries: the ids the app rates an answer by. */
data class AiChatSaved(val conversationId: String, val questionId: Long, val answerId: Long)

data class AiChatSummary(
    val conversationId: String,
    val title: String,
    val titleCustom: Boolean,
    val preview: String?,
    val language: String?,
    val messageCount: Int,
    val createdAt: String,
    val updatedAt: String,
)

data class AiChatMessageView(
    val id: Long,
    /** `user` or `assistant`, as the streams name them. */
    val role: String,
    val content: String,
    val tools: List<AiChatTool>,
    val rating: String?,
    val ratingReason: String?,
    val ratingComment: String?,
    val createdAt: String,
)

data class AiChatDetail(
    val conversationId: String,
    val title: String,
    val titleCustom: Boolean,
    val language: String?,
    val createdAt: String,
    val updatedAt: String,
    val messages: List<AiChatMessageView>,
)

/** [decided] is false until the user has answered once, so the app knows whether to ask. */
data class AiTrainingConsentState(
    val decided: Boolean,
    val allowed: Boolean,
    val decidedAt: String?,
    val textVersion: String?,
)
