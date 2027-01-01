package com.shifa.appointments.domain

import com.shifa.appointments.domain.PatientVisitFact.FactType
import com.shifa.appointments.domain.PatientVisitFact.Status
import com.shifa.appointments.domain.VisitNote.Section
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VisitNoteTest {
    private val start: Instant = Instant.parse("2027-01-01T09:00:00Z")
    private var nextId = 1L

    private fun fact(
        type: FactType,
        text: String,
        status: Status = Status.COMMITTED,
        secondsIn: Long = nextId,
    ) = PatientVisitFact(
        id = nextId++,
        doctorId = 7,
        patientId = 3,
        appointmentId = 11,
        factType = type,
        text = text,
        quote = "said: $text",
        status = status,
        createdAt = start.plusSeconds(secondsIn),
        committedAt = if (status == Status.COMMITTED) start.plusSeconds(600) else null,
    )

    @Test
    fun `every fact type has exactly one section`() {
        FactType.entries.forEach { type ->
            assertEquals(1, Section.entries.count { type in it.types }, "$type")
        }
    }

    @Test
    fun `a visit without facts gives an empty note with all five sections`() {
        val note = VisitNote.build(emptyList())

        assertEquals(VisitNote.State.EMPTY, note.state)
        assertEquals(Section.entries.toList(), note.sections.map { it.section })
        assertTrue(note.lines.isEmpty())
    }

    @Test
    fun `each fact stands in the section of its type`() {
        val note = VisitNote.build(
            listOf(
                fact(FactType.MEDICATION, "Amlodipine 5 mg once a day"),
                fact(FactType.DIAGNOSIS, "Hypertension"),
                fact(FactType.FINDING, "Blood pressure 150/95"),
                fact(FactType.SYMPTOM, "Headache for a week"),
                fact(FactType.ALLERGY, "Penicillin"),
                fact(FactType.CURRENT_MEDICATION, "Metformin 500 mg"),
                fact(FactType.PROCEDURE, "ECG recorded"),
                fact(FactType.THERAPY, "Check-up in two weeks"),
            ),
        )

        fun texts(section: Section) = note.sections.first { it.section == section }.lines.map { it.text }
        assertEquals(listOf("Headache for a week"), texts(Section.COMPLAINT))
        assertEquals(listOf("Penicillin", "Metformin 500 mg"), texts(Section.BACKGROUND))
        assertEquals(listOf("Blood pressure 150/95"), texts(Section.FINDINGS))
        assertEquals(listOf("Hypertension"), texts(Section.ASSESSMENT))
        assertEquals(listOf("ECG recorded", "Amlodipine 5 mg once a day", "Check-up in two weeks"), texts(Section.PLAN))
        assertEquals(VisitNote.State.CONFIRMED, note.state)
    }

    @Test
    fun `the note says nothing that is not a fact of the visit`() {
        val facts = listOf(
            fact(FactType.DIAGNOSIS, "Hypertension"),
            fact(FactType.MEDICATION, "Amlodipine 5 mg", Status.DRAFT),
            fact(FactType.SYMPTOM, "Dizziness", Status.REJECTED),
            fact(FactType.FINDING, "Fever 39", Status.DROPPED),
        )

        val note = VisitNote.build(facts)

        assertEquals(setOf(facts[0].id, facts[1].id), note.lines.map { it.factId }.toSet())
        note.lines.forEach { line -> assertEquals(facts.first { it.id == line.factId }.text, line.text) }
    }

    @Test
    fun `a fact that waits for the doctor makes the note a draft and is marked`() {
        val note = VisitNote.build(
            listOf(fact(FactType.DIAGNOSIS, "Hypertension"), fact(FactType.MEDICATION, "Amlodipine 5 mg", Status.DRAFT)),
        )

        assertEquals(VisitNote.State.DRAFT, note.state)
        val waiting = note.lines.first { it.type == FactType.MEDICATION }
        assertFalse(waiting.confirmed)
        assertNull(waiting.verifiedByDoctorId)
        assertNull(waiting.verifiedAt)
    }

    @Test
    fun `rejecting the last waiting fact leaves a confirmed note without it`() {
        val note = VisitNote.build(
            listOf(fact(FactType.DIAGNOSIS, "Hypertension"), fact(FactType.MEDICATION, "Amlodipine", Status.REJECTED)),
        )

        assertEquals(VisitNote.State.CONFIRMED, note.state)
        assertEquals(listOf("Hypertension"), note.lines.map { it.text })
    }

    @Test
    fun `a confirmed line names who confirmed it and when`() {
        val old = fact(FactType.DIAGNOSIS, "Gastritis")
        val new = fact(FactType.DIAGNOSIS, "Reflux").apply { verifiedByDoctorId = 9 }

        val lines = VisitNote.build(listOf(old, new)).lines

        // Confirmed before the verifier was recorded: the doctor of the visit.
        assertEquals(7L, lines.first { it.factId == old.id }.verifiedByDoctorId)
        assertEquals(9L, lines.first { it.factId == new.id }.verifiedByDoctorId)
        assertEquals(start.plusSeconds(600), lines.first().verifiedAt)
    }

    @Test
    fun `a line carries where the fact comes from`() {
        val suggested = fact(FactType.FINDING, "Wheezing on the right", Status.DRAFT).apply {
            aiGenerated = true
            modelVersion = "gemini-x"
            promptVersion = "visit-facts-1"
            originalText = "Wheezing"
            correctedAt = start.plusSeconds(90)
        }

        val line = VisitNote.build(listOf(suggested)).lines.single()

        assertEquals(PatientVisitFact.Source.DOCTOR, line.source)
        assertEquals(true, line.aiGenerated)
        assertEquals("gemini-x", line.modelVersion)
        assertEquals("visit-facts-1", line.promptVersion)
        assertEquals("said: Wheezing on the right", line.quote)
        assertEquals("Wheezing", line.originalText)
        assertEquals(start.plusSeconds(90), line.correctedAt)
    }

    @Test
    fun `facts of one type keep the order in which they were said`() {
        val later = fact(FactType.SYMPTOM, "Cough", secondsIn = 50)
        val earlier = fact(FactType.SYMPTOM, "Fever", secondsIn = 10)

        val note = VisitNote.build(listOf(later, earlier))

        assertEquals(listOf("Fever", "Cough"), note.lines.map { it.text })
    }

    @Test
    fun `the doctor's own text stands under its section and is not a fact`() {
        val note = VisitNote.build(
            listOf(fact(FactType.DIAGNOSIS, "Hypertension")),
            mapOf(Section.FINDINGS to "  Patient anxious.  ", Section.PLAN to "   "),
        )

        assertEquals("Patient anxious.", note.sections.first { it.section == Section.FINDINGS }.doctorText)
        assertNull(note.sections.first { it.section == Section.PLAN }.doctorText)
        assertEquals(1, note.lines.size)
    }

    @Test
    fun `the doctor's own text alone does not make a note with facts`() {
        val note = VisitNote.build(emptyList(), mapOf(Section.COMPLAINT to "Came for a certificate"))

        assertEquals(VisitNote.State.EMPTY, note.state)
        assertEquals("Came for a certificate", note.sections.first().doctorText)
    }

    @Test
    fun `a correction is the typed wording, and nothing when it is empty or unchanged`() {
        assertEquals("Amlodipine 10 mg", VisitNote.correctedText("Amlodipine 5 mg", "  Amlodipine   10 mg "))
        assertNull(VisitNote.correctedText("Amlodipine 5 mg", " Amlodipine 5 mg "))
        assertNull(VisitNote.correctedText("Amlodipine 5 mg", "   "))
        assertNull(VisitNote.correctedText("Amlodipine 5 mg", null))
    }

    @Test
    fun `a section is read from its name in any case`() {
        assertEquals(Section.PLAN, Section.parse("plan"))
        assertNull(Section.parse("summary"))
    }
}
