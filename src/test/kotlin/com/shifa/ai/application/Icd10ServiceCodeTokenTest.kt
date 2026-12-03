package com.shifa.ai.application

import com.shifa.ai.infrastructure.Icd10CodeRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

/** UIT B56: the code token keeps its dot, so "K04.5" can match the K04.5 row exactly. */
class Icd10ServiceCodeTokenTest {
    private val service = Icd10Service(mock(Icd10CodeRepository::class.java))

    @Test
    fun `code token is the first typed token with its dots`() {
        assertEquals("k04.5", service.codeToken(" K04.5 pulpitis"))
        assertEquals("k04", service.codeToken("K04."))
        assertEquals("headache", service.codeToken("- headache"))
        assertEquals("", service.codeToken("§ ·"))
    }
}
