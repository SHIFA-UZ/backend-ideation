package com.shifa.auth.application

import com.shifa.auth.infrastructure.EmailSenderService

import com.shifa.auth.domain.EmailVerificationCode
import com.shifa.auth.infrastructure.EmailVerificationCodeRepository
import org.slf4j.LoggerFactory
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/**
 * DB-backed email OTP service. Generates codes, persists them, sends via Brevo SMTP,
 * and verifies on submission. Rate-limited to 5 requests per email per hour per purpose.
 */
@Service
class EmailOtpService(
    private val repo: EmailVerificationCodeRepository,
    private val emailSender: EmailSenderService
) {
    private val log = LoggerFactory.getLogger(EmailOtpService::class.java)

    // SecureRandom: the code is a credential, a predictable generator is not enough.
    private val random = java.security.SecureRandom()

    private fun generateCode(): String = (100_000 + random.nextInt(900_000)).toString()

    /**
     * Generate a code, persist it, and send the email. Returns true on success.
     * Rate-limited: max 5 codes per email+purpose per hour.
     */
    fun sendCode(email: String, purpose: String): Boolean {
        val normalized = email.trim().lowercase()
        val code = persistNewCode(normalized, purpose) ?: return false
        emailSender.sendOtpEmail(normalized, code, purpose)
        return true
    }

    /**
     * For the code requests anyone can make (sign-in, password reset; UIT B101): counted against the same hourly cap
     * whether or not [send], and the e-mail goes out on a virtual thread, so neither the answer nor its timing says
     * whether an account exists. False past the cap. A failed send is only logged ([EmailSenderService] does).
     */
    @Transactional
    fun requestCode(email: String, purpose: String, send: Boolean): Boolean {
        val normalized = email.trim().lowercase()
        val code = persistNewCode(normalized, purpose) ?: return false
        if (send) {
            com.shifa.shared.util.afterCommit {
                Thread.startVirtualThread { runCatching { emailSender.sendOtpEmail(normalized, code, purpose) } }
            }
        }
        return true
    }

    @Transactional
    fun persistNewCode(email: String, purpose: String): String? {
        val oneHourAgo = OffsetDateTime.now().minusHours(1)
        val recentCount = repo.countByEmailAndPurposeAndCreatedAtAfter(email, purpose, oneHourAgo)
        if (recentCount >= 5) {
            log.warn("Rate limit reached for {} [{}]", email.take(3) + "***", purpose)
            return null
        }
        val code = generateCode()
        repo.save(
            EmailVerificationCode(
                email = email,
                code = code,
                purpose = purpose,
            )
        )
        return code
    }

    /**
     * Verify a code. Returns true if valid (correct code, not expired, under max attempts).
     * On success, marks the code as verified. On failure, increments attempt counter.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    fun verify(email: String, code: String): Boolean {
        val normalized = email.trim().lowercase()
        val entry = repo.findTopByEmailAndPurposeAndVerifiedFalseOrderByCreatedAtDesc(
            normalized, EmailVerificationCode.PURPOSE_REGISTRATION
        ).orElse(null)
        return verifyEntry(entry, code)
    }

    /**
     * Verify a code for a specific purpose. Preferred over [verify] for clarity.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    fun verify(email: String, code: String, purpose: String): Boolean {
        val normalized = email.trim().lowercase()
        val entry = repo.findTopByEmailAndPurposeAndVerifiedFalseOrderByCreatedAtDesc(normalized, purpose)
            .orElse(null)
        return verifyEntry(entry, code)
    }

    /** The outcome of [check]: the app tells a mistyped code from one that ran out. */
    enum class OtpCheck { VALID, INVALID, EXPIRED }

    /**
     * Like [verify] for [purpose], but says why a code failed: [OtpCheck.EXPIRED] when the latest unverified code
     * for the address has run out, else [OtpCheck.INVALID]. A valid code is marked verified (single use) unless
     * [consume] is false (the forgot-password pre-check, BE-26); a wrong code always counts as an attempt.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    fun check(email: String, code: String, purpose: String, consume: Boolean = true): OtpCheck {
        val normalized = email.trim().lowercase()
        val entry = repo.findTopByEmailAndPurposeAndVerifiedFalseOrderByCreatedAtDesc(normalized, purpose)
            .orElse(null)
        return when {
            entry != null && entry.isExpired() -> OtpCheck.EXPIRED
            verifyEntry(entry, code, consume) -> OtpCheck.VALID
            else -> OtpCheck.INVALID
        }
    }

    private fun verifyEntry(entry: EmailVerificationCode?, code: String, consume: Boolean = true): Boolean {
        if (entry == null) return false
        if (entry.isExpired()) return false
        if (entry.attempts >= EmailVerificationCode.MAX_ATTEMPTS) return false
        if (entry.code != code.trim()) {
            entry.attempts++
            repo.save(entry)
            return false
        }
        if (!consume) return true
        entry.verified = true
        repo.save(entry)
        return true
    }

    /**
     * Legacy compatibility: store and get code (used by existing endpoints that
     * already handle sending). Returns the generated code.
     */
    @Transactional
    fun storeAndGetCode(email: String): String {
        val normalized = email.trim().lowercase()
        val code = generateCode()
        repo.save(EmailVerificationCode(
            email = normalized,
            code = code,
            purpose = EmailVerificationCode.PURPOSE_REGISTRATION
        ))
        log.info("Email OTP stored for {} (expires in 10 min)", normalized.take(3) + "***")
        return code
    }

    internal fun clear(email: String) {
        // No-op for DB-backed; codes expire naturally or get verified
    }

    @Scheduled(fixedRate = 3600000) // every hour
    @SchedulerLock(name = "email-otp-cleanup", lockAtLeastFor = "PT20S")
    @Transactional
    fun cleanupExpired() {
        repo.deleteExpired(OffsetDateTime.now())
    }
}
