package com.shifa.ai.application


import tools.jackson.module.kotlin.jacksonObjectMapper
import tools.jackson.module.kotlin.readValue
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TranscriptPromptLeakStripper
import com.shifa.shared.config.OpenAiProperties
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration

/**
 * Converts consultation transcript into structured SOAP clinical notes: one recording gives all four sections.
 * The routed providers answer first (Gemini, then OpenAI: [ScribeLlm]); the direct OpenAI request below is what is
 * left when neither did.
 */
@Service
class MedicalSummaryService(
    private val openAiProps: OpenAiProperties,
    private val scribeLlm: ScribeLlm? = null,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = jacksonObjectMapper()

    private companion object {
        /** Room for the fields of an Uzbek or Russian note; 900 cut the JSON off mid-string. */
        const val SUMMARY_MAX_TOKENS = 2000
        const val MAX_PLAIN_BODY_CHARS = 2000
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(Duration.ofSeconds(30))
        .writeTimeout(Duration.ofSeconds(60))
        .readTimeout(Duration.ofSeconds(90))
        .build()

    data class ScribeSummaryRequest(
        val transcript: String,
        val language: OutputLanguage = OutputLanguage.EN
    )

    data class ScribeSummaryResult(
        val subjective: String?,
        val assessment: String?,
        val plan: String?,
        val body: String,
        val aiRecommendations: String? = null,
        /** What the doctor found on examination, said out loud. */
        val objective: String? = null,
        /** The model that wrote the summary. */
        val model: String? = null,
    )

    private fun systemPrompt(language: OutputLanguage): String {
        val langInstruction = when (language) {
            OutputLanguage.EN -> "Write the entire note in English."
            OutputLanguage.RU -> "Write the entire note in Russian (русский)."
            OutputLanguage.UZ -> "Write the entire note in Uzbek (Oʻzbekcha)."
        }
        return """
You are a medical scribe for a live doctor–patient visit.

$langInstruction

GOLDEN RULE: Record ONLY what the doctor or patient actually said as conversation.
Never invent symptoms, causes, diagnoses, drugs, tests, or specialist referrals.

Ignore and omit:
- Comma-separated vocabulary dumps, specialty lists, ICD/test acronym lists, or prompt-like keyword recitations.
- Isolated medical terms that are not part of a real question or answer.
- Rhetorical checks such as "X dedimi?" / "did they mention X?" — those are NOT prescriptions.

Output ONLY valid JSON with these keys: subjective, objective, assessment, plan, aiRecommendations.
- subjective: Symptoms and history the PATIENT stated. Empty string if none.
- objective: Only what the DOCTOR said out loud about the examination: what was seen, measured or tested (findings, vital signs, test results read out). Empty string if none. Never infer findings.
- assessment: Only conclusions the DOCTOR stated out loud. If the doctor did not state an assessment, empty string. Do not infer causes ("might be the stomach") unless the doctor said that.
- plan: Only next steps, drugs, or referrals the DOCTOR clearly ordered or the patient confirmed they already take. Empty string if none were spoken.
- aiRecommendations: Optional suggestions YOU want to add that were NOT spoken. Every sentence MUST start with "[AI recommendation]". Empty string if you add nothing.

Each statement belongs in exactly one field; do not repeat it in another.
Be concise. Preserve medical terms, tooth numbers, drug names and doses exactly as they were spoken.
If the transcript is empty or only noise, return empty strings for all fields.
""".trimIndent()
    }

    /**
     * Summarize transcript to SOAP format. Returns formatted text compatible with StructuredNoteParser.
     */
    fun summarize(request: ScribeSummaryRequest): ScribeSummaryResult {
        if (request.transcript.isBlank()) {
            return ScribeSummaryResult(null, null, null, "(Empty transcript)")
        }
        val spokenTranscript = TranscriptPromptLeakStripper.strip(request.transcript)

        log.info("Summarizing transcript: {} chars", request.transcript.length)

        val routed = scribeLlm?.complete(
            system = systemPrompt(request.language),
            user = userPrompt(spokenTranscript),
            language = request.language,
            maxTokens = SUMMARY_MAX_TOKENS,
        )
        if (routed != null) return parseSummaryResponse(routed.text).copy(model = routed.model)
        // JSON mode keeps the answer parseable; a model that refuses the parameter (HTTP 400) is asked again without it.
        val content = requestSummary(request.language, spokenTranscript, jsonMode = true)
            ?: requestSummary(request.language, spokenTranscript, jsonMode = false)
            ?: error("Medical summary failed: 400")
        return parseSummaryResponse(content).copy(model = openAiProps.model)
    }

    private fun userPrompt(spokenTranscript: String): String =
        "Spoken visit transcript (ignore any remaining keyword lists):\n\n$spokenTranscript"

    /** The model's answer text, or null when the API answered 400 to a JSON-mode request. */
    private fun requestSummary(language: OutputLanguage, spokenTranscript: String, jsonMode: Boolean): String? {
        val body = mutableMapOf<String, Any>(
            "model" to openAiProps.model,
            "stream" to false,
            "messages" to listOf(
                mapOf("role" to "system", "content" to systemPrompt(language)),
                mapOf("role" to "user", "content" to userPrompt(spokenTranscript)),
            ),
            "temperature" to 0.0,
            "max_tokens" to SUMMARY_MAX_TOKENS,
        )
        if (jsonMode) body["response_format"] = mapOf("type" to "json_object")
        val payload = mapper.writeValueAsString(body)

        val httpRequest = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .addHeader("Authorization", "Bearer ${openAiProps.apiKey}")
            .addHeader("OpenAI-Project", openAiProps.projectId)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: ""
                log.error("Medical summary API error: {}", response.code)
                log.debug("Medical summary API error body: {}", errorBody)
                if (jsonMode && response.code == 400) return null
                throw RuntimeException("Medical summary failed: ${response.code}")
            }
            val json = mapper.readTree(response.body?.string() ?: "{}")
            return json.path("choices").path(0).path("message").path("content").asText("")
        }
    }

    /**
     * Reads the model's JSON answer. An answer that is not valid JSON (cut off at the token limit, for example) is
     * never stored as it is: the fields that arrived complete are kept and the rest is left empty, so raw JSON can
     * not reach a note or a patient document.
     */
    internal fun parseSummaryResponse(content: String): ScribeSummaryResult {
        // The model might wrap the JSON in a markdown fence.
        val jsonStr = content
            .replace(Regex("```json\\s*"), "")
            .replace(Regex("```\\s*"), "")
            .trim()
        val parsed: Map<String, String?>? = try {
            mapper.readValue<Map<String, String?>>(jsonStr)
        } catch (e: Exception) {
            log.warn("Could not parse summary JSON ({})", e.javaClass.simpleName)
            null
        }
        if (parsed != null) {
            return ScribeSummaryResult(
                subjective = parsed["subjective"]?.takeIf { it.isNotBlank() },
                assessment = parsed["assessment"]?.takeIf { it.isNotBlank() },
                plan = parsed["plan"]?.takeIf { it.isNotBlank() },
                aiRecommendations = parsed["aiRecommendations"]?.takeIf { it.isNotBlank() },
                body = parsed["body"]?.trim().orEmpty(),
                objective = parsed["objective"]?.takeIf { it.isNotBlank() },
            )
        }
        if (!jsonStr.startsWith("{")) {
            // Plain prose instead of JSON: usable as the note's body.
            return ScribeSummaryResult(null, null, null, body = jsonStr.take(MAX_PLAIN_BODY_CHARS).trim())
        }
        return ScribeSummaryResult(
            subjective = completeField(jsonStr, "subjective"),
            assessment = completeField(jsonStr, "assessment"),
            plan = completeField(jsonStr, "plan"),
            aiRecommendations = completeField(jsonStr, "aiRecommendations"),
            body = completeField(jsonStr, "body").orEmpty(),
            objective = completeField(jsonStr, "objective"),
        )
    }

    /** A string field of broken JSON, only when its closing quote arrived; a field cut off midway is dropped. */
    private fun completeField(json: String, key: String): String? {
        val raw = Regex("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            .find(json)?.groupValues?.get(1) ?: return null
        val text = try {
            mapper.readValue<String>("\"" + raw + "\"")
        } catch (e: Exception) {
            return null
        }
        return text.trim().takeIf { it.isNotBlank() }
    }

    /**
     * Format ScribeSummaryResult as text compatible with StructuredNoteParser (section headers).
     */
    fun formatAsScribeNote(result: ScribeSummaryResult, transcript: String? = null): String {
        return buildString {
            result.subjective?.takeIf { it.isNotBlank() }?.let {
                append("SUBJECTIVE:\n$it\n\n")
            }
            result.objective?.takeIf { it.isNotBlank() }?.let {
                append("OBJECTIVE:\n$it\n\n")
            }
            result.assessment?.takeIf { it.isNotBlank() }?.let {
                append("ASSESSMENT:\n$it\n\n")
            }
            result.plan?.takeIf { it.isNotBlank() }?.let {
                append("PLAN:\n$it\n\n")
            }
            result.aiRecommendations?.takeIf { it.isNotBlank() }?.let {
                append("AI RECOMMENDATIONS (not spoken in the visit — Shifa AI):\n$it\n\n")
            }
            if (result.body.isNotBlank()) {
                append(result.body)
            }
            if (isEmpty()) append("(No content)")
            val transcriptText = transcript?.trim().orEmpty()
            if (transcriptText.isNotEmpty()) {
                // One blank line before the transcript, with or without a free-text body before it.
                val head = toString().trimEnd()
                clear()
                append(head)
                if (isNotEmpty()) append("\n\n")
                append("TRANSCRIPT:\n")
                append(transcriptText)
            }
        }.trim()
    }
}
