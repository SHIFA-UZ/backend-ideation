package com.shifa.appointments.domain

import com.shifa.appointments.domain.PatientVisitFact.FactType
import com.shifa.appointments.domain.PatientVisitFact.Status
import java.time.Instant

/**
 * A visit's note, built from the visit's facts: no AI writes it. Each fact stands in the one section its type names,
 * so the note cannot say what the facts do not, and it changes the moment a fact is confirmed, corrected or rejected.
 * What the doctor types himself under a section is kept apart and shown as his.
 */
object VisitNote {
    /** The five sections in reading order, with the fact types each holds, in the order they are listed. */
    enum class Section(val types: List<FactType>) {
        COMPLAINT(listOf(FactType.SYMPTOM)),
        BACKGROUND(listOf(FactType.ALLERGY, FactType.CURRENT_MEDICATION)),
        FINDINGS(listOf(FactType.FINDING)),
        ASSESSMENT(listOf(FactType.DIAGNOSIS)),
        PLAN(listOf(FactType.PROCEDURE, FactType.MEDICATION, FactType.THERAPY)),
        ;

        companion object {
            fun of(type: FactType): Section = entries.first { type in it.types }

            fun parse(raw: String?): Section? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
        }
    }

    /** EMPTY: no facts. DRAFT: at least one fact still waits for the doctor. CONFIRMED: every fact is confirmed. */
    enum class State { EMPTY, DRAFT, CONFIRMED }

    data class Line(
        val factId: Long,
        val type: FactType,
        val text: String,
        /** False while the fact is only suggested. */
        val confirmed: Boolean,
        val quote: String?,
        val scheduleHint: String?,
        val bodyRegion: BodyRegion?,
        val tooth: Int?,
        val bodySide: BodySide?,
        val source: PatientVisitFact.Source,
        val aiGenerated: Boolean?,
        val modelVersion: String?,
        val promptVersion: String?,
        val verifiedByDoctorId: Long?,
        val verifiedAt: Instant?,
        /** The wording before the doctor corrected it; null when he did not. */
        val originalText: String?,
        val correctedAt: Instant?,
    )

    data class SectionNote(
        val section: Section,
        val lines: List<Line>,
        /** The doctor's own text under this section, or null. */
        val doctorText: String?,
    )

    data class Note(
        val state: State,
        val sections: List<SectionNote>,
    ) {
        val lines: List<Line> get() = sections.flatMap { it.lines }
    }

    /**
     * The note of one visit from its [facts] and the doctor's [ownText] per section. Suggested and confirmed facts
     * stand in it; rejected and dropped ones never do. All five sections are always there, in order.
     */
    fun build(facts: List<PatientVisitFact>, ownText: Map<Section, String> = emptyMap()): Note {
        val shown = facts.filter { it.status == Status.DRAFT || it.status == Status.COMMITTED }
        val sections = Section.entries.map { section ->
            SectionNote(
                section = section,
                lines = shown.filter { it.factType in section.types }
                    .sortedWith(compareBy({ section.types.indexOf(it.factType) }, { it.createdAt }, { it.id }))
                    .map { line(it) },
                doctorText = ownText[section]?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
        val state = when {
            shown.isEmpty() -> State.EMPTY
            shown.any { it.status == Status.DRAFT } -> State.DRAFT
            else -> State.CONFIRMED
        }
        return Note(state, sections)
    }

    private fun line(fact: PatientVisitFact): Line {
        val confirmed = fact.status == Status.COMMITTED
        return Line(
            factId = fact.id,
            type = fact.factType,
            text = fact.text.trim(),
            confirmed = confirmed,
            quote = fact.quote,
            scheduleHint = fact.scheduleHint,
            bodyRegion = fact.bodyRegion,
            tooth = fact.tooth,
            bodySide = fact.bodySide,
            source = fact.source,
            aiGenerated = fact.aiGenerated,
            modelVersion = fact.modelVersion,
            promptVersion = fact.promptVersion,
            // A fact confirmed before the verifier was recorded was confirmed by the doctor of the visit.
            verifiedByDoctorId = if (confirmed) fact.verifiedByDoctorId ?: fact.doctorId else null,
            verifiedAt = if (confirmed) fact.committedAt else null,
            originalText = fact.originalText,
            correctedAt = fact.correctedAt,
        )
    }

    /** The doctor's corrected wording of a fact, or null when it is empty or the same as before. */
    fun correctedText(current: String, typed: String?): String? =
        typed?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() && it != current.trim() }

    const val MAX_FACT_CHARS = 500
    const val MAX_SECTION_CHARS = 5000
}
