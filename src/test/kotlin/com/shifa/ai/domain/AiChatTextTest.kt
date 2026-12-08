package com.shifa.ai.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AiChatTextTest {
    @Test
    fun `a short question is its own title, on one line`() {
        assertEquals("What is on today?", AiChatText.title("  What is\n on   today? "))
    }

    @Test
    fun `a long question is cut at a word and marked`() {
        val question = "Please show me every appointment of this week and tell me which patients still have to confirm their visit"
        val title = AiChatText.title(question)
        assertTrue(title.length <= AiChatText.TITLE_CHARS + 1, title)
        assertTrue(title.endsWith("…"), title)
        assertTrue(question.startsWith(title.dropLast(1)), title)
        assertEquals(' ', question[title.length - 1], "the cut is at a space")
    }

    @Test
    fun `text without a space near the end is cut hard`() {
        val word = "a".repeat(300)
        assertEquals("a".repeat(AiChatText.PREVIEW_CHARS) + "…", AiChatText.preview(word))
    }
}
