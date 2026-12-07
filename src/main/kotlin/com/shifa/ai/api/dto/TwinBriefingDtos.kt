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
)
