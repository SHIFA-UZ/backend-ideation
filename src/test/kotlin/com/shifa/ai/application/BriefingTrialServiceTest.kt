package com.shifa.ai.application

import com.shifa.ai.domain.BriefingTrialBriefing
import com.shifa.ai.domain.BriefingTrialCase
import com.shifa.ai.domain.BriefingTrialScore
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingStep
import com.shifa.ai.infrastructure.LlmProviderConfig
import com.shifa.patients.application.PatientProfiles
import java.time.ZoneId
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class BriefingTrialServiceTest {

    private val zone = ZoneId.of("Asia/Tashkent")
    private val uz = OutputLanguage.UZ
    private val case = BriefingTrialCase(id = 5, patientId = 50, language = uz)
    private val kept = mutableListOf<BriefingTrialBriefing>()
    private val scores = mutableListOf<BriefingTrialScore>()
    private val store: BriefingTrialStore = mock(BriefingTrialStore::class.java).also { store ->
        `when`(store.case(5)).thenReturn(case)
        `when`(store.cases()).thenReturn(listOf(case))
        `when`(store.briefingsOf(5)).thenAnswer { kept.toList() }
        `when`(store.briefings()).thenAnswer { kept.toList() }
        `when`(store.scoresOf(9)).thenAnswer { scores.filter { it.doctorId == 9L } }
        `when`(store.scores()).thenAnswer { scores.toList() }
    }
    private val twinBriefings: TwinBriefingService = mock(TwinBriefingService::class.java)
    private val patients: PatientProfiles = mock(PatientProfiles::class.java).also {
        `when`(it.findById(50)).thenReturn(Optional.empty())
    }
    private val registry: LlmProviderRegistry = mock(LlmProviderRegistry::class.java).also {
        `when`(it.get("gemini")).thenReturn(provider("gemini"))
        `when`(it.get("medgemma")).thenReturn(provider("medgemma"))
    }
    private val props = AiRoutingProperties().apply { briefingTrial.providers = mutableListOf("gemini", "medgemma", "absent") }
    private val classToTest = BriefingTrialService(store, twinBriefings, patients, registry, props)

    private fun provider(id: String) = LlmProviderConfig(id = id, baseUrl = "https://example.test/v1", apiKey = "k", chatModel = "m")

    private fun written(text: String, model: String) = TwinBriefingService.ProviderBriefing(
        TwinBriefingService.Briefing(text, 3, listOf(TwinBriefingStep(text))), emptyList(), model, 1200,
    )

    // The store is a mock: what the service keeps is put where the next read finds it, with an id as the table gives.
    private fun keepWhatIsWritten(vararg providers: String) {
        providers.forEachIndexed { index, provider ->
            `when`(twinBriefings.briefBy(provider, 50, 9, zone, uz)).thenAnswer {
                written("from $provider", "$provider-x").also {
                    kept += BriefingTrialBriefing(100L + index, 5, provider, it.model, it.briefing.text, 3, it.durationMs)
                }
            }
        }
    }

    @Test
    fun `a case opened for the first time is briefed by every provider that is set up`() {
        keepWhatIsWritten("gemini", "medgemma")

        val opened = classToTest.open(5, doctorId = 9, zone = zone)

        assertEquals(2, opened.expected)
        assertEquals(listOf("A", "B"), opened.briefings.map { it.label })
        assertEquals(setOf("from gemini", "from medgemma"), opened.briefings.map { it.text }.toSet())
        assertTrue(opened.briefings.all { it.score == null })
        verify(twinBriefings, never()).briefBy("absent", 50, 9, zone, uz)
    }

    @Test
    fun `a briefing that exists is not written again`() {
        kept += BriefingTrialBriefing(1, 5, "gemini", "gemini-x", "kept", 3, 900)
        kept += BriefingTrialBriefing(2, 5, "medgemma", "medgemma2", "kept too", 3, 4000)

        val opened = classToTest.open(5, doctorId = 9, zone = zone)

        assertEquals(2, opened.briefings.size)
        verify(twinBriefings, never()).briefBy("gemini", 50, 9, zone, uz)
        verify(twinBriefings, never()).briefBy("medgemma", 50, 9, zone, uz)
    }

    @Test
    fun `a model that cannot be reached leaves one briefing and says two were expected`() {
        keepWhatIsWritten("gemini")
        `when`(twinBriefings.briefBy("medgemma", 50, 9, zone, uz)).thenReturn(null)

        val opened = classToTest.open(5, doctorId = 9, zone = zone)

        assertEquals(1, opened.briefings.size)
        assertEquals(2, opened.expected)
    }

    @Test
    fun `the doctor's own score comes back with the briefing`() {
        kept += BriefingTrialBriefing(1, 5, "gemini", "gemini-x", "kept", 3, 900)
        scores += BriefingTrialScore(briefingId = 1, doctorId = 9, score = 8, comment = "clear")

        val opened = classToTest.open(5, doctorId = 9, zone = zone)

        assertEquals(8, opened.briefings.single().score)
        assertEquals("clear", opened.briefings.single().comment)
        assertEquals(1, classToTest.cases(9).single().scored)
    }

    @Test
    fun `the results name the models and average their scores`() {
        kept += BriefingTrialBriefing(1, 5, "gemini", "gemini-x", "a", 3, 900)
        kept += BriefingTrialBriefing(2, 5, "medgemma", "medgemma2", "b", 3, 4000)
        scores += BriefingTrialScore(briefingId = 1, doctorId = 9, score = 8)
        scores += BriefingTrialScore(briefingId = 1, doctorId = 10, score = 6)
        scores += BriefingTrialScore(briefingId = 2, doctorId = 9, score = 5)

        val results = classToTest.results()

        assertEquals(7.0, results.models.single { it.provider == "gemini" }.average)
        assertEquals(5.0, results.models.single { it.provider == "medgemma" }.average)
        assertEquals(3, results.rows.size)
        assertEquals(setOf("UZ"), results.byLanguage.keys)
    }

    @Test
    fun `a model nobody scored has no average`() {
        kept += BriefingTrialBriefing(1, 5, "gemini", "gemini-x", "a", 3, 900)
        assertNull(classToTest.results().models.single().average)
    }

    @Test
    fun `a score is passed on to the store`() {
        classToTest.score(briefingId = 1, doctorId = 9, score = 7, comment = "ok")
        verify(store).score(1, 9, 7, "ok")
    }
}
