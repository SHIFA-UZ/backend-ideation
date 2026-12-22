package com.shifa.ai.domain

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TwinBriefingPromptTest {
    private fun fact(day: Int, region: String, text: String, tooth: Int? = null) = TwinBriefingFact(
        date = LocalDate.of(2026, 12, day),
        type = "DIAGNOSIS",
        region = region,
        text = text,
        tooth = tooth,
        doctor = "Dr. A",
    )

    private val facts = listOf(
        fact(8, "TEETH_MOUTH", "Caries", tooth = 46),
        fact(3, "HEART_CIRCULATION", "Hypertension"),
        fact(5, "TEETH_MOUTH", "Filling", tooth = 36),
        fact(1, "TEETH_MOUTH", "Gingivitis"),
    )

    @Test
    fun `the whole patient is every fact, oldest first`() {
        val scoped = TwinBriefingPrompt.scoped(facts, TwinBriefingScope())

        assertEquals(listOf("Gingivitis", "Hypertension", "Filling", "Caries"), scoped.map { it.text })
    }

    @Test
    fun `a region and a tooth narrow the facts`() {
        val teeth = TwinBriefingPrompt.scoped(facts, TwinBriefingScope(region = "TEETH_MOUTH"))
        val tooth = TwinBriefingPrompt.scoped(facts, TwinBriefingScope(region = "TEETH_MOUTH", tooth = 46))

        assertEquals(listOf("Gingivitis", "Filling", "Caries"), teeth.map { it.text })
        assertEquals(listOf("Caries"), tooth.map { it.text })
        assertTrue(TwinBriefingPrompt.scoped(facts, TwinBriefingScope(region = "LUNGS")).isEmpty())
    }

    private val today = LocalDate.of(2026, 12, 12)

    @Test
    fun `a history too long loses its old passing things first and keeps what lasts`() {
        val old = (1..TwinBriefingPrompt.MAX_FACTS).map {
            TwinBriefingFact(LocalDate.of(2017, 1, 1).plusDays(it.toLong()), "SYMPTOM", "GENERAL", "Cold $it", null, null)
        }
        val kept = listOf(
            TwinBriefingFact(LocalDate.of(2016, 5, 1), "ALLERGY", "GENERAL", "Penicillin", null, null),
            TwinBriefingFact(LocalDate.of(2016, 6, 1), "DIAGNOSIS", "LEGS_FEET", "Broken leg, car accident", null, null),
            TwinBriefingFact(LocalDate.of(2026, 12, 1), "SYMPTOM", "GENERAL", "Cough", null, null),
        )

        val scoped = TwinBriefingPrompt.scoped(old + kept, TwinBriefingScope(), today)

        assertEquals(TwinBriefingPrompt.MAX_FACTS, scoped.size)
        assertTrue(scoped.map { it.text }.containsAll(kept.map { it.text }))
        // The three that went are the oldest colds.
        assertEquals("Cold 4", scoped.first { it.type == "SYMPTOM" }.text)
        assertEquals(scoped.sortedBy { it.date }, scoped)
    }

    @Test
    fun `a fact is recent for a month, of this half-year for six, then older`() {
        assertEquals("recent", TwinBriefingPrompt.age(LocalDate.of(2026, 11, 20), today))
        assertEquals("this half-year", TwinBriefingPrompt.age(LocalDate.of(2026, 8, 1), today))
        assertEquals("older", TwinBriefingPrompt.age(LocalDate.of(2019, 3, 1), today))
        val system = TwinBriefingPrompt.system(OutputLanguage.EN)
        assertTrue(system.contains("older facts: tell only what a doctor must know today"))
    }

    @Test
    fun `the model gets the scope and one line per fact, and never a name of the patient`() {
        val scope = TwinBriefingScope(region = "TEETH_MOUTH", tooth = 46)
        val user = TwinBriefingPrompt.user(TwinBriefingPrompt.scoped(facts, scope), scope, today)

        assertTrue(user.startsWith("Scope: tooth 46 (FDI numbering)."))
        assertTrue(user.contains("2026-12-08 | recent | DIAGNOSIS | TEETH_MOUTH | tooth 46 | Caries | confirmed by Dr. A"))
        assertFalse(user.contains("Hypertension"))
        assertTrue(TwinBriefingPrompt.user(facts, TwinBriefingScope(), today).startsWith("Scope: the whole patient.\nToday: 2026-12-12"))
        assertTrue(TwinBriefingPrompt.system(OutputLanguage.UZ).contains("Uzbek in Latin script"))
    }

    @Test
    fun `the facts are numbered for the story's steps`() {
        val user = TwinBriefingPrompt.user(TwinBriefingPrompt.scoped(facts, TwinBriefingScope()), TwinBriefingScope(), today)

        assertTrue(user.contains("1. | 2026-12-01 | recent | DIAGNOSIS | TEETH_MOUTH | Gingivitis"))
        assertTrue(user.contains("4. | 2026-12-08 | recent | DIAGNOSIS | TEETH_MOUTH | tooth 46 | Caries"))
        assertTrue(TwinBriefingPrompt.system(OutputLanguage.EN).contains("\"story\""))
    }

    @Test
    fun `a step names the entries of its facts, each fact at the first step that tells it`() {
        val keyed = facts.mapIndexed { i, f -> f.copy(key = "fact-$i") }
        val told = listOf(
            " Gingivitis was found first. " to listOf(1, 2),
            "" to listOf(3),
            "Then a filling." to listOf(2, 3, 9, 0),
            "Nothing else is open." to emptyList(),
        )

        val steps = TwinBriefingPrompt.steps(told, keyed)

        assertEquals(
            listOf(
                TwinBriefingStep("Gingivitis was found first.", listOf("fact-0", "fact-1")),
                TwinBriefingStep("Then a filling.", listOf("fact-2")),
                TwinBriefingStep("Nothing else is open."),
            ),
            steps,
        )
    }

    @Test
    fun `a question goes with the facts, the earlier answers and today, and an answer names its sources`() {
        val keyed = facts.mapIndexed { i, f -> f.copy(key = "fact-${i + 1}") }
        val user = TwinBriefingPrompt.askUser(
            keyed,
            "  Which tooth was filled?  ",
            (1..6).map { "Question $it" to "Answer $it" },
            today,
        )

        assertTrue(user.startsWith("Today: 2026-12-12\nConfirmed facts:\n1. | 2026-12-08 | recent | DIAGNOSIS"))
        assertTrue(user.endsWith("Question: Which tooth was filled?"))
        // Only the newest earlier questions go along.
        assertFalse(user.contains("Question 2"))
        assertTrue(user.contains("Doctor: Question 3\nYou: Answer 3"))
        assertEquals(listOf("fact-3", "fact-1"), TwinBriefingPrompt.sources(listOf(3, 1, 3, 99), keyed))
        assertTrue(TwinBriefingPrompt.askSystem(OutputLanguage.RU).contains("\"answer\""))
    }

    @Test
    fun `fact numbers left in the words are not spoken`() {
        val steps = TwinBriefingPrompt.steps(
            listOf("Losartan 50 mg [4]. Qon bosimi 145/90 [5, 6]." to listOf(1), "[17, 18]" to listOf(1)),
            emptyList(),
        )

        assertEquals(listOf("Losartan 50 mg. Qon bosimi 145/90."), steps.map { it.text })
    }
}
