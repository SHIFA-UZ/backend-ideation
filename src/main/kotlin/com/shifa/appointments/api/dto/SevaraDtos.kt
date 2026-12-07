package com.shifa.appointments.api.dto

/** `POST /api/consultations/walk-in`: the patient the doctor named for a recording made without a visit. */
data class WalkInVisitRequest(val patientId: Long)

/** The visit to upload the recording to; [created] is false when today's visit with the patient was used. */
data class WalkInVisitResponse(
    val appointmentId: Long,
    val created: Boolean,
    val startAt: String,
)

/** `GET /api/consultations/to-check`: a visit whose facts wait for the doctor. */
data class VisitToCheckDto(
    val appointmentId: Long,
    val patientId: Long,
    val patientName: String,
    val startAt: String,
    val factCount: Int,
)
