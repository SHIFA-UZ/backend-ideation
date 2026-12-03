package com.shifa.auth.api


import com.shifa.auth.application.EmailOtpService
import com.shifa.auth.application.SmsOtpService
import com.shifa.auth.application.UserActivityService
import com.shifa.auth.application.UserManagementService
import com.shifa.auth.application.UserRoles
import com.shifa.auth.application.UserSessions
import com.shifa.auth.application.Users
import com.shifa.auth.application.SmsOtpSendFailure
import com.shifa.auth.application.SmsOtpSendResult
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
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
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
/** Doctor SMS code sign-in: `send-login-sms-otp` and `verify-login-sms-otp`. */
class AuthSmsSignInTest {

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

    private val phone = "+998901234567"
    private val user = User(id = 7L, email = "doc@example.com", phone = phone, passwordHash = "hash", role = Role.DOCTOR)

    private fun doctorSignedUp() {
        `when`(users.findByPhone(phone)).thenReturn(Optional.of(user))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)).thenReturn(true)
    }

    private fun send(body: String) =
        mockMvc.perform(post("/api/auth/send-login-sms-otp").contentType(MediaType.APPLICATION_JSON).content(body))

    private fun verify(code: String) =
        mockMvc.perform(
            post("/api/auth/verify-login-sms-otp").contentType(MediaType.APPLICATION_JSON)
                .content("""{"phone":"+998 90 123 45 67","code":"$code"}"""),
        )

    @Test
    fun `a doctor's number gets the sign-in code by sms`() {
        doctorSignedUp()
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(SmsOtpSendResult.Success)

        send("""{"phone":"+998 90 123 45 67"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.channel").value("sms"))
        verifyNoInteractions(emailOtpService)
    }

    @Test
    fun `when the sms provider fails the code goes to the account's e-mail, without naming it (UIT B101)`() {
        doctorSignedUp()
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN))
            .thenReturn(SmsOtpSendResult.Failure(SmsOtpSendFailure.SMS_PROVIDER_FAILED))
        `when`(emailOtpService.sendCode("doc@example.com", EmailVerificationCode.PURPOSE_LOGIN)).thenReturn(true)

        send("""{"phone":"$phone"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.channel").value("email"))
            .andExpect(jsonPath("$.smsFallbackUsed").value(true))
            .andExpect(jsonPath("$.emailHint").doesNotExist())
    }

    @Test
    fun `an unknown, locked, disabled or patient-only number gets a doctor's answer and no sms (UIT B101)`() {
        doctorSignedUp()
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(SmsOtpSendResult.Success)
        `when`(smsOtpService.persistNewCode(anyString(), anyString())).thenReturn("000000")
        val success = send("""{"phone":"$phone"}""").andExpect(status().isOk).andReturn().response.contentAsString

        val others = listOf(
            "+998901110001" to null,
            "+998901110002" to User(id = 21L, phone = "+998901110002", passwordHash = "h", role = Role.DOCTOR, enabled = false),
            "+998901110003" to User(
                id = 22L, phone = "+998901110003", passwordHash = "h", role = Role.DOCTOR,
                lockedUntil = OffsetDateTime.now().plusMinutes(30),
            ),
            "+998901110004" to User(id = 23L, phone = "+998901110004", passwordHash = "h", role = Role.PATIENT),
        )
        for ((number, account) in others) {
            account?.let {
                `when`(users.findByPhone(number)).thenReturn(Optional.of(it))
                `when`(userRoles.existsByUserIdAndRole(it.id, Role.DOCTOR)).thenReturn(it.role == Role.DOCTOR)
            }
            val body = send("""{"phone":"$number"}""").andExpect(status().isOk).andReturn().response.contentAsString
            assertEquals(success, body, number)
            // Counted against the hourly cap like a real send, but nothing goes out.
            org.mockito.Mockito.verify(smsOtpService).persistNewCode(number, SmsVerificationCode.PURPOSE_LOGIN)
            org.mockito.Mockito.verify(smsOtpService, org.mockito.Mockito.never()).sendCode(number, SmsVerificationCode.PURPOSE_LOGIN)
        }
        verifyNoInteractions(emailOtpService)
    }

    @Test
    fun `while the provider refuses sign-in texts an unknown number gets the e-mail fallback answer too (UIT B101)`() {
        doctorSignedUp()
        `when`(smsOtpService.persistNewCode(anyString(), anyString())).thenReturn("000000")
        `when`(emailOtpService.sendCode("doc@example.com", EmailVerificationCode.PURPOSE_LOGIN)).thenReturn(true)
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN))
            .thenReturn(SmsOtpSendResult.Failure(SmsOtpSendFailure.SMS_PROVIDER_FAILED))
        val doctor = send("""{"phone":"$phone"}""").andExpect(status().isOk).andReturn().response.contentAsString
        assertEquals(doctor, send("""{"phone":"+998901110001"}""").andReturn().response.contentAsString)

        // The provider works again: both answers are back to SMS.
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(SmsOtpSendResult.Success)
        val sms = send("""{"phone":"$phone"}""").andReturn().response.contentAsString
        assertEquals(sms, send("""{"phone":"+998901110001"}""").andReturn().response.contentAsString)
        assert(sms.contains("\"channel\":\"sms\"")) { sms }
    }

    @Test
    fun `past the hourly cap a doctor and an unknown number both get the use-e-mail 503 (UIT B101)`() {
        doctorSignedUp()
        `when`(smsOtpService.sendCode(phone, SmsVerificationCode.PURPOSE_LOGIN))
            .thenReturn(SmsOtpSendResult.Failure(SmsOtpSendFailure.SMS_SEND_LIMIT_REACHED))
        val doctor = send("""{"phone":"$phone"}""").andExpect(status().isServiceUnavailable)
            .andReturn().response.contentAsString
        val unknown = send("""{"phone":"+998901110001"}""").andExpect(status().isServiceUnavailable)
            .andReturn().response.contentAsString
        assertEquals(doctor, unknown)
        verifyNoInteractions(emailOtpService)
    }

    @Test
    fun `a locked doctor's right code is refused only after the code (UIT B101)`() {
        doctorSignedUp()
        user.lockedUntil = OffsetDateTime.now().plusMinutes(30)
        `when`(smsOtpService.verify(phone, "123456", SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(true)

        verify("000000").andExpect(status().isUnauthorized)
        verify("123456").andExpect(status().isForbidden).andExpect(content().string(containsString("Account is locked")))
        verifyNoInteractions(jwt, userSessions)
    }

    private fun sendEmailCode(email: String) =
        mockMvc.perform(
            post("/api/auth/send-login-otp").contentType(MediaType.APPLICATION_JSON).content("""{"email":"$email"}"""),
        ).andExpect(status().isOk).andReturn().response.contentAsString

    @Test
    fun `the e-mail sign-in code answers alike for every address, and only a doctor gets one (UIT B101)`() {
        `when`(emailOtpService.requestCode(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(true)
        `when`(users.findByEmail("doc@example.com")).thenReturn(Optional.of(user))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)).thenReturn(true)
        val success = sendEmailCode("doc@example.com")
        org.mockito.Mockito.verify(emailOtpService).requestCode("doc@example.com", EmailVerificationCode.PURPOSE_LOGIN, true)

        val others = listOf(
            User(id = 31L, email = "off@example.com", passwordHash = "h", role = Role.DOCTOR, enabled = false),
            User(id = 32L, email = "locked@example.com", passwordHash = "h", role = Role.DOCTOR, lockedUntil = OffsetDateTime.now().plusMinutes(30)),
            User(id = 33L, email = "patient@example.com", passwordHash = "h", role = Role.PATIENT),
        )
        others.forEach {
            `when`(users.findByEmail(it.email.orEmpty())).thenReturn(Optional.of(it))
            `when`(userRoles.existsByUserIdAndRole(it.id, Role.DOCTOR)).thenReturn(it.role == Role.DOCTOR)
        }
        for (email in others.map { it.email.orEmpty() } + "nobody@example.com") {
            assertEquals(success, sendEmailCode(email), email)
            org.mockito.Mockito.verify(emailOtpService).requestCode(email, EmailVerificationCode.PURPOSE_LOGIN, false)
        }
        org.mockito.Mockito.verify(emailOtpService, org.mockito.Mockito.never()).sendCode(anyString(), anyString())
    }

    @Test
    fun `a locked doctor's right e-mail code is refused (UIT B101)`() {
        user.lockedUntil = OffsetDateTime.now().plusMinutes(30)
        `when`(users.findByEmail("doc@example.com")).thenReturn(Optional.of(user))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)).thenReturn(true)
        `when`(emailOtpService.verify("doc@example.com", "123456", EmailVerificationCode.PURPOSE_LOGIN)).thenReturn(true)

        mockMvc.perform(
            post("/api/auth/verify-email-otp").contentType(MediaType.APPLICATION_JSON)
                .content("""{"email":"doc@example.com","code":"123456"}"""),
        ).andExpect(status().isForbidden).andExpect(content().string(containsString("Account is locked")))
        verifyNoInteractions(jwt, userSessions)
    }

    @Test
    fun `a code for an unknown number is a wrong code (UIT B101)`() {
        verify("123456").andExpect(status().isUnauthorized)
    }

    @Test
    fun `a number that is not uzbek is refused`() {
        send("""{"phone":"+4915112345678"}""").andExpect(status().isBadRequest)
        verifyNoInteractions(smsOtpService)
    }

    @Test
    fun `a patient-only account's right code can't sign in to the doctor app`() {
        `when`(users.findByPhone(phone)).thenReturn(Optional.of(user))
        `when`(userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)).thenReturn(false)
        `when`(smsOtpService.verify(phone, "123456", SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(true)

        verify("123456").andExpect(status().isForbidden)
        verifyNoInteractions(jwt, userSessions)
    }

    @Test
    fun `the right sms code signs the doctor in with a doctor token`() {
        doctorSignedUp()
        `when`(smsOtpService.verify(phone, "123456", SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(true)
        `when`(jwt.generate(user.id, "doc@example.com", Role.DOCTOR.name))
            .thenReturn(JwtService.TokenResult("jwt-token", "jti-1", Instant.now().plusSeconds(3600)))

        verify("123456").andExpect(status().isOk).andExpect(jsonPath("$.token").value("jwt-token"))
    }

    @Test
    fun `the e-mailed fallback code is accepted too`() {
        doctorSignedUp()
        `when`(smsOtpService.verify(phone, "654321", SmsVerificationCode.PURPOSE_LOGIN)).thenReturn(false)
        `when`(emailOtpService.verify("doc@example.com", "654321", EmailVerificationCode.PURPOSE_LOGIN)).thenReturn(true)
        `when`(jwt.generate(user.id, "doc@example.com", Role.DOCTOR.name))
            .thenReturn(JwtService.TokenResult("jwt-token", "jti-1", Instant.now().plusSeconds(3600)))

        verify("654321").andExpect(status().isOk)
    }

    @Test
    fun `a wrong code is unauthorized and no session is made`() {
        doctorSignedUp()

        verify("000000").andExpect(status().isUnauthorized)
        verifyNoInteractions(jwt, userSessions)
    }
}
