package com.shifa.ai.api.dto

import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingPrompt
import com.shifa.ai.domain.TwinCorrectionKind
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.LocalDate

/** What the briefing is about (nothing: the whole patient) and the language to write it in. */
data class TwinBriefingRequest(
    /** A body region name, as the twin lists them. */
    val region: String? = null,
    /** An FDI tooth number. */
    val tooth: Int? = null,
    val language: OutputLanguage = OutputLanguage.UZ,
    /** True: tell only what is new since the asking doctor last saw the patient (the whole patient; no region or tooth). */
    val sinceLastVisit: Boolean = false,
)

data class TwinBriefingResponse(
    val briefing: String,
    /** How many confirmed facts it was written from. */
    val factCount: Int,
    val region: String?,
    val tooth: Int?,
    /** The same briefing as the steps it is told in, each with the twin entries (their keys) it is about. */
    val steps: List<TwinBriefingStepDto> = emptyList(),
    /** The id the briefing is kept under, for a correction or an approval; null when it was not kept. */
    val id: Long? = null,
    /**
     * The allergies, medicines taken now and lasting illnesses (their twin entry keys) the briefing does not tell,
     * found by the server's own check: the app shows them beside the briefing.
     */
    val untold: List<String> = emptyList(),
    /**
     * Only with `sinceLastVisit`: the day the doctor last saw the patient. Null: they never did. With no steps:
     * nothing was confirmed since.
     */
    val since: LocalDate? = null,
)

data class TwinBriefingStepDto(
    val text: String,
    /** The twin entries the step tells: facts a doctor confirmed and documents on file (the entry's kind says which). */
    val entries: List<String>,
    /** What the step tells from the patient's profile, which no doctor confirmed. */
    val reported: List<TwinReportedDto> = emptyList(),
)

/** Something the patient's profile says. `kind` is ALLERGY or ILLNESS. */
data class TwinReportedDto(
    val kind: String,
    val text: String,
)

/** A doctor's correction of a kept briefing or answer: one step (from 0), or the whole text when no step is named. */
data class TwinCorrectionRequest(
    @field:Min(0)
    val step: Int? = null,
    val kind: TwinCorrectionKind = TwinCorrectionKind.WRONG,
    /** What is wrong or missing, or the sentence as it should be. */
    @field:NotBlank
    @field:Size(max = 2000)
    val text: String = "",
    /** The words the correction is about, as the app showed them. */
    @field:Size(max = 2000)
    val aiText: String? = null,
)

data class TwinCorrectionResponse(val id: Long)

/** A doctor's question during the briefing, with the earlier questions and answers of the same briefing. */
data class TwinQuestionRequest(
    @field:NotBlank
    @field:Size(max = TwinBriefingPrompt.MAX_QUESTION)
    val question: String = "",
    val language: OutputLanguage = OutputLanguage.UZ,
    @field:Valid
    @field:Size(max = 20)
    val earlier: List<TwinQuestionTurn> = emptyList(),
)

data class TwinQuestionTurn(
    @field:Size(max = 2000)
    val question: String = "",
    @field:Size(max = 2000)
    val answer: String = "",
)

data class TwinAnswerResponse(
    val answer: String,
    /** The twin entries (their keys) the answer rests on; none when the record doesn't answer the question. */
    val entries: List<String> = emptyList(),
    /** What the answer takes from the patient's profile, which no doctor confirmed. */
    val reported: List<TwinReportedDto> = emptyList(),
    /** The id the answer is kept under, for a correction or an approval; null when it was not kept. */
    val id: Long? = null,
)
