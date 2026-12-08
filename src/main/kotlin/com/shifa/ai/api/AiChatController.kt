package com.shifa.ai.api

import com.shifa.ai.api.dto.RateAiChatMessageRequest
import com.shifa.ai.api.dto.RenameAiChatRequest
import com.shifa.ai.api.dto.SetAiTrainingConsentRequest
import com.shifa.ai.application.AiChatDetail
import com.shifa.ai.application.AiChatMessageView
import com.shifa.ai.application.AiChatOwner
import com.shifa.ai.application.AiChatService
import com.shifa.ai.application.AiChatSummary
import com.shifa.ai.application.AiTrainingConsentState
import com.shifa.ai.domain.AiChatAudience
import com.shifa.shared.api.Pages
import com.shifa.shared.security.DoctorPrincipal
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The signed-in doctor's own Shifa Intelligence chats: the list, one chat, rename, delete, a thumbs up or down on an
 * answer, and the consent to training. The owner is the token's account; another doctor's ids resolve to 404.
 * The chats themselves are stored by the morning stream when an answer is complete.
 */
@RestController
@RequestMapping("/api/ai")
class AiChatController(
    private val chats: AiChatService,
) {
    private fun owner(principal: DoctorPrincipal) = AiChatOwner(principal.profile.user.id, AiChatAudience.DOCTOR)

    @GetMapping("/chats")
    fun listAiChats(@AuthenticationPrincipal principal: DoctorPrincipal): List<AiChatSummary> = chats.list(owner(principal))

    /** One page of [listAiChats], the most recently used first (roadmap P6). */
    @GetMapping("/chats/page")
    fun listAiChatsPage(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<AiChatSummary> = Pages.of(listAiChats(principal), pageable)

    @GetMapping("/chats/{conversationId}")
    fun openAiChat(@AuthenticationPrincipal principal: DoctorPrincipal, @PathVariable conversationId: String): AiChatDetail =
        chats.open(owner(principal), conversationId)

    @PutMapping("/chats/{conversationId}/title")
    fun renameAiChat(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable conversationId: String,
        @RequestBody @Valid body: RenameAiChatRequest,
    ): AiChatSummary = chats.rename(owner(principal), conversationId, body.title)

    @DeleteMapping("/chats/{conversationId}")
    fun deleteAiChat(@AuthenticationPrincipal principal: DoctorPrincipal, @PathVariable conversationId: String): ResponseEntity<Void> =
        if (chats.delete(owner(principal), conversationId)) ResponseEntity.noContent().build()
        else ResponseEntity.status(HttpStatus.NOT_FOUND).build()

    @DeleteMapping("/chats")
    fun deleteAllAiChats(@AuthenticationPrincipal principal: DoctorPrincipal): Map<String, Any?> =
        mapOf("deleted" to chats.deleteAll(owner(principal)))

    @PutMapping("/chat-messages/{messageId}/rating")
    fun rateAiChatMessage(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable messageId: Long,
        @RequestBody @Valid body: RateAiChatMessageRequest,
    ): AiChatMessageView = chats.rate(owner(principal), messageId, body.rating, body.reason, body.comment)

    @GetMapping("/training-consent")
    fun aiTrainingConsent(@AuthenticationPrincipal principal: DoctorPrincipal): AiTrainingConsentState = chats.consent(owner(principal))

    @PutMapping("/training-consent")
    fun setAiTrainingConsent(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestBody @Valid body: SetAiTrainingConsentRequest,
    ): AiTrainingConsentState = chats.setConsent(owner(principal), body.allowed, body.textVersion, body.language)
}
