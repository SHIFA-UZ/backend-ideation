package com.shifa.notifications.domain

import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.domain.PatientProfile

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "notifications")
class Notification(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @ManyToOne
    @JoinColumn(name = "patient_id")
    val patient: PatientProfile? = null,

    @ManyToOne
    @JoinColumn(name = "doctor_id")
    val doctor: DoctorProfile? = null,

    @Column(nullable = false)
    val title: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    val message: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val type: Type,

    @Column(name = "appointment_id")
    val appointmentId: Long? = null,

    /** Patient medical form (e.g. 025-2) requiring signature; use with [Type.SIGNATURE_REQUESTED] when [appointmentId] is null. */
    @Column(name = "patient_form_id")
    val patientFormId: Long? = null,

    @Column(name = "document_access_request_id")
    val documentAccessRequestId: Long? = null,

    @Column(name = "task_id")
    val taskId: Long? = null,

    /** Document ID for document-access notifications; enables deep link to patient document. */
    @Column(name = "document_id")
    val documentId: Long? = null,

    /** Patient ID (document owner) for document-access notifications; enables deep link to patient screen. */
    @Column(name = "document_patient_id")
    val documentPatientId: Long? = null,

    /** Document title for document-access notifications; used when opening document viewer. */
    @Column(name = "document_title", length = 512)
    val documentTitle: String? = null,

    @Column(name = "treatment_plan_id")
    val treatmentPlanId: Long? = null,

    @Column(name = "installment_item_id")
    val installmentItemId: Long? = null,

    /** Chat notifications: the conversation to open. */
    @Column(name = "conversation_id")
    val conversationId: Long? = null,

    /** Care-partnership notifications: the partnership to open. */
    @Column(name = "care_partnership_id")
    val carePartnershipId: Long? = null,

    /** Patient APPOINTMENT_CANCELLED with a reason: the `Appointment.CancelReason` name and the doctor's note. */
    @Column(name = "cancel_reason_code", length = 32)
    val cancelReasonCode: String? = null,

    @Column(name = "cancel_note", columnDefinition = "TEXT")
    val cancelNote: String? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "read_at")
    var readAt: Instant? = null
) {
    enum class Type {
        CHAT_MESSAGE,
        APPOINTMENT_CANCELLED,
        APPOINTMENT_CHANGED,
        APPOINTMENT_REMINDER,
        APPOINTMENT_BOOKED_BY_PATIENT,
        APPOINTMENT_CANCELLED_BY_PATIENT,
        APPOINTMENT_RESCHEDULED_BY_PATIENT,
        APPOINTMENT_ASSIGNED,
        APPOINTMENT_PAID_BY_PATIENT,
        SIGNATURE_REQUESTED,
        TASK_REMINDER,
        TASK_COMPLETED,
        DOCUMENT_ACCESS_REQUEST,
        DOCUMENT_ACCESS_APPROVED,
        DOCUMENT_ACCESS_REJECTED,
        TASK_ASSIGNED,
        TASK_CANCELLED,
        GENERAL,
        AI_SCRIBE_READY,
        AI_VISIT_SUMMARY_READY,

        /** Patient: doctor asked to complete payment for a pending video consultation. */
        CONSULTATION_PAYMENT_REMINDER,

        /** Patient: automated reminder — payment still pending (24h before video consult). */
        CONSULTATION_PAYMENT_DUE_24H,

        /** Patient: automated reminder — payment still pending (6h before). */
        CONSULTATION_PAYMENT_DUE_6H,

        /** Patient: automated reminder — payment still pending (1h before). */
        CONSULTATION_PAYMENT_DUE_1H,

        /** Patient: outstanding balance on a treatment plan. */
        TREATMENT_PLAN_PAYMENT_REMINDER,

        /** Patient: treatment plan was updated by the clinic. */
        TREATMENT_PLAN_UPDATED,

        /** Patient: preventive visit reminder from clinic/doctor settings. */
        PROPHYLAXIS_REMINDER,

        /** Patient: installment due in a few days. */
        INSTALLMENT_DUE_SOON,

        /** Patient: installment due today. */
        INSTALLMENT_DUE_TODAY,

        /** Patient: installment is overdue. */
        INSTALLMENT_OVERDUE,

        /** Patient: clinic created a payment installment schedule. */
        INSTALLMENT_SCHEDULE_CREATED,

        /** Doctor: AI briefing from pre-appointment documents is ready. */
        APPOINTMENT_BRIEFING_READY,

        /** Doctor: invited as therapy partner on a care partnership. */
        CARE_PARTNERSHIP_INVITE,

        /** Patient: the doctor's side marked the visit as not attended. */
        APPOINTMENT_NO_SHOW,

        /** Doctor: care partnership invite was accepted. */
        CARE_PARTNERSHIP_ACCEPTED,

        /** Doctor: partner posted a progress update on a care partnership. */
        CARE_PARTNERSHIP_PROGRESS,

        /** Patient: a doctor or clinic staff added a document to the patient's records (`documentId`). */
        NEW_DOCUMENT,
    }

    fun isRead(): Boolean = readAt != null
}
