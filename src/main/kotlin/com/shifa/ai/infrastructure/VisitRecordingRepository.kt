package com.shifa.ai.infrastructure

import com.shifa.ai.domain.VisitRecording
import org.springframework.data.jpa.repository.JpaRepository

/** Every read for a doctor names the doctor: a recording is only ever read by the doctor who made it. */
interface VisitRecordingRepository : JpaRepository<VisitRecording, Long> {
    fun findByDoctorIdAndStatusInOrderByRecordedAtDesc(
        doctorId: Long,
        statuses: Collection<VisitRecording.Status>,
    ): List<VisitRecording>

    fun findFirstByIdAndDoctorId(id: Long, doctorId: Long): VisitRecording?

    /** The recordings with a step in work, oldest first (the retry job's list). */
    fun findByStatusInOrderByIdAsc(statuses: Collection<VisitRecording.Status>): List<VisitRecording>

    /** Whether a visit already has a recording on its way to its notes. */
    fun existsByAppointmentIdAndStatusIn(appointmentId: Long, statuses: Collection<VisitRecording.Status>): Boolean

    /** Every recording of a doctor that still has audio in the storage (account deletion). */
    fun findByDoctorIdAndAudioKeyIsNotNull(doctorId: Long): List<VisitRecording>
}
