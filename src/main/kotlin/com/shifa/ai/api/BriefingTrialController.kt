package com.shifa.ai.api

import com.shifa.ai.api.dto.BriefingTrialBriefingDto
import com.shifa.ai.api.dto.BriefingTrialCaseDto
import com.shifa.ai.api.dto.BriefingTrialFactDto
import com.shifa.ai.api.dto.BriefingTrialModelResultDto
import com.shifa.ai.api.dto.BriefingTrialOpenCaseDto
import com.shifa.ai.api.dto.BriefingTrialResultsDto
import com.shifa.ai.api.dto.BriefingTrialScoreRequest
import com.shifa.ai.api.dto.BriefingTrialScoreRowDto
import com.shifa.ai.application.BriefingTrialService
import com.shifa.shared.security.DoctorPrincipal
import jakarta.validation.Valid
import java.time.ZoneId
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * The briefing trial: synthetic patients, each briefed by two models, read blind and scored from 1 to 10. A case is
 * open to every doctor (the patients are made up by the development seed), and no answer to a doctor names a model;
 * the results do, and are the administrator's.
 */
@RestController
class BriefingTrialController(
    private val trial: BriefingTrialService,
) {
    private companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    }

    /** GET /api/ai/briefing-trial/cases: every case with how far the asking doctor has scored it. */
    @GetMapping("/api/ai/briefing-trial/cases")
    fun cases(@AuthenticationPrincipal principal: DoctorPrincipal): List<BriefingTrialCaseDto> =
        trial.cases(principal.profile.id).map { it.toDto() }

    /**
     * POST /api/ai/briefing-trial/cases/{caseId}/open: the case's facts and its briefings as A and B. A briefing
     * that does not exist yet is written first, which can take a while.
     */
    @PostMapping("/api/ai/briefing-trial/cases/{caseId}/open")
    fun open(@PathVariable caseId: Long, @AuthenticationPrincipal principal: DoctorPrincipal): BriefingTrialOpenCaseDto =
        trial.open(caseId, principal.profile.id, zone(principal)).toDto()

    /**
     * POST /api/ai/briefing-trial/patients/{patientId}/open: the same for the trial patient the doctor has open
     * ("Brief me" in the twin). 404 when the patient is not in the trial: the app then briefs as usual.
     */
    @PostMapping("/api/ai/briefing-trial/patients/{patientId}/open")
    fun openForPatient(
        @PathVariable patientId: Long,
        @AuthenticationPrincipal principal: DoctorPrincipal,
    ): BriefingTrialOpenCaseDto = trial.openForPatient(patientId, principal.profile.id, zone(principal)).toDto()

    private fun zone(principal: DoctorPrincipal): ZoneId =
        runCatching { ZoneId.of(principal.profile.timeZone) }.getOrDefault(DEFAULT_ZONE)

    private fun BriefingTrialService.OpenCase.toDto(): BriefingTrialOpenCaseDto {
        val opened = this
        return BriefingTrialOpenCaseDto(
            case = opened.summary.toDto(),
            facts = opened.facts.map { BriefingTrialFactDto(it.date, it.type, it.region, it.text, it.tooth, it.doctor) },
            briefings = opened.briefings.map { BriefingTrialBriefingDto(it.id, it.label, it.text, it.score, it.comment) },
            expected = opened.expected,
        )
    }

    /** PUT /api/ai/briefing-trial/briefings/{briefingId}/score: the doctor's score, 1 to 10; a second one replaces it. */
    @PutMapping("/api/ai/briefing-trial/briefings/{briefingId}/score")
    fun score(
        @PathVariable briefingId: Long,
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestBody @Valid body: BriefingTrialScoreRequest,
    ): ResponseEntity<Void> {
        trial.score(briefingId, principal.profile.id, body.score, body.comment)
        return ResponseEntity.noContent().build()
    }

    /** GET /api/admin/briefing-trial/results: the scores with the models' names. Administrators only. */
    @GetMapping("/api/admin/briefing-trial/results")
    fun results(): BriefingTrialResultsDto {
        val results = trial.results()
        fun dto(of: BriefingTrialService.ModelResult) =
            BriefingTrialModelResultDto(of.provider, of.model, of.briefings, of.scores, of.average)
        return BriefingTrialResultsDto(
            cases = results.cases,
            models = results.models.map { dto(it) },
            byLanguage = results.byLanguage.mapValues { (_, models) -> models.map { dto(it) } },
            rows = results.rows.map {
                BriefingTrialScoreRowDto(
                    it.caseId, it.patientId, it.language, it.provider, it.model, it.doctorId, it.score, it.comment, it.durationMs,
                )
            },
        )
    }

    private fun BriefingTrialService.CaseSummary.toDto() =
        BriefingTrialCaseDto(caseId, patientId, patientName, language, scored, written)
}
