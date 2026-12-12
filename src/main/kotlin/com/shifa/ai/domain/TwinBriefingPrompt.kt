package com.shifa.ai.domain

import java.time.LocalDate

/** One confirmed fact of the patient twin, as the briefing reads it. */
data class TwinBriefingFact(
    val date: LocalDate,
    /** The fact type (DIAGNOSIS, MEDICATION, ALLERGY, ...). */
    val type: String?,
    /** The body region's name. */
    val region: String,
    val text: String,
    /** The FDI number when the fact names a tooth. */
    val tooth: Int?,
    val doctor: String?,
    /** LEFT, RIGHT or BOTH, when the fact names a side. */
    val side: String? = null,
    /** The twin entry's key, so a step of the story can name the entries it tells. */
    val key: String = "",
)

/** One step of the briefing told as a story: what is said, and the facts (their twin entry keys) it is about. */
data class TwinBriefingStep(
    val text: String,
    val entries: List<String> = emptyList(),
)

/** What a briefing is about: the whole patient, one body region, or one tooth (FDI number). */
data class TwinBriefingScope(
    val region: String? = null,
    val tooth: Int? = null,
)

/**
 * The twin briefing's rules: which facts it covers and what the model is told. It is written from confirmed facts
 * only; the patient's name is not sent.
 */
object TwinBriefingPrompt {
    /** The newest facts kept when a patient has more than this. */
    const val MAX_FACTS = 120

    /** The facts [scope] covers, oldest first. */
    fun scoped(facts: List<TwinBriefingFact>, scope: TwinBriefingScope): List<TwinBriefingFact> =
        facts
            .filter { (scope.region == null || it.region == scope.region) && (scope.tooth == null || it.tooth == scope.tooth) }
            .sortedBy { it.date }
            .takeLast(MAX_FACTS)

    fun system(language: OutputLanguage): String {
        val name = when (language) {
            OutputLanguage.EN -> "English"
            OutputLanguage.RU -> "Russian"
            OutputLanguage.UZ -> "Uzbek in Latin script"
        }
        return """
            You brief a doctor on one patient before a visit. You get the patient's confirmed facts, oldest first,
            numbered, each with its date, kind, place in the body, tooth and side (when one was named) and the doctor
            who confirmed it.
            The briefing is spoken aloud while a timeline shows the facts, so write it in $name as a story in steps:
            three to six steps, fewer when there are few facts. A step is one or two short sentences that are easy to
            say and to follow by ear, and it lists the numbers of the facts it tells.
            Name allergies and regular medication in the first step when they are listed.
            Then tell the history in the order it happened: what was found, what was done, what the patient takes,
            what is still open.
            Use only the facts given. Add no diagnosis, no advice and no guess, and leave out what is not there.
            Give the date and the doctor for the facts that matter most; write dates as they are spoken, not as numbers
            with dashes.
            Plain sentences, no lists, no headings and no fact numbers in the sentences.
            Answer as JSON: {"story": [{"say": "...", "facts": [1, 2]}]}
        """.trimIndent()
    }

    fun user(facts: List<TwinBriefingFact>, scope: TwinBriefingScope): String {
        val about = when {
            scope.tooth != null -> "Scope: tooth ${scope.tooth} (FDI numbering)."
            scope.region != null -> "Scope: the body region ${scope.region}."
            else -> "Scope: the whole patient."
        }
        val lines = facts.withIndex().joinToString("\n") { (index, fact) ->
            listOfNotNull(
                "${index + 1}.",
                fact.date.toString(),
                fact.type,
                fact.region,
                fact.tooth?.let { "tooth $it" },
                fact.side?.let { "side ${it.lowercase()}" },
                fact.text,
                fact.doctor?.let { "confirmed by $it" },
            ).joinToString(" | ")
        }
        return "$about\nConfirmed facts:\n$lines"
    }

    /**
     * The story out of the model's steps: each a text and the numbers of the facts it tells, as [user] numbered
     * [facts]. A step without words is dropped, and so is a number that names no fact; a fact is shown at the first
     * step that tells it.
     */
    fun steps(told: List<Pair<String, List<Int>>>, facts: List<TwinBriefingFact>): List<TwinBriefingStep> {
        val seen = mutableSetOf<String>()
        return told.mapNotNull { (say, numbers) ->
            val text = say.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val keys = numbers
                .mapNotNull { facts.getOrNull(it - 1)?.key?.takeIf { key -> key.isNotEmpty() } }
                .distinct()
                .filter { seen.add(it) }
            TwinBriefingStep(text, keys)
        }
    }
}
