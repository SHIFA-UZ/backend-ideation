package com.shifa.patients.api.dto

import com.shifa.patients.domain.PatientTwin
import com.shifa.patients.domain.TwinEntry
import com.shifa.patients.domain.TwinRegion

/** `GET /api/patients/{id}/twin`. Instants are ISO-8601 in UTC. */
data class PatientTwinDto(
    val patientId: Long,
    val alwaysRelevant: List<TwinEntryDto>,
    val regions: List<TwinRegionDto>,
    val entries: List<TwinEntryDto>,
    /** FEMALE or MALE: the body to draw; null when the patient's record says neither. */
    val figure: String?,
)

data class TwinEntryDto(
    val key: String,
    /** FACT, DRAFT_FACT, DOCUMENT or PLANNED_VISIT. */
    val kind: String,
    /** The name of a place in the body (a group of one view of the figure); GENERAL when none is known. */
    val region: String,
    val type: String?,
    val title: String,
    val quote: String?,
    val tooth: Int?,
    val at: String,
    val doctorId: Long?,
    val doctorName: String?,
    val appointmentId: Long?,
    val documentId: Long?,
    /** LEFT, RIGHT or BOTH, when the fact names a side of the body. */
    val side: String?,
    /** Every visit that confirmed this fact, oldest first, when more than one did; empty otherwise. */
    val confirmedBy: List<TwinConfirmationDto>,
    /** ISO-8601, UTC: since when a regular medicine is no longer taken as this entry says; null otherwise. */
    val endedAt: String? = null,
)

data class TwinConfirmationDto(
    val doctorId: Long?,
    val doctorName: String?,
    val at: String,
    val appointmentId: Long?,
)

data class TwinRegionDto(
    val region: String,
    /** ATTENTION, INFO or NONE. */
    val status: String,
    val factCount: Int,
    val lastAt: String?,
    /** TO_CONFIRM or VISIT_PLANNED; null unless the status is ATTENTION. */
    val attentionReason: String?,
    val attentionCount: Int?,
    val attentionAt: String?,
    /** ORGANS, SKELETON, MUSCLES, VESSELS or SKIN: the view this place is a group of; null for GENERAL. */
    val view: String?,
)

fun PatientTwin.toDto() = PatientTwinDto(
    patientId = patientId,
    alwaysRelevant = alwaysRelevant.map { it.toDto() },
    regions = regions.map { it.toDto() },
    entries = entries.map { it.toDto() },
    figure = figure?.name,
)

fun TwinEntry.toDto() = TwinEntryDto(
    key = key,
    kind = kind.name,
    region = region,
    type = type,
    title = title,
    quote = quote,
    tooth = tooth,
    at = at.toString(),
    doctorId = doctorId,
    doctorName = doctorName,
    appointmentId = appointmentId,
    documentId = documentId,
    side = side,
    confirmedBy = confirmedBy.map { TwinConfirmationDto(it.doctorId, it.doctorName, it.at.toString(), it.appointmentId) },
    endedAt = endedAt?.toString(),
)

fun TwinRegion.toDto() = TwinRegionDto(
    region = region,
    status = status.name,
    factCount = factCount,
    lastAt = lastAt?.toString(),
    attentionReason = attention?.reason?.name,
    attentionCount = attention?.count,
    attentionAt = attention?.at?.toString(),
    view = view,
)
