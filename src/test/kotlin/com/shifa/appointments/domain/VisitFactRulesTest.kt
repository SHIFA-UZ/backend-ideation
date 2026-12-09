package com.shifa.appointments.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class VisitFactRulesTest {
    @Test
    fun `a documented allergy is added to an empty record and after what is already there`() {
        assertEquals("Penitsillin", VisitFactRules.mergedAllergies(null, " Penitsillin "))
        assertEquals("Lateks; Penitsillin", VisitFactRules.mergedAllergies("Lateks", "Penitsillin"))
    }

    @Test
    fun `an allergy the record already names is not added again`() {
        assertNull(VisitFactRules.mergedAllergies("penitsillin, lateks", "Penitsillin"))
        assertNull(VisitFactRules.mergedAllergies("Lateks", "  "))
    }

    @Test
    fun `an allergy that no longer fits the column leaves the record as it is`() {
        val full = "a".repeat(VisitFactRules.ALLERGIES_MAX - 3)
        assertNull(VisitFactRules.mergedAllergies(full, "Penitsillin"))
    }

    @Test
    fun `a drafted task starts on the patient's calendar day, not the server's`() {
        // 22:30 UTC on the 5th is 03:30 on the 6th in Tashkent.
        val now = Instant.parse("2026-12-05T22:30:00Z")
        assertEquals(LocalDate.of(2026, 12, 6), VisitFactRules.draftStartDate(now, "Asia/Tashkent", "Europe/Berlin"))
        assertEquals(LocalDate.of(2026, 12, 5), VisitFactRules.draftStartDate(now, "Europe/Berlin", "Asia/Tashkent"))
    }

    @Test
    fun `without a usable patient time zone the practice's is used, then Tashkent`() {
        val now = Instant.parse("2026-12-05T22:30:00Z")
        assertEquals(LocalDate.of(2026, 12, 5), VisitFactRules.draftStartDate(now, " ", "Europe/Berlin"))
        assertEquals(LocalDate.of(2026, 12, 5), VisitFactRules.draftStartDate(now, "Not/AZone", "Europe/Berlin"))
        assertEquals(LocalDate.of(2026, 12, 6), VisitFactRules.draftStartDate(now, null, null))
    }

    @Test
    fun `a scribe note is recognised by its SOAP headings at the start of a line`() {
        assertTrue(VisitFactRules.hasSoapHeadings("SUBJECTIVE:\nPain\n\nPLAN:\nRest"))
        assertTrue(VisitFactRules.hasSoapHeadings("Intro\nASSESSMENT:\nCaries"))
        assertFalse(VisitFactRules.hasSoapHeadings("The plan: rest"))
        assertFalse(VisitFactRules.hasSoapHeadings(null))
    }

    private fun fact(type: PatientVisitFact.FactType, text: String, committed: String) = PatientVisitFact(
        doctorId = 1,
        patientId = 2,
        factType = type,
        text = text,
        status = PatientVisitFact.Status.COMMITTED,
        committedAt = Instant.parse(committed),
    )

    @Test
    fun `the record's allergies and regular medicines are listed once each, the newest first`() {
        val known = VisitFactRules.knownStandingFacts(
            listOf(
                fact(PatientVisitFact.FactType.ALLERGY, "Penitsillinga allergiya", "2026-11-01T10:00:00Z"),
                fact(PatientVisitFact.FactType.ALLERGY, " penitsillinga allergiya ", "2026-12-01T10:00:00Z"),
                fact(PatientVisitFact.FactType.CURRENT_MEDICATION, "Enalapril 10 mg", "2026-12-05T10:00:00Z"),
                fact(PatientVisitFact.FactType.DIAGNOSIS, "Gipertoniya", "2026-12-06T10:00:00Z"),
                fact(PatientVisitFact.FactType.ALLERGY, "  ", "2026-12-07T10:00:00Z"),
            ),
        )

        assertEquals(listOf("CURRENT_MEDICATION: Enalapril 10 mg", "ALLERGY: penitsillinga allergiya"), known)
    }

    @Test
    fun `the extraction is told the record's wording only when there is one`() {
        assertEquals("", VisitFactRules.knownFactsPrompt(emptyList()))

        val prompt = VisitFactRules.knownFactsPrompt(listOf("ALLERGY: Penitsillinga allergiya", "CURRENT_MEDICATION: Enalapril 10 mg"))
        assertTrue(prompt.contains("- ALLERGY: Penitsillinga allergiya\n- CURRENT_MEDICATION: Enalapril 10 mg\n"))
        assertTrue(prompt.contains("Never output an item from this list that was not spoken"))
    }
}
