package com.shifa.appointments.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Pure rules for what a documented visit fact changes outside the facts table. */
object VisitFactRules {
    /** The length of the `allergies` column of a patient profile. */
    const val ALLERGIES_MAX = 1000

    private const val SEPARATOR = "; "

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
