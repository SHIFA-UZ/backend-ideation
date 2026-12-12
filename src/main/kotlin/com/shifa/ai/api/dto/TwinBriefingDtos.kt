package com.shifa.ai.api.dto

import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingPrompt
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/** What the briefing is about (nothing: the whole patient) and the language to write it in. */
data class TwinBriefingRequest(
    /** A body region name, as the twin lists them. */
    val region: String? = null,
    /** An FDI tooth number. */
    val tooth: Int? = null,
    val language: OutputLanguage = OutputLanguage.UZ,
)

data class TwinBriefingResponse(
    val briefing: String,
    /** How many confirmed facts it was written from. */
    val factCount: Int,
    val region: String?,
    val tooth: Int?,
    /** The same briefing as the steps it is told in, each with the twin entries (their keys) it is about. */
    val steps: List<TwinBriefingStepDto> = emptyList(),
)

data class TwinBriefingStepDto(
    val text: String,
    val entries: List<String>,
)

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
)
