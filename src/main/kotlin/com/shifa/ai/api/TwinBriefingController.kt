package com.shifa.ai.api

import com.shifa.ai.api.dto.TwinBriefingResponse
import com.shifa.ai.api.dto.TwinAnswerResponse
import com.shifa.ai.api.dto.TwinBriefingRequest
import com.shifa.ai.api.dto.TwinBriefingStepDto
import com.shifa.ai.api.dto.TwinQuestionRequest
import com.shifa.ai.application.TwinBriefingService
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.appointments.domain.BodyRegion
import com.shifa.auth.domain.SubscriptionFeature
import com.shifa.clinics.application.ClinicAccessService
import com.shifa.payments.application.SubscriptionTierService
import jakarta.validation.Valid
import java.time.ZoneId
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** The twin briefing: a few sentences from the patient twin's confirmed facts. Doctors only. */
@RestController
@RequestMapping("/api/ai")
class TwinBriefingController(
    private val briefings: TwinBriefingService,
    private val clinicAccess: ClinicAccessService,
    private val subscriptionTierService: SubscriptionTierService,
) {
    private companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    }

    /**
     * POST /api/ai/twin-briefing/{patientId}
     * Body optional: a body region, a tooth (FDI) and the language. Without a region or a tooth the whole patient is
     * briefed. 400 when nothing is confirmed in that scope; clinic staff get 403.
     */
    @PostMapping("/twin-briefing/{patientId}")
    fun twinBriefing(
        @PathVariable patientId: Long,
        @AuthenticationPrincipal principal: Any,
        @RequestBody(required = false) body: TwinBriefingRequest?,
    ): TwinBriefingResponse {
        val doctor = clinicAccess.resolveActorDoctorProfile(principal)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "The twin briefing is for doctors")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.PATIENT_BRIEFING)
        clinicAccess.assertPatientVisible(principal, patientId)
        val request = body ?: TwinBriefingRequest()
        // An unknown region name is refused rather than briefed as the whole patient.
        val region = request.region?.takeIf { it.isNotBlank() }?.let {
            BodyRegion.parse(it)?.name ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown body region")
        }
        val zone = runCatching { ZoneId.of(doctor.timeZone) }.getOrDefault(DEFAULT_ZONE)
        val briefing = briefings.brief(patientId, doctor.id, zone, TwinBriefingScope(region, request.tooth), request.language)
        return TwinBriefingResponse(
            briefing.text,
            briefing.factCount,
            region,
            request.tooth,
            briefing.steps.map { TwinBriefingStepDto(it.text, it.entries) },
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
        val doctor = clinicAccess.resolveActorDoctorProfile(principal)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "The twin briefing is for doctors")
        subscriptionTierService.requireFeature(doctor.user, SubscriptionFeature.PATIENT_BRIEFING)
        clinicAccess.assertPatientVisible(principal, patientId)
        val zone = runCatching { ZoneId.of(doctor.timeZone) }.getOrDefault(DEFAULT_ZONE)
        val answer = briefings.answer(
            patientId,
            doctor.id,
            zone,
            body.language,
            body.question,
            body.earlier.map { it.question to it.answer },
        )
        return TwinAnswerResponse(answer.text, answer.entries)
    }
}
