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
)

data class TwinEntryDto(
    val key: String,
    /** FACT, DRAFT_FACT, DOCUMENT or PLANNED_VISIT. */
    val kind: String,
    /** A body region name; GENERAL when none is known. */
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
)

fun PatientTwin.toDto() = PatientTwinDto(
    patientId = patientId,
    alwaysRelevant = alwaysRelevant.map { it.toDto() },
    regions = regions.map { it.toDto() },
    entries = entries.map { it.toDto() },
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
)

fun TwinRegion.toDto() = TwinRegionDto(
    region = region,
    status = status.name,
    factCount = factCount,
    lastAt = lastAt?.toString(),
    attentionReason = attention?.reason?.name,
    attentionCount = attention?.count,
    attentionAt = attention?.at?.toString(),
)
