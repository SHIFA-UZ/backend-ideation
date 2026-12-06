package com.shifa.tasks.api

import com.shifa.auth.domain.SubscriptionFeature
import com.shifa.notifications.domain.Notification
import com.shifa.patients.domain.PatientProfile
import com.shifa.payments.application.SubscriptionTierService
import com.shifa.shared.security.DoctorPrincipal
import com.shifa.shared.security.PatientPrincipal
import com.shifa.tasks.api.dto.ActivateTaskRequest
import com.shifa.tasks.api.dto.CheckInDto
import com.shifa.tasks.api.dto.CreateTaskRequest
import com.shifa.tasks.api.dto.SubmitCheckInRequest
import com.shifa.tasks.api.dto.TaskDto
import com.shifa.tasks.api.dto.TaskProgressDto
import com.shifa.tasks.api.dto.TemplateDto
import com.shifa.tasks.domain.RemoteCareTask
import com.shifa.tasks.domain.TaskCheckIn
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException


@RestController
@RequestMapping("/api/tasks")
class RemoteCareTaskController(
    private val taskRepo: com.shifa.tasks.application.RemoteCareTasks,
    private val checkInRepo: com.shifa.tasks.application.TaskCheckIns,
    private val patientRepo: com.shifa.patients.application.PatientProfiles,
    private val notificationService: com.shifa.notifications.application.NotificationService,
    private val subscriptionTierService: SubscriptionTierService,
    private val appointmentRepo: com.shifa.appointments.application.Appointments,
    private val currentPatient: com.shifa.patients.application.CurrentPatientResolver,
) {
    private companion object {
        val CHECK_IN_UNDO_WINDOW: Duration = Duration.ofHours(24)

        const val TASK_NAME_MAX = 120
        const val MAX_TIMES_PER_DAY = 15
        const val MAX_DURATION_DAYS = 365

        /** Several doses a day start at 08:00 and are spread over the next 12 hours (as a task drafted from a visit). */
        val SPREAD_FIRST_DOSE: LocalTime = LocalTime.of(8, 0)
        const val SPREAD_WINDOW_HOURS = 12
    }


    /** Doctor-side remote-care tasks require PREMIUM. */
    private fun requireDoctorTaskAccess(principal: DoctorPrincipal) {
        subscriptionTierService.requireFeature(
            principal.profile.user,
            SubscriptionFeature.REMOTE_CARE_TASKS
        )
    }

    // ==================== DOCTOR ENDPOINTS ====================

    @PostMapping
    fun createTask(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestBody req: CreateTaskRequest
    ): TaskDto {
        requireDoctorTaskAccess(principal)
        val doctor = principal.profile
        val patient = patientRepo.findById(req.patientId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found") }
        val appointmentId = req.appointmentId?.let { id ->
            val appointment = appointmentRepo.findById(id)
                .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found") }
            if (appointment.doctor.id != doctor.id || appointment.patient.id != patient.id) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Appointment does not belong to this doctor and patient")
            }
            id
        }

        // Custom-times mode: doctor supplied explicit slot times. Validate
        // and normalize to a sorted, de-duplicated, comma-separated string.
        // When this is non-null, it drives the daily schedule and timesPerDay
        // is forced to match the entry count so the rest of the system stays
        // consistent.
        val parsedCustomTimes: List<LocalTime>? = parseCustomTimes(req.customTimes)
        val customTimesStored: String? = parsedCustomTimes?.joinToString(",") { fmtTime(it) }

        val timesPerDay = parsedCustomTimes?.size?.coerceAtLeast(1)
            ?: req.timesPerDay.coerceIn(1, 15)
        val startTimeParsed = parsedCustomTimes?.firstOrNull()
            ?: req.startTime?.let { LocalTime.parse(it) }
        val intervalHours = if (parsedCustomTimes != null) null else req.intervalHours?.coerceIn(1, 24)

        val task = RemoteCareTask(
            doctor = doctor,
            patient = patient,
            taskName = req.taskName,
            description = req.description,
            category = RemoteCareTask.Category.valueOf(req.category.uppercase()),
            status = RemoteCareTask.Status.ACTIVE,
            timesPerDay = timesPerDay,
            startTime = startTimeParsed,
            intervalHours = if (parsedCustomTimes == null && timesPerDay >= 2) {
                intervalHours ?: 1
            } else {
                null
            },
            customTimes = customTimesStored,
            morningTime = req.morningTime?.let { LocalTime.parse(it) },
            afternoonTime = req.afternoonTime?.let { LocalTime.parse(it) },
            eveningTime = req.eveningTime?.let { LocalTime.parse(it) },
            startDate = LocalDate.parse(req.startDate),
            endDate = req.endDate?.let { LocalDate.parse(it) },
            durationDays = req.durationDays,
            inputType = RemoteCareTask.InputType.valueOf(req.inputType.uppercase()),
            inputLabel = req.inputLabel,
            notesRequired = req.notesRequired,
            notesLabel = req.notesLabel,
            appointmentId = appointmentId,
        )

        val saved = taskRepo.save(task)
        
        // Generate scheduled check-ins
        generateCheckIns(saved)

        // Notify patient: task assigned
        val notif = Notification(
            patient = patient,
            doctor = null,
            title = "New task assigned",
            message = "Your doctor assigned you a task: ${saved.taskName}",
            type = Notification.Type.TASK_ASSIGNED,
            appointmentId = null,
            documentAccessRequestId = null,
            taskId = saved.id
        )
        val savedNotif = notificationService.save(notif)
        patient.fcmToken?.let { notificationService.sendPatientNotification(it, savedNotif) }

        return toTaskDto(saved)
    }

    @GetMapping
    @Transactional(readOnly = true)
    fun getTasks(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(required = false) patientId: Long?,
        @RequestParam(required = false) status: String?
    ): List<TaskDto> {
        requireDoctorTaskAccess(principal)
        val doctor = principal.profile
        
        val tasks = when {
            patientId != null && status != null -> {
                taskRepo.findByPatientIdAndStatus(patientId, RemoteCareTask.Status.valueOf(status.uppercase()))
                    .filter { it.doctor.id == doctor.id }
            }
            patientId != null -> {
                taskRepo.findByPatientIdOrderByCreatedAtDesc(patientId)
                    .filter { it.doctor.id == doctor.id }
            }
            status != null -> {
                taskRepo.findByDoctorIdAndStatus(doctor.id!!, RemoteCareTask.Status.valueOf(status.uppercase()))
            }
            else -> {
                taskRepo.findByDoctorIdOrderByCreatedAtDesc(doctor.id!!)
            }
        }

        return toTaskDtos(tasks)
    }

    @GetMapping("/templates")
    @Transactional(readOnly = true)
    fun getTemplates(
        @AuthenticationPrincipal principal: DoctorPrincipal
    ): List<TemplateDto> {
        requireDoctorTaskAccess(principal)
        val doctor = principal.profile
        val tasks = taskRepo.findByDoctorIdOrderByCreatedAtDesc(doctor.id!!)
        val seenNames = mutableSetOf<String>()
        return tasks.mapNotNull { task ->
            val nameKey = task.taskName.trim().lowercase()
            if (seenNames.add(nameKey)) toTemplateDto(task) else null
        }
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    fun getTask(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long
    ): TaskDto {
        requireDoctorTaskAccess(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.doctor.id != principal.profile.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        return toTaskDto(task)
    }

    @GetMapping("/{id}/progress")
    @Transactional(readOnly = true)
    fun getTaskProgress(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long
    ): TaskProgressDto {
        requireDoctorTaskAccess(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        if (task.doctor.id != principal.profile.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }
        val checkIns = checkInRepo.findByTaskIdOrderByScheduledDateAscScheduledTimeAsc(id)
        return computeProgress(checkIns, patientTimeZone(task))
    }

    @GetMapping("/{id}/check-ins")
    @Transactional(readOnly = true)
    fun getCheckIns(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long
    ): List<CheckInDto> {
        requireDoctorTaskAccess(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.doctor.id != principal.profile.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        return checkInRepo.findByTaskIdOrderByScheduledDateAscScheduledTimeAsc(id)
            .map { toCheckInDto(it) }
    }

    @PatchMapping("/{id}/cancel")
    fun cancelTask(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long
    ): TaskDto {
        requireDoctorTaskAccess(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.doctor.id != principal.profile.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        task.status = RemoteCareTask.Status.CANCELLED
        task.updatedAt = Instant.now()
        val saved = taskRepo.save(task)

        // Notify patient: task removed/cancelled
        val notif = Notification(
            patient = task.patient,
            doctor = null,
            title = "Task removed",
            message = "Your doctor removed the task: ${task.taskName}",
            type = Notification.Type.TASK_CANCELLED,
            appointmentId = null,
            documentAccessRequestId = null,
            taskId = saved.id
        )
        val savedNotif = notificationService.save(notif)
        task.patient.fcmToken?.let { notificationService.sendPatientNotification(it, savedNotif) }

        return toTaskDto(saved)
    }

    /**
     * Makes a drafted task active, with the doctor's corrections: a task drafted from a visit recording is only a
     * proposal until the doctor has checked it. Its check-ins are scheduled and the patient is told only now.
     */
    @PatchMapping("/{id}/activate")
    @Transactional
    fun activateTask(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable id: Long,
        @RequestBody req: ActivateTaskRequest,
    ): TaskDto {
        requireDoctorTaskAccess(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        if (task.doctor.id != principal.profile.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }
        if (task.status != RemoteCareTask.Status.DRAFT) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Only a draft task can be activated")
        }

        req.taskName?.trim()?.takeIf { it.isNotEmpty() }?.let { task.taskName = it.take(TASK_NAME_MAX) }
        req.description?.let { task.description = it.trim().ifEmpty { null } }
        req.timesPerDay?.coerceIn(1, MAX_TIMES_PER_DAY)?.takeIf { it != task.timesPerDay }?.let { times ->
            task.timesPerDay = times
            task.customTimes = null
            task.startTime = if (times > 1) task.startTime ?: SPREAD_FIRST_DOSE else task.startTime
            task.intervalHours = if (times > 1) (SPREAD_WINDOW_HOURS / (times - 1)).coerceIn(1, SPREAD_WINDOW_HOURS) else null
        }
        req.durationDays?.let {
            task.durationDays = it.coerceIn(1, MAX_DURATION_DAYS)
            task.endDate = null
        }
        // A draft can wait for days; the schedule never starts in the past.
        val today = LocalDate.now(ZoneId.of(patientTimeZone(task)))
        val start = req.startDate?.let { parseDate(it) } ?: task.startDate
        task.startDate = if (start.isBefore(today)) today else start
        task.status = RemoteCareTask.Status.ACTIVE
        task.updatedAt = Instant.now()
        val saved = taskRepo.save(task)
        generateCheckIns(saved)

        val notif = Notification(
            patient = saved.patient,
            doctor = null,
            title = "New task assigned",
            message = "Your doctor assigned you a task: ${saved.taskName}",
            type = Notification.Type.TASK_ASSIGNED,
            appointmentId = null,
            documentAccessRequestId = null,
            taskId = saved.id
        )
        val savedNotif = notificationService.save(notif)
        saved.patient.fcmToken?.let { notificationService.sendPatientNotification(it, savedNotif) }

        return toTaskDto(saved)
    }

    private fun parseDate(raw: String): LocalDate =
        runCatching { LocalDate.parse(raw.trim()) }
            .getOrElse { throw ResponseStatusException(HttpStatus.BAD_REQUEST, "startDate must be a date like 2026-12-31") }

    // ==================== PATIENT ENDPOINTS ====================

    private fun currentPatientProfile(principal: PatientPrincipal): PatientProfile = currentPatient.resolve(principal)

    @GetMapping("/my-tasks")
    @Transactional(readOnly = true)
    fun getMyTasks(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestParam(required = false) status: String?
    ): List<TaskDto> {
        val patient = currentPatientProfile(principal)

        val tasks = if (status != null) {
            val parsed = RemoteCareTask.Status.valueOf(status.uppercase())
            if (parsed == RemoteCareTask.Status.COMPLETED) {
                // Completed tab: include EXPIRED tasks the patient finished or that ended.
                taskRepo.findByPatientIdOrderByCreatedAtDesc(patient.id!!)
                    .filter { it.status == RemoteCareTask.Status.COMPLETED || it.status == RemoteCareTask.Status.EXPIRED }
            } else {
                taskRepo.findByPatientIdAndStatus(patient.id!!, parsed)
            }
        } else {
            // Default list: every task the patient should see (matches detail/check-in access).
            taskRepo.findByPatientIdOrderByCreatedAtDesc(patient.id!!)
                .filter { it.status != RemoteCareTask.Status.CANCELLED }
        }

        return toTaskDtos(tasks)
    }

    @GetMapping("/my-tasks/{id}")
    @Transactional(readOnly = true)
    fun getMyTask(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable id: Long
    ): TaskDto {
        val patient = currentPatientProfile(principal)
        val task = taskRepo.findById(id)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.patient.id != patient.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        return toTaskDto(task)
    }

    @PostMapping("/my-tasks/{taskId}/check-in")
    fun submitCheckIn(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable taskId: Long,
        @RequestBody req: SubmitCheckInRequest
    ): CheckInDto {
        val patient = currentPatientProfile(principal)
        val task = taskRepo.findById(taskId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.patient.id != patient.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        val checkIn = checkInRepo.findById(req.checkInId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Check-in not found") }

        if (checkIn.task.id != task.id) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Check-in does not belong to this task")
        }

        if (checkIn.status != TaskCheckIn.Status.PENDING) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Check-in already completed or missed")
        }

        // Set values based on input type
        when (task.inputType) {
            RemoteCareTask.InputType.NUMERIC -> {
                checkIn.numericValue = req.numericValue
                    ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Numeric value required")
            }
            RemoteCareTask.InputType.TEXT -> {
                checkIn.textValue = req.textValue
                    ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Text value required")
            }
            RemoteCareTask.InputType.BOOLEAN -> {
                checkIn.booleanValue = req.booleanValue
                    ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Boolean value required")
            }
        }

        checkIn.notes = req.notes
        checkIn.markAsCompleted()
        
        val saved = checkInRepo.save(checkIn)

        // Check if all check-ins are completed
        val allCheckIns = checkInRepo.findByTaskIdOrderByScheduledDateAscScheduledTimeAsc(taskId)
        val allCompleted = allCheckIns.all { it.status == TaskCheckIn.Status.COMPLETED }
        
        if (allCompleted && task.status == RemoteCareTask.Status.ACTIVE) {
            task.markAsCompleted()
            taskRepo.save(task)
            
            // Notify doctor only (patient completed the task; do not notify the patient).
            val notification = Notification(
                patient = null,
                doctor = task.doctor,
                title = "Task Completed",
                message = "Patient ${patient.fullName} completed task: ${task.taskName}",
                type = Notification.Type.TASK_COMPLETED,
                taskId = task.id
            )
            val savedNotif = notificationService.save(notification)
            notificationService.sendDoctorNotification(task.doctor.fcmToken, savedNotif)
        }

        return toCheckInDto(saved)
    }

    /**
     * Undo a check-in within 24 hours of completing it (patient-app ask 14): the scheduled row goes back to
     * PENDING with its values cleared, so the entry can be redone. Later than that it is history: 409.
     */
    @DeleteMapping("/my-tasks/{taskId}/check-ins/{checkInId}")
    fun undoMyCheckIn(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable taskId: Long,
        @PathVariable checkInId: Long,
    ): CheckInDto {
        val patient = currentPatientProfile(principal)
        val task = taskRepo.findById(taskId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        if (task.patient.id != patient.id) throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        val checkIn = checkInRepo.findById(checkInId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Check-in not found") }
        if (checkIn.task.id != task.id) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Check-in does not belong to this task")
        if (checkIn.status != TaskCheckIn.Status.COMPLETED) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Check-in is not completed")
        val completedAt = checkIn.completedAt
        if (completedAt == null || completedAt.isBefore(Instant.now().minus(CHECK_IN_UNDO_WINDOW))) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Check-in can only be undone within 24 hours")
        }
        checkIn.status = TaskCheckIn.Status.PENDING
        checkIn.numericValue = null
        checkIn.textValue = null
        checkIn.booleanValue = null
        checkIn.notes = null
        checkIn.completedAt = null
        if (task.status == RemoteCareTask.Status.COMPLETED) {
            task.status = RemoteCareTask.Status.ACTIVE // the task is no longer fully done
            taskRepo.save(task)
        }
        return toCheckInDto(checkInRepo.save(checkIn))
    }

    @GetMapping("/my-tasks/{taskId}/check-ins")
    fun getMyCheckIns(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @PathVariable taskId: Long
    ): List<CheckInDto> {
        val patient = currentPatientProfile(principal)
        val task = taskRepo.findById(taskId)
            .orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found") }
        
        if (task.patient.id != patient.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied")
        }

        return checkInRepo.findByTaskIdOrderByScheduledDateAscScheduledTimeAsc(taskId)
            .map { toCheckInDto(it) }
    }

    // ==================== HELPERS ====================

    /**
     * Parse, validate and normalize a list of HH:mm slot times provided by
     * the doctor. Returns a sorted, de-duplicated list of [LocalTime] when
     * the input is non-null and non-empty. Returns null when the doctor
     * isn't using custom-times mode (so the caller falls back to
     * startTime/intervalHours-based scheduling).
     *
     * Throws a 400 ResponseStatusException for invalid HH:mm strings or for
     * lists exceeding the maximum slot count (sanity cap of 96 = every 15
     * minutes for a full day). Empty lists collapse to null.
     */
    private fun parseCustomTimes(raw: List<String>?): List<LocalTime>? {
        if (raw == null) return null
        val cleaned = raw.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
        if (cleaned.isEmpty()) return null
        if (cleaned.size > 96) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many custom times (max 96)")
        }
        val parsed = cleaned.map { entry ->
            try {
                LocalTime.parse(entry)
            } catch (e: Exception) {
                throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid time '$entry' (expected HH:mm)")
            }
        }
        return parsed.distinct().sorted()
    }

    /** Convert a [LocalTime] to wire-format HH:mm. */
    private fun fmtTime(t: LocalTime): String =
        "%02d:%02d".format(t.hour, t.minute)

    /** Parse the entity's stored comma-separated `customTimes` back into
     * a list of [LocalTime]. Returns an empty list when the field is null
     * or blank. */
    private fun parseStoredCustomTimes(stored: String?): List<LocalTime> {
        val s = stored?.trim().orEmpty()
        if (s.isEmpty()) return emptyList()
        return s.split(',')
            .mapNotNull { it.trim().takeIf { v -> v.isNotEmpty() } }
            .mapNotNull {
                try {
                    LocalTime.parse(it)
                } catch (_: Exception) {
                    null
                }
            }
            .distinct()
            .sorted()
    }

    private fun generateCheckIns(task: RemoteCareTask) {
        val startDate = task.startDate
        val endDate = task.lastScheduledDate()
        var currentDate = startDate

        // Slot generation has three modes (in priority order):
        //   1. Custom times mode  — explicit list of HH:mm entries used verbatim.
        //   2. Even-spacing mode  — startTime + intervalHours, capped by timesPerDay
        //      and by midnight on the same day (so common pharmacy schedules
        //      like "every 6h × 4" or "every 8h × 3" produce the expected count).
        //   3. Legacy mode        — morning/afternoon/evening bucket fields.
        val maxMinExclusive = 24 * 60 // hard same-day cap
        val storedCustomTimes = parseStoredCustomTimes(task.customTimes)
        val times: List<LocalTime> = if (storedCustomTimes.isNotEmpty()) {
            storedCustomTimes
        } else if (task.startTime != null) {
            val start = task.startTime!!
            val startMin = start.toSecondOfDay() / 60
            if (task.timesPerDay <= 1) {
                listOf(start)
            } else {
                val intervalH = (task.intervalHours ?: 1).coerceIn(1, 24)
                val intervalMinutes = intervalH * 60
                buildList {
                    var min = startMin
                    var count = 0
                    while (count < task.timesPerDay && min < maxMinExclusive) {
                        add(LocalTime.of(min / 60, min % 60))
                        min += intervalMinutes
                        count++
                    }
                }
            }
        } else {
            // Legacy: morning/afternoon/evening
            buildList {
                if (task.morningTime != null) add(task.morningTime!!)
                if (task.afternoonTime != null) add(task.afternoonTime!!)
                if (task.eveningTime != null) add(task.eveningTime!!)
            }
        }

        while (!currentDate.isAfter(endDate)) {
            if (times.isEmpty()) {
                val checkIn = TaskCheckIn(
                    task = task,
                    scheduledDate = currentDate,
                    scheduledTime = null,
                    status = TaskCheckIn.Status.PENDING
                )
                task.addCheckIn(checkIn)
                checkInRepo.save(checkIn)
            } else {
                for (time in times) {
                    val checkIn = TaskCheckIn(
                        task = task,
                        scheduledDate = currentDate,
                        scheduledTime = time,
                        status = TaskCheckIn.Status.PENDING
                    )
                    task.addCheckIn(checkIn)
                    checkInRepo.save(checkIn)
                }
            }
            currentDate = currentDate.plusDays(1)
        }
    }

    /** Patient timezone for this task (schedule is in patient's time). Null → UTC. */
    private fun patientTimeZone(task: RemoteCareTask): String =
        task.patient.timeZone?.takeIf { it.isNotBlank() } ?: "UTC"

    /** Effective status: PENDING with scheduled time in the past counts as MISSED (in patient TZ). */
    private fun effectiveStatus(checkIn: TaskCheckIn, now: LocalDateTime): TaskCheckIn.Status {
        if (checkIn.status == TaskCheckIn.Status.COMPLETED) return TaskCheckIn.Status.COMPLETED
        if (checkIn.status == TaskCheckIn.Status.MISSED) return TaskCheckIn.Status.MISSED
        // PENDING: if scheduled moment has passed, treat as MISSED
        val scheduledEnd = LocalDateTime.of(
            checkIn.scheduledDate,
            checkIn.scheduledTime ?: LocalTime.MAX
        )
        return if (now.isAfter(scheduledEnd)) TaskCheckIn.Status.MISSED else TaskCheckIn.Status.PENDING
    }

    /** Schedule is in patient's timezone; use it for "now" when deciding PENDING vs MISSED. */
    private fun computeProgress(checkIns: List<TaskCheckIn>, patientTimeZone: String): TaskProgressDto {
        val zone = ZoneId.of(patientTimeZone)
        val now = java.time.ZonedDateTime.now(zone).toLocalDateTime()
        val total = checkIns.size
        var completed = 0
        var missed = 0
        for (c in checkIns) {
            when (effectiveStatus(c, now)) {
                TaskCheckIn.Status.COMPLETED -> completed++
                TaskCheckIn.Status.MISSED -> missed++
                TaskCheckIn.Status.PENDING -> { /* pending */ }
            }
        }
        val pending = total - completed - missed
        return TaskProgressDto(
            totalCheckIns = total,
            completedCheckIns = completed,
            pendingCheckIns = pending,
            missedCheckIns = missed
        )
    }

    /** A list of tasks with one check-in query for all of them instead of one per task. */
    private fun toTaskDtos(tasks: List<RemoteCareTask>): List<TaskDto> {
        val checkInsByTask = checkInRepo.findByTaskIdIn(tasks.map { it.id }).groupBy { it.task.id }
        return tasks.map { toTaskDto(it, checkInsByTask[it.id].orEmpty()) }
    }

    private fun toTaskDto(
        task: RemoteCareTask,
        checkIns: List<TaskCheckIn> = checkInRepo.findByTaskIdOrderByScheduledDateAscScheduledTimeAsc(task.id),
    ): TaskDto {
        val progress = computeProgress(checkIns, patientTimeZone(task))

        return TaskDto(
            id = task.id,
            patientId = task.patient.id!!,
            patientName = task.patient.fullName,
            patientTimeZone = task.patient.timeZone?.takeIf { it.isNotBlank() },
            taskName = task.taskName,
            description = task.description,
            category = task.category.name,
            status = task.status.name,
            timesPerDay = task.timesPerDay,
            startTime = task.startTime?.toString(),
            intervalHours = task.intervalHours,
            customTimes = parseStoredCustomTimes(task.customTimes)
                .map(::fmtTime)
                .takeIf { it.isNotEmpty() },
            morningTime = task.morningTime?.toString(),
            afternoonTime = task.afternoonTime?.toString(),
            eveningTime = task.eveningTime?.toString(),
            startDate = task.startDate.toString(),
            endDate = task.endDate?.toString(),
            durationDays = task.durationDays,
            inputType = task.inputType.name,
            inputLabel = task.inputLabel,
            notesRequired = task.notesRequired,
            notesLabel = task.notesLabel,
            createdAt = task.createdAt.toString(),
            progress = progress,
            doctorId = task.doctor.id,
            doctorName = "${task.doctor.firstName} ${task.doctor.lastName}".trim().ifEmpty { null },
            appointmentId = task.appointmentId,
        )
    }

    private fun toTemplateDto(task: RemoteCareTask): TemplateDto {
        return TemplateDto(
            taskName = task.taskName,
            description = task.description,
            category = task.category.name,
            timesPerDay = task.timesPerDay,
            startTime = task.startTime?.toString(),
            intervalHours = task.intervalHours,
            customTimes = parseStoredCustomTimes(task.customTimes)
                .map(::fmtTime)
                .takeIf { it.isNotEmpty() },
            morningTime = task.morningTime?.toString(),
            afternoonTime = task.afternoonTime?.toString(),
            eveningTime = task.eveningTime?.toString(),
            inputType = task.inputType.name,
            inputLabel = task.inputLabel,
            notesRequired = task.notesRequired,
            notesLabel = task.notesLabel
        )
    }

    private fun toCheckInDto(checkIn: TaskCheckIn): CheckInDto {
        return CheckInDto(
            id = checkIn.id,
            scheduledDate = checkIn.scheduledDate.toString(),
            scheduledTime = checkIn.scheduledTime?.toString(),
            status = checkIn.status.name,
            numericValue = checkIn.numericValue,
            textValue = checkIn.textValue,
            booleanValue = checkIn.booleanValue,
            notes = checkIn.notes,
            completedAt = checkIn.completedAt?.toString()
        )
    }
}
