package com.shifa.appointments.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Pure rules for what a documented visit fact changes outside the facts table. */
object VisitFactRules {
    /** The length of the `allergies` column of a patient profile. */
    const val ALLERGIES_MAX = 1000

    private const val SEPARATOR = "; "

    /** How many of the record's standing facts the fact extraction is shown at most. */
    const val KNOWN_FACTS_MAX = 30

    /** Facts that belong to the patient and not to one visit: confirmed again, they are the same fact. */
    val STANDING_TYPES = setOf(PatientVisitFact.FactType.ALLERGY, PatientVisitFact.FactType.CURRENT_MEDICATION)

    /**
     * The allergies and regular medicines already confirmed for a patient, as "TYPE: wording" lines for the fact
     * extraction, each wording once (any letter case) and the newest [KNOWN_FACTS_MAX] at most. With them the next
     * visit's extraction writes a fact the record already holds in the record's words, so the twin shows it once.
     */
    fun knownStandingFacts(committed: List<PatientVisitFact>): List<String> =
        committed
            .filter { it.factType in STANDING_TYPES && it.text.isNotBlank() }
            .sortedByDescending { it.committedAt ?: it.createdAt }
            .distinctBy { it.factType to it.text.trim().lowercase() }
            .take(KNOWN_FACTS_MAX)
            .map { "${it.factType.name}: ${it.text.trim()}" }

    /**
     * The part of the extraction prompt that lists [known] (the lines of [knownStandingFacts]); empty when there are
     * none. It only aligns wording: it never adds an item, since only what was spoken is extracted.
     */
    fun knownFactsPrompt(known: List<String>): String {
        if (known.isEmpty()) return ""
        val list = known.joinToString("\n") { "- $it" }
        return "\n\nAlready on this patient's record, confirmed at earlier visits:\n$list\n" +
            "- When the patient reports an allergy, or a regular drug at the same dose, that this list already holds, " +
            "write \"text\" exactly as the list has it, in the list's language, so the record holds it once. " +
            "Still include the item, with its quote from this transcript.\n" +
            "- A different substance, or the same drug at another dose, is a new item in its own words.\n" +
            "- Never output an item from this list that was not spoken in this transcript."
    }

    /**
     * The patient's allergies text with [allergy] added. Null when nothing changes: the text is blank, the record
     * already names it (any letter case), or it no longer fits the column.
     */
    fun mergedAllergies(existing: String?, allergy: String): String? {
        val addition = allergy.trim()
        val current = existing?.trim().orEmpty()
        if (addition.isEmpty() || current.contains(addition, ignoreCase = true)) return null
        val merged = if (current.isEmpty()) addition else current + SEPARATOR + addition
        return merged.takeIf { it.length <= ALLERGIES_MAX }
    }

    /**
     * "Today" for a task drafted from a visit: the patient's calendar day (task schedules run in the patient's time
     * zone), else the practice's. The server's own day (UTC) is a day behind in Tashkent until 05:00.
     */
    fun draftStartDate(now: Instant, patientZone: String?, practiceZone: String?): LocalDate =
        now.atZone(zone(patientZone) ?: zone(practiceZone) ?: FALLBACK_ZONE).toLocalDate()

    /** True when a note's text carries SOAP headings as the scribe writes them. */
    fun hasSoapHeadings(text: String?): Boolean = text != null && SOAP_HEADING.containsMatchIn(text)

    private fun zone(id: String?): ZoneId? = id?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { ZoneId.of(it) }.getOrNull() }

    private val FALLBACK_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    private val SOAP_HEADING = Regex("(?m)^(SUBJECTIVE|OBJECTIVE|ASSESSMENT|PLAN):")
}
