package com.shifa.ai.domain

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TwinBriefingDigestTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun fact(date: String, type: String, text: String, region: String = "HEART_CIRCULATION", tooth: Int? = null) =
        TwinBriefingFact(LocalDate.parse(date), type, region, text, tooth, "Dr. A")

    private fun medicines(vararg facts: TwinBriefingFact) =
        TwinBriefingDigest.medicines(facts.mapIndexed { i, f -> TwinBriefingDigest.Numbered(i + 1, f) }, today)

    private fun List<TwinBriefingDigest.Numbered>.numbers() = map { it.number }

    @Test
    fun `a replaced medicine is no longer taken, in each language`() {
        listOf(
            "Lisinopril 10 mg every morning, long term" to "Losartan 50 mg once daily in place of lisinopril",
            "Lizinopril 10 mg, ertalab 1 mahal, doimiy" to "Lizinopril oʻrniga losartan 50 mg, kuniga 1 mahal",
            "Лизиноприл 10 мг утром, постоянно" to "Вместо лизиноприла лозартан 50 мг 1 раз в день",
        ).forEach { (first, second) ->
            val taken = medicines(fact("2023-06-22", "MEDICATION", first), fact("2023-08-19", "MEDICATION", second))

            assertEquals(listOf(2), taken.now.numbers(), second)
        }
    }

    @Test
    fun `a new dose takes the place of the old one`() {
        val taken = medicines(
            fact("2023-05-29", "MEDICATION", "Metformin 500 mg twice daily with food, long term"),
            fact("2023-08-29", "MEDICATION", "Metformin 1000 mg twice daily"),
        )

        assertEquals(listOf(2), taken.now.numbers())
        assertTrue(taken.unclear.isEmpty())
    }

    @Test
    fun `an entry with several medicines stays when only one of them changes`() {
        val list = "Bisoprolol 5 mg in the morning, atorvastatin 20 mg and acetylsalicylic acid 75 mg in the evening"
        val taken = medicines(
            fact("2024-09-29", "MEDICATION", "Atorvastatin 20 mg in the evening, long term"),
            fact("2025-10-10", "CURRENT_MEDICATION", list),
            fact("2026-02-01", "MEDICATION", "Bisoprolol 10 mg in the morning, long term"),
        )

        assertEquals(listOf(2, 3), taken.now.numbers())
    }

    @Test
    fun `a finished course, a painkiller and an advice to drink are not medicines taken now`() {
        val taken = medicines(
            fact("2026-11-04", "MEDICATION", "Amoxicillin-clavulanate 875/125 mg twice daily for 7 days"),
            fact("2020-06-08", "MEDICATION", "Paracetamol 500 mg for fever up to four times daily"),
            fact("2020-07-08", "MEDICATION", "Oral rehydration solution, plenty of fluids"),
            fact("2019-02-26", "MEDICATION", "Fosfomitsin 3 g, bir marta"),
        )

        assertTrue(taken.now.isEmpty() && taken.whenNeeded.isEmpty() && taken.unclear.isEmpty())
    }

    @Test
    fun `an old medicine with no end is said to be unclear, one taken when needed has its own list`() {
        val taken = medicines(
            fact("2023-04-01", "MEDICATION", "Mometasone nasal spray once daily"),
            fact("2024-09-06", "MEDICATION", "Omeprazol 20 mg, zarur bo'lganda"),
            fact("2025-09-08", "MEDICATION", "Omeprazol 20 mg, zarur bo'lganda"),
        )

        assertEquals(listOf(1), taken.unclear.numbers())
        assertEquals(listOf(3), taken.whenNeeded.numbers())
        assertTrue(taken.now.isEmpty())
    }

    @Test
    fun `a stopped medicine is no longer taken`() {
        val taken = medicines(
            fact("2023-06-22", "MEDICATION", "Лизиноприл 10 мг утром, постоянно"),
            fact("2024-06-22", "MEDICATION", "Лизиноприл отменён"),
        )

        assertTrue(taken.now.isEmpty())
    }

    @Test
    fun `a stop noted as a treatment ends the medicine, in each language`() {
        listOf(
            "Lizinopril 20 mg, kuniga 1 mahal" to "Lizinopril yo'tal sababli to'xtatildi",
            "Lisinopril 20 mg once daily" to "Lisinopril stopped because of a dry cough, continue losartan",
            "Лизиноприл 20 мг 1 раз в день" to "Лизиноприл отменён из-за кашля",
            "Bisoprolol 2.5 mg once daily" to "Bisoprolol 2.5 mg stopped and losartan continued",
        ).forEach { (medicine, stop) ->
            val taken = medicines(
                fact("2026-06-01", "CURRENT_MEDICATION", "Losartan 50 mg once daily"),
                fact("2026-09-13", "CURRENT_MEDICATION", medicine),
                fact("2026-11-29", "THERAPY", stop),
            )

            assertEquals(listOf(1), taken.now.numbers(), stop)
        }
    }

    @Test
    fun `a stop that is denied, conditional, short or about something else ends no medicine`() {
        listOf(
            "Aspirin was not stopped",
            "Aspirin to'xtatilmadi",
            "Аспирин не отменять",
            "Aspirin to be stopped if the stomach hurts",
            "Aspirin stopped 5 days before the operation",
            "Aspirin vaqtincha to'xtatildi",
            "Bleeding stopped, aspirin again from tomorrow",
        ).forEach { words ->
            val taken = medicines(
                fact("2026-09-13", "CURRENT_MEDICATION", "Aspirin 75 mg once daily"),
                fact("2026-11-29", "THERAPY", words),
            )

            assertEquals(listOf(1), taken.now.numbers(), words)
        }
    }

    @Test
    fun `a stop on the day of a new dose leaves the new dose`() {
        val taken = medicines(
            fact("2026-06-01", "CURRENT_MEDICATION", "Metformin 500 mg twice daily"),
            fact("2026-11-29", "CURRENT_MEDICATION", "Metformin 1000 mg twice daily"),
            fact("2026-11-29", "THERAPY", "Metformin 500 mg stopped"),
        )

        assertEquals(listOf(2), taken.now.numbers())
    }

    @Test
    fun `lasting illnesses and big events are told apart from what is over`() {
        val digest = TwinBriefingDigest.of(
            listOf(
                fact("2016-01-13", "DIAGNOSIS", "Birlamchi gipotireoz, TTG 9,8 mIU/l", "ENDOCRINE"),
                fact("2018-01-31", "DIAGNOSIS", "Мигрень без ауры", "BRAIN_NERVES"),
                fact("2020-05-20", "DIAGNOSIS", "Перелом правой лучевой кости без смещения", "WRIST_HAND"),
                fact("2021-03-07", "DIAGNOSIS", "Sprain of the left ankle, no fracture on X-ray", "ANKLE_FOOT"),
                fact("2021-05-07", "THERAPY", "Laparoskopik xoletsistektomiya, asoratsiz", "LIVER"),
                fact("2022-05-07", "DIAGNOSIS", "Acute bronchitis", "LUNGS"),
                fact("2023-01-12", "DIAGNOSIS", "Chronic gingivitis, tartar", "TEETH_MOUTH"),
                fact("2026-03-07", "SYMPTOM", "TTG 2,4 mIU/l", "ENDOCRINE"),
            ),
            today,
        )

        assertEquals(listOf(1, 2), digest.lasting.numbers())
        assertEquals(listOf(3, 5), digest.bigEvents.numbers())
        assertEquals(listOf(4, 6), digest.older.numbers())
        assertEquals(listOf(8), digest.lastChecks.numbers())
    }

    @Test
    fun `the model reads headings, visits in one line and what became of a course`() {
        val lines = TwinBriefingDigest.lines(
            listOf(
                fact("2020-11-30", "ALLERGY", "Penicillin", "GENERAL"),
                fact("2026-12-19", "DIAGNOSIS", "Acute sinusitis", "EARS_NOSE_THROAT"),
                fact("2026-12-19", "MEDICATION", "Azithromycin 500 mg once daily for 3 days", "EARS_NOSE_THROAT"),
                fact("2026-12-20", "MEDICATION", "Ibuprofen 400 mg for 5 days", "TEETH_MOUTH", tooth = 37),
                fact("2026-08-01", "MEDICATION", "Ambroxol 30 mg for 7 days", "LUNGS"),
            ),
            today,
        )

        assertTrue(lines.startsWith("ALLERGIES\n[1] Penicillin | 2020-11-30 | Dr. A"))
        assertTrue(
            lines.contains(
                "2026-12-19 | Dr. A | EARS_NOSE_THROAT | found: [2] Acute sinusitis; " +
                    "medicine: [3] Azithromycin 500 mg once daily for 3 days (course runs until 2026-12-22)",
            ),
        )
        assertTrue(lines.contains("[4] Ibuprofen 400 mg for 5 days (tooth 37, course runs until 2026-12-25)"))
        assertTrue(lines.contains("[5] Ambroxol 30 mg for 7 days (course finished)"))
        assertFalse(lines.contains("MEDICINES TAKEN NOW"))
    }

    @Test
    fun `a replaced regular medicine keeps what was noted that day, also after a new dose`() {
        val lines = TwinBriefingDigest.lines(
            listOf(
                fact("2023-06-22", "MEDICATION", "Lisinopril 10 mg every morning, long term"),
                fact("2023-08-19", "SYMPTOM", "Blood pressure 145/90, a dry cough has appeared"),
                fact("2023-08-19", "SYMPTOM", "Pain in tooth 36", "TEETH_MOUTH"),
                fact("2023-08-19", "MEDICATION", "Losartan 50 mg once daily in place of lisinopril"),
                fact("2024-08-19", "MEDICATION", "Losartan 100 mg once daily"),
            ),
            today,
        )

        assertTrue(lines.contains("MEDICINES TAKEN NOW\n[5] Losartan 100 mg once daily | 2024-08-19 | Dr. A\n"))
        assertTrue(
            lines.contains(
                "REGULAR MEDICINES REPLACED, AND WHAT WAS NOTED THAT DAY\n" +
                    "[4] Losartan 50 mg once daily in place of lisinopril | 2023-08-19 | Dr. A | " +
                    "noted that day (the record does not say it was the reason): [2] Blood pressure 145/90, a dry cough has appeared",
            ),
        )
        assertFalse(lines.contains("tooth 36"))
    }

    @Test
    fun `a change of this half-year is told with its visit, a replaced course is not told`() {
        val digest = TwinBriefingDigest.of(
            listOf(
                fact("2020-01-10", "MEDICATION", "Amoxicillin 500 mg for 7 days"),
                fact("2020-01-12", "SYMPTOM", "Rash"),
                fact("2020-01-12", "MEDICATION", "Azithromycin 500 mg for 3 days instead of amoxicillin"),
                fact("2024-06-22", "MEDICATION", "Lisinopril 10 mg every morning, long term"),
                fact("2026-11-19", "SYMPTOM", "Dry cough"),
                fact("2026-11-19", "MEDICATION", "Losartan 50 mg once daily in place of lisinopril"),
            ),
            today,
        )

        assertTrue(digest.changes.isEmpty())
        assertEquals(listOf(5, 6), digest.halfYear.numbers())
    }

    @Test
    fun `a change whose own words give the reason is not said to lack one`() {
        val lines = TwinBriefingDigest.lines(
            listOf(
                fact("2023-06-22", "MEDICATION", "Lisinopril 10 mg every morning, long term"),
                fact("2023-08-19", "SYMPTOM", "A dry cough has appeared"),
                fact("2023-08-19", "MEDICATION", "Losartan 50 mg once daily in place of lisinopril because of the cough"),
            ),
            today,
        )

        assertTrue(lines.contains("because of the cough | 2023-08-19 | Dr. A | noted that day: [2] A dry cough has appeared"))
    }

    @Test
    fun `documents and the profile's words stand apart from the facts and are not sorted as facts`() {
        val facts = listOf(
            fact("2023-06-22", "ALLERGY", "Allergy to penicillin", "GENERAL"),
            fact("2026-11-02", "LAB", "Blood test", "GENERAL").copy(trust = TwinTrust.DOCUMENT, doctor = "Dr. B"),
            fact("2026-12-22", "ALLERGY", "Sulfonamides", "GENERAL").copy(trust = TwinTrust.PATIENT_REPORTED, doctor = null),
        )

        val digest = TwinBriefingDigest.of(facts, today)
        val lines = TwinBriefingDigest.lines(facts, today)

        assertEquals(listOf(1), digest.allergies.numbers())
        assertTrue(digest.lasting.isEmpty() && digest.recent.isEmpty())
        assertTrue(lines.contains("WRITTEN IN THE PATIENT'S PROFILE, NOT CONFIRMED BY A DOCTOR\n[3] Sulfonamides"))
        assertTrue(lines.contains("DOCUMENTS ON FILE, KNOWN ONLY BY TITLE AND DATE\n[2] Blood test | LAB | 2026-11-02 | added by Dr. B"))
        // What an answer goes by has no visits and no documents; a briefing of one place starts with what is true today.
        assertFalse(TwinBriefingDigest.overview(facts, today).contains("DOCUMENTS"))
        assertEquals("ALLERGIES\n[1] Allergy to penicillin | 2023-06-22 | Dr. A", TwinBriefingDigest.current(facts, today))
    }
}
