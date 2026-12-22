package com.shifa.ai.application

import com.shifa.ai.domain.LlmRequest
import com.shifa.ai.domain.LlmResponse
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingKind
import com.shifa.ai.domain.TwinBriefingRecord
import com.shifa.ai.domain.TwinBriefingScope
import com.shifa.ai.domain.TwinReported
import com.shifa.appointments.application.Appointments
import com.shifa.patients.application.PatientProfiles
import com.shifa.patients.application.PatientTwinService
import com.shifa.patients.domain.PatientProfile
import com.shifa.patients.domain.PatientTwin
import com.shifa.patients.domain.TwinEntry
import com.shifa.patients.domain.TwinEntryKind
import java.time.LocalDate
import java.time.ZoneId
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class TwinBriefingServiceTest {
    private val zone = ZoneId.of("Asia/Tashkent")
    private val today: LocalDate = LocalDate.now(zone)
    private val me = 9L
    private val asker = TwinBriefingService.Asker(me, trainingAllowed = true)

    private fun entry(
        id: Int,
        daysAgo: Long,
        type: String,
        title: String,
        doctorId: Long = 4,
        kind: TwinEntryKind = TwinEntryKind.FACT,
        region: String = "HEART_CIRCULATION",
    ) =
        TwinEntry(
            key = if (kind == TwinEntryKind.DOCUMENT) "document-$id" else "fact-$id",
            kind = kind,
            region = region,
            type = type,
            title = title,
            quote = null,
            tooth = null,
            at = today.minusDays(daysAgo).atTime(10, 0).atZone(zone).toInstant(),
            doctorId = doctorId,
            doctorName = "Dr. $doctorId",
            appointmentId = null,
            documentId = null,
        )

    // Oldest first, as the service numbers them: 1 allergy, 2 hypertension, 3 lisinopril, 4 cough, 5 losartan, 6 metformin, 7 tooth.
    private val entries = listOf(
        entry(1, 2000, "ALLERGY", "Allergy to penicillin", region = "GENERAL"),
        entry(2, 1500, "DIAGNOSIS", "Arterial hypertension, stage 2", doctorId = me),
        entry(3, 900, "MEDICATION", "Lisinopril 10 mg every morning, long term", doctorId = me),
        entry(4, 60, "SYMPTOM", "A dry cough has appeared"),
        entry(5, 60, "MEDICATION", "Losartan 50 mg once daily in place of lisinopril"),
        entry(6, 40, "MEDICATION", "Metformin 500 mg twice daily, long term", region = "GENERAL"),
        entry(7, 10, "DIAGNOSIS", "Caries", region = "TEETH_MOUTH"),
        entry(8, 20, "LAB", "Blood test", kind = TwinEntryKind.DOCUMENT, region = "GENERAL"),
    )

    private val twins: PatientTwinService = mock(PatientTwinService::class.java).also {
        `when`(it.twin(50, me)).thenAnswer { PatientTwin(50, emptyList(), emptyList(), entries.sortedByDescending { e -> e.at }) }
    }
    private val profile: PatientProfile = mock(PatientProfile::class.java).also {
        `when`(it.allergies).thenReturn("Sulfonamides")
        `when`(it.chronicDisease).thenReturn("yo'q")
    }
    private val patients: PatientProfiles = mock(PatientProfiles::class.java).also {
        `when`(it.findById(50)).thenReturn(Optional.of(profile))
    }
    private val appointments: Appointments = mock(Appointments::class.java)

    private val asked = mutableListOf<LlmRequest>()
    private val answers = ArrayDeque<String>()
    private val llm: LlmGateway = mock(LlmGateway::class.java) { call ->
        asked += call.getArgument<LlmRequest>(0)
        LlmResponse(answers.removeFirst(), emptyList(), "stop", 10, 10, "gemini", "gemini-test", 1200)
    }

    private val keptRecords = mutableListOf<TwinBriefingRecord>()
    private var reusable: TwinBriefingRecord? = null
    private val store: TwinBriefingStore = mock(TwinBriefingStore::class.java) { call ->
        when (call.method.name) {
            "keep" -> 77L.also { keptRecords += call.getArgument<TwinBriefingRecord>(0) }
            "kept" -> reusable
            "isTrialPatient" -> true
            else -> null
        }
    }

    private val classToTest = TwinBriefingService(twins, patients, appointments, llm, store)

    private fun story(vararg steps: Pair<String, List<Int>>) =
        steps.joinToString(",", "{\"story\":[", "]}") { (say, facts) -> "{\"say\":\"$say\",\"facts\":$facts}" }

    private fun LlmRequest.user(): String = messages.last { it["role"] == "user" }["content"] as String

    @Test
    fun `a whole-patient briefing is written from sorted facts, kept, and marks what no doctor confirmed`() {
        answers += story(
            "Penicillin allergy; she takes losartan and metformin. Her profile also names sulfonamides." to listOf(1, 5, 6, 9),
            "High blood pressure since years. A blood test is on file." to listOf(2, 8),
        )

        val briefing = classToTest.brief(50, asker, zone, TwinBriefingScope(), OutputLanguage.EN)

        val user = asked.single().user()
        assertTrue(user.contains("MEDICINES TAKEN NOW\n[5] Losartan"))
        assertTrue(user.contains("WRITTEN IN THE PATIENT'S PROFILE, NOT CONFIRMED BY A DOCTOR\n[9] Sulfonamides"))
        assertTrue(user.contains("DOCUMENTS ON FILE, KNOWN ONLY BY TITLE AND DATE\n[8] Blood test | LAB"))
        // "yo'q" in the profile says nothing, so it is not passed on as an illness.
        assertFalse(user.contains("yo'q"))
        assertEquals(listOf("fact-1", "fact-5", "fact-6"), briefing.steps[0].entries)
        assertEquals(listOf(TwinReported("ALLERGY", "Sulfonamides")), briefing.steps[0].reported)
        assertEquals(listOf("fact-2", "document-8"), briefing.steps[1].entries)
        assertEquals(77L, briefing.id)
        assertEquals(7, briefing.factCount)
        assertTrue(briefing.untold.isEmpty())
        val record = keptRecords.single()
        assertEquals(TwinBriefingKind.BRIEFING, record.kind)
        assertEquals(user, record.input)
        assertEquals("gemini-test", record.model)
        assertTrue(record.trialPatient && record.trainingAllowed && !record.retried)
        assertNull(record.review)
    }

    @Test
    fun `a briefing that leaves out a medicine or guesses a reason is sent back once, and the better one is taken`() {
        answers += story("Penicillin allergy. Lisinopril was replaced by losartan because of a dry cough." to listOf(1, 2, 4, 5))
        answers += story("Penicillin allergy; losartan and metformin. Losartan replaced lisinopril; a dry cough was noted that day." to listOf(1, 2, 4, 5, 6))

        val briefing = classToTest.brief(50, asker, zone, TwinBriefingScope(), OutputLanguage.EN)

        assertEquals(2, asked.size)
        val correction = asked[1].user()
        assertTrue(correction.contains("[6] Metformin 500 mg twice daily, long term"))
        assertTrue(correction.contains("the record does not give the reason"))
        assertTrue(briefing.text.contains("was noted that day"))
        assertTrue(briefing.untold.isEmpty())
        assertTrue(keptRecords.single().retried)
    }

    @Test
    fun `what a second try still leaves out is handed to the app`() {
        repeat(2) { answers += story("Penicillin allergy, losartan." to listOf(1, 2, 5)) }

        val briefing = classToTest.brief(50, asker, zone, TwinBriefingScope(), OutputLanguage.EN)

        assertEquals(listOf("fact-6"), briefing.untold)
        assertEquals(1, keptRecords.single().untoldCount)
    }

    @Test
    fun `a place in the body starts with the whole patient's allergies and medicines and is not sent back`() {
        answers += story("Caries was found." to listOf(7))

        val briefing = classToTest.brief(50, asker, zone, TwinBriefingScope(region = "TEETH_MOUTH"), OutputLanguage.EN)

        val user = asked.single().user()
        assertTrue(user.contains("ABOUT THE WHOLE PATIENT\n\nALLERGIES\n[1] Allergy to penicillin"))
        assertTrue(user.contains("CONFIRMED FACTS OF THIS SCOPE, oldest first\n[7] |"))
        assertEquals(listOf("fact-7"), briefing.steps.single().entries)
        assertEquals(1, briefing.factCount)
        assertEquals("TEETH_MOUTH", keptRecords.single().region)
    }

    @Test
    fun `the same request on the same day is answered from what was kept, unless the doctor corrected it`() {
        answers += story("Penicillin allergy; losartan and metformin; hypertension." to listOf(1, 2, 5, 6))
        classToTest.brief(50, asker, zone, TwinBriefingScope(), OutputLanguage.EN)
        reusable = keptRecords.single()

        val again = classToTest.brief(50, asker, zone, TwinBriefingScope(), OutputLanguage.EN)

        assertEquals(1, asked.size)
        assertEquals("Penicillin allergy; losartan and metformin; hypertension.", again.text)
        assertEquals(listOf("fact-1", "fact-2", "fact-5", "fact-6"), again.steps.single().entries)
    }

    @Test
    fun `what is new counts from the doctor's own last confirmation and tells only what came after`() {
        answers += story("You last saw her years ago. Since then losartan replaced lisinopril." to listOf(4, 5))

        val changes = classToTest.changes(50, asker, zone, OutputLanguage.EN)

        assertEquals(today.minusDays(900), changes.since)
        val user = asked.single().user()
        assertTrue(user.contains("The doctor last saw the patient on: ${today.minusDays(900)}"))
        assertTrue(user.substringAfter("NEW SINCE THEN").contains("[5] Losartan"))
        assertFalse(user.substringAfter("NEW SINCE THEN").contains("Arterial hypertension"))
        assertEquals(5, changes.factCount)
        assertEquals(TwinBriefingKind.CHANGES, keptRecords.single().kind)
    }

    @Test
    fun `a doctor who never saw the patient, or with nothing new, gets no story and no model is asked`() {
        `when`(twins.twin(50, 123)).thenAnswer { PatientTwin(50, emptyList(), emptyList(), entries) }
        val stranger = classToTest.changes(50, TwinBriefingService.Asker(123), zone, OutputLanguage.EN)
        val older = entries.filter { it.kind == TwinEntryKind.FACT && it.key != "fact-7" }
        `when`(twins.twin(50, 4)).thenAnswer { PatientTwin(50, emptyList(), emptyList(), older) }
        val nothingNew = classToTest.changes(50, TwinBriefingService.Asker(4), zone, OutputLanguage.EN)

        assertTrue(asked.isEmpty())
        assertNull(stranger.since)
        assertEquals(today.minusDays(40), nothingNew.since)
        assertTrue(nothingNew.steps.isEmpty())
    }

    @Test
    fun `an answer goes by what is taken now, is kept with its question, and a guessed reason is sent back`() {
        answers += "{\"answer\":\"Losartan, because of a cough.\",\"facts\":[5]}"
        answers += "{\"answer\":\"She takes losartan and metformin [5, 6].\",\"facts\":[5,6,9]}"

        val answer = classToTest.answer(50, asker, zone, OutputLanguage.EN, " What does she take? ", emptyList())

        assertEquals(2, asked.size)
        assertTrue(asked.first().user().contains("KNOWN OF THE PATIENT TODAY\n\nALLERGIES"))
        assertEquals("She takes losartan and metformin.", answer.text)
        assertEquals(listOf("fact-5", "fact-6"), answer.entries)
        assertEquals(listOf(TwinReported("ALLERGY", "Sulfonamides")), answer.reported)
        assertEquals(77L, answer.id)
        val record = keptRecords.single()
        assertEquals("What does she take?", record.question)
        assertEquals(TwinBriefingKind.ANSWER, record.kind)
        assertNull(record.review)
    }
}
