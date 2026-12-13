package com.shifa.ai.application

import com.shifa.ai.domain.BriefingTrialBriefing
import com.shifa.ai.domain.BriefingTrialRules
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingFact
import com.shifa.patients.application.PatientProfiles
import java.time.ZoneId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * The briefing trial: a synthetic patient is briefed once by each provider of `ai.briefing-trial.providers`, a doctor
 * reads the briefings as A and B without the models' names and scores each from 1 to 10. A briefing is written the
 * first time its case is opened and kept, so every doctor scores the same text and the model's server can be off
 * afterwards. Only the results name the models.
 */
@Service
class BriefingTrialService(
    private val store: BriefingTrialStore,
    private val twinBriefings: TwinBriefingService,
    private val patients: PatientProfiles,
    private val registry: LlmProviderRegistry,
    private val props: AiRoutingProperties,
) {
    data class CaseSummary(
        val caseId: Long,
        val patientId: Long,
        val patientName: String,
        val language: OutputLanguage,
        /** How many of the case's briefings this doctor has scored, and how many are written. */
        val scored: Int,
        val written: Int,
    )

    /** A briefing as a doctor reads it: a letter, never the model. */
    data class BlindBriefing(val id: Long, val label: String, val text: String, val score: Int?, val comment: String?)

    data class OpenCase(
        val summary: CaseSummary,
        val facts: List<TwinBriefingFact>,
        val briefings: List<BlindBriefing>,
        /** How many briefings the trial is set to compare; more than [briefings] while a model is not reachable. */
        val expected: Int,
    )

    data class ModelResult(val provider: String, val model: String?, val briefings: Int, val scores: Int, val average: Double?)

    data class ScoreRow(
        val caseId: Long,
        val patientId: Long,
        val language: OutputLanguage,
        val provider: String,
        val model: String?,
        val doctorId: Long,
        val score: Int,
        val comment: String?,
        val durationMs: Long,
    )

    data class Results(val cases: Int, val models: List<ModelResult>, val byLanguage: Map<String, List<ModelResult>>, val rows: List<ScoreRow>)

    private val log = LoggerFactory.getLogger(BriefingTrialService::class.java)

    /** The providers to compare, in configured order, without the ones that are not set up here. */
    internal fun providers(): List<String> = props.briefingTrial.providers.distinct().filter { registry.get(it) != null }

    fun cases(doctorId: Long): List<CaseSummary> {
        val scoredBriefings = store.scoresOf(doctorId).map { it.briefingId }.toSet()
        val briefings = store.briefings().groupBy { it.caseId }
        return store.cases().map { case ->
            val written = briefings[case.id].orEmpty()
            CaseSummary(
                caseId = case.id,
                patientId = case.patientId,
                patientName = patientName(case.patientId),
                language = case.language,
                scored = written.count { it.id in scoredBriefings },
                written = written.size,
            )
        }
    }

    /** As [open], for the case of [patientId]: what "Brief me" asks for on a trial patient. 404 for any other patient. */
    fun openForPatient(patientId: Long, doctorId: Long, zone: ZoneId): OpenCase =
        open(store.caseOfPatient(patientId).id, doctorId, zone)

    /** The case with its briefings in this doctor's blind order; a missing briefing is written first. */
    fun open(caseId: Long, doctorId: Long, zone: ZoneId): OpenCase {
        val case = store.case(caseId)
        val wanted = providers()
        val missing = wanted - store.briefingsOf(caseId).map { it.provider }.toSet()
        missing.forEach { provider ->
            val written = twinBriefings.briefBy(provider, case.patientId, doctorId, zone, case.language)
            if (written == null) {
                log.warn("briefing_trial case={} provider={} gave no briefing", caseId, provider)
            } else {
                store.keep(
                    BriefingTrialBriefing(
                        caseId = caseId,
                        provider = provider,
                        model = written.model.take(MODEL_MAX),
                        briefing = written.briefing.text,
                        factCount = written.briefing.factCount,
                        durationMs = written.durationMs,
                    ),
                )
            }
        }
        // Only the providers compared now are shown: a briefing of a provider taken out of the trial stays stored.
        val kept = store.briefingsOf(caseId).filter { it.provider in wanted }
        val scores = store.scoresOf(doctorId).associateBy { it.briefingId }
        val blind = BriefingTrialRules.blindOrder(kept, caseId, doctorId) { it.id }.mapIndexed { index, briefing ->
            val score = scores[briefing.id]
            BlindBriefing(briefing.id, BriefingTrialRules.label(index), briefing.briefing, score?.score, score?.comment)
        }
        val summary = CaseSummary(
            caseId = case.id,
            patientId = case.patientId,
            patientName = patientName(case.patientId),
            language = case.language,
            scored = blind.count { it.score != null },
            written = blind.size,
        )
        return OpenCase(summary, twinBriefings.briefedFacts(case.patientId, doctorId, zone), blind, wanted.size)
    }

    fun score(briefingId: Long, doctorId: Long, score: Int, comment: String?) {
        store.score(briefingId, doctorId, score, comment)
    }

    /** Every score with its model, and the averages per model, overall and per language. */
    fun results(): Results {
        val cases = store.cases().associateBy { it.id }
        val briefings = store.briefings()
        val scores = store.scores().groupBy { it.briefingId }
        val rows = briefings.flatMap { briefing ->
            val case = cases[briefing.caseId] ?: return@flatMap emptyList()
            scores[briefing.id].orEmpty().map {
                ScoreRow(
                    case.id, case.patientId, case.language, briefing.provider, briefing.model, it.doctorId, it.score,
                    it.comment, briefing.durationMs,
                )
            }
        }
        fun summed(of: List<BriefingTrialBriefing>): List<ModelResult> = of.groupBy { it.provider }.map { (provider, written) ->
            val given = written.flatMap { scores[it.id].orEmpty() }.map { it.score }
            ModelResult(provider, written.firstNotNullOfOrNull { it.model }, written.size, given.size, given.takeIf { it.isNotEmpty() }?.average())
        }.sortedBy { it.provider }
        val byLanguage = briefings.groupBy { cases[it.caseId]?.language?.name ?: "?" }.mapValues { summed(it.value) }.toSortedMap()
        return Results(cases.size, summed(briefings), byLanguage, rows.sortedWith(compareBy({ it.caseId }, { it.provider }, { it.doctorId })))
    }

    private fun patientName(patientId: Long): String = patients.findById(patientId).map { it.fullName }.orElse("")

    private companion object {
        const val MODEL_MAX = 128
    }
}
