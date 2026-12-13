package com.shifa.ai.api.dto

import com.shifa.ai.domain.BriefingTrialRules
import com.shifa.ai.domain.OutputLanguage
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class BriefingTrialCaseDto(
    val caseId: Long,
    val patientId: Long,
    val patientName: String,
    val language: OutputLanguage,
    /** How many of the case's briefings the asking doctor has scored, and how many are written. */
    val scored: Int,
    val written: Int,
)

/** A confirmed fact the briefings were written from. */
data class BriefingTrialFactDto(
    val date: LocalDate,
    val type: String?,
    val region: String,
    val text: String,
    val tooth: Int?,
    val doctor: String?,
)

/** A briefing as the doctor reads it: a letter (A, B), never the model that wrote it. */
data class BriefingTrialBriefingDto(
    val id: Long,
    val label: String,
    val text: String,
    /** The asking doctor's own score and note, when given. */
    val score: Int?,
    val comment: String?,
)

data class BriefingTrialOpenCaseDto(
    val case: BriefingTrialCaseDto,
    val facts: List<BriefingTrialFactDto>,
    val briefings: List<BriefingTrialBriefingDto>,
    /** How many briefings the trial compares; more than `briefings` while a model could not be reached. */
    val expected: Int,
)

data class BriefingTrialScoreRequest(
    @field:Min(BriefingTrialRules.MIN_SCORE.toLong())
    @field:Max(BriefingTrialRules.MAX_SCORE.toLong())
    val score: Int = 0,
    @field:Size(max = BriefingTrialRules.MAX_COMMENT)
    val comment: String? = null,
)

data class BriefingTrialModelResultDto(
    val provider: String,
    val model: String?,
    val briefings: Int,
    val scores: Int,
    val average: Double?,
)

data class BriefingTrialScoreRowDto(
    val caseId: Long,
    val patientId: Long,
    val language: OutputLanguage,
    val provider: String,
    val model: String?,
    val doctorId: Long,
    val score: Int,
    val comment: String?,
    val durationMs: Long,
)

data class BriefingTrialResultsDto(
    val cases: Int,
    val models: List<BriefingTrialModelResultDto>,
    val byLanguage: Map<String, List<BriefingTrialModelResultDto>>,
    val rows: List<BriefingTrialScoreRowDto>,
)
