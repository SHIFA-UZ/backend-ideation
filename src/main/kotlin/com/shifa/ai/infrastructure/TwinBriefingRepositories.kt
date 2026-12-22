package com.shifa.ai.infrastructure

import com.shifa.ai.domain.TwinBriefingCorrection
import com.shifa.ai.domain.TwinBriefingRecord
import java.time.Instant
import org.springframework.data.jpa.repository.JpaRepository

interface TwinBriefingRecordRepository : JpaRepository<TwinBriefingRecord, Long> {
    fun findFirstByPatientIdAndDoctorIdAndInputHashAndCreatedAtAfterOrderByCreatedAtDesc(
        patientId: Long,
        doctorId: Long,
        inputHash: String,
        createdAt: Instant,
    ): TwinBriefingRecord?
}

interface TwinBriefingCorrectionRepository : JpaRepository<TwinBriefingCorrection, Long> {
    fun findByBriefingId(briefingId: Long): List<TwinBriefingCorrection>
}
