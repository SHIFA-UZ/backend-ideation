package com.shifa.shared.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

/** UIT B101: the account lookups get their own per-IP limit on top of the auth one; sign-in keeps the auth limit. */
class RateLimitFilterLookupTest {

    private val filter = RateLimitFilter(authLimitPerMin = 10, generalLimitPerMin = 200, lookupLimitPerMin = 6, trustedProxyHops = 0)

    private fun statuses(path: String, ip: String, times: Int): List<Int> = (1..times).map {
        val request = MockHttpServletRequest("POST", path).apply { remoteAddr = ip }
        MockHttpServletResponse().also { filter.doFilter(request, it, MockFilterChain()) }.status
    }

    @Test
    fun `check-identifier is refused after 6 a minute, sign-in after 10`() {
        assertEquals(List(6) { 200 } + 429, statuses("/api/auth/check-identifier", "203.0.113.1", 7))
        assertEquals(List(10) { 200 } + 429, statuses("/api/auth/login", "203.0.113.2", 11))
    }

    @Test
    fun `the lookups share one budget per client, other clients keep theirs`() {
        statuses("/api/auth/check-existing-doctor", "203.0.113.3", 3)
        statuses("/api/auth/check-existing-patient", "203.0.113.3", 3)
        assertEquals(listOf(429), statuses("/api/auth/check-identifier", "203.0.113.3", 1))
        assertEquals(listOf(200), statuses("/api/auth/check-identifier", "203.0.113.4", 1))
    }
}
