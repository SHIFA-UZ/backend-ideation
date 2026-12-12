package com.shifa.ai.api.dto

import com.shifa.ai.domain.OutputLanguage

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
