package com.shifa.ai.application

import com.shifa.ai.domain.LlmPurpose
import com.shifa.ai.domain.LlmRequest
import com.shifa.ai.domain.LlmResponse
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.RequestCategory
import com.shifa.ai.domain.TwinBriefingFact
import com.shifa.ai.domain.TwinBriefingPrompt
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.ai.domain.TwinBriefingStep
import com.shifa.patients.application.PatientTwinService
import com.shifa.patients.domain.TwinEntryKind
import java.time.LocalDate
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
        // Room for the story's JSON (steps and fact numbers) around three to six spoken steps.
        const val MAX_TOKENS = 1200
        const val TEMPERATURE = 0.2
    }

    data class Briefing(val text: String, val factCount: Int, val steps: List<TwinBriefingStep> = emptyList())

    /** A whole-patient briefing asked of one provider, with the facts it was written from and the model that wrote it. */
    data class ProviderBriefing(
        val briefing: Briefing,
        val facts: List<TwinBriefingFact>,
        val model: String,
        val durationMs: Long,
    )

    /** An answer to a doctor's question, and the twin entries (their keys) it rests on. */
    data class Answer(val text: String, val entries: List<String> = emptyList())

    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = jacksonObjectMapper()

    fun brief(
        patientId: Long,
        doctorId: Long,
        zone: ZoneId,
        scope: TwinBriefingScope,
        language: OutputLanguage,
    ): Briefing {
        val today = LocalDate.now(zone)
        val facts = TwinBriefingPrompt.scoped(confirmedFacts(patientId, doctorId, zone), scope, today)
        if (facts.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val whole = scope == TwinBriefingScope()
        val system = if (whole) TwinBriefingPrompt.wholePatientSystem(language) else TwinBriefingPrompt.system(language)
        val user = if (whole) TwinBriefingPrompt.wholePatientUser(facts, today) else TwinBriefingPrompt.user(facts, scope, today)
        val steps = ask(doctorId, language, system, user, facts)
        return Briefing(steps.joinToString(" ") { it.text }, facts.size, steps)
    }

    /**
     * The whole patient briefed by [provider] alone, with no other provider behind it: the briefing trial compares
     * models, so an answer must be the asked model's or none. Null when that provider gave no usable answer.
     */
    fun briefBy(
        provider: String,
        patientId: Long,
        doctorId: Long,
        zone: ZoneId,
        language: OutputLanguage,
    ): ProviderBriefing? {
        val today = LocalDate.now(zone)
        val facts = TwinBriefingPrompt.scoped(confirmedFacts(patientId, doctorId, zone), TwinBriefingScope(), today)
        if (facts.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val response = respond(
            doctorId,
            language,
            TwinBriefingPrompt.wholePatientSystem(language),
            TwinBriefingPrompt.wholePatientUser(facts, today),
            provider,
        ) ?: return null
        val steps = story(response.content, facts) ?: return null
        return ProviderBriefing(Briefing(steps.joinToString(" ") { it.text }, facts.size, steps), facts, response.model, response.durationMs)
    }

    /** The confirmed facts a whole-patient briefing is written from, as the prompt lists them. */
    fun briefedFacts(patientId: Long, doctorId: Long, zone: ZoneId): List<TwinBriefingFact> =
        TwinBriefingPrompt.scoped(confirmedFacts(patientId, doctorId, zone), TwinBriefingScope(), LocalDate.now(zone))

    /**
     * Answers [question] from the whole patient's confirmed facts (whatever the briefing was about: the doctor may
     * ask beyond it), with the [earlier] questions and answers of the same briefing for a follow-up.
     */
    fun answer(
        patientId: Long,
        doctorId: Long,
        zone: ZoneId,
        language: OutputLanguage,
        question: String,
        earlier: List<Pair<String, String>>,
    ): Answer {
        val today = LocalDate.now(zone)
        val facts = TwinBriefingPrompt.scoped(confirmedFacts(patientId, doctorId, zone), TwinBriefingScope(), today)
        if (facts.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val content = complete(
            doctorId,
            language,
            TwinBriefingPrompt.askSystem(language),
            TwinBriefingPrompt.askUser(facts, question, earlier, today),
        )
        return content?.let { answered(it, facts) }
            ?: throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The question could not be answered")
    }

    /** The answer out of the model's JSON; null when it is not usable (never the raw answer). */
    internal fun answered(content: String, facts: List<TwinBriefingFact>): Answer? {
        val root = runCatching { mapper.readTree(content) }.getOrNull() ?: return null
        val text = root.path("answer").asText("").trim().takeIf { it.isNotEmpty() } ?: return null
        val numbers = root.path("facts").mapNotNull { n -> n.takeIf { it.isInt }?.asInt() }
        return Answer(text, TwinBriefingPrompt.sources(numbers, facts))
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
                    key = it.key,
                )
            }

    private fun ask(
        doctorId: Long,
        language: OutputLanguage,
        system: String,
        user: String,
        facts: List<TwinBriefingFact>,
    ): List<TwinBriefingStep> =
        complete(doctorId, language, system, user)?.let { story(it, facts) }
            ?: throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The briefing could not be written")

    // The model's JSON answer; null when no provider gave one.
    private fun complete(doctorId: Long, language: OutputLanguage, system: String, user: String): String? =
        respond(doctorId, language, system, user, provider = null)?.content

    // The answer of the routed providers, or of [provider] alone when one is named; null when none answered.
    private fun respond(doctorId: Long, language: OutputLanguage, system: String, user: String, provider: String?): LlmResponse? =
        try {
            llm.complete(
                LlmRequest(
                    messages = listOf(
                        mapOf("role" to "system", "content" to system),
                        mapOf("role" to "user", "content" to user),
                    ),
                    temperature = TEMPERATURE,
                    maxTokens = MAX_TOKENS,
                    jsonObject = true,
                ),
                LlmTurnContext(doctorId = doctorId, language = language, category = RequestCategory.CLINICAL_DOCUMENTATION)
                    .also { it.pinnedProvider = provider },
                LlmPurpose.TWIN_BRIEFING,
            )
        } catch (e: LlmUnavailableException) {
            log.warn("twin_briefing_unavailable attempts={}", e.attempts.joinToString(",") { "${it.first}:${it.second}" })
            null
        }

    /**
     * The story out of the model's JSON; null when the answer is not usable (never the raw answer). An answer in the
     * earlier shape, one text under "briefing", is one step that names no fact.
     */
    internal fun story(content: String, facts: List<TwinBriefingFact>): List<TwinBriefingStep>? {
        val root = runCatching { mapper.readTree(content) }.getOrNull() ?: return null
        // mapNotNull: a JSON node's own `map` is another function.
        val told = root.path("story").mapNotNull { step ->
            step.path("say").asText("") to step.path("facts").mapNotNull { n -> n.takeIf { it.isInt }?.asInt() }
        }
        val steps = TwinBriefingPrompt.steps(told, facts)
        if (steps.isNotEmpty()) return steps
        return root.path("briefing").asText("").trim().takeIf { it.isNotEmpty() }?.let { listOf(TwinBriefingStep(it)) }
    }
}
