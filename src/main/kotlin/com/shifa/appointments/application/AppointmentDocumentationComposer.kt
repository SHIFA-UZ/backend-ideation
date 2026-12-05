package com.shifa.appointments.application

import com.shifa.appointments.domain.ConsultationNote

/**
 * Builds appointment-documentation text from the doctor's own notes. The AI scribe's note is a draft for the doctor
 * (the app offers its sections for the SOAP fields); it reaches the patient's document only as part of what the
 * doctor saved, never on its own and never with the transcript (the founder's call, 2026-12-05).
 */
object AppointmentDocumentationComposer {
    const val SOURCE_AI = "AI_DRAFT"
    const val SOURCE_MANUAL = "MANUAL"

    data class Headings(
        val scribeTitle: String,
        val doctorNotesTitle: String,
        val transcriptTitle: String,
    )

    fun headingsFor(language: String?): Headings {
        return when (language?.lowercase()?.take(2)) {
            "ru" -> Headings(
                scribeTitle = "AI-секретарь — протокол консультации",
                doctorNotesTitle = "Заметки врача",
                transcriptTitle = "Транскрипт",
            )
            "en" -> Headings(
                scribeTitle = "AI Scribe — consultation protocol",
                doctorNotesTitle = "Doctor notes",
                transcriptTitle = "Transcript",
            )
            else -> Headings(
                scribeTitle = "AI yozuvchi — konsultatsiya bayonnomasi",
                doctorNotesTitle = "Shifokor izohlari",
                transcriptTitle = "Transkripsiyasi",
            )
        }
    }

    fun displayText(note: ConsultationNote): String {
        val body = note.body?.trim().orEmpty()
        if (body.isNotEmpty()) return body
        return listOfNotNull(
            note.subjective?.takeIf { it.isNotBlank() },
            note.assessment?.takeIf { it.isNotBlank() },
            note.plan?.takeIf { it.isNotBlank() },
        ).joinToString("\n\n").trim()
    }

    /** The notes a patient-facing text may be built from: everything except the AI scribe's own note. */
    fun doctorNotes(notes: List<ConsultationNote>): List<ConsultationNote> = notes.filter { it.source != SOURCE_AI }

    fun compose(notes: List<ConsultationNote>, language: String?): String {
        val doctorBody = doctorNotes(notes).joinToString("\n\n") { displayText(it) }.trim()
        if (doctorBody.isEmpty()) return ""
        return "${headingsFor(language).doctorNotesTitle}\n\n$doctorBody"
    }
}
