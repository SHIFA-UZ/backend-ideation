package com.shifa.ai.application

import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.infrastructure.GeminiSpeechClient
import com.shifa.shared.config.OpenAiProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class TextToSpeechServiceTest {
    @Test
    fun `uzbek uses gemini when available`() {
        val gemini = mock(GeminiSpeechClient::class.java)
        `when`(gemini.isAvailable()).thenReturn(true)
        `when`(gemini.speak(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(GeminiSpeechClient.SpeechAudio(byteArrayOf(1, 2, 3), "audio/wav"))
        val svc = TextToSpeechService(
            OpenAiProperties().apply {
                apiKey = "sk"
                projectId = ""
                model = "gpt-4o-mini"
            },
            gemini,
        )
        val out = svc.speak("Salom doktor", OutputLanguage.UZ)
        assertEquals("audio/wav", out.contentType)
        assertEquals(3, out.audioBytes.size)
        verify(gemini).speak(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())
    }

    @Test
    fun `english and russian use gemini too, each with its own speaking style`() {
        val gemini = mock(GeminiSpeechClient::class.java)
        `when`(gemini.isAvailable()).thenReturn(true)
        `when`(gemini.speak(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(GeminiSpeechClient.SpeechAudio(byteArrayOf(1, 2), "audio/wav"))
        val svc = TextToSpeechService(
            OpenAiProperties().apply {
                apiKey = ""
                projectId = ""
                model = "gpt-4o-mini"
            },
            gemini,
        )
        assertEquals("audio/wav", svc.speak("Hello doctor", OutputLanguage.EN).contentType)
        assertEquals("audio/wav", svc.speak("Здравствуйте, доктор", OutputLanguage.RU).contentType)
        verify(gemini).speak("Hello doctor", svc.geminiStyle(OutputLanguage.EN))
        verify(gemini).speak("Здравствуйте, доктор", svc.geminiStyle(OutputLanguage.RU))
        org.junit.jupiter.api.Assertions.assertTrue(svc.geminiStyle(OutputLanguage.RU).contains("Russian"))
    }

    @Test
    fun `without gemini every language goes to openai`() {
        val gemini = mock(GeminiSpeechClient::class.java)
        `when`(gemini.isAvailable()).thenReturn(false)
        val svc = TextToSpeechService(
            OpenAiProperties().apply {
                apiKey = ""
                projectId = ""
                model = "gpt-4o-mini"
            },
            gemini,
        )
        // No OpenAI key in this test: reaching OpenAI shows as its "not configured" error.
        val ex = runCatching { svc.speak("Hello doctor", OutputLanguage.EN) }
        verify(gemini, never()).speak(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())
        org.junit.jupiter.api.Assertions.assertTrue(ex.exceptionOrNull() is IllegalStateException)
    }
}
