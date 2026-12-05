package com.shifa.ai.application

import com.shifa.ai.domain.VisitTranscript
import com.shifa.ai.infrastructure.VisitTranscriptRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Keeps the spoken record of a visit (text only; the audio is deleted after transcription). */
@Service
class VisitTranscriptService(
    private val transcripts: VisitTranscriptRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun store(
        appointmentId: Long,
        doctorId: Long,
        patientId: Long,
        source: VisitTranscript.Source,
        languageHint: String?,
        result: TranscriptionService.TranscriptionResult,
        transcript: String,
    ): Long {
        val saved = transcripts.save(
            VisitTranscript(
                appointmentId = appointmentId,
                doctorId = doctorId,
                patientId = patientId,
                source = source,
                languageHint = languageHint?.take(MAX_CODE_CHARS),
                detectedLanguage = result.language?.take(MAX_CODE_CHARS),
                provider = result.provider,
                model = result.model?.take(MAX_MODEL_CHARS),
                durationSeconds = result.durationSeconds,
                rawText = result.rawTranscript?.takeIf { it.isNotBlank() && it != transcript },
                transcript = transcript,
            ),
        )
        log.info("Visit transcript stored: appointmentId={}, chars={}", appointmentId, transcript.length)
        return saved.id
    }

    private companion object {
        const val MAX_CODE_CHARS = 16
        const val MAX_MODEL_CHARS = 64
    }
}
