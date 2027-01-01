package com.shifa.appointments.api.dto

import com.shifa.appointments.domain.VisitNote
import jakarta.validation.constraints.Size

/** A visit's note as it is built from the visit's facts. */
data class VisitNoteDto(
    val appointmentId: Long,
    /** EMPTY, DRAFT (a fact still waits for the doctor) or CONFIRMED. */
    val state: String,
    /** Always the five sections, in reading order. */
    val sections: List<VisitNoteSectionDto>,
) {
    companion object {
        fun of(appointmentId: Long, note: VisitNote.Note) = VisitNoteDto(
            appointmentId = appointmentId,
            state = note.state.name,
            sections = note.sections.map { section ->
                VisitNoteSectionDto(
                    section = section.section.name,
                    lines = section.lines.map { VisitNoteLineDto.of(it) },
                    doctorText = section.doctorText,
                )
            },
        )
    }
}

data class VisitNoteSectionDto(
    /** COMPLAINT, BACKGROUND, FINDINGS, ASSESSMENT or PLAN. */
    val section: String,
    val lines: List<VisitNoteLineDto>,
    /** What the doctor typed himself under this section, or null. */
    val doctorText: String?,
)

/** One fact as a line of the note, with where it comes from. */
data class VisitNoteLineDto(
    val factId: Long,
    val factType: String,
    val text: String,
    /** False while the fact is only suggested. */
    val confirmed: Boolean,
    /** The words of the visit the fact rests on. */
    val quote: String?,
    val scheduleHint: String?,
    val bodyRegion: String?,
    val tooth: Int?,
    val bodySide: String?,
    /** DOCTOR, DOCUMENT, PATIENT or DEVICE. */
    val source: String,
    /** Whether an AI wrote the wording; null when that was not recorded. */
    val aiGenerated: Boolean?,
    val modelVersion: String?,
    val promptVersion: String?,
    val verifiedByDoctorId: Long?,
    val verifiedAt: String?,
    /** The wording before the doctor corrected it, or null. */
    val originalText: String?,
    val correctedAt: String?,
) {
    companion object {
        fun of(line: VisitNote.Line) = VisitNoteLineDto(
            factId = line.factId,
            factType = line.type.name,
            text = line.text,
            confirmed = line.confirmed,
            quote = line.quote,
            scheduleHint = line.scheduleHint,
            bodyRegion = line.bodyRegion?.name,
            tooth = line.tooth,
            bodySide = line.bodySide?.name,
            source = line.source.name,
            aiGenerated = line.aiGenerated,
            modelVersion = line.modelVersion,
            promptVersion = line.promptVersion,
            verifiedByDoctorId = line.verifiedByDoctorId,
            verifiedAt = line.verifiedAt?.toString(),
            originalText = line.originalText,
            correctedAt = line.correctedAt?.toString(),
        )
    }
}

data class VisitNoteSectionTextRequest(
    /** Empty or null removes the doctor's text of the section. */
    @field:Size(max = VisitNote.MAX_SECTION_CHARS)
    val text: String? = null,
)

data class CorrectVisitFactRequest(
    @field:Size(max = VisitNote.MAX_FACT_CHARS)
    val text: String? = null,
)
