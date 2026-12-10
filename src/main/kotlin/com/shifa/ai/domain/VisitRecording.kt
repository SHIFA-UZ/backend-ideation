package com.shifa.ai.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

/**
 * A visit recording Sevara has taken in, from the upload until its notes exist. Two steps: the spoken text is
 * written down from the audio, then the note and the facts are written from the text for a patient's visit. A
 * recording made in a visit knows its patient from the start and runs through both; one made without a patient
 * ("Decide later") stops after the first and waits until the doctor names the patient.
 *
 * Nothing is given up on the way: the audio stays in the storage until the text exists, the text stays here, and a
 * step that fails is tried again ([VisitRecordingRules]). Only the doctor removes a recording that is not done.
 */
@Entity
@Table(name = "visit_recordings")
class VisitRecording(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: Status = Status.TRANSCRIBING,

    /** When the doctor stopped the recording. */
    @Column(name = "recorded_at", nullable = false)
    val recordedAt: Instant,

    /** The language the speech service was told to expect (uz, ru, en). */
    @Column(name = "language_hint", length = 16)
    val languageHint: String? = null,

    @Column(name = "detected_language", length = 16)
    var detectedLanguage: String? = null,

    @Column(length = 32)
    var provider: String? = null,

    @Column(length = 64)
    var model: String? = null,

    @Column(name = "duration_seconds")
    var durationSeconds: Double? = null,

    /** The speech service's text before the clean-up pass; null when it is the same as [transcript]. */
    @Column(name = "raw_text", columnDefinition = "TEXT")
    var rawText: String? = null,

    /** What was said; null until the recording is written down. */
    @Column(columnDefinition = "TEXT")
    var transcript: String? = null,

    /** Where the audio waits in the file storage; null once the recording is written down or the audio is lost. */
    @Column(name = "audio_key", length = 255)
    var audioKey: String? = null,

    /** How often the open step was started. */
    @Column(nullable = false)
    var attempts: Int = 0,

    @Column(name = "last_attempt_at")
    var lastAttemptAt: Instant? = null,

    @Column(name = "patient_id")
    var patientId: Long? = null,

    @Column(name = "appointment_id")
    var appointmentId: Long? = null,

    @Column(name = "assigned_at")
    var assignedAt: Instant? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
) {
    enum class Status {
        /** The text is being written down from the audio. */
        TRANSCRIBING,

        /** Written down, without a patient: it waits for the doctor to say whose visit it was. */
        READY,

        /** Text and visit are known: the note and the facts are being written. */
        WRITING,

        /** The automatic tries of the open step are used up; the doctor can start another. */
        FAILED,

        /** The notes exist. The row stays as the record of where the recording went. */
        DONE,
    }
}

/** The rules of a recording on its way to its notes; pure, so they are tested without a database. */
object VisitRecordingRules {
    /**
     * How often Sevara tries a step by herself. After that the recording shows as failed, with its audio or text
     * still kept, and the doctor can start another try.
     */
    const val MAX_AUTOMATIC_ATTEMPTS = 5

    /** A try that has not reported back after this long was cut off (a restart) and counts as failed. */
    val ATTEMPT_TIMEOUT: Duration = Duration.ofMinutes(15)

    const val PREVIEW_CHARS = 160

    /** The statuses the doctor still sees: everything that has no notes yet. */
    val OPEN = setOf(
        VisitRecording.Status.TRANSCRIBING,
        VisitRecording.Status.READY,
        VisitRecording.Status.WRITING,
        VisitRecording.Status.FAILED,
    )

    /** The statuses in which a step is running or will be tried again. */
    val IN_WORK = setOf(VisitRecording.Status.TRANSCRIBING, VisitRecording.Status.WRITING)

    /** The statuses that mean "this visit has a recording on its way": a second upload for it is not taken. */
    val UNDER_WAY = setOf(
        VisitRecording.Status.TRANSCRIBING,
        VisitRecording.Status.WRITING,
        VisitRecording.Status.FAILED,
    )

    /**
     * How long after a started attempt the next one may start: long enough for a running attempt to finish, and
     * longer each time, so a service that is down for an hour is not asked every minute.
     */
    fun waitAfter(attempts: Int): Duration = when {
        attempts <= 1 -> Duration.ofMinutes(5)
        attempts == 2 -> Duration.ofMinutes(15)
        attempts == 3 -> Duration.ofHours(1)
        else -> Duration.ofHours(3)
    }

    /** The visit and the patient are known, so the notes can be written once the text is there. */
    fun filed(recording: VisitRecording): Boolean = recording.appointmentId != null && recording.patientId != null

    /** The speech step can run: the audio is still stored. */
    fun canTranscribe(recording: VisitRecording): Boolean = recording.audioKey != null

    /** The notes step can run: the text is there and the visit is known. */
    fun canWriteNotes(recording: VisitRecording): Boolean = !recording.transcript.isNullOrBlank() && filed(recording)

    /**
     * Whether an automatic try is due: a step is open and has what it needs, tries are left, and the last one was
     * started long enough ago (it failed, or the server was restarted in the middle of it).
     */
    fun due(recording: VisitRecording, now: Instant): Boolean {
        val runnable = when (recording.status) {
            VisitRecording.Status.TRANSCRIBING -> canTranscribe(recording)
            VisitRecording.Status.WRITING -> canWriteNotes(recording)
            else -> false
        }
        val last = recording.lastAttemptAt
        return runnable &&
            recording.attempts < MAX_AUTOMATIC_ATTEMPTS &&
            (last == null || !last.plus(waitAfter(recording.attempts)).isAfter(now))
    }

    /**
     * A try the doctor started himself (the automatic ones were used up) that never reported back: without this the
     * recording would stay in work for ever, with no way to start another try.
     */
    fun abandoned(recording: VisitRecording, now: Instant): Boolean {
        val last = recording.lastAttemptAt
        return recording.status in IN_WORK &&
            recording.attempts >= MAX_AUTOMATIC_ATTEMPTS &&
            last != null &&
            !last.plus(ATTEMPT_TIMEOUT).isAfter(now)
    }

    /** After a failed try: the step stays open while automatic tries are left, and shows as failed after the last. */
    fun statusAfterFailure(recording: VisitRecording): VisitRecording.Status =
        if (recording.attempts >= MAX_AUTOMATIC_ATTEMPTS) VisitRecording.Status.FAILED else recording.status

    /** The step a failed recording stopped at: the notes when its text exists, else the text. */
    fun stepToRetry(recording: VisitRecording): VisitRecording.Status? = when {
        recording.status != VisitRecording.Status.FAILED -> null
        canWriteNotes(recording) -> VisitRecording.Status.WRITING
        recording.transcript.isNullOrBlank() && canTranscribe(recording) -> VisitRecording.Status.TRANSCRIBING
        else -> null
    }

    /** The doctor can start another try: the automatic ones are used up and what the step needs is still kept. */
    fun canRetry(recording: VisitRecording): Boolean = stepToRetry(recording) != null

    /** The first words of the recording, on one line, for the list. */
    fun preview(transcript: String?): String? {
        val line = transcript?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        return when {
            line.isEmpty() -> null
            line.length <= PREVIEW_CHARS -> line
            else -> line.take(PREVIEW_CHARS).trimEnd() + "…"
        }
    }

    /**
     * The language a recording without a patient is written down in. A visit is transcribed in the patient's
     * language, but here no patient is known yet, so the app's language stands in: Russian for a Russian interface,
     * Uzbek otherwise (a doctor who reads the app in English still speaks Uzbek or Russian with the patient).
     */
    fun languageHint(appLanguage: String?): String =
        if (appLanguage?.trim()?.lowercase().orEmpty().startsWith("ru")) "ru" else "uz"
}
