package com.shifa.ai.application

import com.shifa.ai.domain.VisitRecording
import com.shifa.ai.domain.VisitRecordingRules
import com.shifa.ai.infrastructure.VisitRecordingRepository
import java.time.Duration
import java.time.Instant
import java.util.Optional
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException

class VisitRecordingServiceTest {
    private val repository = mock(VisitRecordingRepository::class.java)
    private val audio = mock(VisitRecordingAudio::class.java)
    private val service = VisitRecordingService(repository, audio)

    private val doctorId = 9L
    private val key = "visit-recordings/9/a.m4a"
    private val text = "Tishim og'riyapti."

    private fun recording(
        status: VisitRecording.Status,
        transcript: String? = text,
        audioKey: String? = null,
        attempts: Int = 1,
        lastAttemptAt: Instant? = Instant.now(),
        patientId: Long? = null,
        appointmentId: Long? = null,
    ) = VisitRecording(
        id = 5,
        doctorId = doctorId,
        status = status,
        recordedAt = Instant.now(),
        languageHint = "uz",
        transcript = transcript,
        durationSeconds = 94.6,
        audioKey = audioKey,
        attempts = attempts,
        lastAttemptAt = lastAttemptAt,
        patientId = patientId,
        appointmentId = appointmentId,
    ).also {
        `when`(repository.findFirstByIdAndDoctorId(5, doctorId)).thenReturn(it)
        `when`(repository.findById(5L)).thenReturn(Optional.of(it))
    }

    /** Made without a patient, its text still to be written down. */
    private fun withoutText(attempts: Int = 1, lastAttemptAt: Instant? = Instant.now()) =
        recording(VisitRecording.Status.TRANSCRIBING, transcript = null, audioKey = key, attempts = attempts, lastAttemptAt = lastAttemptAt)

    /** Made in a visit (patient 11, visit 55), its text still to be written down. */
    private fun ofVisitWithoutText() =
        recording(VisitRecording.Status.TRANSCRIBING, transcript = null, audioKey = key, patientId = 11, appointmentId = 55)

    private fun said(what: String) = TranscriptionService.TranscriptionResult(transcript = what, language = "uz")

    @Test
    fun `a recording that is written down opens with its text`() {
        recording(VisitRecording.Status.READY)

        val opened = service.one(doctorId, 5)

        assertEquals(VisitRecording.Status.READY, opened.status)
        assertEquals(text, opened.transcript)
        assertEquals(95, opened.durationSeconds)
        assertFalse(opened.canRetry)
        assertNull(opened.appointmentId)
    }

    @Test
    fun `another doctor's recording and one whose notes are written are not found`() {
        recording(VisitRecording.Status.DONE, patientId = 11, appointmentId = 55)

        val done = assertThrows(ResponseStatusException::class.java) { service.one(doctorId, 5) }
        val foreign = assertThrows(ResponseStatusException::class.java) { service.one(10, 5) }

        assertEquals(HttpStatus.NOT_FOUND, done.statusCode)
        assertEquals(HttpStatus.NOT_FOUND, foreign.statusCode)
    }

    @Test
    fun `the list leaves the text out`() {
        val ready = recording(VisitRecording.Status.READY, transcript = "Salom")
        `when`(repository.findByDoctorIdAndStatusInOrderByRecordedAtDesc(doctorId, VisitRecordingRules.OPEN))
            .thenReturn(listOf(ready))

        val open = service.open(doctorId)

        assertEquals(listOf(5L), open.map { it.id })
        assertEquals("Salom", open[0].preview)
        assertNull(open[0].transcript)
    }

    @Test
    fun `a failed try keeps the audio and the step stays open while tries are left`() {
        val recording = withoutText(attempts = 2)

        service.failed(5)

        assertEquals(VisitRecording.Status.TRANSCRIBING, recording.status)
        assertEquals(key, recording.audioKey)
        verify(audio, never()).remove(key)
    }

    @Test
    fun `after the last automatic try it shows as failed, with its audio, and the doctor can try again`() {
        val recording = withoutText(attempts = VisitRecordingRules.MAX_AUTOMATIC_ATTEMPTS)

        service.failed(5)

        assertEquals(VisitRecording.Status.FAILED, recording.status)
        assertEquals(key, recording.audioKey)
        assertTrue(service.one(doctorId, 5).canRetry)

        val work = service.retry(doctorId, 5)

        assertEquals(VisitRecordingService.Work.Speech(5, key, "uz"), work)
        assertEquals(VisitRecording.Status.TRANSCRIBING, recording.status)
        assertEquals(VisitRecordingRules.MAX_AUTOMATIC_ATTEMPTS + 1, recording.attempts)
        verify(audio, never()).remove(key)
    }

    @Test
    fun `try again is refused for a recording that is in work or has nothing left to try with`() {
        withoutText()
        val running = assertThrows(ResponseStatusException::class.java) { service.retry(doctorId, 5) }
        assertEquals(HttpStatus.CONFLICT, running.statusCode)

        recording(VisitRecording.Status.FAILED, transcript = null, audioKey = null)
        val lost = assertThrows(ResponseStatusException::class.java) { service.retry(doctorId, 5) }
        assertEquals(HttpStatus.CONFLICT, lost.statusCode)
    }

    @Test
    fun `the retry job starts the tries that are due and counts them`() {
        val due = withoutText(attempts = 1, lastAttemptAt = Instant.now().minus(Duration.ofMinutes(6)))
        val fresh = VisitRecording(
            id = 6,
            doctorId = doctorId,
            recordedAt = Instant.now(),
            audioKey = "visit-recordings/9/b.m4a",
            attempts = 1,
            lastAttemptAt = Instant.now(),
        )
        `when`(repository.findByStatusInOrderByIdAsc(VisitRecordingRules.IN_WORK)).thenReturn(listOf(due, fresh))

        val work = service.claimDue(Instant.now(), 5)

        assertEquals(listOf(5L), work.map { it.recordingId })
        assertEquals(2, due.attempts)
        assertEquals(1, fresh.attempts)
    }

    @Test
    fun `a try the doctor started that was cut off goes back to failed so he can start another`() {
        val stuck = withoutText(
            attempts = VisitRecordingRules.MAX_AUTOMATIC_ATTEMPTS + 1,
            lastAttemptAt = Instant.now().minus(Duration.ofMinutes(20)),
        )
        `when`(repository.findByStatusInOrderByIdAsc(VisitRecordingRules.IN_WORK)).thenReturn(listOf(stuck))

        val work = service.claimDue(Instant.now(), 5)

        assertTrue(work.isEmpty())
        assertEquals(VisitRecording.Status.FAILED, stuck.status)
        assertEquals(key, stuck.audioKey)
    }

    @Test
    fun `without a patient the recording is ready once written down, and the audio is deleted only then`() {
        val recording = withoutText(attempts = 3)

        val next = service.transcribed(5, said("Salom"), "Salom")

        assertNull(next)
        assertEquals(VisitRecording.Status.READY, recording.status)
        assertEquals("Salom", recording.transcript)
        assertNull(recording.audioKey)
        verify(audio).remove(key)
    }

    @Test
    fun `a visit's recording goes straight on to its notes once written down`() {
        val recording = ofVisitWithoutText()

        val next = service.transcribed(5, said("Salom"), "Salom")

        assertNotNull(next)
        assertEquals(55L, next?.appointmentId)
        assertEquals(11L, next?.patientId)
        assertEquals("Salom", next?.spoken?.transcript)
        assertTrue(next?.storeTranscript == true)
        assertEquals(VisitRecording.Status.WRITING, recording.status)
        assertEquals(1, recording.attempts)
        assertNull(recording.audioKey)
        verify(audio).remove(key)
    }

    @Test
    fun `notes that could not be written are tried again from the kept text, and the transcript is stored once`() {
        val recording = recording(
            VisitRecording.Status.WRITING,
            patientId = 11,
            appointmentId = 55,
            lastAttemptAt = Instant.now().minus(Duration.ofMinutes(6)),
        )
        `when`(repository.findByStatusInOrderByIdAsc(VisitRecordingRules.IN_WORK)).thenReturn(listOf(recording))

        service.failed(5)
        val again = service.claimDue(Instant.now(), 5).single() as VisitRecordingService.Work.Notes

        assertEquals(VisitRecording.Status.WRITING, recording.status)
        assertEquals(text, again.spoken.transcript)
        assertFalse(again.storeTranscript)
        assertEquals(2, recording.attempts)

        service.notesWritten(5)

        assertEquals(VisitRecording.Status.DONE, recording.status)
    }

    @Test
    fun `when the notes keep failing the recording shows as failed and try again starts the notes`() {
        val recording = recording(
            VisitRecording.Status.WRITING,
            patientId = 11,
            appointmentId = 55,
            attempts = VisitRecordingRules.MAX_AUTOMATIC_ATTEMPTS,
        )

        service.failed(5)

        assertEquals(VisitRecording.Status.FAILED, recording.status)
        assertEquals(text, recording.transcript)

        val work = service.retry(doctorId, 5)

        assertTrue(work is VisitRecordingService.Work.Notes)
        assertEquals(VisitRecording.Status.WRITING, recording.status)
    }

    @Test
    fun `audio that is gone from the storage ends the tries`() {
        val recording = withoutText()

        service.audioLost(5)

        assertEquals(VisitRecording.Status.FAILED, recording.status)
        assertNull(recording.audioKey)
        assertFalse(service.one(doctorId, 5).canRetry)
    }

    @Test
    fun `a recording can only be filed once it is written down`() {
        withoutText()
        val early = assertThrows(ResponseStatusException::class.java) { service.spoken(doctorId, 5) }
        assertEquals(HttpStatus.CONFLICT, early.statusCode)

        recording(VisitRecording.Status.FAILED, transcript = null, audioKey = key)
        val failed = assertThrows(ResponseStatusException::class.java) { service.spoken(doctorId, 5) }
        assertEquals(HttpStatus.CONFLICT, failed.statusCode)

        recording(VisitRecording.Status.READY)
        val spoken = service.spoken(doctorId, 5)
        assertEquals(text, spoken.transcript)
        assertEquals("uz", spoken.languageHint)
        assertFalse(spoken.assigned)
    }

    @Test
    fun `filing starts the notes and remembers where the recording went`() {
        val recording = recording(VisitRecording.Status.READY)

        val notes = service.assigned(doctorId, 5, patientId = 11, appointmentId = 55)

        assertEquals(VisitRecording.Status.WRITING, recording.status)
        assertEquals(11L, recording.patientId)
        assertEquals(55L, recording.appointmentId)
        assertEquals(1, recording.attempts)
        assertEquals(55L, notes.appointmentId)
        assertTrue(notes.storeTranscript)
        val again = service.spoken(doctorId, 5)
        assertTrue(again.assigned)
        assertEquals(55L, again.assignedAppointmentId)
        assertEquals(11L, again.assignedPatientId)

        // Filed once: a second filing is refused here (the caller answers it with the same visit).
        val twice = assertThrows(ResponseStatusException::class.java) { service.assigned(doctorId, 5, 12, 56) }
        assertEquals(HttpStatus.CONFLICT, twice.statusCode)
    }

    @Test
    fun `a visit counts as having a recording under way while it is in work or failed`() {
        `when`(repository.existsByAppointmentIdAndStatusIn(55, VisitRecordingRules.UNDER_WAY)).thenReturn(true)
        `when`(repository.existsByAppointmentIdAndStatusIn(55, VisitRecordingRules.IN_WORK)).thenReturn(false)

        assertTrue(service.underWayFor(55))
        assertFalse(service.inWorkFor(55))
        assertFalse(service.underWayFor(56))
    }

    @Test
    fun `only the doctor deletes a recording without notes, and its audio goes with it`() {
        val waiting = recording(VisitRecording.Status.FAILED, transcript = null, audioKey = key)
        assertTrue(service.delete(doctorId, 5))
        verify(repository).delete(waiting)
        verify(audio).remove(key)

        val done = recording(VisitRecording.Status.DONE, patientId = 11, appointmentId = 55)
        assertFalse(service.delete(doctorId, 5))
        verify(repository, never()).delete(done)
        assertFalse(service.delete(10, 5))
    }

    @Test
    fun `a late answer of the speech service does not bring a deleted or failed recording back`() {
        val failed = recording(VisitRecording.Status.FAILED, transcript = null, audioKey = key)
        `when`(repository.findById(8L)).thenReturn(Optional.empty())

        assertNull(service.transcribed(5, said("x"), "x"))
        assertNull(service.transcribed(8, said("x"), "x"))

        assertEquals(VisitRecording.Status.FAILED, failed.status)
        assertNull(failed.transcript)
        verify(audio, never()).remove(key)
    }
}
