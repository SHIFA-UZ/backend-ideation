package com.shifa.ai.application


import com.shifa.shared.config.OpenAiProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TranscriptionServiceLanguageParamTest {

    private fun service(sendLang: Boolean = true): TranscriptionService {
        val props = OpenAiProperties().apply {
            apiKey = "test-key"
            projectId = "test-project"
            model = "gpt-4o-mini"
            transcriptionSendLanguageParam = sendLang
        }
        return TranscriptionService(props)
    }

    @Test
    fun `gpt-4o-transcribe sends en and ru only`() {
        val svc = service()
        assertEquals("en", svc.openAiLanguageParam("en", "gpt-4o-transcribe"))
        assertEquals("ru", svc.openAiLanguageParam("ru", "gpt-4o-transcribe"))
        assertNull(svc.openAiLanguageParam("uz", "gpt-4o-transcribe"))
    }

    @Test
    fun `whisper sends uz hint`() {
        val svc = service()
        assertEquals("uz", svc.openAiLanguageParam("uz", "whisper-1"))
    }

    @Test
    fun `gpt-4o skips language when send flag disabled`() {
        val svc = service(sendLang = false)
        assertNull(svc.openAiLanguageParam("en", "gpt-4o-transcribe"))
    }

    @Test
    fun `without a gemini client every recording stays on openai`() {
        org.junit.jupiter.api.Assertions.assertFalse(service().shouldUseGeminiStt())
    }

    @Test
    fun `gemini is the first choice for every recording and language`() {
        val gemini = org.mockito.Mockito.mock(com.shifa.ai.infrastructure.GeminiSpeechClient::class.java)
        org.mockito.Mockito.`when`(gemini.isAvailable()).thenReturn(true)
        org.mockito.Mockito.`when`(
            gemini.transcribe(
                org.mockito.ArgumentMatchers.any(java.io.File::class.java) ?: java.io.File("x"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.nullable(String::class.java),
            ),
        ).thenReturn(com.shifa.ai.infrastructure.GeminiSpeechClient.Transcription("Tishim og'riyapti", "uz"))
        val svc = TranscriptionService(
            OpenAiProperties().apply {
                apiKey = "test-key"
                projectId = "test-project"
                model = "gpt-4o-mini"
            },
            gemini,
        )
        org.junit.jupiter.api.Assertions.assertTrue(svc.shouldUseGeminiStt())
        assertEquals("uz-UZ", svc.geminiLanguageCode("uz"))
        assertEquals("ru-RU", svc.geminiLanguageCode("ru"))
        assertEquals("en-US", svc.geminiLanguageCode("en"))
        assertNull(svc.geminiLanguageCode(null))

        val audio = java.nio.file.Files.createTempFile("visit", ".m4a")
        try {
            // A visit recording goes to Gemini too, and the result says who transcribed it.
            val scribe = svc.transcribe(audio, "ru", TranscriptionPurpose.SCRIBE_PIPELINE)
            assertEquals("Tishim og'riyapti", scribe.transcript)
            assertEquals("gemini", scribe.provider)
            org.mockito.Mockito.verify(gemini).transcribe(
                org.mockito.ArgumentMatchers.any(java.io.File::class.java) ?: java.io.File("x"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq("ru-RU"),
            )
        } finally {
            java.nio.file.Files.deleteIfExists(audio)
        }
    }

    @Test
    fun `silence comes back as an empty transcript, not a placeholder question`() {
        val gemini = org.mockito.Mockito.mock(com.shifa.ai.infrastructure.GeminiSpeechClient::class.java)
        org.mockito.Mockito.`when`(gemini.isAvailable()).thenReturn(true)
        org.mockito.Mockito.`when`(
            gemini.transcribe(
                org.mockito.ArgumentMatchers.any(java.io.File::class.java) ?: java.io.File("x"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.nullable(String::class.java),
            ),
        ).thenReturn(com.shifa.ai.infrastructure.GeminiSpeechClient.Transcription("  ", "uz"))
        val svc = TranscriptionService(
            OpenAiProperties().apply {
                apiKey = "test-key"
                projectId = "test-project"
                model = "gpt-4o-mini"
            },
            gemini,
        )
        val audio = java.nio.file.Files.createTempFile("silence", ".m4a")
        try {
            // UIT B104: the patient app sent "(No speech detected)" as the user's question.
            assertEquals("", svc.transcribe(audio, "uz", TranscriptionPurpose.VOICE_UPLOAD).transcript.trim())
        } finally {
            java.nio.file.Files.deleteIfExists(audio)
        }
    }
}
