package com.shifa.ai.infrastructure

import com.shifa.ai.domain.VisitTranscript
import org.springframework.data.jpa.repository.JpaRepository

interface VisitTranscriptRepository : JpaRepository<VisitTranscript, Long> {
    fun findByAppointmentIdOrderByCreatedAtDesc(appointmentId: Long): List<VisitTranscript>
}
