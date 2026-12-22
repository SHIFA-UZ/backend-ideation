package com.shifa.ai.application

import com.shifa.ai.domain.TwinBriefingCorrection
import com.shifa.ai.domain.TwinBriefingRecord
import com.shifa.ai.domain.TwinBriefingReview
import com.shifa.ai.domain.TwinCorrectionKind
import com.shifa.ai.infrastructure.BriefingTrialCaseRepository
import com.shifa.ai.infrastructure.TwinBriefingCorrectionRepository
import com.shifa.ai.infrastructure.TwinBriefingRecordRepository
import java.time.Instant
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/**
 * What is kept of Sevara's twin texts: each briefing and answer with what it was written from, and what the doctor
 * who got it made of it (approved as it is, or corrected). A text nobody judged stays without a review: "read and
 * right" and "never looked at" must not look the same to whoever later learns from them.
 */
@Service
class TwinBriefingStore(
    private val records: TwinBriefingRecordRepository,
    private val corrections: TwinBriefingCorrectionRepository,
    private val trialCases: BriefingTrialCaseRepository,
) {
    private companion object {
        const val MAX_CORRECTION = 2000
    }

    /** Keeps a text and returns its id. */
    @Transactional
    fun keep(record: TwinBriefingRecord): Long = records.save(record).id

    /**
     * The newest text this doctor got for this patient from the same request (the same instructions, facts and day)
     * since [since], unless the doctor corrected it: a corrected text is written anew.
     */
    @Transactional(readOnly = true)
    fun kept(patientId: Long, doctorId: Long, inputHash: String, since: Instant): TwinBriefingRecord? =
        records.findFirstByPatientIdAndDoctorIdAndInputHashAndCreatedAtAfterOrderByCreatedAtDesc(patientId, doctorId, inputHash, since)
            ?.takeIf { it.review != TwinBriefingReview.CORRECTED }

    /** Whether the patient belongs to the fixed test set, which is never trained on. */
    @Transactional(readOnly = true)
    fun isTrialPatient(patientId: Long): Boolean = trialCases.existsByPatientId(patientId)

    /** The doctor read the text and found it right. A text with corrections stays corrected. */
    @Transactional
    fun approve(briefingId: Long, doctorId: Long) {
        val record = own(briefingId, doctorId)
        if (record.review == null) {
            record.review = TwinBriefingReview.APPROVED
            record.reviewedAt = Instant.now()
            records.save(record)
        }
    }

    /** The doctor's correction of [step] (from 0), or of the whole text when no step is named. */
    @Transactional
    fun correct(briefingId: Long, doctorId: Long, step: Int?, kind: TwinCorrectionKind, aiText: String?, text: String): Long {
        val record = own(briefingId, doctorId)
        val said = text.trim().take(MAX_CORRECTION)
        require(said.isNotEmpty()) { "A correction needs words" }
        val saved = corrections.save(
            TwinBriefingCorrection(
                briefingId = record.id,
                doctorId = doctorId,
                step = step,
                kind = kind,
                aiText = aiText?.trim()?.take(MAX_CORRECTION)?.takeIf { it.isNotEmpty() },
                doctorText = said,
            ),
        )
        record.review = TwinBriefingReview.CORRECTED
        record.reviewedAt = Instant.now()
        records.save(record)
        return saved.id
    }

    // Only the doctor who got the text may judge it; to anyone else it does not exist.
    private fun own(briefingId: Long, doctorId: Long): TwinBriefingRecord =
        records.findById(briefingId).orElse(null)?.takeIf { it.doctorId == doctorId }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Briefing not found")
}
