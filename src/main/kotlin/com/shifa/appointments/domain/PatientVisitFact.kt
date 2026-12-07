package com.shifa.appointments.domain

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "patient_visit_facts")
class PatientVisitFact(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Column(name = "patient_id", nullable = false)
    val patientId: Long,

    @Column(name = "appointment_id")
    var appointmentId: Long? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "fact_type", nullable = false, length = 32)
    var factType: FactType,

    @Column(nullable = false, columnDefinition = "TEXT")
    var text: String,

    @Column(columnDefinition = "TEXT")
    var quote: String? = null,

    @Column(name = "schedule_hint")
    var scheduleHint: String? = null,

    /** Doses a day, when the doctor said a number (medication facts). */
    @Column(name = "times_per_day")
    var timesPerDay: Int? = null,

    /** Days of treatment, when the doctor said a number (medication facts). */
    @Column(name = "duration_days")
    var durationDays: Int? = null,

    /** Where in the body the fact belongs (the patient twin); null on facts documented before the twin. */
    @Enumerated(EnumType.STRING)
    @Column(name = "body_region", length = 32)
    var bodyRegion: BodyRegion? = null,

    /** FDI number of the tooth, when the fact names one. */
    @Column
    var tooth: Int? = null,

    /** The side of the body, when the speaker named one. */
    @Enumerated(EnumType.STRING)
    @Column(name = "body_side", length = 8)
    var bodySide: BodySide? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: Status = Status.DRAFT,

    @Column(name = "remote_task_id")
    var remoteTaskId: Long? = null,

    @Column(name = "reflection_kept", nullable = false)
    var reflectionKept: Boolean = true,

    @Column(name = "drop_reason", columnDefinition = "TEXT")
    var dropReason: String? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "committed_at")
    var committedAt: Instant? = null,
) {
    enum class FactType {
        MEDICATION,
        DIAGNOSIS,
        THERAPY,
        SYMPTOM,

        /** An allergy or intolerance the patient reported. Documenting it also adds it to the patient's record. */
        ALLERGY,

        /** A medicine the patient already takes regularly; no task is drafted for it. */
        CURRENT_MEDICATION,
    }

    enum class Status {
        DRAFT,
        COMMITTED,
        REJECTED,
        DROPPED,
    }
}
