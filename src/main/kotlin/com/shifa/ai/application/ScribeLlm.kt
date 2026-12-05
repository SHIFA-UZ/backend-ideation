package com.shifa.ai.application

import com.shifa.ai.domain.LlmPurpose
import com.shifa.ai.domain.LlmRequest
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.RequestCategory
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * One JSON answer for the visit scribe's text steps (SOAP summary, visit facts) through the routed providers:
 * Gemini first, OpenAI behind it (`ai.routes`). Calls are counted in `ai_llm_request_log` like Intelligence calls.
 */
@Component
class ScribeLlm(
    private val llm: LlmGateway,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** An answer and the model that wrote it. */
    data class Answer(
        val text: String,
        val model: String?,
    )

    /** The model's answer text, or null when no routed provider answered; the caller then asks OpenAI itself. */
    fun completeJson(system: String, user: String, language: OutputLanguage, maxTokens: Int): String? =
        complete(system, user, language, maxTokens)?.text

    /** As [completeJson], with the model that answered (Gemini, or OpenAI when the route fell back). */
    fun complete(system: String, user: String, language: OutputLanguage, maxTokens: Int): Answer? =
        try {
            llm.complete(
                LlmRequest(
                    messages = listOf(
                        mapOf("role" to "system", "content" to system),
                        mapOf("role" to "user", "content" to user),
                    ),
                    temperature = 0.0,
                    maxTokens = maxTokens,
                    jsonObject = true,
                ),
                LlmTurnContext(doctorId = null, language = language, category = RequestCategory.CLINICAL_DOCUMENTATION),
                LlmPurpose.SCRIBE,
            ).takeIf { it.content.isNotBlank() }?.let { Answer(it.content, it.model) }
        } catch (e: LlmUnavailableException) {
            log.warn("scribe_llm_unavailable attempts={}", e.attempts.joinToString(",") { "${it.first}:${it.second}" })
            null
        }
}
