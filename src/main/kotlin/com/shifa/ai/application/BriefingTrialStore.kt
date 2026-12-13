package com.shifa.ai.application

import com.shifa.ai.domain.BriefingTrialBriefing
import com.shifa.ai.domain.BriefingTrialCase
import com.shifa.ai.domain.BriefingTrialRules
import com.shifa.ai.domain.BriefingTrialScore
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.infrastructure.BriefingTrialBriefingRepository
import com.shifa.ai.infrastructure.BriefingTrialCaseRepository
import com.shifa.ai.infrastructure.BriefingTrialScoreRepository
import java.time.Instant
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/** What the briefing trial keeps: its cases, the briefings written for them and the doctors' scores. */
@Service
class BriefingTrialStore(
    private val cases: BriefingTrialCaseRepository,
    private val briefings: BriefingTrialBriefingRepository,
    private val scores: BriefingTrialScoreRepository,
) {
    @Transactional(readOnly = true)
    fun cases(): List<BriefingTrialCase> = cases.findAll().sortedBy { it.id }

    @Transactional(readOnly = true)
    fun case(caseId: Long): BriefingTrialCase =
        cases.findById(caseId).orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Trial case not found") }

    /** The trial case of [patientId]; 404 for a patient who is not in the trial. */
    @Transactional(readOnly = true)
    fun caseOfPatient(patientId: Long): BriefingTrialCase =
        cases.findFirstByPatientId(patientId)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "This patient is not in the briefing trial")

    /** Adds [patientId] to the trial; does nothing when it is a case already. */
    @Transactional
    fun addCase(patientId: Long, language: OutputLanguage) {
        if (!cases.existsByPatientId(patientId)) cases.save(BriefingTrialCase(patientId = patientId, language = language))
    }

    @Transactional(readOnly = true)
    fun briefings(): List<BriefingTrialBriefing> = briefings.findAll()

    @Transactional(readOnly = true)
    fun briefingsOf(caseId: Long): List<BriefingTrialBriefing> = briefings.findByCaseId(caseId)

    /**
     * Keeps a briefing. Two doctors can open the same case at once: the second briefing of the same provider is
     * dropped (the unique key refuses it, in a transaction of its own), and both read the first.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = [DataIntegrityViolationException::class])
    fun keep(briefing: BriefingTrialBriefing) {
        try {
            briefings.saveAndFlush(briefing)
        } catch (_: DataIntegrityViolationException) {
            // Another request wrote this provider's briefing first.
        }
    }

    @Transactional(readOnly = true)
    fun scoresOf(doctorId: Long): List<BriefingTrialScore> = scores.findByDoctorId(doctorId)

    @Transactional(readOnly = true)
    fun scores(): List<BriefingTrialScore> = scores.findAll()

    /** A doctor's score of a briefing; a second score replaces the first. */
    @Transactional
    fun score(briefingId: Long, doctorId: Long, score: Int, comment: String?): BriefingTrialScore {
        require(score in BriefingTrialRules.MIN_SCORE..BriefingTrialRules.MAX_SCORE) { "A score is a number from 1 to 10" }
        if (!briefings.existsById(briefingId)) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Briefing not found")
        val note = comment?.trim()?.take(BriefingTrialRules.MAX_COMMENT)?.takeIf { it.isNotEmpty() }
        val existing = scores.findFirstByBriefingIdAndDoctorId(briefingId, doctorId)
            ?: return scores.save(BriefingTrialScore(briefingId = briefingId, doctorId = doctorId, score = score, comment = note))
        existing.score = score
        existing.comment = note
        existing.updatedAt = Instant.now()
        return scores.save(existing)
    }
}
