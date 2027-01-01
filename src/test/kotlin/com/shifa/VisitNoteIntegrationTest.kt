package com.shifa

import com.shifa.appointments.application.VisitFactService
import com.shifa.appointments.application.VisitNoteService
import com.shifa.appointments.domain.VisitNote
import com.shifa.doctors.application.DoctorProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.server.ResponseStatusException

/**
 * The visit note built from a visit's facts, against PostgreSQL with the dev seed (the same cached context as
 * [BriefingTrialIntegrationTest]): every line of every seeded visit's note is a confirmed fact of that visit in the
 * same words, and a suggested fact goes from draft over a correction to confirmed with its origin kept.
 */
@SpringBootTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.open-in-view=false",
        "logging.file.name=build/shifa-backend-test.log",
        "app.dev-seed=true",
        "app.dev-seed-admin-emails=seed.admin@shifa.dev, Seed.Admin2@shifa.dev",
    ],
)
class VisitNoteIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var notes: VisitNoteService
    @Autowired lateinit var visitFacts: VisitFactService
    @Autowired lateinit var doctors: DoctorProfiles

    companion object {
        @JvmStatic
        @BeforeAll
        fun requirePostgres() = ApplicationContextTest.requirePostgres()
    }

    private data class Visit(val appointmentId: Long, val doctorId: Long, val patientId: Long)

    /** Seeded visits whose facts are all the visit's doctor's and all confirmed. */
    private fun confirmedVisits(limit: Int): List<Visit> = jdbc.query(
        """
        SELECT f.appointment_id, a.doctor_id, a.patient_id
        FROM patient_visit_facts f JOIN appointments a ON a.id = f.appointment_id
        GROUP BY f.appointment_id, a.doctor_id, a.patient_id
        HAVING bool_and(f.status = 'COMMITTED') AND bool_and(f.doctor_id = a.doctor_id)
        ORDER BY f.appointment_id
        LIMIT ?
        """.trimIndent(),
        { rs, _ -> Visit(rs.getLong(1), rs.getLong(2), rs.getLong(3)) },
        limit,
    )

    @Test
    fun `every line of a visit's note is a confirmed fact of that visit, in the same words`() {
        val visits = confirmedVisits(300)
        assertTrue(visits.size >= 100, "seeded visits with facts: ${visits.size}")

        var lines = 0
        for (visit in visits) {
            val stored = jdbc.query(
                "SELECT id, btrim(text), fact_type FROM patient_visit_facts WHERE appointment_id = ? AND status = 'COMMITTED'",
                { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) },
                visit.appointmentId,
            ).associateBy { it.first }

            val note = notes.noteFor(visit.doctorId, visit.appointmentId)

            assertEquals(VisitNote.State.CONFIRMED, note.state)
            // Nothing made up, nothing left out: the note's lines are exactly the visit's confirmed facts.
            assertEquals(stored.keys, note.lines.map { it.factId }.toSet(), "appointment ${visit.appointmentId}")
            assertEquals(stored.size, note.lines.size)
            for (section in note.sections) {
                for (line in section.lines) {
                    val fact = stored.getValue(line.factId)
                    assertEquals(fact.second, line.text)
                    assertEquals(section.section, VisitNote.Section.of(line.type))
                    assertEquals(fact.third, line.type.name)
                    assertTrue(line.confirmed)
                    assertEquals(visit.doctorId, line.verifiedByDoctorId)
                }
            }
            lines += note.lines.size
        }
        assertTrue(lines >= visits.size)
    }

    @Test
    fun `another doctor's visit is not found`() {
        val visit = confirmedVisits(1).single()
        val other = jdbc.queryForObject("SELECT id FROM doctor_profiles WHERE id <> ? ORDER BY id LIMIT 1", Long::class.java, visit.doctorId)!!

        assertThrows(ResponseStatusException::class.java) { notes.noteFor(other, visit.appointmentId) }
    }

    @Test
    fun `a suggested fact is a draft line, keeps its first wording when corrected, and is confirmed with its origin`() {
        val visit = confirmedVisits(5).last()
        val factId = jdbc.queryForObject(
            """
            INSERT INTO patient_visit_facts
                (doctor_id, patient_id, appointment_id, fact_type, text, quote, status, reflection_kept, created_at,
                 ai_generated, model_version, prompt_version)
            VALUES (?, ?, ?, 'FINDING', 'Qon bosimi 150/90', 'bosim bir yuz ellikka to''qson', 'DRAFT', true, now(),
                 true, 'test-model', 'visit-facts-test')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            visit.doctorId,
            visit.patientId,
            visit.appointmentId,
        )!!
        try {
            val draft = notes.noteFor(visit.doctorId, visit.appointmentId)
            assertEquals(VisitNote.State.DRAFT, draft.state)
            val line = draft.sections.first { it.section == VisitNote.Section.FINDINGS }.lines.single { it.factId == factId }
            assertFalse(line.confirmed)
            assertNull(line.verifiedByDoctorId)
            assertEquals("test-model", line.modelVersion)

            val corrected = notes.correctFact(visit.doctorId, visit.appointmentId, factId, "Qon bosimi 150/95")
            val correctedLine = corrected.lines.single { it.factId == factId }
            assertEquals("Qon bosimi 150/95", correctedLine.text)
            assertEquals("Qon bosimi 150/90", correctedLine.originalText)

            val doctor = doctors.findById(visit.doctorId).orElseThrow()
            visitFacts.commitForAppointment(visit.appointmentId, doctor, acceptFactIds = setOf(factId))

            val confirmed = notes.noteFor(visit.doctorId, visit.appointmentId)
            assertEquals(VisitNote.State.CONFIRMED, confirmed.state)
            val confirmedLine = confirmed.lines.single { it.factId == factId }
            assertTrue(confirmedLine.confirmed)
            assertEquals(visit.doctorId, confirmedLine.verifiedByDoctorId)
            assertEquals("Qon bosimi 150/95", confirmedLine.text)
            assertEquals("Qon bosimi 150/90", confirmedLine.originalText)
            assertEquals(true, confirmedLine.aiGenerated)
            assertEquals(
                visit.doctorId,
                jdbc.queryForObject("SELECT verified_by_doctor_id FROM patient_visit_facts WHERE id = ?", Long::class.java, factId),
            )
            // Confirmed: its wording is now fixed.
            assertThrows(ResponseStatusException::class.java) {
                notes.correctFact(visit.doctorId, visit.appointmentId, factId, "Qon bosimi 120/80")
            }
        } finally {
            jdbc.update("DELETE FROM clinic_visit_patterns WHERE doctor_id = ? AND pattern_key LIKE 'finding:%'", visit.doctorId)
            jdbc.update("DELETE FROM patient_visit_facts WHERE id = ?", factId)
        }
    }

    @Test
    fun `the doctor's own text under a section is kept, replaced and removed`() {
        val visit = confirmedVisits(3).last()
        fun findings(note: VisitNote.Note) = note.sections.first { it.section == VisitNote.Section.FINDINGS }.doctorText

        assertEquals("Bemor xavotirda.", findings(notes.saveSectionText(visit.doctorId, visit.appointmentId, VisitNote.Section.FINDINGS, " Bemor xavotirda. ")))
        assertEquals("Bemor tinch.", findings(notes.saveSectionText(visit.doctorId, visit.appointmentId, VisitNote.Section.FINDINGS, "Bemor tinch.")))
        assertEquals("Bemor tinch.", findings(notes.noteFor(visit.doctorId, visit.appointmentId)))
        assertNull(findings(notes.saveSectionText(visit.doctorId, visit.appointmentId, VisitNote.Section.FINDINGS, "")))
        assertEquals(
            0,
            jdbc.queryForObject("SELECT count(*) FROM visit_note_sections WHERE appointment_id = ?", Int::class.java, visit.appointmentId),
        )
    }
}
