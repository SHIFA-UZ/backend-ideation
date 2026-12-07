package com.shifa.appointments.application

import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.infrastructure.PatientVisitFactRepository
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Sevara's "To check": the doctor's visits whose facts from a recording still wait for his yes. */
@Service
class VisitsToCheckService(
    private val factRepository: PatientVisitFactRepository,
    private val appointments: Appointments,
) {
    data class VisitToCheck(
        val appointmentId: Long,
        val patientId: Long,
        val patientName: String,
        val startAt: Instant,
        val factCount: Int,
    )

    /** Newest visit first; facts the reflection pass dropped do not count. */
    @Transactional(readOnly = true)
    fun forDoctor(doctorId: Long): List<VisitToCheck> =
        factRepository.findByDoctorIdAndStatusOrderByCreatedAtDesc(doctorId, PatientVisitFact.Status.DRAFT)
            .filter { it.reflectionKept }
            .mapNotNull { fact -> fact.appointmentId?.let { it to fact } }
            .groupBy({ it.first }, { it.second })
            .mapNotNull { (appointmentId, drafts) -> visit(appointmentId, drafts.size) }
            .sortedByDescending { it.startAt }

    private fun visit(appointmentId: Long, factCount: Int): VisitToCheck? {
        val appointment = appointments.findByIdWithDoctorAndPatient(appointmentId).orElse(null)
        val patientId = appointment?.patient?.id
        return if (appointment == null || patientId == null) {
            null
        } else {
            VisitToCheck(appointmentId, patientId, appointment.patient.fullName, appointment.startAt, factCount)
        }
    }
}
