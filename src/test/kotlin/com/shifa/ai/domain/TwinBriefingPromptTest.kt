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

    @Test
    fun `only the newest facts are kept when there are too many`() {
        val many = (1..TwinBriefingPrompt.MAX_FACTS + 5).map {
            TwinBriefingFact(LocalDate.of(2020, 1, 1).plusDays(it.toLong()), "SYMPTOM", "GENERAL", "Fact $it", null, null)
        }

        val scoped = TwinBriefingPrompt.scoped(many, TwinBriefingScope())

        assertEquals(TwinBriefingPrompt.MAX_FACTS, scoped.size)
        assertEquals("Fact 6", scoped.first().text)
    }

    @Test
    fun `the model gets the scope and one line per fact, and never a name of the patient`() {
        val scope = TwinBriefingScope(region = "TEETH_MOUTH", tooth = 46)
        val user = TwinBriefingPrompt.user(TwinBriefingPrompt.scoped(facts, scope), scope)

        assertTrue(user.startsWith("Scope: tooth 46 (FDI numbering)."))
        assertTrue(user.contains("2026-12-08 | DIAGNOSIS | TEETH_MOUTH | tooth 46 | Caries | confirmed by Dr. A"))
        assertFalse(user.contains("Hypertension"))
        assertTrue(TwinBriefingPrompt.user(facts, TwinBriefingScope()).startsWith("Scope: the whole patient."))
        assertTrue(TwinBriefingPrompt.system(OutputLanguage.UZ).contains("Uzbek in Latin script"))
    }
}
