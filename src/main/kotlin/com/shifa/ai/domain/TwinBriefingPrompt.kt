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
            each with its date, kind, place in the body, tooth and side (when one was named) and the doctor who confirmed it.
            Write the briefing in $name: three to six short sentences, fewer when there are few facts.
            Tell it as a history: what was found, what was done, what the patient takes, what is still open.
            Name allergies and regular medication first when they are listed.
            Use only the facts given. Add no diagnosis, no advice and no guess, and leave out what is not there.
            Give the date and the doctor for the facts that matter most.
            Plain sentences, no lists and no headings.
            Answer as JSON: {"briefing": "..."}
        """.trimIndent()
    }

    fun user(facts: List<TwinBriefingFact>, scope: TwinBriefingScope): String {
        val about = when {
            scope.tooth != null -> "Scope: tooth ${scope.tooth} (FDI numbering)."
            scope.region != null -> "Scope: the body region ${scope.region}."
            else -> "Scope: the whole patient."
        }
        val lines = facts.joinToString("\n") { fact ->
            listOfNotNull(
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
}
