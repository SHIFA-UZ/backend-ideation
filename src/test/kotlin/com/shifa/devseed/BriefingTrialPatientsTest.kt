package com.shifa.devseed

import com.shifa.ai.domain.OutputLanguage
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BriefingTrialPatientsTest {

    private val today = LocalDate.of(2026, 12, 14)
    private val patients = BriefingTrialPatients.all(today)

    @Test
    fun `there are a hundred patients, 60 Uzbek, 30 Russian and 10 English`() {
        assertEquals(100, patients.size)
        assertEquals(
            mapOf(OutputLanguage.UZ to 60, OutputLanguage.RU to 30, OutputLanguage.EN to 10),
            patients.groupingBy { it.language }.eachCount(),
        )
    }

    @Test
    fun `the same number is the same patient on every run`() {
        fun told(of: List<BriefingTrialPatients.Patient>) =
            of.map { p -> p.name to p.visits.map { it.day to it.facts.map { f -> f.text } } }
        assertEquals(told(patients), told(BriefingTrialPatients.all(today)))
    }

    @Test
    fun `every patient is an adult with a history of one to twelve years and something confirmed`() {
        patients.forEach { patient ->
            assertTrue(patient.birthDate <= today.minusYears(18), "patient ${patient.number} is a minor")
            val told = patient.visits.filter { it.facts.isNotEmpty() }
            assertTrue(told.isNotEmpty(), "patient ${patient.number} has no confirmed fact")
            assertTrue(told.all { it.day < today }, "patient ${patient.number} has a finished visit that is not behind")
            assertTrue(told.minOf { it.day } >= today.minusYears(12).minusMonths(2), "patient ${patient.number} goes back too far")
            assertTrue(told.all { it.day >= patient.birthDate.plusYears(17) }, "patient ${patient.number} was seen as a child")
        }
    }

    @Test
    fun `histories differ in length, short ones and long ones`() {
        val years = patients.map { p -> java.time.temporal.ChronoUnit.DAYS.between(p.visits.minOf { it.day }, today) / 365.0 }
        assertTrue(years.count { it < 3 } >= 10, "short histories: ${years.count { it < 3 }}")
        assertTrue(years.count { it >= 8 } >= 10, "long histories: ${years.count { it >= 8 }}")
    }

    @Test
    fun `a text names its tooth and is in the patient's language`() {
        patients.forEach { patient ->
            val facts = patient.visits.flatMap { it.facts }
            assertFalse(facts.any { "{tooth}" in it.text })
            assertTrue(facts.filter { it.tooth != null }.all { it.tooth.toString() in it.text })
            val cyrillic = facts.count { fact -> fact.text.any { it in 'а'..'я' } }
            if (patient.language == OutputLanguage.RU) assertEquals(facts.size, cyrillic) else assertEquals(0, cyrillic)
        }
    }

    @Test
    fun `a tooth is treated in one storyline only`() {
        patients.forEach { patient ->
            val byTooth = patient.visits.flatMap { visit -> visit.facts.mapNotNull { it.tooth }.distinct().map { it to visit.day } }
                .groupBy({ it.first }, { it.second })
            // One storyline is one or two visits at most two months apart.
            byTooth.forEach { (tooth, days) -> assertTrue(days.max() <= days.min().plusMonths(3), "patient ${patient.number} tooth $tooth") }
        }
    }

    @Test
    fun `illnesses go with the sex and nobody is an outlier`() {
        patients.forEach { patient ->
            val texts = patient.visits.flatMap { it.facts }.map { it.text.lowercase() }
            if (patient.gender == "female") assertFalse(texts.any { "prostat" in it || "простат" in it }, "patient ${patient.number}")
            assertTrue(patient.lasting.size <= 4)
            assertTrue(texts.size <= 120, "patient ${patient.number} has ${texts.size} facts")
        }
        // Some came in the last month, some have a visit booked, some have an allergy: not everybody, not nobody.
        assertTrue(patients.count { p -> p.visits.any { it.facts.isNotEmpty() && it.day >= today.minusDays(31) } } in 20..70)
        assertTrue(patients.count { p -> p.visits.any { it.facts.isEmpty() } } in 5..40)
        assertTrue(patients.count { it.allergy != null } in 10..45)
    }

    @Test
    fun `accounts are numbered`() {
        assertEquals("trial.patient007@shifa.dev", BriefingTrialSeeder.email(7))
        assertEquals("+998900010100", BriefingTrialSeeder.phone(100))
    }
}
