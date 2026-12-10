package com.shifa.appointments.domain

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** Where Sevara files a recording that was made without opening a visit (the doctor has named the patient). */
object WalkInVisitRules {
    /** A visit opened for a recording lasts this long on the calendar. */
    const val DEFAULT_MINUTES = 30L

    const val REASON = "Walk-in visit"

    private val OPEN = setOf(Appointment.Status.IN_PROGRESS, Appointment.Status.CONFIRMED, Appointment.Status.REQUESTED)

    /**
     * The visit in person, on the day of [now] in the practice's zone, that the recording belongs to: the one in
     * progress, else the one whose start is closest to [now]. [now] is the moment the recording was made, which is
     * earlier than the present for a recording the doctor files later. A visit that already has a recording is passed
     * over, so a second recording on the same day gets a visit of its own. Null when there is none.
     */
    fun todaysVisit(
        candidates: List<Appointment>,
        now: Instant,
        zone: ZoneId,
        alreadyRecorded: (Long) -> Boolean,
    ): Appointment? {
        val today = now.atZone(zone).toLocalDate()
        return candidates
            .filter { it.status in OPEN && !it.isVideoConsultation }
            .filter { it.startAt.atZone(zone).toLocalDate() == today }
            .filterNot { alreadyRecorded(it.id) }
            .minWithOrNull(
                compareBy<Appointment>({ it.status != Appointment.Status.IN_PROGRESS }, { abs(it.startAt.epochSecond - now.epochSecond) }),
            )
    }
}
