package com.shifa.ai.application

import com.shifa.ai.domain.LlmPurpose
import com.shifa.ai.domain.LlmRequest
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.RequestCategory
import com.shifa.ai.domain.TwinBriefingFact
import com.shifa.ai.domain.TwinBriefingPrompt
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.patients.application.PatientTwinService
import com.shifa.patients.domain.TwinEntryKind
import java.time.ZoneId
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * A short briefing written from the patient twin: the whole patient, one body region or one tooth. It reads the twin
 * as the asking doctor sees it and uses confirmed facts only (no drafts, no documents, no transcript). The text goes
 * through the routed providers, Gemini first.
 */
@Service
class TwinBriefingService(
    private val twins: PatientTwinService,
    private val llm: LlmGateway,
) {
    private companion object {
        const val MAX_TOKENS = 500
        const val TEMPERATURE = 0.2
    }

    data class Briefing(val text: String, val factCount: Int)

    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = jacksonObjectMapper()

    fun brief(
        patientId: Long,
        doctorId: Long,
        zone: ZoneId,
        scope: TwinBriefingScope,
        language: OutputLanguage,
    ): Briefing {
        val facts = TwinBriefingPrompt.scoped(confirmedFacts(patientId, doctorId, zone), scope)
        if (facts.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val answer = ask(doctorId, language, TwinBriefingPrompt.user(facts, scope))
        return Briefing(answer, facts.size)
    }

    private fun confirmedFacts(patientId: Long, doctorId: Long, zone: ZoneId): List<TwinBriefingFact> =
        twins.twin(patientId, doctorId).entries
            .filter { it.kind == TwinEntryKind.FACT }
            .map {
                TwinBriefingFact(
                    date = it.at.atZone(zone).toLocalDate(),
                    type = it.type,
                    region = it.region,
                    text = it.title,
                    tooth = it.tooth,
                    doctor = it.doctorName,
                    side = it.side,
                )
            }

    private fun ask(doctorId: Long, language: OutputLanguage, user: String): String {
        val content = try {
            llm.complete(
                LlmRequest(
                    messages = listOf(
                        mapOf("role" to "system", "content" to TwinBriefingPrompt.system(language)),
                        mapOf("role" to "user", "content" to user),
                    ),
                    temperature = TEMPERATURE,
                    maxTokens = MAX_TOKENS,
                    jsonObject = true,
                ),
                LlmTurnContext(doctorId = doctorId, language = language, category = RequestCategory.CLINICAL_DOCUMENTATION),
                LlmPurpose.TWIN_BRIEFING,
            ).content
        } catch (e: LlmUnavailableException) {
            log.warn("twin_briefing_unavailable attempts={}", e.attempts.joinToString(",") { "${it.first}:${it.second}" })
            null
        }
        return content?.let(::briefingText)
            ?: throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The briefing could not be written")
    }

    /** The briefing out of the model's JSON; null when the answer is not usable (never the raw answer). */
    private fun briefingText(content: String): String? =
        runCatching { mapper.readTree(content).path("briefing").asText("") }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
