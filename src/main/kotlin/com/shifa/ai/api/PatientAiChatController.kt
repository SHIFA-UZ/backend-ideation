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
import com.shifa.shared.security.PatientPrincipal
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
 * The signed-in patient's own Shifa AI chats: the same routes as the doctor's ([AiChatController]) under the
 * co-pilot's path. The owner is the token's account. Reading and deleting one's own chats needs no plan feature.
 */
@RestController
@RequestMapping("/api/patients/me/copilot")
class PatientAiChatController(
    private val chats: AiChatService,
) {
    private fun owner(principal: PatientPrincipal) = AiChatOwner(principal.user.id, AiChatAudience.PATIENT)

    @GetMapping("/chats")
    fun listCopilotChats(@AuthenticationPrincipal principal: PatientPrincipal): List<AiChatSummary> = chats.list(owner(principal))

    /** One page of [listCopilotChats], the most recently used first (roadmap P6). */
    @GetMapping("/chats/page")
    fun listCopilotChatsPage(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<AiChatSummary> = Pages.of(listCopilotChats(principal), pageable)

    @GetMapping("/chats/{conversationId}")
    fun openCopilotChat(@AuthenticationPrincipal principal: PatientPrincipal, @PathVariable conversationId: String): AiChatDetail =
        chats.open(owner(principal), conversationId)

    @PutMapping("/chats/{conversationId}/title")
    fun renameCopilotChat(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable conversationId: String,
        @RequestBody @Valid body: RenameAiChatRequest,
    ): AiChatSummary = chats.rename(owner(principal), conversationId, body.title)

    @DeleteMapping("/chats/{conversationId}")
    fun deleteCopilotChat(@AuthenticationPrincipal principal: PatientPrincipal, @PathVariable conversationId: String): ResponseEntity<Void> =
        if (chats.delete(owner(principal), conversationId)) ResponseEntity.noContent().build()
        else ResponseEntity.status(HttpStatus.NOT_FOUND).build()

    @DeleteMapping("/chats")
    fun deleteAllCopilotChats(@AuthenticationPrincipal principal: PatientPrincipal): Map<String, Any?> =
        mapOf("deleted" to chats.deleteAll(owner(principal)))

    @PutMapping("/chat-messages/{messageId}/rating")
    fun rateCopilotMessage(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable messageId: Long,
        @RequestBody @Valid body: RateAiChatMessageRequest,
    ): AiChatMessageView = chats.rate(owner(principal), messageId, body.rating, body.reason, body.comment)

    @GetMapping("/training-consent")
    fun copilotTrainingConsent(@AuthenticationPrincipal principal: PatientPrincipal): AiTrainingConsentState =
        chats.consent(owner(principal))

    @PutMapping("/training-consent")
    fun setCopilotTrainingConsent(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid body: SetAiTrainingConsentRequest,
    ): AiTrainingConsentState = chats.setConsent(owner(principal), body.allowed, body.textVersion, body.language)
}
