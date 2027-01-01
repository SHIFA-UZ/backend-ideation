package com.shifa.ai.application


import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TranscriptPromptLeakStripper
import com.shifa.shared.config.OpenAiProperties
import com.shifa.appointments.domain.BodyRegion
import com.shifa.appointments.domain.BodySide
import com.shifa.appointments.domain.BodyView
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.domain.VisitFactRules
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration

/**
 * Extracts medications, stated diagnoses, and therapy steps from a spoken visit transcript.
 * Every kept item must cite a quote from the transcript; a reflection pass drops the rest.
 */
@Service
class VisitFactExtractionService(
    private val openAiProps: OpenAiProperties,
    private val scribeLlm: ScribeLlm? = null,
) {
    private companion object {
        const val FACTS_MAX_TOKENS = 1200

        /** Changes whenever the extraction instructions change; stored on every fact they produce. */
        const val PROMPT_VERSION = "visit-facts-2027-01-01"
        const val MAX_TIMES_PER_DAY = 12
        const val MAX_DURATION_DAYS = 365

        /** The regions the model may choose from, as the prompt lists them. */
        val REGION_NAMES: String = BodyRegion.entries.joinToString(" | ") { it.name }

        // The same names by the twin's views, for the rule that says which to choose.
        val ORGAN_NAMES: String = BodyRegion.namesOf(BodyView.ORGANS)
        val SKELETON_NAMES: String = BodyRegion.namesOf(BodyView.SKELETON)
        val MUSCLE_NAMES: String = BodyRegion.namesOf(BodyView.MUSCLES)
        val VESSEL_NAMES: String = BodyRegion.namesOf(BodyView.VESSELS)
        val SKIN_NAMES: String = BodyRegion.namesOf(BodyView.SKIN)
    }

    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = jacksonObjectMapper()
    private val client = OkHttpClient.Builder()
        .connectTimeout(Duration.ofSeconds(30))
        .writeTimeout(Duration.ofSeconds(60))
        .readTimeout(Duration.ofSeconds(90))
        .build()

    data class ExtractedFact(
        val factType: PatientVisitFact.FactType,
        val text: String,
        val quote: String?,
        val scheduleHint: String?,
        val reflectionKept: Boolean,
        val dropReason: String?,
        /** Doses a day and days of treatment as numbers, only when the doctor said them. */
        val timesPerDay: Int? = null,
        val durationDays: Int? = null,
        /** Where in the body the fact belongs, and the FDI tooth number when a tooth was named. */
        val bodyRegion: BodyRegion? = null,
        val tooth: Int? = null,
        /** The side of the body, when the speaker named one. */
        val bodySide: BodySide? = null,
    )

    data class ExtractionResult(
        val kept: List<ExtractedFact>,
        val dropped: List<ExtractedFact>,
        /** The model that suggested the facts (null when none answered), and the version of its instructions. */
        val model: String? = null,
        val promptVersion: String = PROMPT_VERSION,
    )

    private data class Completion(val text: String, val model: String?)

    /**
     * [known]: the allergies and regular medicines already confirmed for this patient, as "TYPE: wording" lines
     * (`VisitFactRules.knownStandingFacts`). A fact spoken again is then written in the record's wording.
     */
    fun extract(
        transcript: String,
        language: OutputLanguage = OutputLanguage.UZ,
        known: List<String> = emptyList(),
    ): ExtractionResult {
        val spoken = TranscriptPromptLeakStripper.strip(transcript)
        if (spoken.isBlank() || spoken == "(No speech detected)") {
            return ExtractionResult(emptyList(), emptyList())
        }

        val (candidates, model) = runExtraction(spoken, language, known)
        val reflected = reflect(spoken, candidates, language)
        return ExtractionResult(
            kept = reflected.filter { it.reflectionKept },
            dropped = reflected.filter { !it.reflectionKept },
            model = model,
        )
    }

    private fun runExtraction(
        transcript: String,
        language: OutputLanguage,
        known: List<String>,
    ): Pair<List<ExtractedFact>, String?> {
        val langLine = when (language) {
            OutputLanguage.EN -> "Write text fields in English."
            OutputLanguage.RU -> "Write text fields in Russian."
            OutputLanguage.UZ -> "Write text fields in Uzbek (Latin or Cyrillic as spoken)."
        }
        val system = """
You extract ONLY what the doctor clearly ordered or stated in a live visit transcript.

$langLine

GOLDEN RULE: Never invent medications, diagnoses, symptoms, or therapy. If it was not spoken, omit it.

Return ONLY valid JSON:
{
  "items": [
    {
      "factType": "MEDICATION" | "CURRENT_MEDICATION" | "ALLERGY" | "DIAGNOSIS" | "THERAPY" | "SYMPTOM" | "FINDING" | "PROCEDURE",
      "text": "short clinical phrase",
      "quote": "exact or near-exact words from the transcript",
      "scheduleHint": "optional dose schedule if spoken, else null",
      "timesPerDay": "MEDICATION only: doses a day as a number if the doctor said it, else null",
      "durationDays": "MEDICATION only: days of treatment as a number if the doctor said it, else null",
      "bodyRegion": "$REGION_NAMES",
      "tooth": "FDI number of the tooth (11 to 48, primary teeth 51 to 85) if one tooth was named, else null",
      "side": "LEFT | RIGHT | BOTH if the speaker named the side of the body, else null"
    }
  ]
}

Rules:
- MEDICATION: drugs the doctor told the patient to take from this visit on.
- CURRENT_MEDICATION: drugs the patient says they already take regularly (name and dose as spoken). Never MEDICATION.
- ALLERGY: every allergy or intolerance the patient reports (the substance, for example "Penicillin allergy"). Always
  include it when one is spoken; "no allergies" is not an item.
- DIAGNOSIS: diagnoses the doctor stated out loud (not guesses).
- THERAPY: therapy / follow-up / non-drug plan steps the doctor stated for the time after this visit.
- PROCEDURE: a treatment the doctor carried out at this visit and said so (a filling placed, an injection given, a
  wound dressed). What is planned for later is THERAPY, never PROCEDURE.
- FINDING: what the doctor saw, heard or measured at this visit and said out loud (for example "blood pressure
  150 over 95", "wheezing in the right lung", "deep cavity in tooth 46"). Keep a measured value with its number and
  unit as spoken. A conclusion is a DIAGNOSIS, never a FINDING; what the patient feels is a SYMPTOM.
- Something said NOT to be there ("no fever", "lungs are clear" is a FINDING; "no allergies" is not an item), and
  something only considered or asked about ("it could be", "if it gets worse") is never a DIAGNOSIS, MEDICATION or
  PROCEDURE.
- SYMPTOM: symptoms the patient reported that the doctor acknowledged.
- bodyRegion: the one place in the body the item is about. Choose the most exact name that fits:
  organs: $ORGAN_NAMES
    (HEART_CIRCULATION: the heart, blood pressure, the circulation as a whole. REPRODUCTIVE: uterus, ovaries, vagina,
    prostate, testes. BREAST: the breast, in women and men).
  bones and joints: $SKELETON_NAMES
    (TEETH_MOUTH: teeth, gums, jaw. SHOULDER_ARM: collarbone, shoulder, upper arm, elbow, forearm. BONES_JOINTS only
    when it concerns bones or joints in general or in several places, like osteoporosis).
  muscles and tendons: $MUSCLE_NAMES
    (MUSCLES only when general or in several places).
  blood vessels, when one is named: $VESSEL_NAMES
    (NECK_VESSELS: carotid, jugular, subclavian. ABDOMINAL_VESSELS: renal, mesenteric, portal. PELVIC_VESSELS: iliac.
    LIMB_VESSELS: arms, legs, head, like varicose veins or a thrombosis of the leg).
  skin: $SKIN_NAMES
    (SKIN only when widespread).
  A drug belongs to the place it treats (a blood pressure drug: HEART_CIRCULATION). Use GENERAL when it concerns the
  whole body or no single place (most allergies).
- side: only when the speaker said left, right or both. Never guess a side.
- tooth: only when the speaker named the tooth; "the forty-sixth tooth" is 46. Never guess a number.
- quote MUST be taken from the transcript. If you cannot quote it, omit the item.
- Prefer fewer accurate items over many weak ones.
""".trimIndent()

        val answer = complete(system + VisitFactRules.knownFactsPrompt(known), "Transcript:\n\n$transcript", language)
        return parseItems(answer.text) to answer.model
    }

    private fun reflect(
        transcript: String,
        candidates: List<ExtractedFact>,
        language: OutputLanguage,
    ): List<ExtractedFact> {
        if (candidates.isEmpty()) return emptyList()
        val lower = transcript.lowercase()
        // Deterministic first pass: quote must appear (fuzzy substring) in transcript.
        val preChecked = candidates.map { item ->
            val quote = item.quote?.trim().orEmpty()
            if (quote.length < 4) {
                item.copy(reflectionKept = false, dropReason = "Missing transcript quote")
            } else if (!lower.contains(quote.lowercase().take(40)) &&
                quote.split(Regex("\\s+")).count { it.length > 3 && lower.contains(it.lowercase()) } < 2
            ) {
                item.copy(reflectionKept = false, dropReason = "Quote not found in transcript")
            } else {
                item.copy(reflectionKept = true, dropReason = null)
            }
        }

        val stillKept = preChecked.filter { it.reflectionKept }
        if (stillKept.isEmpty()) return preChecked

        val system = """
You are a clinical safety checker. For each candidate fact, decide KEEP or DROP.
KEEP only if the quote truly supports the fact and the doctor/patient actually said it.
DROP if the fact invents details, dosages not spoken, or the quote does not support it.

Return ONLY JSON:
{ "results": [ { "index": 0, "keep": true, "reason": "short" } ] }

Language for reason: ${language.name}.
""".trimIndent()

        val payloadItems = stillKept.mapIndexed { idx, f ->
            mapOf(
                "index" to idx,
                "factType" to f.factType.name,
                "text" to f.text,
                "quote" to f.quote,
                "scheduleHint" to f.scheduleHint,
            )
        }
        val raw = completeJson(
            system,
            "Transcript:\n$transcript\n\nCandidates:\n${mapper.writeValueAsString(payloadItems)}",
            language,
        )
        val decisions = mutableMapOf<Int, Pair<Boolean, String?>>()
        try {
            val root = mapper.readTree(raw)
            val arr = root.path("results")
            if (arr.isArray) {
                for (n in arr) {
                    val index = n.path("index").asInt(-1)
                    if (index < 0) continue
                    decisions[index] = n.path("keep").asBoolean(false) to n.path("reason").asText(null)
                }
            }
        } catch (e: Exception) {
            log.warn("Visit fact reflection parse failed: {}", e.message)
        }

        val remapped = stillKept.mapIndexed { idx, f ->
            val decision = decisions[idx]
            if (decision == null) {
                f
            } else if (decision.first) {
                f.copy(reflectionKept = true, dropReason = null)
            } else {
                f.copy(reflectionKept = false, dropReason = decision.second ?: "Dropped by reflection")
            }
        }
        val droppedEarly = preChecked.filter { !it.reflectionKept }
        return droppedEarly + remapped
    }

    private fun parseItems(raw: String): List<ExtractedFact> {
        return try {
            val root = mapper.readTree(extractJsonObject(raw))
            val items = root.path("items")
            if (!items.isArray) return emptyList()
            items.mapNotNull { n -> toFact(n) }
        } catch (e: Exception) {
            log.warn("Visit fact extraction parse failed: {}", e.message)
            emptyList()
        }
    }

    private fun toFact(n: JsonNode): ExtractedFact? {
        val typeRaw = n.path("factType").asText("").uppercase()
        val type = try {
            PatientVisitFact.FactType.valueOf(typeRaw)
        } catch (_: Exception) {
            return null
        }
        val text = n.path("text").asText("").trim()
        if (text.isBlank()) return null
        val quote = n.path("quote").asText(null)?.trim()?.takeIf { it.isNotBlank() }
        val schedule = n.path("scheduleHint").asText(null)?.trim()?.takeIf { it.isNotBlank() }
        return ExtractedFact(
            factType = type,
            text = text,
            quote = quote,
            scheduleHint = schedule,
            reflectionKept = true,
            dropReason = null,
            timesPerDay = spokenNumber(n, "timesPerDay", MAX_TIMES_PER_DAY),
            durationDays = spokenNumber(n, "durationDays", MAX_DURATION_DAYS),
            bodyRegion = BodyRegion.parse(n.path("bodyRegion").asText(null)),
            tooth = BodyRegion.fdiTooth(n.path("tooth").asText("").trim().toIntOrNull()),
            bodySide = BodySide.parse(n.path("side").asText(null)),
        )
    }

    /** A whole number between 1 and [max] under [key], whether the model wrote it as a number or as text. */
    private fun spokenNumber(n: JsonNode, key: String, max: Int): Int? =
        n.path(key).asText("").trim().toIntOrNull()?.takeIf { it in 1..max }

    /** The routed providers first (Gemini, then OpenAI); the direct OpenAI request is what is left when neither answered. */
    private fun completeJson(system: String, user: String, language: OutputLanguage): String =
        complete(system, user, language).text

    private fun complete(system: String, user: String, language: OutputLanguage): Completion {
        scribeLlm?.complete(system, user, language, FACTS_MAX_TOKENS)?.let { return Completion(it.text, it.model) }
        if (openAiProps.apiKey.isBlank()) return Completion("""{"items":[]}""", null)
        val payload = mapper.writeValueAsString(
            mapOf(
                "model" to openAiProps.model,
                "stream" to false,
                "temperature" to 0.0,
                "max_tokens" to FACTS_MAX_TOKENS,
                "response_format" to mapOf("type" to "json_object"),
                "messages" to listOf(
                    mapOf("role" to "system", "content" to system),
                    mapOf("role" to "user", "content" to user),
                ),
            )
        )
        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .addHeader("Authorization", "Bearer ${openAiProps.apiKey}")
            .addHeader("OpenAI-Project", openAiProps.projectId)
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                log.warn("Visit fact extraction HTTP {}", response.code)
                return Completion("""{"items":[]}""", null)
            }
            val body = response.body?.string().orEmpty()
            val json = mapper.readTree(body)
            return Completion(
                json.path("choices").path(0).path("message").path("content").asText("{}"),
                json.path("model").asText(null) ?: openAiProps.model,
            )
        }
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) return raw.substring(start, end + 1)
        return raw
    }
}
