package com.shifa.ai.application

import java.time.Instant
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Tries again what a visit recording still lacks (its text, or its notes) when the last try failed or was cut off by
 * a restart: the waits between tries grow from five minutes to three hours
 * ([com.shifa.ai.domain.VisitRecordingRules]). A few at a time, so a service coming back is not flooded.
 */
@Component
class VisitRecordingRetryScheduler(
    private val recordings: VisitRecordingService,
    private val worker: VisitRecordingWorker,
) {
    @Scheduled(fixedDelay = 120_000)
    @SchedulerLock(name = "visit-recording-retry", lockAtLeastFor = "PT20S")
    fun retryDue() {
        recordings.claimDue(Instant.now(), BATCH).forEach { worker.run(it, null) }
    }

    private companion object {
        const val BATCH = 5
    }
}
