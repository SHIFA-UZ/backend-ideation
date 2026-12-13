package com.shifa.ai.infrastructure

import com.shifa.ai.domain.BriefingTrialBriefing
import com.shifa.ai.domain.BriefingTrialCase
import com.shifa.ai.domain.BriefingTrialScore
import org.springframework.data.jpa.repository.JpaRepository

interface BriefingTrialCaseRepository : JpaRepository<BriefingTrialCase, Long> {
    fun existsByPatientId(patientId: Long): Boolean

    fun findFirstByPatientId(patientId: Long): BriefingTrialCase?
}

interface BriefingTrialBriefingRepository : JpaRepository<BriefingTrialBriefing, Long> {
    fun findByCaseId(caseId: Long): List<BriefingTrialBriefing>
}

interface BriefingTrialScoreRepository : JpaRepository<BriefingTrialScore, Long> {
    fun findByDoctorId(doctorId: Long): List<BriefingTrialScore>

    fun findFirstByBriefingIdAndDoctorId(briefingId: Long, doctorId: Long): BriefingTrialScore?
}
