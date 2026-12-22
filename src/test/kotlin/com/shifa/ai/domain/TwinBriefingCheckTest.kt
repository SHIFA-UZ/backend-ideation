package com.shifa.ai.domain

import com.shifa.ai.domain.TwinBriefingCheck.Told
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TwinBriefingCheckTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun fact(date: String, type: String, text: String, region: String = "HEART_CIRCULATION") =
        TwinBriefingFact(LocalDate.parse(date), type, region, text, null, "Dr. A")

    private val facts = listOf(
        fact("2020-03-01", "ALLERGY", "Allergy to penicillin", "GENERAL"),
        fact("2021-05-10", "DIAGNOSIS", "Arterial hypertension, stage 2"),
        fact("2023-06-22", "MEDICATION", "Lisinopril 10 mg every morning, long term"),
        fact("2023-08-19", "SYMPTOM", "Blood pressure 145/90, a dry cough has appeared"),
        fact("2023-08-19", "MEDICATION", "Losartan 50 mg once daily in place of lisinopril"),
        fact("2024-02-02", "MEDICATION", "Metformin 500 mg twice daily, long term", "GENERAL"),
        fact("2026-12-10", "MEDICATION", "Amoxicillin 500 mg 3 times a day for 7 days", "LUNGS_AIRWAYS"),
    )

    @Test
    fun `a briefing that tells every allergy, medicine taken now and lasting illness has nothing untold`() {
        val told = listOf(
            Told("She is allergic to penicillin and takes losartan 50 milligrams and metformin.", listOf(1, 5)),
            Told("High blood pressure has been known since 2021.", listOf(2)),
        )

        // Metformin is told by its name although its number is not listed.
        assertTrue(TwinBriefingCheck.briefing(facts, told, today).none)
    }

    @Test
    fun `what must be told and is not is named, a finished course is not asked for`() {
        val told = listOf(Told("She takes losartan. In December she was given amoxicillin.", listOf(5, 7)))

        val problems = TwinBriefingCheck.briefing(facts, told, today)

        assertEquals(listOf(1, 6, 2), problems.untold.map { it.number })
        val correction = TwinBriefingCheck.correction(problems)
        assertTrue(correction.contains("[1] Allergy to penicillin; [6] Metformin 500 mg twice daily, long term; [2] Arterial hypertension"))
    }

    @Test
    fun `a reason for a replaced medicine that the record does not give is found, in each language`() {
        listOf(
            "Lisinopril was replaced by losartan because of a dry cough.",
            "Quruq yoʻtal sababli lizinopril losartanga almashtirildi.",
            "Лизиноприл заменён на лозартан, так как появился сухой кашель.",
        ).forEach { say ->
            val problems = TwinBriefingCheck.briefing(facts, listOf(Told(say, listOf(1, 2, 4, 5, 6))), today)

            assertEquals(listOf(5), problems.unfoundedReasons.map { it.number }, say)
            assertTrue(TwinBriefingCheck.correction(problems).contains("the record does not give the reason"))
        }
    }

    @Test
    fun `telling what was noted that day without a word of cause is right, and so is a reason the doctor wrote`() {
        val plain = listOf(Told("Lisinopril was replaced by losartan. A dry cough was noted that day.", listOf(1, 2, 4, 5, 6)))
        assertTrue(TwinBriefingCheck.briefing(facts, plain, today).none)

        val written = "Losartan 50 mg once daily in place of lisinopril because of the cough"
        val reasoned = facts.map { if (it.text.startsWith("Losartan")) it.copy(text = written) else it }
        val because = listOf(Told("Lisinopril was replaced by losartan because of a cough.", listOf(1, 2, 4, 5, 6)))
        assertTrue(TwinBriefingCheck.briefing(reasoned, because, today).unfoundedReasons.isEmpty())

        // A word of cause in a step that does not tell the change is no concern of this check.
        val elsewhere = listOf(Told("She was given amoxicillin because of pneumonia.", listOf(7)), Told("Losartan replaced lisinopril.", listOf(5)))
        assertFalse(TwinBriefingCheck.briefing(facts, elsewhere, today).unfoundedReasons.isNotEmpty())
    }
}
