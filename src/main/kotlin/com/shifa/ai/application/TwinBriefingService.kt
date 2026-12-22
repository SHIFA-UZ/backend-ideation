package com.shifa.ai.application

import com.shifa.ai.domain.ClinicalWording
import com.shifa.ai.domain.LlmPurpose
import com.shifa.ai.domain.LlmRequest
import com.shifa.ai.domain.LlmResponse
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.RequestCategory
import com.shifa.ai.domain.TwinBriefingCheck
import com.shifa.ai.domain.TwinBriefingFact
import com.shifa.ai.domain.TwinBriefingKind
import com.shifa.ai.domain.TwinBriefingPrompt
import com.shifa.ai.domain.TwinBriefingRecord
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.ai.domain.TwinBriefingStep
import com.shifa.ai.domain.TwinReported
import com.shifa.ai.domain.TwinTrust
import com.shifa.appointments.application.Appointments
import com.shifa.appointments.domain.Appointment
import com.shifa.patients.application.PatientProfiles
import com.shifa.patients.application.PatientTwinService
import com.shifa.patients.domain.PatientTwin
import com.shifa.patients.domain.TwinEntryKind
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * What Sevara tells from the patient twin: a briefing of the whole patient, of one body region or of one tooth, what
 * is new since the asking doctor last saw the patient, and answers to the doctor's questions. It reads the twin as
 * the asking doctor sees it. Facts are confirmed facts only (no drafts, no transcript); the documents on file and
 * what the patient's profile says go along marked as what they are. The facts are sorted by our own rules before a
 * model reads them, the answer is checked by our own rules before the doctor reads it, and it is kept so the doctor
 * can put it right. The text goes through the routed providers, Gemini first.
 */
@Service
class TwinBriefingService(
    private val twins: PatientTwinService,
    private val patients: PatientProfiles,
    private val appointments: Appointments,
    private val llm: LlmGateway,
    private val store: TwinBriefingStore,
) {
    private companion object {
        // Room for the story's JSON (steps and fact numbers) around three to six spoken steps.
        const val MAX_TOKENS = 1200
        const val TEMPERATURE = 0.2

        // The newest documents that go along; a longer list would only be read out as a list.
        const val MAX_DOCUMENTS = 12
        const val MAX_REPORTED = 300
        const val ALLERGY = "ALLERGY"
        const val ILLNESS = "ILLNESS"
    }

    /** Who asks: the doctor, and whether they allowed what they write to be used for training. */
    data class Asker(val doctorId: Long, val trainingAllowed: Boolean = false)

    data class Briefing(
        val text: String,
        val factCount: Int,
        val steps: List<TwinBriefingStep> = emptyList(),
        /** The id it is kept under, for the doctor's corrections; null when it could not be kept. */
        val id: Long? = null,
        /** The always-relevant twin entries (their keys) the text does not tell, for the app to show beside it. */
        val untold: List<String> = emptyList(),
        /** "What is new": the day the doctor last saw the patient; null when they never did. */
        val since: LocalDate? = null,
    )

    /** A whole-patient briefing asked of one provider, with the facts it was written from and the model that wrote it. */
    data class ProviderBriefing(
        val briefing: Briefing,
        val facts: List<TwinBriefingFact>,
        val model: String,
        val durationMs: Long,
    )

    /** An answer to a doctor's question, and the twin entries (their keys) it rests on. */
    data class Answer(
        val text: String,
        val entries: List<String> = emptyList(),
        val reported: List<TwinReported> = emptyList(),
        val id: Long? = null,
    )

    // What is asked of the model, and what is kept of it.
    private data class Request(
        val kind: TwinBriefingKind,
        val patientId: Long,
        val asker: Asker,
        val language: OutputLanguage,
        val system: String,
        val user: String,
        val facts: List<TwinBriefingFact>,
        val today: LocalDate,
        val zone: ZoneId,
        val scope: TwinBriefingScope = TwinBriefingScope(),
        val since: LocalDate? = null,
        val question: String? = null,
    )

    private data class Written(val told: List<TwinBriefingCheck.Told>, val response: LlmResponse, val retried: Boolean)

    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = jacksonObjectMapper()

    fun brief(
        patientId: Long,
        asker: Asker,
        zone: ZoneId,
        scope: TwinBriefingScope,
        language: OutputLanguage,
    ): Briefing {
        val today = LocalDate.now(zone)
        val twin = twins.twin(patientId, asker.doctorId)
        val all = confirmedFacts(twin, zone)
        val covered = TwinBriefingPrompt.scoped(all, scope, today)
        if (covered.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val whole = scope == TwinBriefingScope()
        // The whole patient is told from its sorted facts, with what no doctor confirmed marked as such; a place in
        // the body from its own facts, after what is true of the whole patient today.
        val facts = if (whole) covered + unconfirmed(twin, patientId, covered, zone, today) else all.sortedBy { it.date }
        val request = Request(
            kind = TwinBriefingKind.BRIEFING,
            patientId = patientId,
            asker = asker,
            language = language,
            system = if (whole) TwinBriefingPrompt.wholePatientSystem(language) else TwinBriefingPrompt.system(language),
            user = if (whole) TwinBriefingPrompt.wholePatientUser(facts, today) else TwinBriefingPrompt.user(facts, covered, scope, today),
            facts = facts,
            today = today,
            zone = zone,
            scope = scope,
        )
        return told(request, covered.size, checked = whole)
    }

    /**
     * What is new since the asking doctor last saw the patient: everything confirmed after that day, by whichever
     * doctor. Without words when the doctor never saw the patient ([Briefing.since] is null) or nothing is new.
     */
    fun changes(patientId: Long, asker: Asker, zone: ZoneId, language: OutputLanguage): Briefing {
        val today = LocalDate.now(zone)
        val twin = twins.twin(patientId, asker.doctorId)
        val confirmed = TwinBriefingPrompt.scoped(confirmedFacts(twin, zone), TwinBriefingScope(), today)
        val lastSeen = lastSeen(patientId, asker.doctorId, confirmed, zone, today) ?: return Briefing("", 0)
        val facts = confirmed + unconfirmed(twin, patientId, confirmed, zone, today)
        val new = TwinBriefingPrompt.newSince(facts, lastSeen)
        if (new.isEmpty()) return Briefing("", 0, since = lastSeen)
        val request = Request(
            kind = TwinBriefingKind.CHANGES,
            patientId = patientId,
            asker = asker,
            language = language,
            system = TwinBriefingPrompt.changesSystem(language),
            user = TwinBriefingPrompt.changesUser(facts, lastSeen, today),
            facts = facts,
            today = today,
            zone = zone,
            since = lastSeen,
        )
        return told(request, new.size, checked = false).copy(since = lastSeen)
    }

    /**
     * The whole patient briefed by [provider] alone, with no other provider behind it: the briefing trial compares
     * models, so an answer must be the asked model's or none. Null when that provider gave no usable answer. It is
     * neither checked nor kept: the trial keeps its own texts, as the model wrote them.
     */
    fun briefBy(
        provider: String,
        patientId: Long,
        doctorId: Long,
        zone: ZoneId,
        language: OutputLanguage,
    ): ProviderBriefing? {
        val today = LocalDate.now(zone)
        val facts = briefedFacts(patientId, doctorId, zone)
        if (facts.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val response = respond(
            doctorId,
            language,
            messages(TwinBriefingPrompt.wholePatientSystem(language), TwinBriefingPrompt.wholePatientUser(facts, today)),
            provider,
        ) ?: return null
        val steps = story(response.content, facts) ?: return null
        return ProviderBriefing(Briefing(steps.joinToString(" ") { it.text }, facts.size, steps), facts, response.model, response.durationMs)
    }

    /** The confirmed facts a whole-patient briefing is written from, as the prompt lists them. */
    fun briefedFacts(patientId: Long, doctorId: Long, zone: ZoneId): List<TwinBriefingFact> =
        TwinBriefingPrompt.scoped(confirmedFacts(twins.twin(patientId, doctorId), zone), TwinBriefingScope(), LocalDate.now(zone))

    /**
     * Answers [question] from the whole patient's confirmed facts (whatever the briefing was about: the doctor may
     * ask beyond it), with the [earlier] questions and answers of the same briefing for a follow-up.
     */
    fun answer(
        patientId: Long,
        asker: Asker,
        zone: ZoneId,
        language: OutputLanguage,
        question: String,
        earlier: List<Pair<String, String>>,
    ): Answer {
        val today = LocalDate.now(zone)
        val twin = twins.twin(patientId, asker.doctorId)
        val confirmed = TwinBriefingPrompt.scoped(confirmedFacts(twin, zone), TwinBriefingScope(), today)
        if (confirmed.isEmpty()) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Nothing is confirmed there yet")
        val facts = confirmed + unconfirmed(twin, patientId, confirmed, zone, today)
        val request = Request(
            kind = TwinBriefingKind.ANSWER,
            patientId = patientId,
            asker = asker,
            language = language,
            system = TwinBriefingPrompt.askSystem(language),
            user = TwinBriefingPrompt.askUser(facts, question, earlier, today),
            facts = facts,
            today = today,
            zone = zone,
            question = question.trim().take(TwinBriefingPrompt.MAX_QUESTION),
        )
        val written = write(request, ::answerTold) { told ->
            TwinBriefingCheck.Problems(unfoundedReasons = TwinBriefingCheck.unfoundedReasons(facts, told, today))
        }
            ?: throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The question could not be answered")
        val said = written.told.single()
        val answer = Answer(said.text, TwinBriefingPrompt.sources(said.numbers, facts), TwinBriefingPrompt.reported(said.numbers, facts))
        val steps = listOf(TwinBriefingStep(answer.text, answer.entries, answer.reported))
        return answer.copy(id = keep(request, written, steps, confirmed.size, untold = 0))
    }

    /** The answer out of the model's JSON; null when it is not usable (never the raw answer). */
    internal fun answered(content: String, facts: List<TwinBriefingFact>): Answer? =
        answerTold(content)?.single()?.let { Answer(it.text, TwinBriefingPrompt.sources(it.numbers, facts), TwinBriefingPrompt.reported(it.numbers, facts)) }

    private fun answerTold(content: String): List<TwinBriefingCheck.Told>? {
        val root = runCatching { mapper.readTree(content) }.getOrNull() ?: return null
        val text = TwinBriefingPrompt.spoken(root.path("answer").asText("")).takeIf { it.isNotEmpty() } ?: return null
        return listOf(TwinBriefingCheck.Told(text, root.path("facts").mapNotNull { n -> n.takeIf { it.isInt }?.asInt() }))
    }

    // A story for [request]: the one kept from the same request earlier today, or a new one, checked and kept.
    private fun told(request: Request, factCount: Int, checked: Boolean): Briefing {
        reused(request)?.let { return it.copy(factCount = factCount) }
        val written = write(request, ::storyTold) { told ->
            if (checked) TwinBriefingCheck.briefing(request.facts, told, request.today) else TwinBriefingCheck.Problems()
        } ?: throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The briefing could not be written")
        val steps = TwinBriefingPrompt.steps(written.told.map { it.text to it.numbers }, request.facts)
        if (steps.isEmpty()) throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The briefing could not be written")
        val untold = if (checked) untoldKeys(request, written.told) else emptyList()
        if (untold.isNotEmpty()) log.warn("twin_briefing_untold count={} retried={}", untold.size, written.retried)
        val id = keep(request, written, steps, factCount, untold.size)
        return Briefing(steps.joinToString(" ") { it.text }, factCount, steps, id, untold)
    }

    /**
     * Asks the model, reads its answer with [read] and checks it with [check]. An answer with problems is sent back
     * once, with what to put right; of the two the one with fewer problems is taken. Null when no answer is usable.
     */
    private fun write(
        request: Request,
        read: (String) -> List<TwinBriefingCheck.Told>?,
        check: (List<TwinBriefingCheck.Told>) -> TwinBriefingCheck.Problems,
    ): Written? {
        val asked = messages(request.system, request.user)
        val first = respond(request.asker.doctorId, request.language, asked, provider = null) ?: return null
        val told = read(first.content) ?: return null
        val problems = check(told)
        if (problems.none) return Written(told, first, retried = false)
        log.info("twin_briefing_retry kind={} untold={} reasons={}", request.kind, problems.untold.size, problems.unfoundedReasons.size)
        val again = asked + mapOf("role" to "assistant", "content" to first.content) +
            mapOf("role" to "user", "content" to TwinBriefingCheck.correction(problems))
        val second = respond(request.asker.doctorId, request.language, again, provider = null)
        val retold = second?.content?.let(read)
        return if (second != null && retold != null && check(retold).count < problems.count) {
            Written(retold, second, retried = true)
        } else {
            Written(told, first, retried = true)
        }
    }

    // The same doctor asking the same thing of the same facts on the same day gets the kept text at once. This is
    // also how a briefing is ready before the visit: the app asks for it when the patient's record opens.
    private fun reused(request: Request): Briefing? {
        val since = request.today.atStartOfDay(request.zone).toInstant()
        val kept = runCatching { store.kept(request.patientId, request.asker.doctorId, hash(request), since) }.getOrNull() ?: return null
        val steps = runCatching { mapper.readValue(kept.steps, Array<TwinBriefingStep>::class.java).toList() }.getOrNull()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val numbers = request.facts.withIndex().associate { (index, fact) -> fact.key to index + 1 }
        val told = steps.map { step -> TwinBriefingCheck.Told(step.text, step.entries.mapNotNull { numbers[it] }) }
        return Briefing(kept.text, kept.factCount, steps, kept.id, if (kept.untoldCount > 0) untoldKeys(request, told) else emptyList())
    }

    // The twin entries of what must be told and is not, for the app to show beside the text.
    private fun untoldKeys(request: Request, told: List<TwinBriefingCheck.Told>): List<String> =
        TwinBriefingCheck.untold(request.facts, told, request.today).map { it.fact.key }.filter { it.isNotEmpty() }

    // Keeping must never fail what the doctor is waiting for: a failure is logged, without any of the text.
    private fun keep(request: Request, written: Written, steps: List<TwinBriefingStep>, factCount: Int, untold: Int): Long? =
        runCatching {
            store.keep(
                TwinBriefingRecord(
                    patientId = request.patientId,
                    doctorId = request.asker.doctorId,
                    kind = request.kind,
                    region = request.scope.region,
                    tooth = request.scope.tooth,
                    sinceDate = request.since,
                    language = request.language,
                    question = request.question,
                    input = request.user,
                    inputHash = hash(request),
                    promptVersion = TwinBriefingPrompt.VERSION,
                    provider = written.response.providerId,
                    model = written.response.model,
                    steps = mapper.writeValueAsString(steps),
                    text = steps.joinToString(" ") { it.text },
                    factCount = factCount,
                    untoldCount = untold,
                    retried = written.retried,
                    durationMs = written.response.durationMs,
                    trialPatient = store.isTrialPatient(request.patientId),
                    trainingAllowed = request.asker.trainingAllowed,
                ),
            )
        }.onFailure { log.warn("twin_briefing_not_kept kind={} {}", request.kind, it.javaClass.simpleName) }.getOrNull()

    private fun hash(request: Request): String =
        MessageDigest.getInstance("SHA-256")
            .digest(
                listOf(TwinBriefingPrompt.VERSION, request.kind.name, request.language.name, request.system, request.user)
                    .joinToString("\u0000").toByteArray(),
            )
            .joinToString("") { "%02x".format(it) }

    private fun confirmedFacts(twin: PatientTwin, zone: ZoneId): List<TwinBriefingFact> =
        twin.entries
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
                    doctorId = it.doctorId,
                )
            }

    /**
     * What goes along without being a confirmed fact, each marked with what it is: the newest documents on file (a
     * title and a date; nobody read them) and what the patient's profile says about allergies and lasting illnesses,
     * unless a confirmed fact already says the same.
     */
    private fun unconfirmed(
        twin: PatientTwin,
        patientId: Long,
        confirmed: List<TwinBriefingFact>,
        zone: ZoneId,
        today: LocalDate,
    ): List<TwinBriefingFact> {
        val documents = twin.entries
            .filter { it.kind == TwinEntryKind.DOCUMENT && it.title.isNotBlank() }
            .sortedByDescending { it.at }
            .take(MAX_DOCUMENTS)
            .map {
                TwinBriefingFact(
                    date = it.at.atZone(zone).toLocalDate(),
                    type = it.type,
                    region = it.region,
                    text = it.title,
                    tooth = null,
                    doctor = it.doctorName,
                    key = it.key,
                    trust = TwinTrust.DOCUMENT,
                )
            }
            .sortedBy { it.date }
        val profile = runCatching { patients.findById(patientId).orElse(null) }.getOrNull()
        val known = confirmed.joinToString(" ") { ClinicalWording.plain(it.text) }
        val reported = listOf(ALLERGY to profile?.allergies, ILLNESS to profile?.chronicDisease).mapNotNull { (kind, said) ->
            val text = said?.trim()?.take(MAX_REPORTED)?.takeIf { it.isNotEmpty() && !ClinicalWording.saysNothing(it) } ?: return@mapNotNull null
            if (ClinicalWording.plain(text) in known) return@mapNotNull null
            TwinBriefingFact(
                date = today,
                type = kind,
                region = "GENERAL",
                text = text,
                tooth = null,
                doctor = null,
                key = TwinBriefingPrompt.PROFILE_KEY + kind.lowercase(),
                trust = TwinTrust.PATIENT_REPORTED,
            )
        }
        return documents + reported
    }

    // The day the asking doctor last saw the patient, before today: their newest completed visit, or the newest
    // fact they confirmed, whichever is later. Today does not count: the doctor asks before or during today's visit.
    private fun lastSeen(patientId: Long, doctorId: Long, confirmed: List<TwinBriefingFact>, zone: ZoneId, today: LocalDate): LocalDate? {
        val visits = runCatching { appointments.findByPatientIdAndDoctorIdOrderByStartAtDesc(patientId, doctorId) }.getOrDefault(emptyList())
            .filter { it.status == Appointment.Status.COMPLETED }
            .map { it.startAt.atZone(zone).toLocalDate() }
        val own = confirmed.filter { it.doctorId == doctorId }.map { it.date }
        return (visits + own).filter { it.isBefore(today) }.maxOrNull()
    }

    private fun messages(system: String, user: String): List<Map<String, String>> = listOf(
        mapOf("role" to "system", "content" to system),
        mapOf("role" to "user", "content" to user),
    )

    // The answer of the routed providers, or of [provider] alone when one is named; null when none answered.
    private fun respond(doctorId: Long, language: OutputLanguage, messages: List<Map<String, String>>, provider: String?): LlmResponse? =
        try {
            llm.complete(
                LlmRequest(messages = messages, temperature = TEMPERATURE, maxTokens = MAX_TOKENS, jsonObject = true),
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
    internal fun story(content: String, facts: List<TwinBriefingFact>): List<TwinBriefingStep>? =
        storyTold(content)?.let { told -> TwinBriefingPrompt.steps(told.map { it.text to it.numbers }, facts) }?.takeIf { it.isNotEmpty() }

    private fun storyTold(content: String): List<TwinBriefingCheck.Told>? {
        val root = runCatching { mapper.readTree(content) }.getOrNull() ?: return null
        // mapNotNull: a JSON node's own `map` is another function.
        val told = root.path("story").mapNotNull { step ->
            TwinBriefingCheck.Told(step.path("say").asText(""), step.path("facts").mapNotNull { n -> n.takeIf { it.isInt }?.asInt() })
        }.filter { TwinBriefingPrompt.spoken(it.text).isNotEmpty() }
        if (told.isNotEmpty()) return told
        return root.path("briefing").asText("").trim().takeIf { it.isNotEmpty() }?.let { listOf(TwinBriefingCheck.Told(it, emptyList())) }
    }
}
