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

/** `POST /api/consultations/recordings`: the recording kept without a patient ("Decide later"). */
data class KeptRecordingResponse(val id: Long)

/**
 * `GET /api/consultations/recordings` and `/recordings/{id}`: a visit recording that has no notes yet. [status] is
 * TRANSCRIBING (being written down), READY (written down, waits for the doctor to name the patient), WRITING (the
 * notes are being written) or FAILED; [transcript] is sent only when one recording is opened. [canRetry] says that
 * the automatic tries are used up and what the open step needs is still kept, so the doctor can start another.
 * [patientName] and [appointmentId] are set when the recording has its visit: one made in a visit from the start,
 * one made without a patient once the doctor has named one.
 */
data class WaitingRecordingDto(
    val id: Long,
    val recordedAt: String,
    val status: String,
    val durationSeconds: Int?,
    val preview: String?,
    val transcript: String?,
    val canRetry: Boolean,
    val patientName: String?,
    val appointmentId: Long?,
)
