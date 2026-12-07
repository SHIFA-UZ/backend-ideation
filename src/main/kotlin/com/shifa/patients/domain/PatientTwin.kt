package com.shifa.patients.domain

import java.time.Duration
import java.time.Instant

/** The patient twin as a doctor reads it: what is always relevant, the body region by region, and one history. */
data class PatientTwin(
    val patientId: Long,
    val alwaysRelevant: List<TwinEntry>,
    val regions: List<TwinRegion>,
    /** Everything known about the patient, newest first; planned visits lie in the future. */
    val entries: List<TwinEntry>,
)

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
)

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

    fun alwaysRelevant(entries: List<TwinEntry>): List<TwinEntry> =
        entries.filter { it.kind == TwinEntryKind.FACT && it.type in ALWAYS_RELEVANT_TYPES }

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
