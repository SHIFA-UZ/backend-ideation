package com.shifa.ai.application

import tools.jackson.module.kotlin.jacksonObjectMapper
import com.shifa.ai.domain.PatientVisitAiSummary
import com.shifa.ai.infrastructure.OpenAiResponsesService
import com.shifa.ai.infrastructure.PatientVisitAiSummaryRepository
import com.shifa.appointments.application.AppointmentDocumentationComposer
import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.ConsultationNote
import com.shifa.notifications.domain.Notification
import com.shifa.shared.config.OpenAiProperties
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional


data class PatientVisitSummaryResult(
    val status: String,
    val language: String,
    val version: Int,
    val generatedAt: String?,
    val content: Map<String, Any>?
)

data class PatientVisitAskResult(
    val answer: String,
    val citations: List<String>
)

@Service
class PatientVisitAiSummaryService(
    private val appointmentRepo: com.shifa.appointments.application.Appointments,
    private val consultationNoteRepo: com.shifa.appointments.application.ConsultationNotes,
    private val summaryRepo: PatientVisitAiSummaryRepository,
    private val notificationService: com.shifa.notifications.application.NotificationService,
    private val openAi: OpenAiResponsesService,
    private val openAiProps: OpenAiProperties,
    @Qualifier("scribeTaskExecutor")
    private val jobExecutor: Executor
) {
    private companion object {
        /** The length of the `model_version` column. */
        const val MODEL_VERSION_MAX = 64
    }

    private val mapper = jacksonObjectMapper()
    private val inFlightJobs = ConcurrentHashMap.newKeySet<String>()

    @Transactional
    fun enqueueGeneration(
        appointmentId: Long,
        language: String?,
        force: Boolean = false
    ) {
        val appointment = appointmentRepo.findByIdWithDoctorAndPatient(appointmentId)
            .orElseThrow { IllegalArgumentException("Appointment not found: $appointmentId") }
        val patient = appointment.patient
        val lang = (language ?: patient.language ?: "en").lowercase().take(8)
        val jobKey = "$appointmentId:$lang"

        // The patient's summary is written once the visit has ended, from what the doctor saved: a visit still under
        // way has only a half-written note, and the AI scribe's own note is not a source.
        if (appointment.status != Appointment.Status.COMPLETED || doctorNote(appointmentId) == null) return

        val existing = summaryRepo.findByAppointmentIdAndLanguage(appointmentId, lang)
        if (!force && existing?.status == PatientVisitAiSummary.Status.READY) {
            return
        }
        if (!force && existing?.status == PatientVisitAiSummary.Status.QUEUED) {
            return
        }
        if (!inFlightJobs.add(jobKey)) {
            return
        }

        try {
            val record = existing ?: PatientVisitAiSummary(
                appointmentId = appointment.id,
                patientId = patient.id ?: throw IllegalStateException("Patient profile id missing"),
                language = lang,
                status = PatientVisitAiSummary.Status.QUEUED,
                modelVersion = openAiProps.model
            )
            record.status = PatientVisitAiSummary.Status.QUEUED
            record.updatedAt = Instant.now()
            summaryRepo.save(record)
        } catch (e: Exception) {
            inFlightJobs.remove(jobKey)
            throw e
        }

        jobExecutor.execute {
            try {
                generateForAppointment(appointmentId, lang, force)
            } catch (_: Exception) {
                // Swallow async errors; status is persisted as FAILED by generateForAppointment.
            } finally {
                inFlightJobs.remove(jobKey)
            }
        }
    }

    @Transactional
    fun generateForAppointment(
        appointmentId: Long,
        language: String?,
        force: Boolean = false
    ): PatientVisitAiSummary {
        val appointment = appointmentRepo.findByIdWithDoctorAndPatient(appointmentId)
            .orElseThrow { IllegalArgumentException("Appointment not found: $appointmentId") }
        val patient = appointment.patient
        val lang = (language ?: patient.language ?: "en").lowercase().take(8)

        val note = doctorNote(appointmentId)
            ?: throw IllegalStateException("No finalized consultation note found for appointment")

        val sourceText = buildString {
            appendLine("Appointment context:")
            appendLine("reason=${appointment.reason ?: ""}")
            appendLine("location=${appointment.location}")
            appendLine("status=${appointment.status.name}")
            appendLine()
            appendLine("Doctor-approved consultation note:")
            appendLine("subjective=${note.subjective ?: ""}")
            appendLine("assessment=${note.assessment ?: ""}")
            appendLine("plan=${note.plan ?: ""}")
            appendLine("body=${note.body ?: ""}")
        }
        val newHash = sha256(sourceText)
        val existing = summaryRepo.findByAppointmentIdAndLanguage(appointmentId, lang)

        if (!force && existing != null && existing.status == PatientVisitAiSummary.Status.READY) {
            return existing
        }

        val record = existing ?: PatientVisitAiSummary(
            appointmentId = appointment.id,
            patientId = patient.id ?: throw IllegalStateException("Patient profile id missing"),
            language = lang,
            status = PatientVisitAiSummary.Status.QUEUED,
            modelVersion = openAiProps.model
        )
        record.status = PatientVisitAiSummary.Status.QUEUED
        record.sourceHash = newHash
        record.updatedAt = Instant.now()
        summaryRepo.save(record)

        return try {
            val generated = openAi.generatePatientVisitSummaryWithModel(sourceText, lang)
            val json = generated.text
            mapper.readTree(json) // validate JSON
            record.status = PatientVisitAiSummary.Status.READY
            record.contentJson = json
            // The model that wrote this text (Gemini, or OpenAI after a fallback), not the one configured.
            record.modelVersion = (generated.model ?: openAiProps.model).take(MODEL_VERSION_MAX)
            record.generatedAt = Instant.now()
            record.updatedAt = Instant.now()
            val saved = summaryRepo.save(record)
            pushSummaryReady(appointmentId, saved)
            saved
        } catch (e: Exception) {
            record.status = PatientVisitAiSummary.Status.FAILED
            record.updatedAt = Instant.now()
            summaryRepo.save(record)
            throw e
        }
    }

    @Transactional(readOnly = true)
    fun getForAppointment(appointmentId: Long, language: String?): PatientVisitSummaryResult {
        val appointment = appointmentRepo.findByIdWithDoctorAndPatient(appointmentId)
            .orElseThrow { IllegalArgumentException("Appointment not found: $appointmentId") }
        val lang = (language ?: appointment.patient.language ?: "en").lowercase().take(8)
        val summary = summaryRepo.findByAppointmentIdAndLanguage(appointmentId, lang)
            ?: return PatientVisitSummaryResult("not_ready", lang, 1, null, null)
        val content = summary.contentJson?.let { mapper.readValue(it, Map::class.java) as Map<String, Any> }
        return PatientVisitSummaryResult(
            status = summary.status.name.lowercase(),
            language = summary.language,
            version = 1,
            generatedAt = summary.generatedAt?.toString(),
            content = content
        )
    }

    @Transactional(readOnly = true)
    fun askForAppointment(appointmentId: Long, language: String?, question: String): PatientVisitAskResult {
        val summary = getForAppointment(appointmentId, language)
        if (summary.status != "ready" || summary.content == null) {
            throw IllegalStateException("Visit summary is not ready")
        }
        val summaryJson = mapper.writeValueAsString(summary.content)
        return openAi.answerPatientVisitQuestion(summaryJson, question.trim(), summary.language)
    }

    /**
     * The latest note the doctor saved. The AI scribe's own note is left out: the patient's summary is built only
     * from what the doctor wrote or accepted.
     */
    private fun doctorNote(appointmentId: Long): ConsultationNote? =
        AppointmentDocumentationComposer.doctorNotes(
            consultationNoteRepo.findByAppointmentIdOrderByCreatedAtAsc(appointmentId),
        ).lastOrNull()

    private fun pushSummaryReady(appointmentId: Long, summary: PatientVisitAiSummary) {
        val appointment = appointmentRepo.findByIdWithDoctorAndPatient(appointmentId).orElse(null) ?: return
        val patient = appointment.patient
        val patientId = patient.id ?: return
        if (notificationService.alreadyNotifiedPatient(
                patientId,
                appointmentId,
                Notification.Type.AI_VISIT_SUMMARY_READY,
            )
        ) {
            return
        }
        val notif = Notification(
            patient = patient,
            title = "Visit summary is ready",
            message = "Your after-visit summary is now available.",
            type = Notification.Type.AI_VISIT_SUMMARY_READY,
            appointmentId = appointmentId
        )
        val saved = notificationService.save(notif)
        notificationService.sendPatientNotification(
            fcmToken = patient.fcmToken,
            notification = saved,
            extraData = mapOf(
                "entityId" to appointmentId.toString(),
                "notificationId" to saved.id.toString(),
                "route" to "/bookings/$appointmentId/visit-summary",
                "type" to "AI_VISIT_SUMMARY_READY"
            )
        )
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(input.toByteArray(StandardCharsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }
}

