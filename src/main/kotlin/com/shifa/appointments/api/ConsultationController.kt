package com.shifa.appointments.api

import com.shifa.ai.application.ScribePipelineService
import com.shifa.ai.application.ScribeRecordingService
import com.shifa.ai.application.VisitRecordingService
import com.shifa.ai.application.VisitRecordingWorker
import com.shifa.ai.domain.VisitRecordingRules
import com.shifa.appointments.api.dto.KeptRecordingResponse
import com.shifa.appointments.api.dto.VisitToCheckDto
import com.shifa.appointments.api.dto.WaitingRecordingDto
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
    private val visitRecordings: VisitRecordingService,
    private val visitRecordingWorker: VisitRecordingWorker,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * POST /api/consultations/upload-recording
     * Upload in-person consultation audio for AI scribe processing.
     * Doctor only. Appointment must belong to the doctor.
     *
     * The recording is not given up when a step fails: its audio is stored until the text exists, the text until the
     * notes exist, and each step is tried again ([VisitRecordingService]). Until its notes are there it is listed by
     * `GET /recordings` under the patient's name.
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

        requireUsableAudio(file)

        val appointment = appointmentRepository.findByIdWithDoctorAndPatient(appointmentId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found") }

        if (appointment.doctor.id != doctor.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Appointment does not belong to this doctor")
        }

        val tempPath = saveForScribe(file)

        if (alreadyRecorded(appointmentId)) {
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

        // Booked first (audio stored, first try counted), then written down and turned into notes in the background.
        val work = try {
            visitRecordings.keep(doctor.id, scribeLanguage, tempPath, appointment.patient.id, appointmentId)
        } catch (e: Exception) {
            Files.deleteIfExists(tempPath)
            throw e
        }
        visitRecordingWorker.run(work, tempPath)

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
        val opened = walkInVisits.open(doctor, body.patientId, ::alreadyRecorded)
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

    /**
     * POST /api/consultations/recordings
     * Sevara's "Decide later": a recording the doctor stopped without saying whose visit it was. Its audio is stored,
     * it is written down in the background (tried again when that fails; the audio is deleted once the text exists)
     * and waits until he names the patient. Doctor only; counts against the daily AI limit like any visit recording.
     */
    @PostMapping("/recordings")
    fun keepRecording(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam("audio") file: MultipartFile,
        @RequestParam("language", required = false) language: String?,
    ): ResponseEntity<KeptRecordingResponse> {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.AI_NOTES)
        requireUsableAudio(file)
        val tempPath = saveForScribe(file)
        // No patient is known yet, so the app's language stands in for the patient's.
        val hint = VisitRecordingRules.languageHint(language)
        val work = try {
            visitRecordings.keep(doctor.id, hint, tempPath)
        } catch (e: Exception) {
            Files.deleteIfExists(tempPath)
            throw e
        }
        // The first try uses the upload still on disk; it deletes that file when it is done.
        visitRecordingWorker.run(work, tempPath)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(KeptRecordingResponse(work.recordingId))
    }

    /**
     * POST /api/consultations/recordings/{id}/retry
     * "Try again" on a recording the automatic tries gave up on: the step it stopped at (writing it down from the
     * kept audio, or writing the notes from the kept text) is started once more. 409 unless it is failed with what
     * that step needs still kept; 404 for another doctor's.
     */
    @PostMapping("/recordings/{id}/retry")
    fun retryRecording(@AuthenticationPrincipal principal: DoctorPrincipal, @PathVariable id: Long): WaitingRecordingDto {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.AI_NOTES)
        val work = visitRecordings.retry(doctor.id, id)
        visitRecordingWorker.run(work, null)
        return waitingDto(visitRecordings.one(doctor.id, id))
    }

    /**
     * GET /api/consultations/recordings
     * The doctor's recordings that have no notes yet, newest first, without their full text: those that wait for
     * him to name the patient, and those of a visit that are still being written down or turned into notes.
     */
    @GetMapping("/recordings")
    fun waitingRecordings(@AuthenticationPrincipal principal: DoctorPrincipal): List<WaitingRecordingDto> {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        return visitRecordings.open(doctor.id).map(::waitingDto)
    }

    /**
     * GET /api/consultations/recordings/{id}
     * One such recording with its transcript, so the doctor can read whose visit it was. 404 for another doctor's
     * and for one whose notes are written (it is then found under its visit).
     */
    @GetMapping("/recordings/{id}")
    fun waitingRecording(@AuthenticationPrincipal principal: DoctorPrincipal, @PathVariable id: Long): WaitingRecordingDto {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        return waitingDto(visitRecordings.one(doctor.id, id))
    }

    /**
     * POST /api/consultations/recordings/{id}/assign
     * The doctor names the patient of a waiting recording. The visit of the day it was recorded is used or opened (as
     * for `/walk-in`), and the note and the facts are written from the stored text in the background. 409 while the
     * recording is still being written down, when that failed, or when it was already filed for another patient.
     */
    @PostMapping("/recordings/{id}/assign")
    fun assignRecording(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long,
        @RequestBody body: WalkInVisitRequest,
    ): WalkInVisitResponse {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.AI_NOTES)
        val filed = walkInVisits.openForRecording(doctor, id, body.patientId, ::alreadyRecorded)
        // After the transaction: the visit and the started notes step are stored before the notes are written.
        filed.notes?.let { visitRecordingWorker.run(it, null) }
        return WalkInVisitResponse(filed.appointment.id, filed.created, filed.appointment.startAt.toString())
    }

    /**
     * DELETE /api/consultations/recordings/{id}
     * A recording without notes deleted for good by its doctor: its text and any audio still kept. Nothing else
     * ever removes one. 404 for another doctor's or one whose notes are written.
     */
    @DeleteMapping("/recordings/{id}")
    fun deleteWaitingRecording(@AuthenticationPrincipal principal: DoctorPrincipal, @PathVariable id: Long): ResponseEntity<Void> {
        val doctor = principal.profile ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
        return if (visitRecordings.delete(doctor.id, id)) {
            ResponseEntity.noContent().build()
        } else {
            ResponseEntity.status(HttpStatus.NOT_FOUND).build()
        }
    }

    private fun waitingDto(recording: VisitRecordingService.Open) = WaitingRecordingDto(
        id = recording.id,
        recordedAt = recording.recordedAt.toString(),
        status = recording.status.name,
        durationSeconds = recording.durationSeconds,
        preview = recording.preview,
        transcript = recording.transcript,
        canRetry = recording.canRetry,
        patientName = recording.appointmentId
            ?.let { appointmentRepository.findByIdWithDoctorAndPatient(it).orElse(null) }
            ?.patient?.fullName,
        appointmentId = recording.appointmentId,
    )

    /** A visit that has its scribe note, or a recording on its way to one: the next recording is not for it. */
    private fun alreadyRecorded(appointmentId: Long): Boolean =
        scribePipelineService.hasStartedOrFinishedScribe(appointmentId) || visitRecordings.underWayFor(appointmentId)

    private fun requireUsableAudio(file: MultipartFile) {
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
    }

    /** The upload as a temporary file for the speech service; whoever transcribes it deletes it. */
    private fun saveForScribe(file: MultipartFile): Path {
        val ext = file.originalFilename?.substringAfterLast('.')?.takeIf { it.length in 1..5 } ?: "wav"
        val tempPath = Path.of(scribeProps.tempDir).resolve("${UUID.randomUUID()}.$ext")
        Files.createDirectories(tempPath.parent)
        file.transferTo(tempPath.toFile())
        return tempPath
    }
}
