package com.shifa.ai.application

import com.shifa.ai.domain.TranscriptPromptLeakStripper
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Service

/**
 * Does one try of one step of a visit recording, in the background: writes the spoken text down from the audio, or
 * writes the note and the facts from the text ([ScribePipelineService]). A recording that knows its visit goes from
 * the first step straight on to the second.
 *
 * A try that fails costs nothing: audio and text stay where they are and [VisitRecordingRetryScheduler] starts the
 * next one. The audio is deleted only when the text is stored.
 */
@Service
class VisitRecordingWorker(
    private val transcriptionService: TranscriptionService,
    private val scribeRecordingService: ScribeRecordingService,
    private val scribePipelineService: ScribePipelineService,
    private val recordings: VisitRecordingService,
    private val audio: VisitRecordingAudio,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** One try at a time per recording on this server. */
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()

    /**
     * One try. [localFile] is the upload still on disk (the first speech try, right after the upload); a later try
     * gets its copy from the storage. Either way the temporary file is deleted at the end.
     */
    @Async("scribeTaskExecutor")
    fun run(work: VisitRecordingService.Work, localFile: Path?) {
        if (!inFlight.add(work.recordingId)) {
            localFile?.let(scribeRecordingService::cleanupTempFile)
            return
        }
        try {
            val notes = when (work) {
                is VisitRecordingService.Work.Speech -> writeDown(work, localFile)
                is VisitRecordingService.Work.Notes -> work
            }
            if (notes != null) writeNotes(notes)
        } finally {
            inFlight.remove(work.recordingId)
        }
    }

    /** The speech step; returns the notes step when the recording knows its visit and the text is in. */
    private fun writeDown(work: VisitRecordingService.Work.Speech, localFile: Path?): VisitRecordingService.Work.Notes? {
        val recordingId = work.recordingId
        var file = localFile
        try {
            if (file == null) file = audio.fetch(work.audioKey)
            if (file == null) {
                recordings.audioLost(recordingId)
                return null
            }
            log.info("Visit recording {}: writing down started", recordingId)
            val result = transcriptionService.transcribe(file, work.languageHint, TranscriptionPurpose.SCRIBE_PIPELINE)
            val spoken = TranscriptPromptLeakStripper.strip(result.transcript)
            if (spoken.isBlank() || spoken == NO_SPEECH) {
                log.warn("Visit recording {}: empty transcript", recordingId)
                recordings.failed(recordingId)
                return null
            }
            return recordings.transcribed(recordingId, result, spoken)
        } catch (e: Exception) {
            log.error("Visit recording {}: writing down failed", recordingId, e)
            markFailed(recordingId)
            return null
        } finally {
            file?.let(scribeRecordingService::cleanupTempFile)
        }
    }

    /** The notes step: done when the visit has its scribe note afterwards, whoever wrote it. */
    private fun writeNotes(work: VisitRecordingService.Work.Notes) {
        val recordingId = work.recordingId
        try {
            log.info("Visit recording {}: writing the notes for appointment {}", recordingId, work.appointmentId)
            val written = scribePipelineService.writeNotesOfRecording(
                work.appointmentId,
                work.doctorId,
                work.patientId,
                work.spoken,
                work.storeTranscript,
            )
            if (written) recordings.notesWritten(recordingId) else markFailed(recordingId)
        } catch (e: Exception) {
            log.error("Visit recording {}: writing the notes failed", recordingId, e)
            markFailed(recordingId)
        }
    }

    private fun markFailed(recordingId: Long) {
        try {
            recordings.failed(recordingId)
        } catch (e: Exception) {
            log.warn("Visit recording {}: could not be marked as failed: {}", recordingId, e.message)
        }
    }

    private companion object {
        const val NO_SPEECH = "(No speech detected)"
    }
}
