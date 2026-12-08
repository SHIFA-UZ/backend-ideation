package com.shifa.ai.api.dto

import com.shifa.ai.domain.AiChatRating
import com.shifa.ai.domain.AiChatRatingReason
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class RenameAiChatRequest(
    @field:NotBlank(message = "Title must not be empty")
    @field:Size(max = 160, message = "Title must not exceed 160 characters")
    val title: String,
)

/** [rating] null takes the rating back. [reason] and [comment] are kept only with a thumbs down. */
data class RateAiChatMessageRequest(
    val rating: AiChatRating? = null,
    val reason: AiChatRatingReason? = null,
    @field:Size(max = 1000, message = "Comment must not exceed 1000 characters")
    val comment: String? = null,
)

/** [textVersion] names the wording the app showed, so the stored answer says what was agreed to. */
data class SetAiTrainingConsentRequest(
    val allowed: Boolean,
    @field:NotBlank(message = "textVersion is required")
    @field:Size(max = 32, message = "textVersion must not exceed 32 characters")
    val textVersion: String,
    @field:Size(max = 8, message = "language must not exceed 8 characters")
    val language: String? = null,
)
