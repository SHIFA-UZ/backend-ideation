package com.shifa.appointments.application

import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.WalkInVisitRules
import com.shifa.doctors.domain.DoctorProfile
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

/**
 * Sevara's recording without an appointment: once the doctor has said whose visit it was, the recording goes to
 * that day's visit with that patient, or to a walk-in visit opened for it. The visit is then in progress, so the
 * existing recording upload and the visit screen work on it unchanged. The doctor may name the patient at once or
 * later ("Decide later"): then the visit is the one of the day the recording was made, not of the day he files it.
 */
@Service
class WalkInVisitService(
    private val appointments: Appointments,
    private val patients: com.shifa.patients.application.PatientProfiles,
    private val locations: com.shifa.doctors.application.DoctorLocations,
    private val visitRecordings: com.shifa.ai.application.VisitRecordingService,
) {
    data class Opened(val appointment: Appointment, val created: Boolean)

    /**
     * A waiting recording filed: its visit, and the notes step to start. [notes] is null when the recording already
     * had this visit (the request came twice): its notes are on their way or written.
     */
    data class Filed(
        val appointment: Appointment,
        val created: Boolean,
        val notes: com.shifa.ai.application.VisitRecordingService.Work.Notes?,
    )

    /**
     * A recording that waited without a patient gets one: the visit of the day it was recorded is used or opened, and
     * the recording goes on to its notes, in one transaction. Sent a second time for the same patient (the first
     * answer was lost) it ends at the same visit; for another patient it is refused with 409.
     */
    @Transactional
    fun openForRecording(doctor: DoctorProfile, recordingId: Long, patientId: Long, alreadyRecorded: (Long) -> Boolean): Filed {
        val spoken = visitRecordings.spoken(doctor.id, recordingId)
        if (spoken.assigned) {
            val visit = spoken.assignedAppointmentId?.let { appointments.findByIdWithDoctorAndPatient(it).orElse(null) }
            if (visit == null || spoken.assignedPatientId != patientId) {
                throw ResponseStatusException(HttpStatus.CONFLICT, "Recording is already filed")
            }
            return Filed(visit, created = false, notes = null)
        }
        val opened = open(doctor, patientId, alreadyRecorded, spoken.recordedAt)
        val notes = visitRecordings.assigned(doctor.id, recordingId, patientId, opened.appointment.id)
        return Filed(opened.appointment, opened.created, notes)
    }

    /** [now] is when the recording was made: the present for one filed at once, earlier for one that waited. */
    @Transactional
    fun open(doctor: DoctorProfile, patientId: Long, alreadyRecorded: (Long) -> Boolean, now: Instant = Instant.now()): Opened {
        val patient = patients.findById(patientId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found") }
        val zone = runCatching { ZoneId.of(doctor.timeZone) }.getOrDefault(DEFAULT_ZONE)
        val existing = WalkInVisitRules.todaysVisit(
            appointments.findByPatientIdAndDoctorIdOrderByStartAtDesc(patientId, doctor.id),
            now,
            zone,
            alreadyRecorded,
        )
        if (existing != null) {
            if (existing.status != Appointment.Status.IN_PROGRESS) {
                existing.status = Appointment.Status.IN_PROGRESS
                appointments.save(existing)
            }
            return Opened(existing, created = false)
        }
        val location = locations.findByDoctorIdAndIsPrimaryTrue(doctor.id).orElse(null)
        val start = now.truncatedTo(ChronoUnit.MINUTES)
        val saved = appointments.save(
            Appointment(
                doctor = doctor,
                patient = patient,
                startAt = start,
                endAt = start.plus(WalkInVisitRules.DEFAULT_MINUTES, ChronoUnit.MINUTES),
                location = location?.label ?: doctor.clinic ?: WalkInVisitRules.REASON,
                locationRef = location,
                reason = WalkInVisitRules.REASON,
                status = Appointment.Status.IN_PROGRESS,
            ),
        )
        return Opened(saved, created = true)
    }

    private companion object {
        val DEFAULT_ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
    }
}
