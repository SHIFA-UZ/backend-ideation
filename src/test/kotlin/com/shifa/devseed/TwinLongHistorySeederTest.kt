package com.shifa.devseed

import com.shifa.ai.domain.TwinBriefingPrompt
import com.shifa.appointments.domain.PatientVisitFact.FactType
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TwinLongHistorySeederTest {
    private val today = LocalDate.of(2026, 12, 12)
    private val history = TwinLongHistorySeeder.HISTORY

    @Test
    fun `the history spans ten years, oldest first, and ends with a visit still booked`() {
        val days = history.map { it.day(today) }

        assertEquals(days.sorted(), days)
        assertEquals(today.minusYears(10), days.first())
        assertTrue(days.last().isAfter(today))
        assertTrue(history.last().facts.isEmpty())
        assertTrue(history.dropLast(1).all { it.facts.isNotEmpty() })
    }

    @Test
    fun `every twin demo specialist sees the patient, and every age of the briefing has facts`() {
        assertEquals((4..15).toSet(), history.map { it.doctor }.toSet())
        val ages = history.filter { it.facts.isNotEmpty() }.groupBy { TwinBriefingPrompt.age(it.day(today), today) }
        assertEquals(setOf("recent", "this half-year", "older"), ages.keys)
        assertTrue(history.flatMap { it.facts }.any { it.type == FactType.ALLERGY })
        assertTrue(history.flatMap { it.facts }.count { it.type == FactType.CURRENT_MEDICATION } >= 5)
    }
}
