package com.shifa.patients.domain

import com.shifa.shared.util.MedicineWording
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** The patient twin as a doctor reads it: what is always relevant, the body region by region, and one history. */
data class PatientTwin(
    val patientId: Long,
    val alwaysRelevant: List<TwinEntry>,
    val regions: List<TwinRegion>,
    /** Everything known about the patient, newest first; planned visits lie in the future. */
    val entries: List<TwinEntry>,
    /** The body to draw: FEMALE or MALE from the patient's record, null when it says neither. */
    val figure: TwinFigure? = null,
)

/** Which body the twin's figure shows. */
enum class TwinFigure { FEMALE, MALE }

enum class TwinEntryKind {
    /** A fact a doctor confirmed. */
    FACT,

    /** A fact found in the viewer's own recording that he has not confirmed yet. */
    DRAFT_FACT,

    /** A document on file that the viewer may open. */
    DOCUMENT,

    /** A visit that is booked and has not started. */
    PLANNED_VISIT,
}

data class TwinEntry(
    /** Unique in one twin: the kind and the record's id. */
    val key: String,
    val kind: TwinEntryKind,
    /** The name of a place in the body, [PatientTwinRules.GENERAL] when none is known. */
    val region: String,
    /** The fact type or the document category, when there is one. */
    val type: String?,
    val title: String,
    val quote: String?,
    val tooth: Int?,
    val at: Instant,
    val doctorId: Long?,
    val doctorName: String?,
    val appointmentId: Long?,
    val documentId: Long?,
    /** LEFT, RIGHT or BOTH, when the fact names a side of the body. */
    val side: String? = null,
    /**
     * Every visit that confirmed this fact, oldest first, when more than one did (see [PatientTwinRules.mergeRepeated]);
     * empty for a fact confirmed once. The entry itself is the oldest confirmation.
     */
    val confirmedBy: List<TwinConfirmation> = emptyList(),
    /**
     * For a regular medicine that is no longer taken as this entry says: when a later confirmed fact stopped it,
     * replaced it or gave it anew, for instance at another dose (see [PatientTwinRules.endMedicines]). Null otherwise.
     */
    val endedAt: Instant? = null,
)

/** One doctor's confirmation of a fact at one visit. */
data class TwinConfirmation(val doctorId: Long?, val doctorName: String?, val at: Instant, val appointmentId: Long?)

enum class TwinRegionStatus { ATTENTION, INFO, NONE }

enum class TwinAttentionReason {
    /** The viewer has facts to confirm in this region. */
    TO_CONFIRM,

    /** A visit about this region is booked within [PatientTwinRules.PLANNED_VISIT_WINDOW]. */
    VISIT_PLANNED,
}

data class TwinAttention(val reason: TwinAttentionReason, val count: Int, val at: Instant?)

data class TwinRegion(
    val region: String,
    val status: TwinRegionStatus,
    /** Confirmed facts and documents in this region. */
    val factCount: Int,
    val lastAt: Instant?,
    val attention: TwinAttention?,
    /** The view of the figure this place is a group of (ORGANS, SKELETON, MUSCLES, VESSELS, SKIN); null for GENERAL. */
    val view: String? = null,
)

/** The pure rules of the twin: which region needs attention, what is always relevant, where a planned visit belongs. */
object PatientTwinRules {
    const val GENERAL = "GENERAL"

    private const val PLANNED_VISIT_DAYS = 14L

    /** A booked visit marks its region from this long before it starts. */
    val PLANNED_VISIT_WINDOW: Duration = Duration.ofDays(PLANNED_VISIT_DAYS)

    /** Shown before every visit, whatever the region. */
    val ALWAYS_RELEVANT_TYPES = setOf("ALLERGY", "CURRENT_MEDICATION")

    private val RECORDED = setOf(TwinEntryKind.FACT, TwinEntryKind.DOCUMENT)

    private val FEMALE_WORDS = setOf("female", "f")
    private val MALE_WORDS = setOf("male", "m")

    /** The figure for a patient whose record says [gender] ("Female", "male", "F"…); null for anything else. */
    fun figureOf(gender: String?): TwinFigure? =
        when (gender?.trim()?.lowercase()) {
            in FEMALE_WORDS -> TwinFigure.FEMALE
            in MALE_WORDS -> TwinFigure.MALE
            else -> null
        }

    fun alwaysRelevant(entries: List<TwinEntry>): List<TwinEntry> =
        entries.filter { it.kind == TwinEntryKind.FACT && it.type in ALWAYS_RELEVANT_TYPES && it.endedAt == null }

    private fun day(at: Instant) = at.atOffset(ZoneOffset.UTC).toLocalDate()

    private const val CURRENT_MEDICATION = "CURRENT_MEDICATION"

    // A stop or a replacement is confirmed as a medicine or as a therapy ("Lisinopril stopped").
    private val ENDING_TYPES = setOf(CURRENT_MEDICATION, "MEDICATION", "THERAPY")

    /**
     * Marks the regular medicines that a later confirmed fact ended, by that fact's words: it says the medicine was
     * stopped, it names another one "in place of" it, or it gives the same medicine anew as a regular one (a new
     * dose). The entry stays in the history with [TwinEntry.endedAt]; it is no longer always relevant. An entry that
     * lists several medicines is never ended by a fact about one of them, and a medicine confirmed again after the
     * fact that ended it is taken again. Words the lists do not know end nothing.
     */
    fun endMedicines(entries: List<TwinEntry>): List<TwinEntry> {
        val facts = entries.filter { it.kind == TwinEntryKind.FACT && it.type in ENDING_TYPES }
        return entries.map { entry ->
            if (entry.kind != TwinEntryKind.FACT || entry.type != CURRENT_MEDICATION) return@map entry
            val stem = MedicineWording.medicine(entry.title) ?: return@map entry
            val lastConfirmed = entry.confirmedBy.maxOfOrNull { it.at } ?: entry.at
            val several = MedicineWording.listsSeveral(entry.title)
            val end = facts.filter { it.key != entry.key && it.at.isAfter(lastConfirmed) }.filter { later ->
                val names = MedicineWording.names(later.title, stem)
                when {
                    several -> later.type == CURRENT_MEDICATION && names && MedicineWording.listsSeveral(later.title)
                    MedicineWording.replacedMedicines(later.title).any { MedicineWording.names(entry.title, it) } -> true
                    // A stop ends what earlier days gave; a new dose given at the same visit stays.
                    MedicineWording.stopNames(later.title, stem) -> day(later.at).isAfter(day(lastConfirmed))
                    else -> later.type == CURRENT_MEDICATION && names && MedicineWording.medicine(later.title) == stem
                }
            }.minOfOrNull { it.at }
            entry.copy(endedAt = end)
        }
    }

    /**
     * An allergy or a regular medicine that several visits confirmed is one fact, not one per visit: confirmed facts
     * of the same type and wording become the oldest of them, with every confirmation listed oldest first in
     * [TwinEntry.confirmedBy]. The order of [entries] is kept. Wording is compared by [wordingKey]; two wordings of the
     * same allergy stay two entries (the fact extraction is told to reuse the record's wording, so they should not
     * arise). Other fact types are events of their visit (a symptom, a therapy) and are never merged.
     */
    fun mergeRepeated(entries: List<TwinEntry>): List<TwinEntry> {
        val repeated = entries
            .filter { it.kind == TwinEntryKind.FACT && it.type in ALWAYS_RELEVANT_TYPES && wordingKey(it.title).isNotEmpty() }
            .groupBy { it.type to wordingKey(it.title) }
            .values
            .filter { it.size > 1 }
            .map { same -> same.sortedBy { it.at } }
        if (repeated.isEmpty()) return entries
        val merged = repeated.associate { oldestFirst ->
            oldestFirst.first().key to oldestFirst.first().copy(
                confirmedBy = oldestFirst.map { TwinConfirmation(it.doctorId, it.doctorName, it.at, it.appointmentId) },
            )
        }
        val absorbed = repeated.flatMap { it.drop(1) }.map { it.key }.toSet()
        return entries.filter { it.key !in absorbed }.map { merged[it.key] ?: it }
    }

    /** A fact's wording without letter case, punctuation and extra spaces: "Penicillin allergy." and "penicillin  allergy". */
    fun wordingKey(text: String): String =
        text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    /** One row per name in [regionNames], in that order. Facts to confirm come before a planned visit. */
    fun regions(regionNames: List<String>, entries: List<TwinEntry>, now: Instant): List<TwinRegion> {
        val byRegion = entries.groupBy { it.region }
        return regionNames.map { name ->
            val own = byRegion[name].orEmpty()
            val recorded = own.filter { it.kind in RECORDED }
            val attention = attention(own, now)
            TwinRegion(
                region = name,
                status = when {
                    attention != null -> TwinRegionStatus.ATTENTION
                    recorded.isNotEmpty() -> TwinRegionStatus.INFO
                    else -> TwinRegionStatus.NONE
                },
                factCount = recorded.size,
                lastAt = recorded.maxOfOrNull { it.at },
                attention = attention,
            )
        }
    }

    private fun attention(own: List<TwinEntry>, now: Instant): TwinAttention? {
        val drafts = own.filter { it.kind == TwinEntryKind.DRAFT_FACT }
        if (drafts.isNotEmpty()) {
            return TwinAttention(TwinAttentionReason.TO_CONFIRM, drafts.size, drafts.maxOf { it.at })
        }
        val soon = own.filter {
            it.kind == TwinEntryKind.PLANNED_VISIT && it.at.isAfter(now) && !it.at.isAfter(now.plus(PLANNED_VISIT_WINDOW))
        }
        return soon.minByOrNull { it.at }?.let { TwinAttention(TwinAttentionReason.VISIT_PLANNED, soon.size, it.at) }
    }

    /**
     * Where a visit with [doctorId] belongs: the region that doctor has documented most for this patient
     * (the latest one on a tie), [GENERAL] when he has documented none.
     */
    fun regionOfDoctor(doctorId: Long, facts: List<TwinEntry>): String =
        facts.filter { it.kind == TwinEntryKind.FACT && it.doctorId == doctorId && it.region != GENERAL }
            .groupBy { it.region }
            .maxWithOrNull(compareBy<Map.Entry<String, List<TwinEntry>>>({ it.value.size }, { group -> group.value.maxOf { it.at } }))
            ?.key
            ?: GENERAL
}
