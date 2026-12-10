package com.shifa.ai.domain

import java.time.Duration
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VisitRecordingRulesTest {
    private val now: Instant = Instant.parse("2026-12-09T09:00:00Z")
    private val key = "visit-recordings/9/a.m4a"

    /** A recording whose text is still to be written down from its audio. */
    private fun toWriteDown(
        attempts: Int = 1,
        lastAttempt: Duration? = Duration.ofMinutes(10),
        audioKey: String? = key,
        status: VisitRecording.Status = VisitRecording.Status.TRANSCRIBING,
    ) = VisitRecording(
        doctorId = 9,
        status = status,
        recordedAt = now.minus(Duration.ofDays(1)),
        audioKey = audioKey,
        attempts = attempts,
        lastAttemptAt = lastAttempt?.let { now.minus(it) },
    )

    /** A recording that has its text and its visit: the notes are to be written. */
    private fun toTurnIntoNotes(
        attempts: Int = 1,
        lastAttempt: Duration? = Duration.ofMinutes(10),
        status: VisitRecording.Status = VisitRecording.Status.WRITING,
        appointmentId: Long? = 55,
    ) = VisitRecording(
        doctorId = 9,
        status = status,
        recordedAt = now.minus(Duration.ofDays(1)),
        transcript = "Tishim og'riyapti.",
        attempts = attempts,
        lastAttemptAt = lastAttempt?.let { now.minus(it) },
        patientId = 11,
        appointmentId = appointmentId,
    )

    @Test
    fun `the wait before the next try grows from five minutes to three hours`() {
        assertEquals(Duration.ofMinutes(5), VisitRecordingRules.waitAfter(1))
        assertEquals(Duration.ofMinutes(15), VisitRecordingRules.waitAfter(2))
        assertEquals(Duration.ofHours(1), VisitRecordingRules.waitAfter(3))
        assertEquals(Duration.ofHours(3), VisitRecordingRules.waitAfter(4))
    }

    @Test
    fun `a failed or cut-off try of either step is tried again once its wait is over`() {
        assertTrue(VisitRecordingRules.due(toWriteDown(attempts = 1, lastAttempt = Duration.ofMinutes(5)), now))
        assertFalse(VisitRecordingRules.due(toWriteDown(attempts = 1, lastAttempt = Duration.ofMinutes(4)), now))
        assertFalse(VisitRecordingRules.due(toWriteDown(attempts = 2, lastAttempt = Duration.ofMinutes(10)), now))
        assertTrue(VisitRecordingRules.due(toWriteDown(attempts = 2, lastAttempt = Duration.ofMinutes(15)), now))
        assertTrue(VisitRecordingRules.due(toWriteDown(attempts = 0, lastAttempt = null), now))

        assertTrue(VisitRecordingRules.due(toTurnIntoNotes(attempts = 1, lastAttempt = Duration.ofMinutes(5)), now))
        assertFalse(VisitRecordingRules.due(toTurnIntoNotes(attempts = 1, lastAttempt = Duration.ofMinutes(4)), now))
    }

    @Test
    fun `no automatic try without what the step needs, after the fifth, or when no step is open`() {
        val longAgo = Duration.ofDays(2)

        assertFalse(VisitRecordingRules.due(toWriteDown(audioKey = null, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toTurnIntoNotes(appointmentId = null, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toWriteDown(attempts = 5, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toTurnIntoNotes(attempts = 5, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toWriteDown(status = VisitRecording.Status.FAILED, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toTurnIntoNotes(status = VisitRecording.Status.READY, lastAttempt = longAgo), now))
        assertFalse(VisitRecordingRules.due(toTurnIntoNotes(status = VisitRecording.Status.DONE, lastAttempt = longAgo), now))
    }

    @Test
    fun `a recording shows as failed only after the last automatic try`() {
        assertEquals(VisitRecording.Status.TRANSCRIBING, VisitRecordingRules.statusAfterFailure(toWriteDown(attempts = 1)))
        assertEquals(VisitRecording.Status.TRANSCRIBING, VisitRecordingRules.statusAfterFailure(toWriteDown(attempts = 4)))
        assertEquals(VisitRecording.Status.FAILED, VisitRecordingRules.statusAfterFailure(toWriteDown(attempts = 5)))
        assertEquals(VisitRecording.Status.WRITING, VisitRecordingRules.statusAfterFailure(toTurnIntoNotes(attempts = 2)))
        assertEquals(VisitRecording.Status.FAILED, VisitRecordingRules.statusAfterFailure(toTurnIntoNotes(attempts = 6)))
    }

    @Test
    fun `the doctor's try again starts the step the recording stopped at`() {
        val noText = toWriteDown(attempts = 5, status = VisitRecording.Status.FAILED)
        val noNotes = toTurnIntoNotes(attempts = 5, status = VisitRecording.Status.FAILED)

        assertEquals(VisitRecording.Status.TRANSCRIBING, VisitRecordingRules.stepToRetry(noText))
        assertEquals(VisitRecording.Status.WRITING, VisitRecordingRules.stepToRetry(noNotes))
        assertTrue(VisitRecordingRules.canRetry(noText))
        assertTrue(VisitRecordingRules.canRetry(noNotes))

        // Nothing to try with (the audio is gone), or nothing failed.
        assertFalse(VisitRecordingRules.canRetry(toWriteDown(audioKey = null, status = VisitRecording.Status.FAILED)))
        assertFalse(VisitRecordingRules.canRetry(toWriteDown(attempts = 5)))
        assertFalse(VisitRecordingRules.canRetry(toTurnIntoNotes(status = VisitRecording.Status.READY)))
    }

    @Test
    fun `a try the doctor started that never reported back is given up after a quarter of an hour`() {
        assertTrue(VisitRecordingRules.abandoned(toWriteDown(attempts = 6, lastAttempt = Duration.ofMinutes(15)), now))
        assertTrue(VisitRecordingRules.abandoned(toTurnIntoNotes(attempts = 6, lastAttempt = Duration.ofMinutes(15)), now))
        assertFalse(VisitRecordingRules.abandoned(toWriteDown(attempts = 6, lastAttempt = Duration.ofMinutes(14)), now))
        // While automatic tries are left the retry job starts the next one instead.
        assertFalse(VisitRecordingRules.abandoned(toWriteDown(attempts = 2, lastAttempt = Duration.ofHours(5)), now))
    }

    @Test
    fun `the notes can be written once the text and the visit are there`() {
        assertTrue(VisitRecordingRules.canWriteNotes(toTurnIntoNotes()))
        assertFalse(VisitRecordingRules.canWriteNotes(toTurnIntoNotes(appointmentId = null)))
        assertFalse(VisitRecordingRules.canWriteNotes(toWriteDown()))
        assertFalse(VisitRecordingRules.filed(toWriteDown()))
    }

    @Test
    fun `the preview is the first words on one line`() {
        assertNull(VisitRecordingRules.preview(null))
        assertNull(VisitRecordingRules.preview("  \n "))
        assertEquals("Tishim og'riyapti. Uch kundan beri.", VisitRecordingRules.preview(" Tishim og'riyapti.\n\nUch kundan   beri. "))

        val long = VisitRecordingRules.preview("so'z ".repeat(100)).orEmpty()

        assertTrue(long.startsWith("so'z so'z"))
        assertTrue(long.endsWith("z…"))
        assertTrue(long.length <= VisitRecordingRules.PREVIEW_CHARS + 1)
    }

    @Test
    fun `without a patient the app's language stands in, Uzbek unless it is Russian`() {
        assertEquals("ru", VisitRecordingRules.languageHint("ru"))
        assertEquals("ru", VisitRecordingRules.languageHint(" RU-ru "))
        assertEquals("uz", VisitRecordingRules.languageHint("uz"))
        assertEquals("uz", VisitRecordingRules.languageHint("en"))
        assertEquals("uz", VisitRecordingRules.languageHint(null))
    }

    @Test
    fun `a recording whose notes exist is no longer listed, and a failed one still blocks a second upload`() {
        assertFalse(VisitRecording.Status.DONE in VisitRecordingRules.OPEN)
        assertTrue(VisitRecording.Status.FAILED in VisitRecordingRules.OPEN)
        assertTrue(VisitRecording.Status.FAILED in VisitRecordingRules.UNDER_WAY)
        assertFalse(VisitRecording.Status.READY in VisitRecordingRules.UNDER_WAY)
        assertEquals(setOf(VisitRecording.Status.TRANSCRIBING, VisitRecording.Status.WRITING), VisitRecordingRules.IN_WORK)
    }
}
