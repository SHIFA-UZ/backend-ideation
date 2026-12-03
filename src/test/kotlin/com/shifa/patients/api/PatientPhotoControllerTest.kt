package com.shifa.patients.api

import com.shifa.auth.domain.User
import com.shifa.patients.application.CurrentPatientResolver
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.config.AppProperties
import com.shifa.shared.security.FileUrlSigner
import com.shifa.shared.security.PatientPrincipal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.core.authority.SimpleGrantedAuthority

/** The photo upload finds the patient the way every other `/me` route does (UIT B17). */
class PatientPhotoControllerTest {

    private val props = AppProperties().apply { publicBaseUrl = "https://api.shifa.uz"; storageRoot = "/tmp" }

    @Test
    fun `a patient without a phone, linked by user id, can upload a photo`() {
        val user = User(id = 3, passwordHash = "x", email = "e@shifa.dev")
        val principal = PatientPrincipal(user, listOf(SimpleGrantedAuthority("ROLE_PATIENT")))
        val profile = PatientProfile(id = 7L, fullName = "Franco")
        val resolver = mock(CurrentPatientResolver::class.java).also { `when`(it.resolve(principal)).thenReturn(profile) }
        val controller = PatientPhotoController(
            mock(com.shifa.patients.application.PatientProfiles::class.java),
            FileUrlSigner("a_really_long_random_64+_char_secret_development_only_xxxxxxxx", Clock.fixed(Instant.parse("2026-10-28T12:00:00Z"), ZoneOffset.UTC)),
            com.shifa.shared.UploadGuard(props),
            mock(com.shifa.shared.storage.FileStorage::class.java),
            com.shifa.shared.PublicUrls(props),
            resolver,
        )
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)

        val resp = controller.upload(principal, MockMultipartFile("file", "me.png", "image/png", png))

        assertEquals("patients/franco-7.png", profile.photoUrl)
        assertTrue(resp.photoUrl.startsWith("https://api.shifa.uz/"))
    }
}
