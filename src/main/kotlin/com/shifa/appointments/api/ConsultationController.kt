package com.shifa.appointments.api

import com.shifa.ai.application.ScribePipelineService
import com.shifa.ai.application.ScribeRecordingService
import com.shifa.appointments.api.dto.VisitToCheckDto
import com.shifa.appointments.api.dto.WalkInVisitRequest
import com.shifa.appointments.api.dto.WalkInVisitResponse
import com.shifa.auth.domain.SubscriptionFeature
import com.shifa.payments.application.SubscriptionTierService
import com.shifa.shared.config.ScribeProperties
import com.shifa.shared.security.DoctorPrincipal
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException

/**
 * Endpoints for consultation-related operations (e.g. AI scribe audio upload).
 */
@RestController
@RequestMapping("/api/consultations")
class ConsultationController(
    private val scribePipelineService: ScribePipelineService,
    private val scribeRecordingService: ScribeRecordingService,
    private val appointmentRepository: com.shifa.appointments.application.Appointments,
    private val scribeProps: ScribeProperties,
    private val subscriptionTierService: SubscriptionTierService,
    private val uploadGuard: com.shifa.shared.UploadGuard,
    private val walkInVisits: com.shifa.appointments.application.WalkInVisitService,
    private val visitsToCheck: com.shifa.appointments.application.VisitsToCheckService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * POST /api/consultations/upload-recording
     * Upload in-person consultation audio for AI scribe processing.
     * Doctor only. Appointment must belong to the doctor.
     */
    @PostMapping("/upload-recording")
    fun uploadRecording(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam("audio") file: MultipartFile,
        @RequestParam("appointmentId") appointmentId: Long,
        @RequestParam("language", required = false) language: String?
    ): ResponseEntity<Map<String, Any>> {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")

        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.AI_NOTES)

        if (file.isEmpty) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Audio file is required")
        }
        uploadGuard.check(com.shifa.shared.UploadPolicy.Kind.AUDIO, file)
        if (file.size > scribeProps.maxAudioSizeBytes) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Audio file exceeds ${scribeProps.maxAudioSizeBytes / 1024 / 1024} MB limit"
            )
        }

        val appointment = appointmentRepository.findByIdWithDoctorAndPatient(appointmentId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found") }

        if (appointment.doctor.id != doctor.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Appointment does not belong to this doctor")
        }

        val ext = file.originalFilename?.substringAfterLast('.')?.takeIf { it.length in 1..5 } ?: "wav"
        val tempPath = Path.of(scribeProps.tempDir).resolve("${UUID.randomUUID()}.$ext")
        Files.createDirectories(tempPath.parent)
        file.transferTo(tempPath.toFile())

        if (scribePipelineService.hasStartedOrFinishedScribe(appointmentId)) {
            Files.deleteIfExists(tempPath)
            log.info("Skipping duplicate in-person scribe upload for appointment {}", appointmentId)
            return ResponseEntity.ok(
                mapOf(
                    "message" to "Consultation notes are already being prepared or are ready.",
                    "jobId" to UUID.randomUUID().toString(),
                )
            )
        }

        // The visit is transcribed in the patient's language; `language` is the app's interface language and
        // says nothing about what is spoken in the room (an English interface produced unreadable Uzbek notes).
        val scribeLanguage = ScribePipelineService.scribeLanguageHint(appointment.patient.language)

        // Trigger async pipeline (pipeline will cleanup temp file when done)
        scribePipelineService.processInPersonRecording(
            appointmentId = appointmentId,
            doctorId = doctor.id,
            patientId = appointment.patient.id,
            localFilePath = tempPath,
            languageHint = scribeLanguage
        )

        val jobId = UUID.randomUUID().toString()
        log.info(
            "Scribe recording uploaded: appointmentId={}, jobId={}, scribeLanguage={}, appLanguage={}",
            appointmentId,
            jobId,
            scribeLanguage,
            language?.take(8),
        )

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            mapOf(
                "message" to "Recording received. Notes will be ready in a few minutes.",
                "jobId" to jobId
            )
        )
    }

    /**
     * POST /api/consultations/walk-in
     * Sevara's recording without an appointment: the doctor has named the patient, and this returns the visit to
     * upload the recording to (today's visit with that patient, or a walk-in visit opened now). Doctor only.
     */
    @PostMapping("/walk-in")
    fun walkIn(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestBody body: WalkInVisitRequest,
    ): WalkInVisitResponse {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.AI_NOTES)
        val opened = walkInVisits.open(doctor, body.patientId, scribePipelineService::hasStartedOrFinishedScribe)
        return WalkInVisitResponse(opened.appointment.id, opened.created, opened.appointment.startAt.toString())
    }

    /**
     * GET /api/consultations/to-check
     * The doctor's visits whose facts from a recording still wait for his yes, newest first.
     */
    @GetMapping("/to-check")
    fun toCheck(@AuthenticationPrincipal principal: DoctorPrincipal): List<VisitToCheckDto> {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        return visitsToCheck.forDoctor(doctor.id).map {
            VisitToCheckDto(it.appointmentId, it.patientId, it.patientName, it.startAt.toString(), it.factCount)
        }
    }
}
