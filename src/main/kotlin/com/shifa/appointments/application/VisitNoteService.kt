package com.shifa.appointments.application

import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.domain.VisitNote
import com.shifa.appointments.domain.VisitNoteSection
import com.shifa.appointments.infrastructure.PatientVisitFactRepository
import com.shifa.appointments.infrastructure.VisitNoteSectionRepository
import java.time.Instant
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/**
 * The visit note built from the visit's facts ([VisitNote]). Nothing is stored as note text: each reading builds
 * it from the facts as they are now, plus what the doctor typed under a section. Only the doctor of the visit reads
 * or changes it.
 */
@Service
class VisitNoteService(
    private val appointments: Appointments,
    private val facts: PatientVisitFactRepository,
    private val sections: VisitNoteSectionRepository,
) {
    @Transactional(readOnly = true)
    fun noteFor(doctorId: Long, appointmentId: Long): VisitNote.Note {
        requireOwnVisit(doctorId, appointmentId)
        return build(doctorId, appointmentId)
    }

    /** The doctor's own text under [section]; an empty text removes it. Returns the note as it now reads. */
    @Transactional
    fun saveSectionText(doctorId: Long, appointmentId: Long, section: VisitNote.Section, text: String?): VisitNote.Note {
        requireOwnVisit(doctorId, appointmentId)
        val typed = text?.trim().orEmpty()
        require(typed.length <= VisitNote.MAX_SECTION_CHARS) {
            "The text is longer than ${VisitNote.MAX_SECTION_CHARS} characters"
        }
        val existing = sections.findFirstByAppointmentIdAndSection(appointmentId, section)
        when {
            typed.isEmpty() -> existing?.let { sections.delete(it) }
            existing != null -> {
                existing.text = typed
                existing.updatedAt = Instant.now()
                sections.save(existing)
            }
            else -> sections.save(
                VisitNoteSection(appointmentId = appointmentId, doctorId = doctorId, section = section, text = typed),
            )
        }
        // The deletion must be visible to the reading below.
        sections.flush()
        return build(doctorId, appointmentId)
    }

    /**
     * The doctor's wording of a fact that is still only suggested. The first wording is kept once and never
     * overwritten. A confirmed fact is not changed here: a task or an allergy entry may already rest on its words.
     */
    @Transactional
    fun correctFact(doctorId: Long, appointmentId: Long, factId: Long, text: String?): VisitNote.Note {
        val fact = suggestedFact(doctorId, appointmentId, factId)
        require(!text.isNullOrBlank()) { "The text is empty" }
        require(text.trim().length <= VisitNote.MAX_FACT_CHARS) {
            "The text is longer than ${VisitNote.MAX_FACT_CHARS} characters"
        }
        val corrected = VisitNote.correctedText(fact.text, text)
        if (corrected != null) {
            if (fact.originalText == null) fact.originalText = fact.text
            fact.text = corrected
            fact.correctedAt = Instant.now()
            facts.save(fact)
        }
        return build(doctorId, appointmentId)
    }

    private fun suggestedFact(doctorId: Long, appointmentId: Long, factId: Long): PatientVisitFact {
        val fact = facts.findById(factId).orElse(null)
            ?.takeIf { it.doctorId == doctorId && it.appointmentId == appointmentId }
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Fact not found")
        if (fact.status != PatientVisitFact.Status.DRAFT) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Only a fact that is not yet confirmed can be corrected")
        }
        return fact
    }

    private fun build(doctorId: Long, appointmentId: Long): VisitNote.Note =
        VisitNote.build(
            facts = facts.findByAppointmentIdOrderByCreatedAtAsc(appointmentId).filter { it.doctorId == doctorId },
            ownText = sections.findByAppointmentId(appointmentId)
                .filter { it.doctorId == doctorId }
                .associate { it.section to it.text },
        )

    private fun requireOwnVisit(doctorId: Long, appointmentId: Long) {
        val appointment = appointments.findById(appointmentId).orElse(null)
        if (appointment == null || appointment.doctor.id != doctorId) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found")
        }
    }
}
