package com.shifa.auth.api


import com.shifa.auth.application.EmailOtpService
import com.shifa.auth.application.SmsOtpService
import com.shifa.auth.application.UserActivityService
import com.shifa.auth.application.UserManagementService
import com.shifa.auth.application.UserRoles
import com.shifa.auth.application.UserSessions
import com.shifa.auth.application.Users
import com.shifa.auth.domain.EmailVerificationCode
import com.shifa.auth.domain.SmsVerificationCode
import com.shifa.auth.domain.Role
import com.shifa.auth.domain.User
import com.shifa.auth.domain.UserRole
import com.shifa.auth.domain.UserSession
import com.shifa.auth.infrastructure.FirebaseAuthService
import com.shifa.clinics.application.ClinicMemberships
import com.shifa.clinics.application.Clinics
import com.shifa.clinics.application.InvitationKeys
import com.shifa.doctors.application.DoctorProfiles
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.application.PatientProfiles
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.security.JwtService
import com.shifa.shared.security.PrincipalResolverService
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Optional
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.`when`
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.FilterType
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(
    controllers = [AuthController::class],
    excludeFilters = [
        ComponentScan.Filter(
            type = FilterType.ASSIGNABLE_TYPE,
            classes = [
                com.shifa.shared.security.AiRateLimitFilter::class,
                com.shifa.shared.security.JwtAuthFilter::class,
                com.shifa.shared.security.UserRateLimitFilter::class,
            ],
        )
    ]
)
@AutoConfigureMockMvc(addFilters = false)
@Import(com.shifa.shared.config.CacheConfig::class) // Boot 4's @WebMvcTest slice no longer brings a CacheManager for @EnableCaching
class AuthForgotPasswordAppScopeTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var users: Users

    @MockitoBean
    lateinit var invites: InvitationKeys

    @MockitoBean
    lateinit var doctors: DoctorProfiles

    @MockitoBean
    lateinit var patients: PatientProfiles

    @MockitoBean
    lateinit var userSessions: UserSessions

    @MockitoBean
    lateinit var encoder: PasswordEncoder

    @MockitoBean
    lateinit var jwt: JwtService

    @MockitoBean
    lateinit var userActivityService: UserActivityService

    @MockitoBean
    lateinit var userManagementService: UserManagementService

    @MockitoBean
    lateinit var userRoles: UserRoles

    @MockitoBean
    lateinit var firebaseAuthService: FirebaseAuthService

    @MockitoBean
    lateinit var emailOtpService: EmailOtpService

    @MockitoBean
    lateinit var smsOtpService: SmsOtpService

    @MockitoBean
    lateinit var clinicMemberships: ClinicMemberships

    @MockitoBean
    lateinit var clinics: Clinics

    @MockitoBean
    lateinit var principalResolverService: PrincipalResolverService

    private fun sendResetCode(identifier: String, app: String) =
        mockMvc.perform(
            post("/api/auth/send-forgot-password-otp")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"$identifier","app":"$app"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString

    private fun account(id: Long, mail: String, role: Role, enabled: Boolean = true): User {
        val user = User(id = id, email = mail, phone = null, passwordHash = "hash", role = role, enabled = enabled)
        `when`(users.findByEmailIgnoreCase(mail)).thenReturn(Optional.of(user))
        `when`(userRoles.findByUserId(user.id)).thenReturn(listOf(UserRole(user = user, role = role)))
        return user
    }

    @Test
    fun `a reset code request answers alike for an unknown, disabled or other-app account, and sends nothing (UIT B101)`() {
        `when`(emailOtpService.requestCode(anyString(), anyString(), anyBoolean())).thenReturn(true)
        val doctor = account(110L, "doctor@example.com", Role.DOCTOR)
        `when`(doctors.findByUserId(doctor.id)).thenReturn(Optional.of(DoctorProfile(user = doctor, firstName = "D", lastName = "R")))
        val success = sendResetCode("doctor@example.com", "doctor")
        verify(emailOtpService).requestCode("doctor@example.com", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, true)

        account(101L, "doc-only@example.com", Role.DOCTOR)
        account(102L, "patient-only@example.com", Role.PATIENT)
        account(103L, "not-admin@example.com", Role.DOCTOR)
        account(111L, "off@example.com", Role.DOCTOR, enabled = false)
        for ((identifier, app) in listOf(
            "nobody@example.com" to "doctor",
            "doc-only@example.com" to "patient",
            "patient-only@example.com" to "doctor",
            "not-admin@example.com" to "admin",
            "off@example.com" to "doctor",
        )) {
            assertEquals(success, sendResetCode(identifier, app), identifier)
            // Counted against the hourly cap like a real request, but no e-mail goes out.
            verify(emailOtpService).requestCode(identifier, EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, false)
        }
        verify(emailOtpService, never()).sendCode(anyString(), anyString())
    }

    @Test
    fun `an uzbek mobile number gets the reset code by sms, and an unknown one the same answer (UIT B101)`() {
        val user = User(id = 112L, email = "p@example.com", phone = "+998905556677", passwordHash = "hash", role = Role.PATIENT)
        `when`(users.findByPhone("+998905556677")).thenReturn(Optional.of(user))
        `when`(smsOtpService.requestCode(anyString(), anyString(), anyBoolean(), any())).thenReturn(true)

        val success = sendResetCode("+998905556677", "")
        assertEquals(success, sendResetCode("+998901112233", ""))
        assert(success.contains("\"channel\":\"sms\"")) { success }
        verify(smsOtpService).requestCode(
            eq("+998905556677") ?: "", eq(SmsVerificationCode.PURPOSE_FORGOT_PASSWORD) ?: "", eq(true), any(),
        )
        verify(smsOtpService).requestCode("+998901112233", SmsVerificationCode.PURPOSE_FORGOT_PASSWORD, false, null)
        verifyNoInteractions(emailOtpService)
    }

    @Test
    fun `a foreign number is counted under the number however it is written, and the code goes to the e-mail (UIT B101)`() {
        val user = User(id = 113L, email = "f@example.com", phone = "+4915112345678", passwordHash = "hash", role = Role.PATIENT)
        `when`(users.findByPhone("+4915112345678")).thenReturn(Optional.of(user))
        `when`(smsOtpService.requestCode(anyString(), anyString(), anyBoolean(), any())).thenReturn(true)
        `when`(emailOtpService.requestCode(anyString(), anyString(), anyBoolean())).thenReturn(true)

        val success = sendResetCode("+4915112345678", "")
        assertEquals(success, sendResetCode("+4915187654321", ""))
        verify(smsOtpService).requestCode("+4915112345678", SmsVerificationCode.PURPOSE_FORGOT_PASSWORD, false, null)
        verify(smsOtpService).requestCode("+4915187654321", SmsVerificationCode.PURPOSE_FORGOT_PASSWORD, false, null)
        verify(emailOtpService).requestCode("f@example.com", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, true)
        verify(emailOtpService, times(1)).requestCode(anyString(), anyString(), anyBoolean())

        // Past the number's cap: the same 429 for both.
        `when`(smsOtpService.requestCode(anyString(), anyString(), anyBoolean(), any())).thenReturn(false)
        for (number in listOf("+4915112345678", "+4915187654321")) {
            mockMvc.perform(
                post("/api/auth/send-forgot-password-otp").contentType(MediaType.APPLICATION_JSON)
                    .content("""{"identifier":"$number"}"""),
            ).andExpect(status().isTooManyRequests)
        }
    }

    @Test
    fun `an unknown e-mail's reset code check expires like a real one (UIT B101)`() {
        `when`(
            emailOtpService.check("nobody@example.com", "111111", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, false),
        ).thenReturn(EmailOtpService.OtpCheck.EXPIRED)
        mockMvc.perform(
            post("/api/auth/verify-forgot-password-otp").contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"Nobody@example.com","code":"111111"}"""),
        ).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("EMAIL_OTP_EXPIRED"))
    }

    @Test
    fun `an sms reset accepts the code e-mailed when the sms could not go out (UIT B101)`() {
        val user = User(id = 114L, email = "p@example.com", phone = "+998905556677", passwordHash = "hash", role = Role.PATIENT)
        `when`(users.findByPhone("+998905556677")).thenReturn(Optional.of(user))
        `when`(users.save(user)).thenReturn(user)
        `when`(emailOtpService.verify("p@example.com", "222222", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD)).thenReturn(true)
        `when`(encoder.encode("NewPass1!")).thenReturn("new-hash")
        `when`(jwt.generate(user.id, "p@example.com", Role.PATIENT.name))
            .thenReturn(JwtService.TokenResult("jwt-token", "jti-2", Instant.now().plusSeconds(3600)))

        mockMvc.perform(
            post("/api/auth/forgot-password-reset").contentType(MediaType.APPLICATION_JSON)
                .content("""{"phone":"+998905556677","smsOtp":"222222","newPassword":"NewPass1!"}"""),
        ).andExpect(status().isOk).andExpect(jsonPath("$.token").value("jwt-token"))
    }

    @Test
    fun `a reset with a code for an unknown identifier is a wrong code, not a 404 (UIT B101)`() {
        mockMvc.perform(
            post("/api/auth/forgot-password-reset").contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"nobody@example.com","emailOtp":"123456","newPassword":"NewPass1!"}"""),
        ).andExpect(status().isUnauthorized)
            .andExpect(content().string(containsString("Invalid or expired verification code")))
    }

    @Test
    fun `account with both doctor and patient profiles can reset from both apps`() {
        val user = User(
            id = 104L,
            email = "dual-role@example.com",
            phone = "+998904444444",
            passwordHash = "hash",
            role = Role.DOCTOR
        )
        val doctorProfile = DoctorProfile(
            user = user,
            firstName = "Dual",
            lastName = "Role"
        )
        val patientProfile = PatientProfile(
            fullName = "Dual Role",
            email = user.email,
            phone = user.phone,
            user = user
        )
        `when`(users.findByEmailIgnoreCase("dual-role@example.com")).thenReturn(Optional.of(user))
        `when`(userRoles.findByUserId(user.id)).thenReturn(
            listOf(
                UserRole(user = user, role = Role.DOCTOR),
                UserRole(user = user, role = Role.PATIENT)
            )
        )
        `when`(doctors.findByUserId(user.id)).thenReturn(Optional.of(doctorProfile))
        `when`(patients.findByUserId(user.id)).thenReturn(Optional.of(patientProfile))
        `when`(emailOtpService.requestCode("dual-role@example.com", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, true))
            .thenReturn(true)

        mockMvc.perform(
            post("/api/auth/send-forgot-password-otp")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"dual-role@example.com","app":"doctor"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.sent").value(true))

        mockMvc.perform(
            post("/api/auth/send-forgot-password-otp")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"dual-role@example.com","app":"patient"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.sent").value(true))
    }

    @Test
    fun `forgot-password reset clears lockout and login accepts mixed-case email`() {
        val user = User(
            id = 105L,
            email = "Patient@Example.com",
            phone = "+998905555555",
            passwordHash = "old-hash",
            role = Role.PATIENT,
            lockedUntil = OffsetDateTime.now().plusMinutes(30),
            failedLoginAttempts = 5,
        )
        val patientProfile = PatientProfile(
            fullName = "Patient Example",
            email = user.email,
            phone = user.phone,
            user = user,
        )
        val tokenResult = JwtService.TokenResult(
            token = "jwt-token",
            jti = "jti-1",
            expiresAt = Instant.now().plusSeconds(3600),
        )

        `when`(users.findByEmailIgnoreCase("Patient@Example.com")).thenReturn(Optional.of(user))
        `when`(users.findByEmailIgnoreCase("PATIENT@EXAMPLE.COM")).thenReturn(Optional.of(user))
        `when`(users.findByUsername(anyString())).thenReturn(Optional.empty())
        `when`(users.findByPhone(anyString())).thenReturn(Optional.empty())
        `when`(users.save(user)).thenReturn(user)
        `when`(userRoles.findByUserId(user.id)).thenReturn(listOf(UserRole(user = user, role = Role.PATIENT)))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.PATIENT)).thenReturn(true)
        `when`(patients.findByUserId(user.id)).thenReturn(Optional.of(patientProfile))
        `when`(
            emailOtpService.verify(
                "patient@example.com",
                "123456",
                EmailVerificationCode.PURPOSE_FORGOT_PASSWORD,
            )
        ).thenReturn(true)
        `when`(encoder.encode("NewPass1!")).thenReturn("new-hash")
        `when`(encoder.matches("NewPass1!", "new-hash")).thenReturn(true)
        `when`(jwt.generate(user.id, "Patient@Example.com", Role.PATIENT.name)).thenReturn(tokenResult)
        `when`(userSessions.save(any(UserSession::class.java) ?: UserSession(user = user, expiresAt = java.time.OffsetDateTime.now())))
            .thenAnswer { it.arguments[0] }

        mockMvc.perform(
            post("/api/auth/forgot-password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """{"email":"Patient@Example.com","emailOtp":"123456","app":"patient","newPassword":"NewPass1!"}"""
                )
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.token").value("jwt-token"))
            .andExpect(jsonPath("$.forcePasswordReset").value(false))

        assertNull(user.lockedUntil)
        assertEquals(0, user.failedLoginAttempts)
        assertEquals("new-hash", user.passwordHash)

        mockMvc.perform(
            post("/api/auth/login")
                .param("app", "patient")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"PATIENT@EXAMPLE.COM","password":"NewPass1!"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.token").value("jwt-token"))
    }

    @Test
    fun `admin forgot-password reset changes the password and hands out no session`() {
        val user = User(id = 106L, email = "admin@example.com", passwordHash = "old-hash", role = Role.ADMIN)
        `when`(users.findByEmailIgnoreCase("admin@example.com")).thenReturn(Optional.of(user))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.ADMIN)).thenReturn(true)
        `when`(emailOtpService.verify("admin@example.com", "123456", EmailVerificationCode.PURPOSE_FORGOT_PASSWORD))
            .thenReturn(true)
        `when`(encoder.encode("NewPass1!")).thenReturn("new-hash")

        // With app=admin, and without app for an account whose only role is ADMIN.
        listOf(""","app":"admin"""", "").forEach { app ->
            user.passwordHash = "old-hash"
            mockMvc.perform(
                post("/api/auth/forgot-password-reset")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"admin@example.com","emailOtp":"123456","newPassword":"NewPass1!"$app}""")
            )
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.token").value(""))
                .andExpect(jsonPath("$.forcePasswordReset").value(false))
            assertEquals("new-hash", user.passwordHash)
        }

        verify(userManagementService, times(2)).revokeSessionsExcept(user.id, null)
        verifyNoInteractions(jwt, userSessions)
    }

    @Test
    fun `admin sign-in names a disabled and a locked account by code, with the old status and message`() {
        val disabled = User(id = 107L, email = "off@example.com", passwordHash = "hash", role = Role.ADMIN, enabled = false)
        val locked = User(
            id = 108L, email = "locked@example.com", passwordHash = "hash", role = Role.ADMIN,
            lockedUntil = OffsetDateTime.now().plusMinutes(30),
        )
        val active = User(id = 109L, email = "on@example.com", passwordHash = "hash", role = Role.ADMIN)
        listOf(disabled, locked, active).forEach {
            `when`(users.findByEmailIgnoreCase(it.email ?: "")).thenReturn(Optional.of(it))
        }

        fun signIn(route: String, email: String) = mockMvc.perform(
            post("/api/auth/admin/$route")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"username":"$email","password":"wrong","code":"123456"}""")
        ).andExpect(status().isUnauthorized)

        listOf("request-login-otp", "verify-login-otp").forEach { route ->
            signIn(route, "off@example.com")
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"))
                .andExpect(jsonPath("$.message").value("Account is disabled"))
            signIn(route, "locked@example.com")
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"))
                .andExpect(jsonPath("$.message").value("Account is locked"))
            signIn(route, "on@example.com")
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("Invalid credentials - password mismatch")) // the panel reads the 401 only
        }
    }
}
