package com.shifa.auth.api

import com.shifa.auth.api.dto.AdminLoginOtpSentResponse
import com.shifa.auth.api.dto.AdminVerifyLoginOtpRequest
import com.shifa.auth.api.dto.ChangePasswordRequest
import com.shifa.auth.api.dto.CheckExistingDoctorRequest
import com.shifa.auth.api.dto.CheckExistingDoctorResponse
import com.shifa.auth.api.dto.CheckExistingPatientRequest
import com.shifa.auth.api.dto.CheckExistingPatientResponse
import com.shifa.auth.api.dto.CheckIdentifierRequest
import com.shifa.auth.api.dto.CheckIdentifierResponse
import com.shifa.auth.api.dto.CreatePatientForDoctorRequest
import com.shifa.auth.api.dto.ForgotPasswordResetRequest
import com.shifa.auth.api.dto.VerifyForgotPasswordOtpRequest
import com.shifa.auth.api.dto.LoginRequest
import com.shifa.auth.api.dto.RegisterClinicStaffRequest
import com.shifa.auth.api.dto.RegisterPatientRequest
import com.shifa.auth.api.dto.RegisterRequest
import com.shifa.auth.api.dto.SendEmailOtpRequest
import com.shifa.auth.api.dto.SendEmailOtpResponse
import com.shifa.auth.api.dto.SendForgotPasswordOtpRequest
import com.shifa.auth.api.dto.SendForgotPasswordOtpResponse
import com.shifa.auth.api.dto.SendLoginOtpRequest
import com.shifa.auth.api.dto.SendLoginSmsOtpRequest
import com.shifa.auth.api.dto.VerifyLoginSmsOtpRequest
import com.shifa.auth.api.dto.SendOtpChannelResponse
import com.shifa.auth.api.dto.SendSmsOtpRequest
import com.shifa.auth.api.dto.VerifyEmailOtpRequest
import com.shifa.auth.api.dto.VerifyKeyRequest
import com.shifa.auth.api.dto.VerifyKeyResponse
import com.shifa.auth.domain.EmailVerificationCode
import com.shifa.auth.domain.Role
import com.shifa.auth.domain.SmsVerificationCode
import com.shifa.auth.domain.User
import com.shifa.auth.domain.UserRole
import com.shifa.auth.domain.UserSession
import com.shifa.auth.infrastructure.FirebaseAuthService
import com.shifa.clinics.domain.Clinic
import com.shifa.clinics.domain.ClinicMembership
import com.shifa.clinics.domain.InvitationKey
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.CodedStatusException
import com.shifa.shared.ErrorCode
import com.shifa.shared.security.JwtService
import com.shifa.shared.security.PasswordPolicy
import com.shifa.shared.util.PhoneNormalizer
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException


@RestController
@RequestMapping("/api/auth")
class AuthController(
    private val users: com.shifa.auth.application.Users,
    private val invites: com.shifa.clinics.application.InvitationKeys,
    private val doctors: com.shifa.doctors.application.DoctorProfiles,
    private val patients: com.shifa.patients.application.PatientProfiles,
    private val userSessions: com.shifa.auth.application.UserSessions,
    private val encoder: PasswordEncoder,
    private val jwt: JwtService,
    private val userActivityService: com.shifa.auth.application.UserActivityService,
    private val userManagementService: com.shifa.auth.application.UserManagementService,
    private val userRoles: com.shifa.auth.application.UserRoles,
    private val firebaseAuthService: com.shifa.auth.infrastructure.FirebaseAuthService,
    private val emailOtpService: com.shifa.auth.application.EmailOtpService,
    private val smsOtpService: com.shifa.auth.application.SmsOtpService,
    private val clinicMemberships: com.shifa.clinics.application.ClinicMemberships,
    private val clinics: com.shifa.clinics.application.Clinics,
) {
    private val log = LoggerFactory.getLogger(AuthController::class.java)
    // ---------- VerifyKey ----------

    /**
     * VerifyKeyScreen calls this to check if the one-time key is valid & not consumed.
     * UI: show "Next" if valid, else show error.
     */
    @PostMapping("/verify-key")
    fun verifyKey(@RequestBody @Valid req: VerifyKeyRequest): VerifyKeyResponse {
        val raw = invites.findByKeyCode(req.key.trim())
        val ok = raw != null && raw.isValid()
        if (!ok || raw == null) {
            return VerifyKeyResponse(valid = false)
        }
        val cid = raw.clinic?.id
        val clinicName =
            cid?.let { id -> clinics.findById(id).map { it.name }.orElse(null) }
                ?: raw.clinic?.name
        return VerifyKeyResponse(
            valid = true,
            purpose = raw.purpose,
            clinicId = cid,
            clinicName = clinicName?.takeIf { it.isNotBlank() },
            emailSentTo = raw.emailSentTo?.trim()?.takeIf { it.isNotBlank() },
        )
    }

    // ---------- Check existing patient (for doctor registration UX) ----------

    /**
     * Doctor app calls this after user enters first name, last name, email, and optional phone.
     * If a user exists with this phone (when provided) or email (e.g. existing patient account), returns found=true and their details
     * so the UI can show "There is already a patient... we are creating a doctor account" and hide extra fields.
     */
    @PostMapping("/check-existing-patient")
    fun checkExistingPatient(@RequestBody @Valid req: CheckExistingPatientRequest): CheckExistingPatientResponse {
        val phoneRaw = req.phone?.trim()?.takeIf { it.isNotBlank() }
        val phoneNorm = phoneRaw?.let { PhoneNormalizer.normalize(it) }
        val emailNorm = req.email.trim().lowercase()
        val existingUser = phoneRaw?.let { users.findByPhone(it).orElse(null) }
            ?: phoneNorm?.let { users.findByPhone(it).orElse(null) }
            ?: users.findByEmailIgnoreCase(emailNorm).orElse(null)
            ?: return CheckExistingPatientResponse(found = false)
        // UIT B101: an unauthenticated caller learns only that the account exists: the name echoes what was typed and
        // no photo is sent, never the profile's own data.
        return CheckExistingPatientResponse(
            found = true,
            fullName = "${req.firstName.trim()} ${req.lastName.trim()}".trim(),
            // Only the address the caller already typed: a phone number must not reveal the account's e-mail.
            email = existingUser.email?.takeIf { it.equals(emailNorm, ignoreCase = true) }
        )
    }

    // ---------- Check existing doctor (for patient app create-account) ----------

    /**
     * Patient app calls this after user enters phone and/or email on create-account.
     * If a DOCTOR user exists with this phone/email, returns their name so the app can offer "Create patient account for this doctor".
     */
    @PostMapping("/check-existing-doctor")
    fun checkExistingDoctor(@RequestBody @Valid req: CheckExistingDoctorRequest): CheckExistingDoctorResponse {
        val phoneTrimmed = req.phone?.trim()?.takeIf { it.isNotBlank() }
        val emailTrimmed = req.email?.trim()?.takeIf { it.isNotBlank() }
        if (phoneTrimmed == null && emailTrimmed == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone or email required")
        }
        val user = accountFor(phoneTrimmed, emailTrimmed)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account found")
        if (!userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND, "No doctor account found")
        }
        if (!doctors.findByUserId(user.id).isPresent) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND, "Doctor profile not found")
        }
        return CheckExistingDoctorResponse(firstName = emailTrimmed ?: phoneTrimmed.orEmpty(), lastName = "")
    }

    // ---------- Check identifier for patient app (phone/email -> doctor | patient | none) ----------

    /**
     * Patient app create-account: check if phone/email is already a doctor or patient.
     */
    @PostMapping("/check-identifier")
    fun checkIdentifier(@RequestBody @Valid req: CheckIdentifierRequest): CheckIdentifierResponse {
        val phoneTrimmed = req.phone?.trim()?.takeIf { it.isNotBlank() }
        val emailTrimmed = req.email?.trim()?.takeIf { it.isNotBlank() }
        if (phoneTrimmed == null && emailTrimmed == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone or email required")
        }
        val user = accountFor(phoneTrimmed, emailTrimmed) ?: return CheckIdentifierResponse(type = "none")
        // UIT B101: the type only, never the holder's name. Patient app builds up to 1.2.x print firstName in the
        // "doctor account for %s" dialog, so it carries the identifier the caller typed.
        if (userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)) {
            return CheckIdentifierResponse(type = "doctor", firstName = emailTrimmed ?: phoneTrimmed)
        }
        if (userRoles.existsByUserIdAndRole(user.id, Role.PATIENT)) {
            return CheckIdentifierResponse(type = "patient")
        }
        return CheckIdentifierResponse(type = "none")
    }

    /**
     * The one account a phone and/or e-mail from the patient app's create-account step name; null when neither is
     * registered. A phone and an e-mail that name different accounts, or one account that has a different phone or
     * e-mail than the one typed, is a 409 IDENTIFIER_CONFLICT: answering with whichever matched first offered the
     * wrong person's account (another doctor's name) or a doctor link that could never succeed.
     */
    private fun accountFor(phoneTrimmed: String?, emailTrimmed: String?): User? {
        val phoneNorm = phoneTrimmed?.let { PhoneNormalizer.normalize(it) }
        val byPhone = phoneTrimmed?.let { users.findByPhone(it).orElse(null) }
            ?: phoneNorm?.let { users.findByPhone(it).orElse(null) }
        val byEmail = emailTrimmed?.let {
            try {
                users.findByEmailIgnoreCase(it).orElse(null)
            } catch (_: org.springframework.dao.IncorrectResultSizeDataAccessException) {
                null // case-variant duplicates: ambiguous, so the e-mail alone names no account
            }
        }
        val user = byPhone ?: byEmail ?: return null
        // Stored values are compared, not lookups: a phone saved with spaces is still the same phone.
        val storedPhone = user.phone?.trim()?.takeIf { it.isNotEmpty() }
        val storedEmail = user.email?.trim()?.takeIf { it.isNotEmpty() }
        val conflict = (byPhone != null && byEmail != null && byPhone.id != byEmail.id) ||
            (phoneTrimmed != null && storedPhone != null &&
                (PhoneNormalizer.normalize(storedPhone) ?: storedPhone) != (phoneNorm ?: phoneTrimmed)) ||
            (emailTrimmed != null && storedEmail != null && !storedEmail.equals(emailTrimmed, ignoreCase = true))
        if (conflict) {
            throw CodedStatusException(
                HttpStatus.CONFLICT,
                "This phone number and email belong to different accounts",
                ErrorCode.IDENTIFIER_CONFLICT,
            )
        }
        return user
    }

    // ---------- Send email OTP (generic – registration, doctor-to-patient, etc.) ----------

    /**
     * Sends a 6-digit OTP to the given email via Brevo SMTP.
     * Purpose defaults to REGISTRATION for backward compatibility.
     */
    @PostMapping("/send-email-otp")
    fun sendEmailOtp(@RequestBody @Valid req: SendEmailOtpRequest): SendEmailOtpResponse {
        val email = req.email.trim().lowercase()
        val purpose = req.purpose?.uppercase()
            ?: com.shifa.auth.domain.EmailVerificationCode.PURPOSE_REGISTRATION
        try {
            if (!emailOtpService.sendCode(email, purpose)) {
                throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many verification requests. Please try again later.")
            }
        } catch (e: ResponseStatusException) {
            throw e
        } catch (e: Exception) {
            log.error("send-email-otp failed for {}: {}", email.take(3) + "***", e.message)
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not send verification email. Please try again later.")
        }
        return SendEmailOtpResponse(sent = true)
    }

    // ---------- Send SMS OTP (patient registration / forgot-password for UZ numbers) ----------

    /**
     * Sends a 6-digit OTP via DevSMS to an Uzbek mobile number (+998).
     * Purpose defaults to REGISTRATION.
     * On SMS provider failure, optionally falls back to [SendSmsOtpRequest.fallbackEmail].
     */
    @PostMapping("/send-sms-otp")
    fun sendSmsOtp(@RequestBody @Valid req: SendSmsOtpRequest): SendOtpChannelResponse {
        val normalized = PhoneNormalizer.normalize(req.phone.trim())
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        if (!PhoneNormalizer.isUzbekMobile(normalized)) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SMS verification is only available for Uzbek phone numbers. Please use email."
            )
        }
        val purpose = req.purpose?.uppercase()
            ?: com.shifa.auth.domain.SmsVerificationCode.PURPOSE_REGISTRATION
        val emailPurpose = smsPurposeToEmailPurpose(purpose)
        when (val result = smsOtpService.sendCode(normalized, purpose)) {
            is com.shifa.auth.application.SmsOtpSendResult.Success ->
                return SendOtpChannelResponse(channel = "sms")
            is com.shifa.auth.application.SmsOtpSendResult.Failure -> {
                val fallbackEmail = req.fallbackEmail?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                if (shouldFallbackSmsToEmail(result.reason) && fallbackEmail != null) {
                    return sendEmailOtpChannelOrThrow(fallbackEmail, emailPurpose, smsFallback = true)
                }
                throwSmsOtpFailure(result)
            }
        }
    }

    // ---------- Send login OTP (doctor email OTP sign-in) ----------

    /**
     * Doctor app: send a sign-in OTP to the doctor's registered email. Only an enabled, unlocked DOCTOR account gets
     * one, but every address gets the same answer (UIT B101): `verify-email-otp` refuses the rest after a valid code.
     */
    @PostMapping("/send-login-otp")
    fun sendLoginOtp(@RequestBody @Valid req: SendLoginOtpRequest): SendEmailOtpResponse {
        val email = req.email.trim().lowercase()
        val doctor = users.findByEmail(email).orElse(null)?.takeIf(::canSignInWithCode)
        requestEmailCode(email, com.shifa.auth.domain.EmailVerificationCode.PURPOSE_LOGIN, send = doctor != null)
        return SendEmailOtpResponse(sent = true)
    }

    /**
     * Why [user] may not sign in with a code (e-mail or SMS), or null for an enabled, unlocked DOCTOR account. The send
     * steps only skip the code; the verify steps answer it as a 403 once the code was right (UIT B101).
     */
    private fun codeSignInRefusal(user: User): String? = when {
        !user.enabled -> "Account is disabled"
        user.isLocked() -> "Account is locked"
        !userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR) -> "Access restricted to doctors"
        else -> null
    }

    private fun canSignInWithCode(user: User): Boolean = codeSignInRefusal(user) == null

    private fun requireCodeSignInAllowed(user: User) {
        codeSignInRefusal(user)?.let { throw ResponseStatusException(HttpStatus.FORBIDDEN, it) }
    }

    // ---------- Verify email OTP → JWT (doctor email OTP sign-in) ----------

    /**
     * Doctor app: verify the email OTP code and return a JWT.
     * Replaces the Firebase phone OTP verify endpoint for doctor login.
     */
    @PostMapping("/verify-email-otp")
    fun verifyEmailOtp(@RequestBody @Valid req: VerifyEmailOtpRequest): TokenResponse {
        val email = req.email.trim().lowercase()
        if (!emailOtpService.verify(email, req.code.trim(), com.shifa.auth.domain.EmailVerificationCode.PURPOSE_LOGIN)) {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired verification code")
        }
        val user = users.findByEmail(email).orElse(null)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "User not found")
        requireCodeSignInAllowed(user)
        user.emailVerified = true
        users.save(user)
        return doctorCodeSignIn(user)
    }

    /** A DOCTOR token for a code sign-in (e-mail or SMS): a new session, the last-login time. */
    private fun doctorCodeSignIn(user: User): TokenResponse {
        val principal = user.email ?: user.phone!!
        val tokenResult = jwt.generate(user.id, principal, Role.DOCTOR.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        userManagementService.updateLastLogin(user.id)
        return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
    }

    // ---------- Doctor SMS code sign-in (the e-mail code sign-in, by phone) ----------

    /**
     * Doctor app: send a sign-in code by SMS to the doctor's registered Uzbek mobile number; when the provider refuses
     * it, the code goes to the account's e-mail instead, and `verify-login-sms-otp` accepts either.
     *
     * UIT B101: every number gets the same `channel = "sms"` and the delivery runs off the request, so neither the
     * answer nor its timing says whether a doctor has this number, or whether the SMS fell back to e-mail (the answer
     * no longer says so: `channel = "email"` and `emailHint` are gone). A number that may not sign in gets nothing, but
     * counts against the same hourly cap (503 past it, for everyone).
     */
    @PostMapping("/send-login-sms-otp")
    fun sendLoginSmsOtp(@RequestBody @Valid req: SendLoginSmsOtpRequest): SendOtpChannelResponse {
        val phone = smsSignInPhone(req.phone)
        val doctor = accountByPhone(phone, req.phone)?.takeIf(::canSignInWithCode)
        requestSmsCode(phone, com.shifa.auth.domain.SmsVerificationCode.PURPOSE_LOGIN, doctor, com.shifa.auth.domain.EmailVerificationCode.PURPOSE_LOGIN)
        return SendOtpChannelResponse(channel = "sms")
    }

    /** Doctor app: the SMS sign-in code (or the e-mail one it fell back to) → a DOCTOR token. */
    @PostMapping("/verify-login-sms-otp")
    fun verifyLoginSmsOtp(@RequestBody @Valid req: VerifyLoginSmsOtpRequest): TokenResponse {
        val phone = smsSignInPhone(req.phone)
        val user = accountByPhone(phone, req.phone)
        val code = req.code.trim()
        val email = user?.email?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val valid = smsOtpService.verify(phone, code, com.shifa.auth.domain.SmsVerificationCode.PURPOSE_LOGIN) ||
            (email != null && emailOtpService.verify(email, code, com.shifa.auth.domain.EmailVerificationCode.PURPOSE_LOGIN))
        if (!valid || user == null) {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired verification code")
        }
        // UIT B101: the refusals only once the code was right.
        requireCodeSignInAllowed(user)
        return doctorCodeSignIn(user)
    }

    /** The account with this phone, normalized or as stored. */
    private fun accountByPhone(phone: String, rawPhone: String): User? =
        users.findByPhone(phone).orElse(null) ?: users.findByPhone(rawPhone.trim()).orElse(null)

    /**
     * An SMS code to [phone] for [purpose], sent in the background to [account] (null: only counted against the hourly
     * cap, UIT B101); when the provider refuses it, the code goes to the account's e-mail under [emailPurpose]
     * instead. 503 past the cap.
     */
    private fun requestSmsCode(phone: String, purpose: String, account: User?, emailPurpose: String) {
        val email = account?.email?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val fallback = email?.let { { requestFallbackEmailCode(it, emailPurpose) } }
        if (!smsOtpService.requestCode(phone, purpose, send = account != null, onProviderFailure = fallback)) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_SMS_LIMIT_USE_EMAIL)
        }
    }

    private fun smsSignInPhone(rawPhone: String): String {
        val phone = PhoneNormalizer.normalize(rawPhone.trim())
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        if (!PhoneNormalizer.isUzbekMobile(phone)) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "SMS sign-in is only available for Uzbek phone numbers. Please use email."
            )
        }
        return phone
    }

    // ---------- Send forgot-password OTP ----------

    /**
     * UIT B101: every identifier gets the same answer, and the channel follows what was typed, not the account: an
     * Uzbek mobile number gets an SMS (`channel = "sms"`; the account's e-mail, in the background, only when the
     * provider refuses it), anything else the account's e-mail (`channel = "email"`). Only an enabled account that may
     * use [app] gets a code; for the rest the request is only counted against the same hourly cap, keyed by what was
     * typed (the e-mail, or the normalized number). Delivery runs off the request. `forgot-password-reset` applies the
     * refusals after a valid code.
     */
    @PostMapping("/send-forgot-password-otp")
    fun sendForgotPasswordOtp(
        @RequestBody @Valid req: SendForgotPasswordOtpRequest,
        @RequestParam(required = false) app: String?,
        request: jakarta.servlet.http.HttpServletRequest
    ): SendForgotPasswordOtpResponse {
        val id = req.identifier.trim()
        val appType = req.app?.trim()?.lowercase()
            ?: app?.trim()?.lowercase()
            ?: request.getHeader("X-App")?.trim()?.lowercase()
        val user = forgotPasswordAccount(id)?.takeIf { it.enabled && canResetForApp(it, appType) }
        val email = user?.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val emailPurpose = com.shifa.auth.domain.EmailVerificationCode.PURPOSE_FORGOT_PASSWORD
        val smsPurpose = com.shifa.auth.domain.SmsVerificationCode.PURPOSE_FORGOT_PASSWORD
        val phone = PhoneNormalizer.normalize(id)?.takeIf { '@' !in id }
        when {
            // An e-mail: the same key and address as the account's (found by it, case aside).
            phone == null -> requestEmailCode(id.lowercase(), emailPurpose, send = email != null && '@' in id)
            PhoneNormalizer.isUzbekMobile(phone) -> {
                requestSmsCode(phone, smsPurpose, user, emailPurpose)
                return SendForgotPasswordOtpResponse(channel = "sms")
            }
            else -> {
                // A foreign number: counted under the number itself, whoever has it; the code goes to the e-mail.
                if (!smsOtpService.requestCode(phone, smsPurpose, send = false)) {
                    throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_OTP_RATE_LIMIT)
                }
                email?.let { requestFallbackEmailCode(it, emailPurpose) }
            }
        }
        return SendForgotPasswordOtpResponse(channel = "email")
    }

    /**
     * The code for a phone request, by e-mail to the account (UIT B101): the answer is already out, so past the
     * e-mail's hourly cap nothing goes and the "Didn't get a code?" hint is all the user sees.
     */
    private fun requestFallbackEmailCode(email: String, purpose: String) {
        if (!emailOtpService.requestCode(email, purpose, send = true)) {
            log.warn("No e-mail code for {}*** [{}]: past the hourly cap", email.take(3), purpose)
        }
    }

    /** [EmailOtpService.requestCode], or 429 past the hourly cap. */
    private fun requestEmailCode(email: String, purpose: String, send: Boolean) {
        if (!emailOtpService.requestCode(email, purpose, send)) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_OTP_RATE_LIMIT)
        }
    }

    /** The account a password-reset identifier names: an e-mail, or a phone as stored or normalized. */
    private fun forgotPasswordAccount(identifier: String): User? =
        users.findByEmailIgnoreCase(identifier).orElse(null)
            ?: users.findByPhone(identifier).orElse(null)
            ?: PhoneNormalizer.normalize(identifier)?.let { users.findByPhone(it).orElse(null) }

    // ---------- Create patient account for existing doctor ----------

    /**
     * Patient app: after doctor confirms and verifies an OTP, create PATIENT role + patient profile.
     * They use their doctor password to log in.
     *
     * Every path must prove control of the identifier: email requires [CreatePatientForDoctorRequest.emailOtp],
     * phone-only requires [CreatePatientForDoctorRequest.smsOtp]. Without this, knowing a doctor's phone
     * number was enough to obtain a PATIENT token for their account.
     */
    @PostMapping("/create-patient-for-doctor")
    fun createPatientForDoctor(@RequestBody @Valid req: CreatePatientForDoctorRequest): TokenResponse {
        val phoneTrimmed = req.phone?.trim()?.takeIf { it.isNotBlank() }
        val emailTrimmed = req.email?.trim()?.takeIf { it.isNotBlank() }
        if (phoneTrimmed == null && emailTrimmed == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone or email required")
        }
        if (emailTrimmed != null && req.emailOtp.isNullOrBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Email OTP required when email is provided")
        }
        if (emailTrimmed != null && req.emailOtp != null) {
            if (!emailOtpService.verify(emailTrimmed, req.emailOtp)) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired email verification code")
            }
        }
        val phoneNorm = phoneTrimmed?.let { PhoneNormalizer.normalize(it) }
        if (phoneTrimmed != null && phoneNorm == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        }
        if (emailTrimmed == null) {
            // Phone-only request: the SMS code is the only proof of ownership.
            if (req.smsOtp.isNullOrBlank()) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "SMS verification code required")
            }
            if (!smsOtpService.verify(requireNotNull(phoneNorm), req.smsOtp)) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired SMS verification code")
            }
        }
        // The account is selected ONLY by the identifier that was just verified. Looking up by phone
        // after verifying an email would let anyone pair a victim's phone with their own email + code.
        val user = if (emailTrimmed != null) {
            // Same normalisation as EmailOtpService.verify, so the account found is the one the code was issued for.
            val emailCanonical = emailTrimmed.lowercase()
            val byEmail = users.findByEmail(emailTrimmed).orElse(null)
                ?: try {
                    users.findByEmailIgnoreCase(emailTrimmed).orElse(null)
                } catch (_: org.springframework.dao.IncorrectResultSizeDataAccessException) {
                    null // case-variant duplicates exist: ambiguous, treat as not found rather than 500
                }
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account found")
            if (byEmail.email?.trim()?.lowercase() != emailCanonical) {
                // SQL case-folding matched something Kotlin lowercase() does not consider the same address.
                throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account found")
            }
            val storedPhoneNorm = byEmail.phone?.let { PhoneNormalizer.normalize(it) ?: it }
            if (phoneNorm != null && storedPhoneNorm != null && storedPhoneNorm != phoneNorm && byEmail.phone != phoneTrimmed) {
                // A phone was sent that belongs to a different account than the verified email.
                throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account found")
            }
            byEmail
        } else {
            users.findByPhone(requireNotNull(phoneTrimmed)).orElse(null)
                ?: users.findByPhone(requireNotNull(phoneNorm)).orElse(null)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account found")
        }
        if (!user.enabled) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Account is disabled")
        }
        if (!userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Not a doctor account")
        }
        if (userRoles.existsByUserIdAndRole(user.id, Role.PATIENT)) {
            // Already has patient account - just return token
            val principal = user.email ?: user.phone!!
            val tokenResult = jwt.generate(user.id, principal, Role.PATIENT.name)
            userSessions.save(
                UserSession(
                    user = user,
                    tokenJti = tokenResult.jti,
                    expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
                )
            )
            return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
        }
        userRoles.save(com.shifa.auth.domain.UserRole(user = user, role = Role.PATIENT))
        val doctorProfile = doctors.findByUserId(user.id).orElse(null)
        val fullName = doctorProfile?.let { "${it.firstName} ${it.lastName}".trim() }
            ?: (user.email ?: user.phone ?: "Patient")
        val profilePhoneNorm = user.phone?.let { PhoneNormalizer.normalize(it) }
        val patientProfile = com.shifa.patients.domain.PatientProfile(
            fullName = fullName,
            phone = user.phone,
            phoneNormalized = profilePhoneNorm ?: phoneNorm,
            email = user.email,
            documents = mutableListOf()
        )
        patientProfile.user = user
        patients.save(patientProfile)
        log.info("Created patient profile for doctor user ${user.id}")
        val principal = user.email ?: user.phone!!
        val tokenResult = jwt.generate(user.id, principal, Role.PATIENT.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
    }

    // ---------- Verify Firebase ID Token (Doctor Phone OTP) ----------
    /**
     * Doctor app sends Firebase ID token after phone OTP sign-in.
     * Backend verifies token, resolves user by phone, checks DOCTOR role and enabled; returns JWT.
     */
    @PostMapping("/verify")
    fun verifyFirebaseToken(@RequestHeader("Authorization") authorization: String?): TokenResponse {
        val bearer = authorization?.takeIf { it.startsWith("Bearer ") }?.substring(7)?.trim()
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing Bearer token")
        if (!firebaseAuthService.isConfigured()) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Firebase verification not configured")
        }
        val decodedToken = firebaseAuthService.verifyIdToken(bearer)
            .orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired token") }
        val uid = decodedToken.uid
        val phone = firebaseAuthService.getPhoneNumberByUid(uid)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access restricted to doctors.")
        val user = users.findByPhone(phone).orElse(null)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access restricted to doctors.")
        if (user.role != Role.DOCTOR) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access restricted to doctors.")
        }
        if (!user.enabled) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Your account has been blocked.")
        }
        val principal = user.email ?: user.phone!!
        val tokenResult = jwt.generate(user.id, principal, Role.DOCTOR.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        userManagementService.updateLastLogin(user.id)
        return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
    }

    // ---------- Register ----------
    data class TokenResponse(
        val token: String,
        val forcePasswordReset: Boolean = false // ✅ NEW
    )

    /**
     * Creates a DOCTOR user (or adds DOCTOR role to an existing user, e.g. patient creating doctor account).
     * Saves DoctorProfile, consumes the invitation key, and returns JWT.
     */
    @PostMapping("/register")
    fun register(@RequestBody @Valid r: RegisterRequest): TokenResponse {
        // SECURITY (NEW): Enforce strong password before hashing; never log password.
        PasswordPolicy.validate(r.password)?.let { msg ->
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, msg)
        }
        val inv = invites.findByKeyCode(r.key.trim())
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key")
        if (inv.consumed) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Key already used")
        }
        if (inv.isExpired()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Key expired")
        }
        if (inv.purpose == InvitationKey.PURPOSE_CLINIC_RECEPTIONIST_INVITE) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "This invitation is for clinic staff signup, not doctor registration"
            )
        }

        val phoneRaw = r.phone?.trim()?.takeIf { it.isNotBlank() }
        val phoneNorm = phoneRaw?.let { PhoneNormalizer.normalize(it) }
        if (phoneRaw != null && phoneNorm == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        }
        val emailTrimmed = r.email.trim().lowercase()

        inv.emailSentTo?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { intended ->
            if (emailTrimmed != intended) {
                throw ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Use the email address your invitation was sent to, or request a new invitation."
                )
            }
        }
        val emailProven = checkRegistrationEmailOtp(emailTrimmed, r.emailOtp)

        val byPhoneRaw = phoneRaw?.let { users.findByPhone(it).orElse(null) }
        val byPhoneNorm = phoneNorm?.let { users.findByPhone(it).orElse(null) }
        val byPhone = byPhoneRaw ?: byPhoneNorm
        val byEmail = users.findByEmailIgnoreCase(emailTrimmed).orElse(null)

        if (byPhone != null && byEmail != null && byPhone.id != byEmail.id) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "The phone number and email belong to different accounts. Use the matching phone and email or contact support."
            )
        }

        val existingUser = when {
            byPhone != null -> {
                val phoneUserEmail = byPhone.email
                if (!phoneUserEmail.isNullOrBlank() && !phoneUserEmail.trim().equals(emailTrimmed, ignoreCase = true)) {
                    throw ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This phone number is already registered with a different email address."
                    )
                }
                byPhone
            }
            byEmail != null -> byEmail
            else -> null
        }

        if (existingUser == null) {
            val emailHash = sha256Hex(emailTrimmed)
            if (users.findByEmailOriginalHashAndAccountStatus(emailHash, User.AccountStatus.DELETED).isPresent) {
                throw ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This email was previously used for a Shifa account. Use a different email or contact support."
                )
            }
        }

        val user = if (existingUser != null) {
            if (phoneNorm != null && !existingUser.phone.isNullOrBlank()) {
                val ep = existingUser.phone!!.trim()
                if (ep != phoneNorm && (phoneRaw == null || ep != phoneRaw.trim())) {
                    throw ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This email is already registered with a different phone number."
                    )
                }
            }
            // Existing account (e.g. patient): add DOCTOR role and doctor profile; copy patient avatar if present
            if (!existingUser.enabled) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN, "Account is disabled.")
            }
            // A key must never set an existing doctor's password (account takeover with someone else's address).
            if (userRoles.existsByUserIdAndRole(existingUser.id, Role.DOCTOR)) {
                throw CodedStatusException(
                    HttpStatus.CONFLICT,
                    "A doctor account with this email already exists. Sign in instead.",
                    ErrorCode.DOCTOR_EXISTS,
                )
            }
            requireAccountOwnership(existingUser, emailTrimmed, emailProven, r.currentPassword)
            val returningDoctor = !userRoles.existsByUserIdAndRole(existingUser.id, Role.DOCTOR)
            if (returningDoctor) {
                userRoles.save(
                    com.shifa.auth.domain.UserRole(user = existingUser, role = Role.DOCTOR)
                )
            }
            val patientProfile = patients.findByUserId(existingUser.id).orElse(null)
            val patientPhotoUrl = patientProfile?.photoUrl?.takeIf { it.isNotBlank() }
            if (doctors.findByUserId(existingUser.id).isEmpty) {
                val doc = DoctorProfile(
                    user = existingUser,
                    firstName = r.firstName.trim(),
                    lastName = r.lastName.trim(),
                    avatarUrl = patientPhotoUrl
                )
                doc.timeZone = r.timeZone?.takeIf { it.isNotBlank() } ?: doc.timeZone
                doctors.save(doc)
            } else {
                // Already has doctor profile: ensure avatar is set from patient if doctor has none
                val existingDoctor = doctors.findByUserId(existingUser.id).orElse(null)
                if (existingDoctor != null && returningDoctor) {
                    // The profile of a doctor side deleted earlier (anonymised, "Deleted Doctor"): it gets the new name.
                    existingDoctor.firstName = r.firstName.trim()
                    existingDoctor.lastName = r.lastName.trim()
                }
                if (existingDoctor != null && (existingDoctor.avatarUrl.isNullOrBlank()) && patientPhotoUrl != null) {
                    existingDoctor.avatarUrl = patientPhotoUrl
                }
                existingDoctor?.let(doctors::save)
            }
            existingUser.role = Role.DOCTOR
            // The patient side keeps its own password: registering here no longer changes the patient app's one.
            existingUser.setPassword(encoder.encode(r.password)!!, patientApp = false, dual = isDual(existingUser))
            if (existingUser.email.isNullOrBlank()) {
                existingUser.email = emailTrimmed
            }
            if (existingUser.phone.isNullOrBlank() && phoneNorm != null) {
                existingUser.phone = phoneNorm
            }
            users.save(existingUser)
            log.info("Added DOCTOR role and profile to existing user ${existingUser.id}")
            existingUser
        } else {
            if (phoneNorm != null) {
                if (users.findByPhone(phoneNorm).isPresent || phoneRaw?.let { users.findByPhone(it).isPresent } == true) {
                    throw ResponseStatusException(HttpStatus.CONFLICT, "Phone already registered")
                }
            }
            if (users.findByEmailIgnoreCase(emailTrimmed).isPresent) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Email already registered")
            }
            // New user: create user, DOCTOR role, and doctor profile
            users.save(
                User(
                    email = emailTrimmed,
                    phone = phoneNorm,
                    passwordHash = encoder.encode(r.password)!!,
                    role = Role.DOCTOR
                )
            ).also { newUser ->
                userRoles.save(
                    com.shifa.auth.domain.UserRole(user = newUser, role = Role.DOCTOR)
                )
                val doc = DoctorProfile(
                    user = newUser,
                    firstName = r.firstName.trim(),
                    lastName = r.lastName.trim()
                )
                doc.timeZone = r.timeZone?.takeIf { it.isNotBlank() } ?: doc.timeZone
                doctors.save(doc)
            }
        }

        // Consume the invitation key
        inv.consumed = true
        inv.consumedAt = OffsetDateTime.now()
        inv.consumedByUserId = user.id
        invites.save(inv)

        val principal = user.email?.takeIf { it.isNotBlank() } ?: user.phone
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Account must have email or phone")
        val tokenResult = jwt.generate(user.id, principal, Role.DOCTOR.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        return TokenResponse(
            token = tokenResult.token,
            forcePasswordReset = user.forcePasswordReset
        )
    }

    @PostMapping("/register-clinic-staff")
    fun registerClinicStaff(@RequestBody @Valid r: RegisterClinicStaffRequest): TokenResponse {
        PasswordPolicy.validate(r.password)?.let { msg ->
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, msg)
        }
        val inv = invites.findByKeyCode(r.key.trim())
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key")
        if (inv.consumed) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Key already used")
        }
        if (inv.isExpired()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Key expired")
        }
        if (inv.purpose != InvitationKey.PURPOSE_CLINIC_RECEPTIONIST_INVITE ||
            inv.clinic == null || inv.membershipRole == null
        ) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid key for clinic staff registration")
        }
        val clinic = clinics.findById(inv.clinic!!.id).orElseThrow {
            ResponseStatusException(HttpStatus.BAD_REQUEST, "Clinic no longer exists")
        }
        val membershipRole =
            inv.membershipRole ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid invitation")

        val phoneRaw = r.phone?.trim()?.takeIf { it.isNotBlank() }
        val phoneNorm = phoneRaw?.let { PhoneNormalizer.normalize(it) }
        if (phoneRaw != null && phoneNorm == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        }
        val emailTrimmed = r.email.trim().lowercase()

        inv.emailSentTo?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { intended ->
            if (emailTrimmed != intended) {
                throw ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Use the email address your invitation was sent to, or request a new invitation."
                )
            }
        }
        val emailProven = checkRegistrationEmailOtp(emailTrimmed, r.emailOtp)

        val byPhoneRaw = phoneRaw?.let { users.findByPhone(it).orElse(null) }
        val byPhoneNorm = phoneNorm?.let { users.findByPhone(it).orElse(null) }
        val byPhone = byPhoneRaw ?: byPhoneNorm
        val byEmail = users.findByEmailIgnoreCase(emailTrimmed).orElse(null)

        if (byPhone != null && byEmail != null && byPhone.id != byEmail.id) {
            throw ResponseStatusException(
                HttpStatus.CONFLICT,
                "The phone number and email belong to different accounts. Use the matching phone and email or contact support."
            )
        }

        val existingUser = when {
            byPhone != null -> {
                val phoneUserEmail = byPhone.email
                if (!phoneUserEmail.isNullOrBlank() && !phoneUserEmail.trim().equals(emailTrimmed, ignoreCase = true)) {
                    throw ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This phone number is already registered with a different email address."
                    )
                }
                byPhone
            }
            byEmail != null -> byEmail
            else -> null
        }

        if (existingUser == null) {
            val emailHash = sha256Hex(emailTrimmed)
            if (users.findByEmailOriginalHashAndAccountStatus(emailHash, User.AccountStatus.DELETED).isPresent) {
                throw ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This email was previously used for a Shifa account. Use a different email or contact support."
                )
            }
        }

        val user = if (existingUser != null) {
            if (phoneNorm != null && !existingUser.phone.isNullOrBlank()) {
                val ep = existingUser.phone!!.trim()
                if (ep != phoneNorm && (phoneRaw == null || ep != phoneRaw.trim())) {
                    throw ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This email is already registered with a different phone number."
                    )
                }
            }
            if (!existingUser.enabled) {
                throw ResponseStatusException(HttpStatus.FORBIDDEN, "Account is disabled.")
            }
            requireAccountOwnership(existingUser, emailTrimmed, emailProven, r.currentPassword)
            if (!userRoles.existsByUserIdAndRole(existingUser.id, Role.CLINIC_STAFF)) {
                userRoles.save(com.shifa.auth.domain.UserRole(user = existingUser, role = Role.CLINIC_STAFF))
            }
            // The patient side keeps its own password: registering here no longer changes the patient app's one.
            existingUser.setPassword(encoder.encode(r.password)!!, patientApp = false, dual = isDual(existingUser))
            if (existingUser.email.isNullOrBlank()) {
                existingUser.email = emailTrimmed
            }
            if (existingUser.phone.isNullOrBlank() && phoneNorm != null) {
                existingUser.phone = phoneNorm
            }
            users.save(existingUser)
            log.info("Ensured CLINIC_STAFF role on existing user ${existingUser.id} for clinic signup")
            existingUser
        } else {
            if (phoneNorm != null) {
                if (users.findByPhone(phoneNorm).isPresent || phoneRaw?.let { users.findByPhone(it).isPresent } == true) {
                    throw ResponseStatusException(HttpStatus.CONFLICT, "Phone already registered")
                }
            }
            if (users.findByEmailIgnoreCase(emailTrimmed).isPresent) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Email already registered")
            }
            users.save(
                User(
                    email = emailTrimmed,
                    phone = phoneNorm,
                    passwordHash = encoder.encode(r.password)!!,
                    role = Role.CLINIC_STAFF,
                ),
            ).also { newUser ->
                userRoles.save(com.shifa.auth.domain.UserRole(user = newUser, role = Role.CLINIC_STAFF))
            }
        }

        user.staffFirstName = r.firstName.trim()
        user.staffLastName = r.lastName.trim()
        val tzEffective = r.timeZone?.takeIf { it.isNotBlank() }
            ?: user.staffTimeZone?.takeIf { it.isNotBlank() }
            ?: "UTC"
        user.staffTimeZone = tzEffective
        val patientProfile = patients.findByUserId(user.id).orElse(null)
        val patientPhotoUrl = patientProfile?.photoUrl?.takeIf { it.isNotBlank() }
        if (user.staffPhotoUrl.isNullOrBlank() && patientPhotoUrl != null) {
            user.staffPhotoUrl = patientPhotoUrl
        }
        users.save(user)

        val existingMembership = clinicMemberships.findByClinic_IdAndUser_Id(clinic.id, user.id)
        if (existingMembership != null) {
            existingMembership.membershipRole = membershipRole
            existingMembership.active = true
            existingMembership.doctorProfile = null
            clinicMemberships.save(existingMembership)
        } else {
            clinicMemberships.save(
                com.shifa.clinics.domain.ClinicMembership(
                    clinic = clinic,
                    user = user,
                    membershipRole = membershipRole,
                ),
            )
        }

        inv.consumed = true
        inv.consumedAt = OffsetDateTime.now()
        inv.consumedByUserId = user.id
        invites.save(inv)

        val principal = user.email?.takeIf { it.isNotBlank() } ?: user.phone
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Account must have email or phone")
        val tokenResult = jwt.generate(user.id, principal, Role.CLINIC_STAFF.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC),
            ),
        )
        return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
    }

    // ---------- Login ----------

    /**
     * Accepts email OR phone as 'username'. Returns JWT on success.
     *
     * Admin panel: do not use ?app=admin — use POST /api/auth/admin/request-login-otp then /api/auth/admin/verify-login-otp (email 2FA).
     *
     * App-based role enforcement:
     * - Query param ?app=doctor or header X-App: doctor → requires DOCTOR role
     * - Query param ?app=patient or header X-App: patient → requires PATIENT role (auto-adds if missing for existing users)
     * - If app param/header not provided → uses user's primary role (backward compatibility)
     */
	
	@PostMapping("/login", produces = ["application/json"])
	fun login(
        @RequestBody @Valid r: LoginRequest,
        @RequestParam(required = false) app: String?,
        request: jakarta.servlet.http.HttpServletRequest
    ): TokenResponse {
		// Validate request
		if (r.username.isBlank()) {
			throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Username is required")
		}
		if (r.password.isBlank()) {
			throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is required")
		}

		val appTypeEarly = app?.lowercase() ?: request.getHeader("X-App")?.lowercase()
		if (appTypeEarly == "admin") {
			throw ResponseStatusException(
				HttpStatus.BAD_REQUEST,
				"Admin sign-in requires email verification. Use POST /api/auth/admin/request-login-otp and POST /api/auth/admin/verify-login-otp."
			)
		}

		val user = resolveUserForLogin(r.username.trim(), request)

		// Check if account is disabled
		if (!user.enabled) {
			userActivityService.logActivity(
				user = user,
				activityType = "LOGIN",
				success = false,
				failureReason = "Account disabled",
				request = request
			)
			throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is disabled")
		}

		// Check if account is locked
		if (user.isLocked()) {
			userActivityService.logActivity(
				user = user,
				activityType = "LOGIN",
				success = false,
				failureReason = "Account locked",
				request = request
			)
			throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is locked")
		}

		// The side the token is for checks its own password (V133): app=patient, or no app on a patient's own account
		// (the token role below falls back to users.role).
		val patientApp = appTypeEarly == "patient" || (appTypeEarly != "doctor" && user.role == Role.PATIENT)
		val passwordMatches = encoder.matches(r.password, user.passwordHashFor(patientApp))
		
		if (!passwordMatches) {
			userActivityService.logActivity(
				user = user,
				activityType = "LOGIN",
				success = false,
				failureReason = "Invalid password",
				request = request
			)
			userManagementService.incrementFailedLoginAttempts(user.id)
			// UIT B101: the same answer as an unknown identifier (resolveUserForLogin), so sign-in can't probe accounts.
			throw ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_INVALID_CREDENTIALS)
		}

		// Log successful login
		userActivityService.logActivity(
			user = user,
			activityType = "LOGIN",
			success = true,
			request = request
		)
		
		// Update last login
		// A patient-app sign-in on a split account doesn't clear the doctor side's failed attempts.
		userManagementService.updateLastLogin(user.id, resetFailures = !(patientApp && user.patientPasswordHash != null))

        // App-based role enforcement (multi-role support)
        val appType = app?.lowercase() ?: request.getHeader("X-App")?.lowercase()

        when (appType) {
            "doctor" -> {
                val okDoctorApp = userHasAppRole(user, Role.DOCTOR) || userHasAppRole(user, Role.CLINIC_STAFF)
                if (!okDoctorApp) {
                    userActivityService.logActivity(
                        user = user,
                        activityType = "LOGIN",
                        success = false,
                        failureReason = "Missing doctor app role",
                        request = request
                    )
                    throw ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Access denied: Doctor app requires DOCTOR or CLINIC_STAFF role"
                    )
                }
            }
            "patient" -> {
                if (!userHasAppRole(user, Role.PATIENT)) {
                    userActivityService.logActivity(
                        user = user,
                        activityType = "LOGIN",
                        success = false,
                        failureReason = "Patient account required",
                        request = request
                    )
                    throw ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You need to create a patient account first. Use Create Account in the patient app and link your doctor account."
                    )
                }
            }
        }

        val tokenRole = when (appType) {
            "doctor" -> if (userHasAppRole(user, Role.DOCTOR)) Role.DOCTOR else Role.CLINIC_STAFF
            "patient" -> Role.PATIENT
            else -> user.role
        }
		// Without ?app the role falls back to the account's own: an admin account would get an ADMIN token here
		// with the password alone, past the e-mail code.
		if (tokenRole == Role.ADMIN) {
			throw ResponseStatusException(
				HttpStatus.BAD_REQUEST,
				"Admin sign-in requires email verification. Use POST /api/auth/admin/request-login-otp and POST /api/auth/admin/verify-login-otp."
			)
		}
		val principal = user.username ?: user.email ?: user.phone!!
		val tokenResult = jwt.generate(user.id, principal, tokenRole.name)
		userSessions.save(
			UserSession(
				user = user,
				tokenJti = tokenResult.jti,
				expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
			)
		)
		return TokenResponse(
			token = tokenResult.token,
			forcePasswordReset = user.forcePasswordReset
		)
	}

    // ---------- Admin login: password + email OTP (2FA) ----------

    /**
     * Step 1: validate admin credentials and send a 6-digit code to the admin's email.
     * Does not return a JWT.
     */
    @PostMapping("/admin/request-login-otp", produces = ["application/json"])
    fun adminRequestLoginOtp(
        @RequestBody @Valid r: LoginRequest,
        request: jakarta.servlet.http.HttpServletRequest
    ): AdminLoginOtpSentResponse {
        val user = resolveUserForLogin(r.username.trim(), request)
        requireAdminSignInAllowed(user)
        if (!encoder.matches(r.password, user.passwordHash)) {
            userManagementService.incrementFailedLoginAttempts(user.id)
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_INVALID_CREDENTIALS)
        }
        if (!userHasAppRole(user, Role.ADMIN)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: This app requires ADMIN role")
        }
        val email = user.email?.trim()?.lowercase()
            ?: throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Admin account must have an email address for two-factor sign-in"
            )
        if (!emailOtpService.sendCode(email, EmailVerificationCode.PURPOSE_ADMIN_LOGIN)) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many verification requests. Please try again later.")
        }
        return AdminLoginOtpSentResponse(sent = true, emailHint = maskEmailHint(email))
    }

    /**
     * Step 2: re-check password, verify email OTP, issue ADMIN JWT.
     */
    @PostMapping("/admin/verify-login-otp", produces = ["application/json"])
    fun adminVerifyLoginOtp(
        @RequestBody @Valid r: AdminVerifyLoginOtpRequest,
        request: jakarta.servlet.http.HttpServletRequest
    ): TokenResponse {
        val user = resolveUserForLogin(r.username.trim(), request)
        requireAdminSignInAllowed(user)
        if (!encoder.matches(r.password, user.passwordHash)) {
            userManagementService.incrementFailedLoginAttempts(user.id)
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_INVALID_CREDENTIALS)
        }
        if (!userHasAppRole(user, Role.ADMIN)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: This app requires ADMIN role")
        }
        val email = user.email?.trim()?.lowercase()
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Admin account must have an email address")
        if (!emailOtpService.verify(email, r.code.trim(), EmailVerificationCode.PURPOSE_ADMIN_LOGIN)) {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired verification code")
        }
        userActivityService.logActivity(user = user, activityType = "LOGIN", success = true, request = request)
        userManagementService.updateLastLogin(user.id)
        val principal = user.username ?: user.email ?: user.phone!!
        val tokenResult = jwt.generate(user.id, principal, Role.ADMIN.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        return TokenResponse(token = tokenResult.token, forcePasswordReset = user.forcePasswordReset)
    }

    // ---------- Register Patient ----------

    /**
     * Creates a PATIENT user, saves PatientProfile, and returns JWT.
     * Verification: email + emailOtp, or Uzbek phone + smsOtp (no email).
     */
    @PostMapping("/register-patient")
    fun registerPatient(@RequestBody @Valid r: RegisterPatientRequest): TokenResponse {
        val emailTrimmed = r.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (emailTrimmed != null && !emailTrimmed.contains('@')) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid email address")
        }
        val phoneRaw = r.phone?.trim()?.takeIf { it.isNotBlank() }
        val phoneNormalized = phoneRaw?.let { PhoneNormalizer.normalize(it) }
        if (phoneRaw != null && phoneNormalized == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
        }
        if (emailTrimmed == null && phoneNormalized == null) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Email or phone number is required")
        }

        when {
            emailTrimmed != null -> {
                if (r.emailOtp.isNullOrBlank()) {
                    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Email verification code required")
                }
                if (!emailOtpService.verify(emailTrimmed, r.emailOtp!!)) {
                    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired email verification code")
                }
            }
            phoneNormalized != null && PhoneNormalizer.isUzbekMobile(phoneNormalized) -> {
                if (r.smsOtp.isNullOrBlank()) {
                    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "SMS verification code required")
                }
                if (!smsOtpService.verify(phoneNormalized, r.smsOtp!!)) {
                    throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired SMS verification code")
                }
            }
            else -> {
                throw ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email is required for non-Uzbek phone numbers"
                )
            }
        }

        PasswordPolicy.validate(r.password)?.let { msg ->
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, msg)
        }
        emailTrimmed?.let { email ->
            if (users.findByEmail(email).isPresent) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Email already registered")
            }
        }
        phoneNormalized?.let { pn ->
            if (users.findByPhone(pn).isPresent || phoneRaw?.let { users.findByPhone(it).isPresent } == true) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Phone already registered")
            }
            if (patients.findByPhoneNormalized(pn).isPresent) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Patient with this phone number already exists.")
            }
        }

        val user = users.save(
            User(
                email = emailTrimmed,
                phone = phoneNormalized,
                passwordHash = encoder.encode(r.password)!!,
                role = Role.PATIENT,
                emailVerified = emailTrimmed != null,
            )
        )

        userRoles.save(
            com.shifa.auth.domain.UserRole(
                user = user,
                role = Role.PATIENT
            )
        )

        val patientProfile = com.shifa.patients.domain.PatientProfile(
            fullName = "${r.firstName.trim()} ${r.lastName.trim()}".trim(),
            phone = phoneNormalized ?: phoneRaw,
            phoneNormalized = phoneNormalized,
            email = emailTrimmed,
            address = r.address?.trim(),
            birthDate = r.birthDate?.let { java.time.LocalDate.parse(it) },
            gender = r.gender?.trim()?.takeIf { it.isNotEmpty() },
            language = r.language?.trim(),
            documents = mutableListOf()
        )
        patientProfile.user = user
        patients.save(patientProfile)

        val principal = emailTrimmed ?: phoneNormalized!!
        val tokenResult = jwt.generate(user.id, principal, user.role.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        return TokenResponse(
            token = tokenResult.token,
            forcePasswordReset = user.forcePasswordReset
        )
    }

    // ---------- Change/Reset Password ----------
    // For normal change: requires currentPassword + newPassword.
    // For forced reset (forcePasswordReset=true): only newPassword needed.

    // ---------- Forgot Password ----------

    /**
     * Reset password using either:
     * 1. Firebase ID token (legacy phone OTP flow) — idToken field
     * 2. Email OTP (new flow) — email + emailOtp fields
     * Returns JWT for auto-login after password reset.
     */
    /**
     * Checks a forgot-password e-mail code without using it up (BE-26), so the app can say "wrong code" before asking
     * for the new password; `forgot-password-reset` still needs the same code. A wrong code counts as an attempt.
     * 200 `{"valid": true}`; 400 `EMAIL_OTP_INVALID` (also for an unknown account) or `EMAIL_OTP_EXPIRED`.
     */
    @PostMapping("/verify-forgot-password-otp")
    fun verifyForgotPasswordOtp(@RequestBody @Valid r: VerifyForgotPasswordOtpRequest): Map<String, Boolean> {
        // UIT B101: e-mail identifiers only (the apps send nothing else), keyed by what was typed: an unknown address
        // has its counted request under the same key, so it expires the same way. A phone's code is checked at the reset.
        val otpEmail = r.email.trim().lowercase().takeIf { '@' in it }
        val result = otpEmail?.let {
            emailOtpService.check(it, r.code.trim(), com.shifa.auth.domain.EmailVerificationCode.PURPOSE_FORGOT_PASSWORD, consume = false)
        } ?: com.shifa.auth.application.EmailOtpService.OtpCheck.INVALID
        return when (result) {
            com.shifa.auth.application.EmailOtpService.OtpCheck.VALID -> mapOf("valid" to true)
            com.shifa.auth.application.EmailOtpService.OtpCheck.EXPIRED -> throw CodedStatusException(
                HttpStatus.BAD_REQUEST,
                "The verification code has expired. Request a new one.",
                ErrorCode.EMAIL_OTP_EXPIRED,
            )
            com.shifa.auth.application.EmailOtpService.OtpCheck.INVALID -> throw CodedStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid verification code.",
                ErrorCode.EMAIL_OTP_INVALID,
            )
        }
    }

    @PostMapping("/forgot-password-reset")
    fun forgotPasswordReset(
        @RequestBody @Valid r: ForgotPasswordResetRequest,
        @RequestParam(required = false) app: String?,
        request: jakarta.servlet.http.HttpServletRequest
    ): TokenResponse {
        PasswordPolicy.validate(r.newPassword)?.let { msg ->
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, msg)
        }

        val user = if (!r.email.isNullOrBlank() && !r.emailOtp.isNullOrBlank()) {
            // send-forgot-password-otp returns channel="email" whenever the account has an
            // email, even when the caller supplied a phone number. Resolve the account from
            // either form, then verify the code against the address it was actually sent to.
            // UIT B101: an unknown identifier or one without an e-mail is a wrong code too, not a 404 or 400.
            val resolved = forgotPasswordAccount(r.email.trim())
            val otpEmail = resolved?.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (resolved == null || otpEmail == null || !emailOtpService.verify(otpEmail, r.emailOtp.trim(),
                    com.shifa.auth.domain.EmailVerificationCode.PURPOSE_FORGOT_PASSWORD)) {
                throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired verification code")
            }
            resolved
        } else if (!r.phone.isNullOrBlank() && !r.smsOtp.isNullOrBlank()) {
            val phoneNorm = PhoneNormalizer.normalize(r.phone.trim())
                ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
            val account = forgotPasswordAccount(r.phone.trim())
            val accountEmail = account?.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val code = r.smsOtp.trim()
            // The SMS code, or the e-mailed one it fell back to when the provider refused the SMS (UIT B101).
            val valid = smsOtpService.verify(phoneNorm, code, com.shifa.auth.domain.SmsVerificationCode.PURPOSE_FORGOT_PASSWORD) ||
                (accountEmail != null &&
                    emailOtpService.verify(accountEmail, code, com.shifa.auth.domain.EmailVerificationCode.PURPOSE_FORGOT_PASSWORD))
            if (!valid || account == null) {
                throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired verification code")
            }
            account
        } else if (!r.idToken.isNullOrBlank()) {
            // Legacy flow: Firebase phone OTP
            if (!firebaseAuthService.isConfigured()) {
                throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Firebase verification not configured")
            }
            val decodedToken = firebaseAuthService.verifyIdToken(r.idToken)
                .orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired token") }
            val phone = firebaseAuthService.getPhoneNumberByUid(decodedToken.uid)
                ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Phone number not found")
            users.findByPhone(phone).orElse(null)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "User not found")
        } else {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Provide email+emailOtp, phone+smsOtp, or idToken"
            )
        }

        if (!user.enabled) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Account is disabled")
        }
        val appType = r.app?.trim()?.lowercase()
            ?: app?.trim()?.lowercase()
            ?: request.getHeader("X-App")?.trim()?.lowercase()
        // Choose token role by app context first (prevents admin app from receiving doctor token),
        // then fall back to backward-compatible priority.
        val tokenRole = when (appType) {
            "admin" -> {
                when {
                    userRoles.existsByUserIdAndRole(user.id, Role.ADMIN) -> Role.ADMIN
                    user.role == Role.ADMIN -> Role.ADMIN
                    else -> throw ResponseStatusException(HttpStatus.FORBIDDEN, "No admin account found")
                }
            }
            "doctor" -> {
                when {
                    userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR) -> Role.DOCTOR
                    user.role == Role.DOCTOR -> Role.DOCTOR
                    else -> throw ResponseStatusException(HttpStatus.FORBIDDEN, "No doctor account found")
                }
            }
            "patient" -> {
                when {
                    userRoles.existsByUserIdAndRole(user.id, Role.PATIENT) -> Role.PATIENT
                    user.role == Role.PATIENT -> Role.PATIENT
                    else -> throw ResponseStatusException(HttpStatus.FORBIDDEN, "No patient account found")
                }
            }
            else -> when {
                // Backward compatibility for callers that do not send app.
                userRoles.existsByUserIdAndRole(user.id, Role.DOCTOR) -> Role.DOCTOR
                userRoles.existsByUserIdAndRole(user.id, Role.PATIENT) -> Role.PATIENT
                userRoles.existsByUserIdAndRole(user.id, Role.ADMIN) -> Role.ADMIN
                user.role == Role.DOCTOR -> Role.DOCTOR
                user.role == Role.PATIENT -> Role.PATIENT
                user.role == Role.ADMIN -> Role.ADMIN
                else -> throw ResponseStatusException(HttpStatus.FORBIDDEN, "No doctor, patient, or admin account found")
            }
        }
        user.setPassword(encoder.encode(r.newPassword)!!, patientApp = tokenRole == Role.PATIENT, dual = isDual(user))
        user.forcePasswordReset = false
        // Clear lockout so the next login can use the new password immediately
        // (reset already proves ownership via OTP / Firebase token).
        user.lockedUntil = null
        user.failedLoginAttempts = 0
        users.save(user)
        // Whoever held a token under the old password is signed out; this request gets a new session below.
        userManagementService.revokeSessionsExcept(user.id, keepJti = null)
        if (tokenRole == Role.ADMIN) {
            // No session: an admin signs in with the new password and the e-mailed code. A token here would be a way
            // into the panel with one factor. The empty token keeps the response shape; the panel does not read it.
            return TokenResponse(token = "", forcePasswordReset = false)
        }
        val principal = user.email ?: user.phone!!
        val tokenResult = jwt.generate(user.id, principal, tokenRole.name)
        userSessions.save(
            UserSession(
                user = user,
                tokenJti = tokenResult.jti,
                expiresAt = OffsetDateTime.ofInstant(tokenResult.expiresAt, ZoneOffset.UTC)
            )
        )
        return TokenResponse(token = tokenResult.token, forcePasswordReset = false)
    }

    @PostMapping("/reset-password")
    fun resetPassword(
        @RequestBody @Valid r: ChangePasswordRequest,
        @AuthenticationPrincipal principal: UserDetails,
        request: jakarta.servlet.http.HttpServletRequest,
    ): Map<String, String> {
        // SECURITY (NEW): Enforce strong password for new password; never log password.
        PasswordPolicy.validate(r.newPassword)?.let { msg ->
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, msg)
        }
        val userId = principal.username.toLong()
        val user = users.findById(userId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "User not found") }
        // Which app's password: the one the caller's token was issued for.
        val patientApp = bearerRole(request) == Role.PATIENT.name

        if (!user.forcePasswordReset) {
            if (r.currentPassword.isNullOrBlank()) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is required")
            }
            if (!encoder.matches(r.currentPassword, user.passwordHashFor(patientApp))) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect")
            }
        }

        user.setPassword(encoder.encode(r.newPassword)!!, patientApp, isDual(user))
        user.forcePasswordReset = false
        users.save(user)
        // The caller stays signed in; every other session of the account ends with the old password.
        userManagementService.revokeSessionsExcept(user.id, keepJti = bearerJti(request))

        return mapOf("message" to "Password updated successfully")
    }

    /** Sign-out: ends the session of the token this request came with and nothing else. Every role and admin level. */
    @PostMapping("/logout")
    fun logout(
        @AuthenticationPrincipal principal: UserDetails,
        request: jakarta.servlet.http.HttpServletRequest,
    ): org.springframework.http.ResponseEntity<Void> {
        bearerJti(request)?.let { userManagementService.revokeSession(principal.username.toLong(), it) }
        return org.springframework.http.ResponseEntity.noContent().build()
    }

    /** A hash no password matches: an unknown identifier pays for one hash check too, so timing doesn't tell. */
    private val unknownAccountHash by lazy { encoder.encode(java.util.UUID.randomUUID().toString()) }

    private fun resolveUserForLogin(username: String, request: jakarta.servlet.http.HttpServletRequest): User {
        return try {
            users.findByUsername(username).orElseGet {
                users.findByEmailIgnoreCase(username).orElseGet {
                    users.findByPhone(username).orElseGet {
                        PhoneNormalizer.normalize(username)?.let { normalized ->
                            users.findByPhone(normalized).orElse(null)
                        } ?: throw run {
                            val clientIp = request.getHeader("X-Forwarded-For")?.split(",")?.firstOrNull()?.trim()
                                ?: request.remoteAddr
                            log.warn("Failed login attempt (unknown identifier) from ip={} path={}", clientIp, request.servletPath)
                            encoder.matches(username, unknownAccountHash) // as slow as a real password check
                            ResponseStatusException(HttpStatus.UNAUTHORIZED, MSG_INVALID_CREDENTIALS)
                        }
                    }
                }
            }
        } catch (e: ResponseStatusException) {
            throw e
        } catch (e: Exception) {
            log.error("Login unexpected exception: ${e.message}", e)
            throw ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Login error")
        }
    }

    /**
     * The admin sign-in names a disabled and a locked account by `code`. Status, message and the order of the checks
     * are the old ones: the message already told the two apart before the password is looked at, so the code reveals
     * nothing new, and a locked account must not say whether the password was right.
     */
    private fun requireAdminSignInAllowed(user: User) {
        if (!user.enabled) {
            throw CodedStatusException(HttpStatus.UNAUTHORIZED, "Account is disabled", ErrorCode.ACCOUNT_DISABLED)
        }
        if (user.isLocked()) {
            throw CodedStatusException(HttpStatus.UNAUTHORIZED, "Account is locked", ErrorCode.ACCOUNT_LOCKED)
        }
    }

    /** The session id (`jti`) of the bearer token this request came with. */
    private fun bearerJti(request: jakarta.servlet.http.HttpServletRequest): String? =
        request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()
            ?.let { runCatching { jwt.parse(it).id }.getOrNull() }

    private fun bearerRole(request: jakarta.servlet.http.HttpServletRequest): String? =
        request.getHeader("Authorization")?.removePrefix("Bearer ")?.trim()
            ?.let { runCatching { jwt.parse(it)["role"]?.toString() }.getOrNull() }

    /** A patient that is also a doctor, staff or admin: each app keeps its own password ([User.setPassword]). */
    private fun isDual(user: User): Boolean {
        val roles = userRoles.rolesOf(user)
        return Role.PATIENT in roles && roles.any { it != Role.PATIENT }
    }

    private fun userHasAppRole(user: User, requiredRole: Role): Boolean {
        val roleRows = userRoles.findByUserId(user.id)
        return if (roleRows.isEmpty()) {
            user.role == requiredRole
        } else {
            roleRows.any { it.role == requiredRole }
        }
    }

    /** Whether [user] may reset the password of [appType]'s side: refused accounts get no code (UIT B101). */
    private fun canResetForApp(user: User, appType: String?): Boolean =
        when (appType) {
            "doctor" -> {
                val hasDoctorRole = userHasAppRole(user, Role.DOCTOR)
                if (hasDoctorRole) {
                    doctors.findByUserId(user.id).isPresent
                } else {
                    userHasAppRole(user, Role.CLINIC_STAFF) && clinicMemberships.findByUserIdAndActiveTrue(user.id).isNotEmpty()
                }
            }
            "patient" -> userHasAppRole(user, Role.PATIENT) && patients.findByUserId(user.id).isPresent
            "admin" -> userHasAppRole(user, Role.ADMIN)
            else -> true
        }

    /**
     * A registration's e-mail code, when sent: true once valid; a wrong or expired one is a coded 400. Absent: false
     * (still optional for store builds that never send it).
     */
    private fun checkRegistrationEmailOtp(email: String, otp: String?): Boolean {
        val code = otp?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return when (emailOtpService.check(email, code, com.shifa.auth.domain.EmailVerificationCode.PURPOSE_REGISTRATION)) {
            com.shifa.auth.application.EmailOtpService.OtpCheck.VALID -> true
            com.shifa.auth.application.EmailOtpService.OtpCheck.EXPIRED -> throw CodedStatusException(
                HttpStatus.BAD_REQUEST,
                "The verification code has expired. Request a new one.",
                ErrorCode.EMAIL_OTP_EXPIRED,
            )
            com.shifa.auth.application.EmailOtpService.OtpCheck.INVALID -> throw CodedStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid verification code.",
                ErrorCode.EMAIL_OTP_INVALID,
            )
        }
    }

    /**
     * Registration may add a role to an existing account only when the caller proves it is theirs: a valid code sent
     * to that account's own e-mail, or its current password. An invitation key proves nothing about the account.
     */
    private fun requireAccountOwnership(existing: User, email: String, emailProven: Boolean, currentPassword: String?) {
        val ownEmail = existing.email?.trim()?.equals(email, ignoreCase = true) == true
        if (emailProven && ownEmail) return
        val password = currentPassword?.takeIf { it.isNotEmpty() }
        // Only the doctor/staff side's password: registration replaces it, so the patient app's one proves nothing here.
        if (password != null && encoder.matches(password, existing.passwordHash)) return
        throw CodedStatusException(
            HttpStatus.CONFLICT,
            "This email already has a Shifa account. Confirm it with the code sent to that email or its current password.",
            ErrorCode.OWNERSHIP_REQUIRED,
        )
    }

    private fun maskEmailHint(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0 || at >= email.length - 1) return "***"
        val local = email.substring(0, at)
        val domain = email.substring(at + 1)
        val first = local.firstOrNull() ?: '*'
        return "$first***@$domain"
    }

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun smsPurposeToEmailPurpose(smsPurpose: String): String = when (smsPurpose) {
        com.shifa.auth.domain.SmsVerificationCode.PURPOSE_FORGOT_PASSWORD ->
            com.shifa.auth.domain.EmailVerificationCode.PURPOSE_FORGOT_PASSWORD
        com.shifa.auth.domain.SmsVerificationCode.PURPOSE_ACCOUNT_DELETION ->
            com.shifa.auth.domain.EmailVerificationCode.PURPOSE_ACCOUNT_DELETION
        else -> com.shifa.auth.domain.EmailVerificationCode.PURPOSE_REGISTRATION
    }

    private fun sendEmailOtpChannelOrThrow(
        email: String,
        purpose: String,
        smsFallback: Boolean = false,
    ): SendOtpChannelResponse {
        if (!emailOtpService.sendCode(email, purpose)) {
            throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, MSG_OTP_RATE_LIMIT)
        }
        return SendOtpChannelResponse(channel = "email", smsFallbackUsed = smsFallback)
    }

    private fun shouldFallbackSmsToEmail(reason: com.shifa.auth.application.SmsOtpSendFailure): Boolean =
        reason == com.shifa.auth.application.SmsOtpSendFailure.SMS_PROVIDER_FAILED ||
            reason == com.shifa.auth.application.SmsOtpSendFailure.SMS_SEND_LIMIT_REACHED ||
            reason == com.shifa.auth.application.SmsOtpSendFailure.RATE_LIMITED

    private fun throwSmsOtpFailure(result: com.shifa.auth.application.SmsOtpSendResult.Failure): Nothing {
        when (result.reason) {
            // Cap reached with no fallback email: force the client onto the email path.
            com.shifa.auth.application.SmsOtpSendFailure.SMS_SEND_LIMIT_REACHED,
            com.shifa.auth.application.SmsOtpSendFailure.RATE_LIMITED ->
                throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_SMS_LIMIT_USE_EMAIL)
            com.shifa.auth.application.SmsOtpSendFailure.INVALID_PHONE ->
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number")
            com.shifa.auth.application.SmsOtpSendFailure.SMS_PROVIDER_FAILED ->
                throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_SMS_UNAVAILABLE)
        }
    }

    private companion object {
        /**
         * Every failed password sign-in, unknown account or wrong password (UIT B101). The legacy wrong-password text:
         * patient app builds up to 1.2.x show it as "Incorrect password…", where "Invalid credentials" reads "No
         * account found…".
         */
        const val MSG_INVALID_CREDENTIALS = "Invalid credentials - password mismatch"
        const val MSG_OTP_RATE_LIMIT = "Too many verification requests. Please try again later."
        const val MSG_SMS_UNAVAILABLE =
            "SMS could not be sent. Please use email verification or contact support."
        const val MSG_SMS_LIMIT_USE_EMAIL =
            "SMS could not be sent. Please use email verification or contact support."
    }
}
