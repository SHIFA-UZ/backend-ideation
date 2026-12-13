package com.shifa.ai.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BriefingTrialRulesTest {

    private val briefings = listOf(11L, 12L)

    @Test
    fun `a doctor reads a case in the same order every time`() {
        val first = BriefingTrialRules.blindOrder(briefings, caseId = 7, doctorId = 3) { it }
        val again = BriefingTrialRules.blindOrder(briefings.reversed(), caseId = 7, doctorId = 3) { it }
        assertEquals(first, again)
        assertEquals(briefings.toSet(), first.toSet())
    }

    @Test
    fun `the first letter is not always the same model`() {
        val firsts = (1L..100L).map { case -> BriefingTrialRules.blindOrder(briefings, case, doctorId = 3) { it }.first() }
        // Near half and half: a letter must say nothing about the model.
        assertTrue(firsts.count { it == 11L } in 35..65, "first letters: ${firsts.count { it == 11L }} of 100")
    }

    @Test
    fun `two doctors do not share one order for every case`() {
        val one = (1L..100L).map { case -> BriefingTrialRules.blindOrder(briefings, case, doctorId = 3) { it } }
        val other = (1L..100L).map { case -> BriefingTrialRules.blindOrder(briefings, case, doctorId = 4) { it } }
        assertTrue(one.zip(other).count { (a, b) -> a != b } in 25..75)
    }

    @Test
    fun `one briefing is A`() {
        assertEquals(listOf(11L), BriefingTrialRules.blindOrder(listOf(11L), 1, 1) { it })
        assertEquals("A", BriefingTrialRules.label(0))
        assertEquals("B", BriefingTrialRules.label(1))
    }
}
