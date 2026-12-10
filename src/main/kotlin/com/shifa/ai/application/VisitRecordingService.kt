package com.shifa.ai.application

import com.shifa.ai.domain.VisitRecording
import com.shifa.ai.domain.VisitRecordingRules
import com.shifa.ai.infrastructure.VisitRecordingRepository
import java.nio.file.Path
import java.time.Instant
import kotlin.math.roundToInt
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/**
 * The book of Sevara's visit recordings on their way to their notes: taken in with the upload, written down, and,
 * once a visit is known, turned into the note and the facts. A recording made in a visit knows its visit from the
 * start; one made without a patient ("Decide later") waits, written down, until the doctor names one. Only the
 * doctor who made a recording reads it; another doctor's id resolves to 404.
 *
 * Nothing here gives a recording up: its audio stays in the storage until the text exists, the text stays in its
 * row, a step that fails is tried again ([VisitRecordingRules.due]), and a recording that is not done is removed
 * only when the doctor deletes it.
 */
@Service
class VisitRecordingService(
    private val recordings: VisitRecordingRepository,
    private val audio: VisitRecordingAudio,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** A recording without notes yet, as the doctor sees it; [transcript] only when one recording is opened. */
    data class Open(
        val id: Long,
        val recordedAt: Instant,
        val status: VisitRecording.Status,
        val durationSeconds: Int?,
        val preview: String?,
        val transcript: String?,
        val canRetry: Boolean,
        val patientId: Long?,
        val appointmentId: Long?,
    )

    /** One try of one step, handed to [VisitRecordingWorker]. */
    sealed interface Work {
        val recordingId: Long

        /** Write the spoken text down from the stored audio. */
        data class Speech(
            override val recordingId: Long,
            val audioKey: String,
            val languageHint: String,
        ) : Work

        /** Write the note and the facts from the text; [storeTranscript] only on the first try, so it is kept once. */
        data class Notes(
            override val recordingId: Long,
            val doctorId: Long,
            val patientId: Long,
            val appointmentId: Long,
            val spoken: Spoken,
            val storeTranscript: Boolean,
        ) : Work
    }

    /** What the notes are written from, and whether the recording already has its visit. */
    data class Spoken(
        val recordingId: Long,
        val recordedAt: Instant,
        val languageHint: String?,
        val result: TranscriptionService.TranscriptionResult,
        val transcript: String,
        val assignedPatientId: Long?,
        val assignedAppointmentId: Long?,
        val assigned: Boolean,
    )

    /**
     * A recording just stopped: its audio goes to the storage first, then it is booked with its first try started.
     * With [patientId] and [appointmentId] it is a visit's recording and its notes follow the text by themselves;
     * without them it waits, written down, for the doctor. Throws when the audio cannot be stored: the app then
     * still has the recording and says so.
     */
    @Transactional
    fun keep(doctorId: Long, languageHint: String, file: Path, patientId: Long? = null, appointmentId: Long? = null): Work.Speech {
        val key = audio.store(doctorId, file)
        val now = Instant.now()
        val saved = try {
            recordings.save(
                VisitRecording(
                    doctorId = doctorId,
                    recordedAt = now,
                    languageHint = languageHint.take(MAX_CODE_CHARS),
                    audioKey = key,
                    attempts = 1,
                    lastAttemptAt = now,
                    patientId = patientId,
                    appointmentId = appointmentId,
                    assignedAt = now.takeIf { appointmentId != null },
                ),
            )
        } catch (e: Exception) {
            audio.remove(key)
            throw e
        }
        log.info("Visit recording kept: id={}, doctorId={}, appointmentId={}", saved.id, doctorId, appointmentId)
        return Work.Speech(saved.id, key, languageHint)
    }

    /** Whether a step of a recording of this visit is running or waits for its next automatic try. */
    @Transactional(readOnly = true)
    fun inWorkFor(appointmentId: Long): Boolean =
        recordings.existsByAppointmentIdAndStatusIn(appointmentId, VisitRecordingRules.IN_WORK)

    /** Whether a visit already has a recording on its way to its notes (a second upload for it is not taken). */
    @Transactional(readOnly = true)
    fun underWayFor(appointmentId: Long): Boolean =
        recordings.existsByAppointmentIdAndStatusIn(appointmentId, VisitRecordingRules.UNDER_WAY)

    /**
     * The tries that are due, each marked as started now, so a second server or the next run of the job leaves them
     * alone until that try has had its time. A try the doctor started that was cut off goes back to failed first.
     */
    @Transactional
    fun claimDue(now: Instant, limit: Int): List<Work> {
        val inWork = recordings.findByStatusInOrderByIdAsc(VisitRecordingRules.IN_WORK)
        inWork.filter { VisitRecordingRules.abandoned(it, now) }.forEach {
            it.status = VisitRecording.Status.FAILED
            recordings.save(it)
        }
        return inWork.filter { VisitRecordingRules.due(it, now) }.take(limit).mapNotNull { started(it, now) }
    }

    /**
     * The doctor's "Try again" on a recording the automatic tries gave up on: the step it stopped at is started
     * once more. 409 unless it is failed with what that step needs still kept.
     */
    @Transactional
    fun retry(doctorId: Long, id: Long): Work {
        val recording = owned(doctorId, id)
        val step = VisitRecordingRules.stepToRetry(recording)
            ?: throw ResponseStatusException(HttpStatus.CONFLICT, "Recording cannot be tried again")
        recording.status = step
        // stepToRetry has checked that the step has what it needs, so a try can always be started here.
        return checkNotNull(started(recording, Instant.now()))
    }

    /**
     * The speech service's text is in and the audio is deleted. A recording that knows its visit goes on to its
     * notes (the work is returned); one without a patient is now ready for the doctor. A recording he deleted
     * meanwhile is left deleted.
     */
    @Transactional
    fun transcribed(id: Long, result: TranscriptionService.TranscriptionResult, transcript: String): Work.Notes? {
        val recording = recordings.findById(id).orElse(null) ?: return null
        if (recording.status != VisitRecording.Status.TRANSCRIBING) return null
        val key = recording.audioKey
        recording.detectedLanguage = result.language?.take(MAX_CODE_CHARS)
        recording.provider = result.provider?.take(MAX_PROVIDER_CHARS)
        recording.model = result.model?.take(MAX_MODEL_CHARS)
        recording.durationSeconds = result.durationSeconds
        recording.rawText = result.rawTranscript?.takeIf { it.isNotBlank() && it != transcript }
        recording.transcript = transcript
        recording.audioKey = null
        log.info("Visit recording written down: id={}, chars={}, tries={}", id, transcript.length, recording.attempts)
        val next = if (VisitRecordingRules.filed(recording)) {
            recording.status = VisitRecording.Status.WRITING
            recording.attempts = 0
            recordings.save(recording)
            started(recording, Instant.now())
        } else {
            recording.status = VisitRecording.Status.READY
            recordings.save(recording)
            null
        }
        key?.let(audio::remove)
        return next as? Work.Notes
    }

    /** The note exists: the recording is done and leaves the doctor's list. */
    @Transactional
    fun notesWritten(id: Long) {
        val recording = recordings.findById(id).orElse(null) ?: return
        if (recording.status != VisitRecording.Status.WRITING) return
        recording.status = VisitRecording.Status.DONE
        recordings.save(recording)
        log.info("Visit recording done: id={}, appointmentId={}", id, recording.appointmentId)
    }

    /**
     * A try brought nothing usable (no speech found, a service failed). Audio and text stay: the step stays open
     * while automatic tries are left, and the recording shows as failed after the last, when the doctor can start
     * another.
     */
    @Transactional
    fun failed(id: Long) {
        val recording = recordings.findById(id).orElse(null) ?: return
        if (recording.status !in VisitRecordingRules.IN_WORK) return
        val step = recording.status
        recording.status = VisitRecordingRules.statusAfterFailure(recording)
        recordings.save(recording)
        log.warn("Visit recording {}: try {} of {} failed, now {}", id, recording.attempts, step, recording.status)
    }

    /** The audio is no longer in the storage, so no try can ever work: failed, with nothing left to try again. */
    @Transactional
    fun audioLost(id: Long) {
        val recording = recordings.findById(id).orElse(null) ?: return
        if (recording.status != VisitRecording.Status.TRANSCRIBING) return
        recording.status = VisitRecording.Status.FAILED
        recording.audioKey = null
        recordings.save(recording)
        log.error("Visit recording {}: its audio is not in the storage", id)
    }

    /** The doctor's recordings that have no notes yet, newest first; without their full text. */
    @Transactional(readOnly = true)
    fun open(doctorId: Long): List<Open> =
        recordings.findByDoctorIdAndStatusInOrderByRecordedAtDesc(doctorId, VisitRecordingRules.OPEN)
            .map { view(it, withTranscript = false) }

    /** One such recording with its text. 404 for another doctor's, an unknown one and one that is done. */
    @Transactional(readOnly = true)
    fun one(doctorId: Long, id: Long): Open {
        val recording = owned(doctorId, id)
        if (recording.status == VisitRecording.Status.DONE) throw notFound()
        return view(recording, withTranscript = true)
    }

    /**
     * The recording as filing needs it. 409 while it is not written down; one that already has its visit is
     * returned with where it went, so a request sent twice ends at the same visit.
     */
    @Transactional(readOnly = true)
    fun spoken(doctorId: Long, id: Long): Spoken {
        val recording = owned(doctorId, id)
        return spokenOf(recording) ?: throw ResponseStatusException(HttpStatus.CONFLICT, "Recording is not ready to be filed")
    }

    /**
     * The doctor named the patient and the visit exists: the notes step starts (its work is returned) and the
     * recording now shows under that patient's name until its notes are there.
     */
    @Transactional
    fun assigned(doctorId: Long, id: Long, patientId: Long, appointmentId: Long): Work.Notes {
        val recording = owned(doctorId, id)
        if (recording.status != VisitRecording.Status.READY) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Recording is not ready to be filed")
        }
        val now = Instant.now()
        recording.status = VisitRecording.Status.WRITING
        recording.patientId = patientId
        recording.appointmentId = appointmentId
        recording.assignedAt = now
        recording.attempts = 0
        log.info("Visit recording filed: id={}, appointmentId={}", id, appointmentId)
        // READY means the text is there, and the visit was just set: the notes step has what it needs.
        return checkNotNull(started(recording, now) as? Work.Notes)
    }

    /**
     * A recording without notes deleted for good by its doctor: its text and any audio still kept. False for
     * another doctor's, an unknown one or one that is done. This is the only way such a recording goes away.
     */
    @Transactional
    fun delete(doctorId: Long, id: Long): Boolean {
        val recording = recordings.findFirstByIdAndDoctorId(id, doctorId) ?: return false
        if (recording.status == VisitRecording.Status.DONE) return false
        val key = recording.audioKey
        recordings.delete(recording)
        key?.let(audio::remove)
        log.info("Visit recording deleted: id={}, doctorId={}", id, doctorId)
        return true
    }

    /** The doctor's account is deleted: the audio still stored for him goes too (the rows go with his profile). */
    @Transactional
    fun removeAudioOf(doctorId: Long): Int {
        val withAudio = recordings.findByDoctorIdAndAudioKeyIsNotNull(doctorId)
        withAudio.forEach { recording ->
            recording.audioKey?.let(audio::remove)
            recording.audioKey = null
            if (recording.status == VisitRecording.Status.TRANSCRIBING) recording.status = VisitRecording.Status.FAILED
            recordings.save(recording)
        }
        return withAudio.size
    }

    /** Marks a try of the open step as started now; null when the step lacks what it needs. */
    private fun started(recording: VisitRecording, now: Instant): Work? {
        val work = when (recording.status) {
            VisitRecording.Status.TRANSCRIBING -> speechWork(recording)
            VisitRecording.Status.WRITING -> notesWork(recording)
            else -> null
        } ?: return null
        recording.attempts += 1
        recording.lastAttemptAt = now
        recordings.save(recording)
        return work
    }

    private fun speechWork(recording: VisitRecording): Work.Speech? =
        recording.audioKey?.let { Work.Speech(recording.id, it, recording.languageHint ?: DEFAULT_LANGUAGE) }

    private fun notesWork(recording: VisitRecording): Work.Notes? {
        val patientId = recording.patientId
        val appointmentId = recording.appointmentId
        val spoken = spokenOf(recording)
        return if (patientId == null || appointmentId == null || spoken == null) {
            null
        } else {
            // Before the first try is counted attempts is 0: only that try stores the visit's transcript.
            Work.Notes(recording.id, recording.doctorId, patientId, appointmentId, spoken, storeTranscript = recording.attempts == 0)
        }
    }

    private fun spokenOf(recording: VisitRecording): Spoken? {
        val transcript = recording.transcript?.takeIf { it.isNotBlank() } ?: return null
        return Spoken(
            recordingId = recording.id,
            recordedAt = recording.recordedAt,
            languageHint = recording.languageHint,
            result = TranscriptionService.TranscriptionResult(
                transcript = transcript,
                language = recording.detectedLanguage,
                durationSeconds = recording.durationSeconds,
                rawTranscript = recording.rawText,
                provider = recording.provider,
                model = recording.model,
            ),
            transcript = transcript,
            assignedPatientId = recording.patientId,
            assignedAppointmentId = recording.appointmentId,
            assigned = recording.appointmentId != null,
        )
    }

    private fun owned(doctorId: Long, id: Long): VisitRecording =
        recordings.findFirstByIdAndDoctorId(id, doctorId) ?: throw notFound()

    private fun notFound() = ResponseStatusException(HttpStatus.NOT_FOUND, "Recording not found")

    private fun view(recording: VisitRecording, withTranscript: Boolean) = Open(
        id = recording.id,
        recordedAt = recording.recordedAt,
        status = recording.status,
        durationSeconds = recording.durationSeconds?.roundToInt(),
        preview = VisitRecordingRules.preview(recording.transcript),
        transcript = recording.transcript.takeIf { withTranscript },
        canRetry = VisitRecordingRules.canRetry(recording),
        patientId = recording.patientId,
        appointmentId = recording.appointmentId,
    )

    private companion object {
        const val MAX_CODE_CHARS = 16
        const val MAX_PROVIDER_CHARS = 32
        const val MAX_MODEL_CHARS = 64
        const val DEFAULT_LANGUAGE = "uz"
    }
}
