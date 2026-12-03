package com.shifa.auth.application

import com.shifa.auth.domain.EmailVerificationCode
import com.shifa.auth.domain.SmsVerificationCode
import com.shifa.auth.infrastructure.EmailSenderService
import com.shifa.auth.infrastructure.EmailVerificationCodeRepository
import com.shifa.auth.infrastructure.SmsVerificationCodeRepository
import com.shifa.notifications.application.NotificationService
import com.shifa.notifications.domain.DevSmsSendResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * UIT B101: the code requests anyone can make answer before the provider does, so a slow DevSMS or SMTP can't tell an
 * account that gets a code from one that doesn't; and both count against the same hourly cap.
 */
class OtpRequestCodeTest {

    private val phone = "+998901234567"

    @Test
    fun `an sms code request answers while the provider is still blocked, and a refusal runs the fallback there`() {
        val repo = mock(SmsVerificationCodeRepository::class.java)
        val notifications = mock(NotificationService::class.java)
        val release = CountDownLatch(1)
        val fellBack = CountDownLatch(1)
        `when`(notifications.sendSms(anyString(), anyString())).thenAnswer {
            release.await(10, TimeUnit.SECONDS)
            DevSmsSendResult(success = false, errorMessage = "template not approved")
        }
        val service = SmsOtpService(repo, notifications)

        assertTrue(service.requestCode(phone, SmsVerificationCode.PURPOSE_LOGIN, send = true) { fellBack.countDown() })
        assertFalse(fellBack.await(200, TimeUnit.MILLISECONDS)) // returned before the provider answered
        release.countDown()
        assertTrue(fellBack.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `an sms request that sends nothing still counts, and the cap refuses both alike`() {
        val repo = mock(SmsVerificationCodeRepository::class.java)
        val notifications = mock(NotificationService::class.java)
        val service = SmsOtpService(repo, notifications)

        assertTrue(service.requestCode(phone, SmsVerificationCode.PURPOSE_LOGIN, send = false))
        verify(repo).save(any(SmsVerificationCode::class.java) ?: SmsVerificationCode(phone = phone, code = "0", purpose = "x"))
        verify(notifications, never()).sendSms(anyString(), anyString())

        `when`(repo.countByPhoneAndPurposeAndCreatedAtAfter(anyString(), anyString(), any() ?: java.time.OffsetDateTime.now())).thenReturn(3L)
        assertFalse(service.requestCode(phone, SmsVerificationCode.PURPOSE_LOGIN, send = false))
        assertFalse(service.requestCode(phone, SmsVerificationCode.PURPOSE_LOGIN, send = true))
    }

    @Test
    fun `inside a transaction the sms goes out only after the commit, and never after a rollback`() {
        val repo = mock(SmsVerificationCodeRepository::class.java)
        val notifications = mock(NotificationService::class.java)
        val sent = CountDownLatch(2)
        `when`(notifications.sendSms(anyString(), anyString())).thenAnswer {
            sent.countDown()
            DevSmsSendResult(success = true)
        }
        val service = SmsOtpService(repo, notifications)

        for (commit in listOf(false, true)) {
            TransactionSynchronizationManager.initSynchronization()
            try {
                assertTrue(service.requestCode(phone, SmsVerificationCode.PURPOSE_LOGIN, send = true))
                Thread.sleep(200)
                assertEquals(2L, sent.count) // nothing before the transaction ends
                val status = if (commit) TransactionSynchronization.STATUS_COMMITTED else TransactionSynchronization.STATUS_ROLLED_BACK
                TransactionSynchronizationManager.getSynchronizations().forEach {
                    if (commit) it.afterCommit()
                    it.afterCompletion(status)
                }
            } finally {
                TransactionSynchronizationManager.clearSynchronization()
            }
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (sent.count > 1L && System.currentTimeMillis() < deadline) Thread.sleep(20)
        Thread.sleep(200)
        assertEquals(1L, sent.count) // the committed one only
    }

    @Test
    fun `an e-mail code request answers while SMTP is still blocked`() {
        val repo = mock(EmailVerificationCodeRepository::class.java)
        val sender = mock(EmailSenderService::class.java)
        val release = CountDownLatch(1)
        val sent = CountDownLatch(1)
        `when`(sender.sendOtpEmail(anyString(), anyString(), anyString())).thenAnswer {
            release.await(10, TimeUnit.SECONDS)
            sent.countDown()
        }
        val service = EmailOtpService(repo, sender)

        assertTrue(service.requestCode("doc@example.com", EmailVerificationCode.PURPOSE_LOGIN, send = true))
        assertFalse(sent.await(200, TimeUnit.MILLISECONDS))
        release.countDown()
        assertTrue(sent.await(5, TimeUnit.SECONDS))
    }
}
