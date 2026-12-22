package com.shifa.ai.api

import com.shifa.ai.api.dto.TwinBriefingResponse
import com.shifa.ai.api.dto.TwinAnswerResponse
import com.shifa.ai.api.dto.TwinBriefingRequest
import com.shifa.ai.api.dto.TwinBriefingStepDto
import com.shifa.ai.api.dto.TwinQuestionRequest
import com.shifa.ai.api.dto.TwinCorrectionRequest
import com.shifa.ai.api.dto.TwinCorrectionResponse
import com.shifa.ai.api.dto.TwinReportedDto
import com.shifa.ai.application.AiChatOwner
import com.shifa.ai.application.AiChatService
import com.shifa.ai.application.TwinBriefingService
import com.shifa.ai.application.TwinBriefingStore
import com.shifa.ai.domain.AiChatAudience
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.appointments.domain.BodyRegion
import com.shifa.auth.domain.SubscriptionFeature
import com.shifa.clinics.application.ClinicAccessService
import com.shifa.payments.application.SubscriptionTierService
import jakarta.validation.Valid
import java.time.ZoneId
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** The twin briefing: a few sentences from the patient twin's confirmed facts. Doctors only. */
@RestController
@RequestMapping("/api/ai")
class TwinBriefingController(
    private val briefings: TwinBriefingService,
    private val kept: TwinBriefingStore,
    private val chats: AiChatService,
    private val clinicAccess: ClinicAccessService,
    private val subscriptionTierService: SubscriptionTierService,
) {
    private companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    }

    /**
     * POST /api/ai/twin-briefing/{patientId}
     * Body optional: a body region, a tooth (FDI), the language, and `sinceLastVisit` for only what is new since the
     * doctor last saw the patient. Without a region or a tooth the whole patient is briefed. 400 when nothing is
     * confirmed in that scope; clinic staff get 403.
     */
    @PostMapping("/twin-briefing/{patientId}")
    fun twinBriefing(
        @PathVariable patientId: Long,
        @AuthenticationPrincipal principal: Any,
        @RequestBody(required = false) body: TwinBriefingRequest?,
    ): TwinBriefingResponse {
        val doctor = doctor(principal, patientId)
        val request = body ?: TwinBriefingRequest()
        // An unknown region name is refused rather than briefed as the whole patient.
        val region = request.region?.takeIf { it.isNotBlank() }?.let {
            BodyRegion.parse(it)?.name ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown body region")
        }
        val briefing = if (request.sinceLastVisit) {
            briefings.changes(patientId, asker(doctor), zone(doctor), request.language)
        } else {
            briefings.brief(patientId, asker(doctor), zone(doctor), TwinBriefingScope(region, request.tooth), request.language)
        }
        return TwinBriefingResponse(
            briefing = briefing.text,
            factCount = briefing.factCount,
            region = region.takeUnless { request.sinceLastVisit },
            tooth = request.tooth.takeUnless { request.sinceLastVisit },
            steps = briefing.steps.map { step -> TwinBriefingStepDto(step.text, step.entries, step.reported.map { TwinReportedDto(it.kind, it.text) }) },
            id = briefing.id,
            untold = briefing.untold,
            since = briefing.since,
        )
    }

    /**
     * POST /api/ai/twin-briefing/{patientId}/ask
     * A question the doctor asks during the briefing, answered from the whole patient's confirmed facts with the
     * twin entries the answer rests on. 400 when nothing is confirmed; clinic staff get 403.
     */
    @PostMapping("/twin-briefing/{patientId}/ask")
    fun ask(
        @PathVariable patientId: Long,
        @AuthenticationPrincipal principal: Any,
        @RequestBody @Valid body: TwinQuestionRequest,
    ): TwinAnswerResponse {
        val doctor = doctor(principal, patientId)
        val answer = briefings.answer(
            patientId,
            asker(doctor),
            zone(doctor),
            body.language,
            body.question,
            body.earlier.map { it.question to it.answer },
        )
        return TwinAnswerResponse(answer.text, answer.entries, answer.reported.map { TwinReportedDto(it.kind, it.text) }, answer.id)
    }

    /**
     * POST /api/ai/twin-briefings/{briefingId}/corrections
     * The doctor who got a briefing or an answer says what is wrong or missing in one step, or in the whole text.
     * 404 for a text that is not this doctor's.
     */
    @PostMapping("/twin-briefings/{briefingId}/corrections")
    fun correct(
        @PathVariable briefingId: Long,
        @AuthenticationPrincipal principal: Any,
        @RequestBody @Valid body: TwinCorrectionRequest,
    ): TwinCorrectionResponse {
        val doctor = doctor(principal)
        return TwinCorrectionResponse(kept.correct(briefingId, doctor.id, body.step, body.kind, body.aiText, body.text))
    }

    /**
     * PUT /api/ai/twin-briefings/{briefingId}/approval
     * The doctor read the text and found it right. A text that has corrections stays corrected.
     */
    @PutMapping("/twin-briefings/{briefingId}/approval")
    fun approve(@PathVariable briefingId: Long, @AuthenticationPrincipal principal: Any): ResponseEntity<Void> {
        kept.approve(briefingId, doctor(principal).id)
        return ResponseEntity.noContent().build()
    }

    private fun doctor(principal: Any, patientId: Long? = null): DoctorProfile {
        val doctor = clinicAccess.resolveActorDoctorProfile(principal)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "The twin briefing is for doctors")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.PATIENT_BRIEFING)
        patientId?.let { clinicAccess.assertPatientVisible(principal, it) }
        return doctor
    }

    private fun zone(doctor: DoctorProfile): ZoneId = runCatching { ZoneId.of(doctor.timeZone) }.getOrDefault(DEFAULT_ZONE)

    // What the doctor chose about training goes on what is kept, as it stood when it was written.
    private fun asker(doctor: DoctorProfile) = TwinBriefingService.Asker(
        doctor.id,
        runCatching { chats.consent(AiChatOwner(doctor.user.id, AiChatAudience.DOCTOR)).allowed }.getOrDefault(false),
    )
}
