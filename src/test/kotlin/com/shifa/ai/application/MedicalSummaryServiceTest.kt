package com.shifa.ai.application

import com.shifa.shared.config.OpenAiProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MedicalSummaryServiceTest {
    private val service = MedicalSummaryService(OpenAiProperties())

    @Test
    fun `valid JSON is read field by field`() {
        val result = service.parseSummaryResponse(
            """{"subjective":"Tish og'riyapti","assessment":"46-tish chuqur kariyesi","plan":"Plomba","aiRecommendations":"","body":"Qisqa"}""",
        )

        assertEquals("Tish og'riyapti", result.subjective)
        assertEquals("46-tish chuqur kariyesi", result.assessment)
        assertEquals("Plomba", result.plan)
        assertNull(result.aiRecommendations)
        assertEquals("Qisqa", result.body)
    }

    @Test
    fun `an empty body stays empty instead of becoming the raw answer`() {
        val result = service.parseSummaryResponse(
            """{"subjective":"A","assessment":"","plan":"","aiRecommendations":"","body":""}""",
        )

        assertEquals("A", result.subjective)
        assertEquals("", result.body)
    }

    @Test
    fun `JSON cut off mid-string keeps the complete fields and drops the rest`() {
        val cutOff = """{
            "subjective": "Pastki o'ng tish uch kundan beri og'riyapti.",
            "assessment": "46-tish \"chuqur\" kariyesi.",
            "plan": "Plomba qo'yildi.",
            "aiRecommendations": "",
            "body": "Assalomu alaykum. Doktor, pastki o'ng tomonimdagi tishim uch kundan beri og'riyapti. Sovuq suv"""

        val result = service.parseSummaryResponse(cutOff)

        assertEquals("Pastki o'ng tish uch kundan beri og'riyapti.", result.subjective)
        assertEquals("46-tish \"chuqur\" kariyesi.", result.assessment)
        assertEquals("Plomba qo'yildi.", result.plan)
        assertNull(result.aiRecommendations)
        assertEquals("", result.body)
    }

    @Test
    fun `a broken answer never puts raw JSON into the note`() {
        val result = service.parseSummaryResponse("""{"subjective": "Tish og'riyapti", "assessment": "kariy""")
        val note = service.formatAsScribeNote(result, "transcript text")

        assertFalse(note.contains("{"))
        assertFalse(note.contains("\"subjective\""))
        assertTrue(note.startsWith("SUBJECTIVE:\nTish og'riyapti"))
        assertTrue(note.endsWith("TRANSCRIPT:\ntranscript text"))
    }

    @Test
    fun `plain prose is kept as the body`() {
        val result = service.parseSummaryResponse("Bemor tish og'rig'idan shikoyat qildi.")

        assertNull(result.subjective)
        assertEquals("Bemor tish og'rig'idan shikoyat qildi.", result.body)
    }

    @Test
    fun `a markdown fence around the JSON is ignored`() {
        val result = service.parseSummaryResponse("```json\n{\"subjective\":\"A\",\"body\":\"B\"}\n```")

        assertEquals("A", result.subjective)
        assertEquals("B", result.body)
    }

    @Test
    fun `one recording gives all four SOAP sections, in order`() {
        val result = service.parseSummaryResponse(
            """{"subjective":"Tish og'riyapti","objective":"46-tishda chuqur kariyes","assessment":"Pulpit","plan":"Plomba"}""",
        )
        val note = service.formatAsScribeNote(result, "transcript text")

        assertEquals("46-tishda chuqur kariyes", result.objective)
        assertEquals(
            "SUBJECTIVE:\nTish og'riyapti\n\nOBJECTIVE:\n46-tishda chuqur kariyes\n\n" +
                "ASSESSMENT:\nPulpit\n\nPLAN:\nPlomba\n\nTRANSCRIPT:\ntranscript text",
            note,
        )
    }

    @Test
    fun `the routed providers answer before the direct OpenAI request`() {
        val routed = org.mockito.Mockito.mock(ScribeLlm::class.java)
        org.mockito.Mockito.`when`(
            routed.complete(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(com.shifa.ai.domain.OutputLanguage::class.java)
                    ?: com.shifa.ai.domain.OutputLanguage.UZ,
                org.mockito.ArgumentMatchers.anyInt(),
            ),
        ).thenReturn(
            ScribeLlm.Answer(
                """{"subjective":"Bosh og'rig'i","objective":"","assessment":"","plan":"Dam olish"}""",
                "gemini-test",
            ),
        )

        // No OpenAI key is set: an answer here can only have come from the routed provider.
        val result = MedicalSummaryService(OpenAiProperties(), routed).summarize(
            MedicalSummaryService.ScribeSummaryRequest("Boshim og'riyapti", com.shifa.ai.domain.OutputLanguage.UZ),
        )

        assertEquals("Bosh og'rig'i", result.subjective)
        assertNull(result.objective)
        assertEquals("Dam olish", result.plan)
        // The note records the model that really wrote it.
        assertEquals("gemini-test", result.model)
    }
}
