package com.shifa.appointments.application

import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.domain.PatientVisitFact.FactType
import com.shifa.appointments.domain.PatientVisitFact.Status
import com.shifa.appointments.domain.VisitNote
import com.shifa.appointments.domain.VisitNoteSection
import com.shifa.appointments.infrastructure.PatientVisitFactRepository
import com.shifa.appointments.infrastructure.VisitNoteSectionRepository
import com.shifa.doctors.domain.DoctorProfile
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException

class VisitNoteServiceTest {
    private val appointments = mock(Appointments::class.java)
    private val facts = mock(PatientVisitFactRepository::class.java)
    private val sections = mock(VisitNoteSectionRepository::class.java)
    private val classToTest = VisitNoteService(appointments, facts, sections)

    private val doctorId = 7L
    private val appointmentId = 11L

    private fun fact(id: Long, type: FactType, text: String, status: Status, doctor: Long = doctorId) =
        PatientVisitFact(
            id = id,
            doctorId = doctor,
            patientId = 3,
            appointmentId = appointmentId,
            factType = type,
            text = text,
            status = status,
        )

    @BeforeEach
    fun setUp() {
        val doctor = mock(DoctorProfile::class.java)
        `when`(doctor.id).thenReturn(doctorId)
        val appointment = mock(Appointment::class.java)
        `when`(appointment.doctor).thenReturn(doctor)
        `when`(appointments.findById(appointmentId)).thenReturn(Optional.of(appointment))
        `when`(sections.findByAppointmentId(appointmentId)).thenReturn(emptyList())
    }

    private fun status(block: () -> Unit): HttpStatus =
        HttpStatus.valueOf(assertThrows(ResponseStatusException::class.java) { block() }.statusCode.value())

    @Test
    fun `the note holds the doctor's own facts of the visit and nobody else's`() {
        `when`(facts.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)).thenReturn(
            listOf(
                fact(1, FactType.DIAGNOSIS, "Hypertension", Status.COMMITTED),
                fact(2, FactType.DIAGNOSIS, "Another doctor's fact", Status.COMMITTED, doctor = 99),
            ),
        )

        val note = classToTest.noteFor(doctorId, appointmentId)

        assertEquals(listOf("Hypertension"), note.lines.map { it.text })
        assertEquals(VisitNote.State.CONFIRMED, note.state)
    }

    @Test
    fun `another doctor's visit is not found`() {
        assertEquals(HttpStatus.NOT_FOUND, status { classToTest.noteFor(99, appointmentId) })
        assertEquals(HttpStatus.NOT_FOUND, status { classToTest.noteFor(doctorId, 404) })
        assertEquals(
            HttpStatus.NOT_FOUND,
            status { classToTest.saveSectionText(99, appointmentId, VisitNote.Section.PLAN, "x") },
        )
    }

    @Test
    fun `correcting a suggested fact keeps the first wording once`() {
        val suggested = fact(1, FactType.MEDICATION, "Amlodipine 5 mg", Status.DRAFT)
        `when`(facts.findById(1)).thenReturn(Optional.of(suggested))
        `when`(facts.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)).thenReturn(listOf(suggested))

        classToTest.correctFact(doctorId, appointmentId, 1, "Amlodipine 10 mg")
        val note = classToTest.correctFact(doctorId, appointmentId, 1, "Amlodipine 10 mg in the morning")

        assertEquals("Amlodipine 10 mg in the morning", suggested.text)
        assertEquals("Amlodipine 5 mg", suggested.originalText)
        assertNotNull(suggested.correctedAt)
        assertEquals("Amlodipine 10 mg in the morning", note.lines.single().text)
        assertEquals("Amlodipine 5 mg", note.lines.single().originalText)
    }

    @Test
    fun `the same wording again is not a correction`() {
        val suggested = fact(1, FactType.MEDICATION, "Amlodipine 5 mg", Status.DRAFT)
        `when`(facts.findById(1)).thenReturn(Optional.of(suggested))
        `when`(facts.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)).thenReturn(listOf(suggested))

        classToTest.correctFact(doctorId, appointmentId, 1, " Amlodipine 5 mg ")

        assertNull(suggested.originalText)
        assertNull(suggested.correctedAt)
        verify(facts, never()).save(any())
    }

    @Test
    fun `a confirmed or rejected fact cannot be corrected`() {
        `when`(facts.findById(1)).thenReturn(Optional.of(fact(1, FactType.MEDICATION, "Amlodipine", Status.COMMITTED)))
        `when`(facts.findById(2)).thenReturn(Optional.of(fact(2, FactType.MEDICATION, "Aspirin", Status.REJECTED)))

        assertEquals(HttpStatus.CONFLICT, status { classToTest.correctFact(doctorId, appointmentId, 1, "Amlodipine 10") })
        assertEquals(HttpStatus.CONFLICT, status { classToTest.correctFact(doctorId, appointmentId, 2, "Aspirin 100") })
    }

    @Test
    fun `a fact of another doctor or another visit is not found`() {
        `when`(facts.findById(1)).thenReturn(Optional.of(fact(1, FactType.SYMPTOM, "Cough", Status.DRAFT, doctor = 99)))
        `when`(facts.findById(2)).thenReturn(Optional.of(fact(2, FactType.SYMPTOM, "Cough", Status.DRAFT)))
        `when`(facts.findById(3)).thenReturn(Optional.empty())

        assertEquals(HttpStatus.NOT_FOUND, status { classToTest.correctFact(doctorId, appointmentId, 1, "Dry cough") })
        assertEquals(HttpStatus.NOT_FOUND, status { classToTest.correctFact(doctorId, 12, 2, "Dry cough") })
        assertEquals(HttpStatus.NOT_FOUND, status { classToTest.correctFact(doctorId, appointmentId, 3, "Dry cough") })
    }

    @Test
    fun `an empty or too long correction is refused`() {
        `when`(facts.findById(1)).thenReturn(Optional.of(fact(1, FactType.SYMPTOM, "Cough", Status.DRAFT)))

        assertThrows(IllegalArgumentException::class.java) { classToTest.correctFact(doctorId, appointmentId, 1, "  ") }
        assertThrows(IllegalArgumentException::class.java) {
            classToTest.correctFact(doctorId, appointmentId, 1, "a".repeat(VisitNote.MAX_FACT_CHARS + 1))
        }
    }

    @Test
    fun `the doctor's own text is stored under its section, replaced, and removed when emptied`() {
        `when`(facts.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)).thenReturn(emptyList())
        val stored = VisitNoteSection(
            appointmentId = appointmentId,
            doctorId = doctorId,
            section = VisitNote.Section.FINDINGS,
            text = "old",
        )
        `when`(sections.findFirstByAppointmentIdAndSection(appointmentId, VisitNote.Section.FINDINGS)).thenReturn(stored)
        `when`(sections.findByAppointmentId(appointmentId)).thenReturn(listOf(stored))

        val note = classToTest.saveSectionText(doctorId, appointmentId, VisitNote.Section.FINDINGS, " Patient anxious. ")

        assertEquals("Patient anxious.", stored.text)
        assertEquals("Patient anxious.", note.sections.first { it.section == VisitNote.Section.FINDINGS }.doctorText)

        classToTest.saveSectionText(doctorId, appointmentId, VisitNote.Section.FINDINGS, "  ")
        verify(sections).delete(stored)
    }
}
