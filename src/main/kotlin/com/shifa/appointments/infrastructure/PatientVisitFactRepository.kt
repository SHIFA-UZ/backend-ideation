package com.shifa.appointments.infrastructure

import com.shifa.appointments.domain.PatientVisitFact
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface PatientVisitFactRepository : JpaRepository<PatientVisitFact, Long> {
    fun findByAppointmentIdOrderByCreatedAtAsc(appointmentId: Long): List<PatientVisitFact>

    fun findByPatientIdAndDoctorIdAndStatusOrderByCreatedAtDesc(
        patientId: Long,
        doctorId: Long,
        status: PatientVisitFact.Status,
    ): List<PatientVisitFact>

    fun findByPatientIdAndDoctorIdAndStatusInOrderByCreatedAtDesc(
        patientId: Long,
        doctorId: Long,
        statuses: Collection<PatientVisitFact.Status>,
    ): List<PatientVisitFact>

    /** Every doctor's facts of one patient in [status], newest first (the patient twin). */
    fun findByPatientIdAndStatusOrderByCreatedAtDesc(
        patientId: Long,
        status: PatientVisitFact.Status,
    ): List<PatientVisitFact>

    /** One doctor's facts in [status] across all his patients, newest first (Sevara's "To check"). */
    fun findByDoctorIdAndStatusOrderByCreatedAtDesc(
        doctorId: Long,
        status: PatientVisitFact.Status,
    ): List<PatientVisitFact>

    fun findByAppointmentIdAndStatus(
        appointmentId: Long,
        status: PatientVisitFact.Status,
    ): List<PatientVisitFact>

    @Query(
        """
        SELECT f FROM PatientVisitFact f
        WHERE f.doctorId = :doctorId
          AND f.patientId = :patientId
          AND f.status = com.shifa.appointments.domain.PatientVisitFact.Status.COMMITTED
        ORDER BY COALESCE(f.committedAt, f.createdAt) DESC
        """
    )
    fun findCommittedTimeline(doctorId: Long, patientId: Long): List<PatientVisitFact>
}
