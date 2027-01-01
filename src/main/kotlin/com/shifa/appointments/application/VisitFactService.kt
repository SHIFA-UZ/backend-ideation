package com.shifa.appointments.application

import com.shifa.ai.application.VisitFactExtractionService
import com.shifa.appointments.domain.ClinicVisitPattern
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.domain.VisitFactRules
import com.shifa.appointments.infrastructure.ClinicVisitPatternRepository
import com.shifa.appointments.infrastructure.PatientVisitFactRepository
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.tasks.domain.RemoteCareTask
import java.time.Instant
import java.time.LocalTime
import java.util.Locale
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Lazy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional


@Service
class VisitFactService(
    private val factRepository: PatientVisitFactRepository,
    private val patternRepository: ClinicVisitPatternRepository,
    private val extractionService: VisitFactExtractionService,
    private val taskRepository: com.shifa.tasks.application.RemoteCareTasks,
    private val patientProfileRepository: com.shifa.patients.application.PatientProfiles,
    @Lazy private val visitLifecycle: AppointmentVisitLifecycleService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private companion object {
        /** A drafted task with several doses a day starts at 08:00 and spreads them over the next 12 hours. */
        val DRAFT_FIRST_DOSE: LocalTime = LocalTime.of(8, 0)
        const val DRAFT_DOSE_WINDOW_HOURS = 12
        const val DRAFT_DEFAULT_DAYS = 7
    }

    data class VisitFactDto(
        val id: Long,
        val appointmentId: Long?,
        val patientId: Long,
        val factType: String,
        val text: String,
        val quote: String?,
        val scheduleHint: String?,
        val status: String,
        val reflectionKept: Boolean,
        val dropReason: String?,
        val remoteTaskId: Long?,
        val createdAt: String,
        val committedAt: String?,
        /** A [com.shifa.appointments.domain.BodyRegion] name, or null on facts documented before the twin. */
        val bodyRegion: String? = null,
        val tooth: Int? = null,
        /** LEFT, RIGHT or BOTH, when the speaker named a side. */
        val bodySide: String? = null,
        /** DOCTOR, DOCUMENT, PATIENT or DEVICE. */
        val source: String = "DOCTOR",
        /** Whether an AI wrote the wording; null when that was not recorded. */
        val aiGenerated: Boolean? = null,
        val modelVersion: String? = null,
        val promptVersion: String? = null,
        val verifiedByDoctorId: Long? = null,
        /** The wording before the doctor corrected it, or null. */
        val originalText: String? = null,
        val correctedAt: String? = null,
    )

    data class ClinicPatternDto(
        val key: String,
        val label: String,
        val factType: String,
        val count: Int,
    )

    data class CommitResult(
        val committedFacts: List<VisitFactDto>,
        val createdTaskIds: List<Long>,
        val patterns: List<ClinicPatternDto>,
    )

    @Transactional
    fun extractAndStoreDrafts(
        doctorId: Long,
        patientId: Long,
        appointmentId: Long,
        transcript: String,
        language: com.shifa.ai.domain.OutputLanguage,
    ): List<VisitFactDto> {
        // Replace prior drafts for this appointment so re-scribe stays idempotent.
        factRepository.findByAppointmentIdAndStatus(appointmentId, PatientVisitFact.Status.DRAFT)
            .forEach { factRepository.delete(it) }
        factRepository.findByAppointmentIdAndStatus(appointmentId, PatientVisitFact.Status.DROPPED)
            .forEach { factRepository.delete(it) }

        // What the record already holds, so a fact confirmed again is written in the same words (one entry in the twin).
        val known = VisitFactRules.knownStandingFacts(
            factRepository.findByPatientIdAndStatusOrderByCreatedAtDesc(patientId, PatientVisitFact.Status.COMMITTED),
        )
        val result = extractionService.extract(transcript, language, known)
        val saved = mutableListOf<PatientVisitFact>()
        for (item in result.kept) {
            saved += factRepository.save(
                PatientVisitFact(
                    doctorId = doctorId,
                    patientId = patientId,
                    appointmentId = appointmentId,
                    factType = item.factType,
                    text = item.text,
                    quote = item.quote,
                    scheduleHint = item.scheduleHint,
                    timesPerDay = item.timesPerDay,
                    durationDays = item.durationDays,
                    bodyRegion = item.bodyRegion,
                    tooth = item.tooth,
                    bodySide = item.bodySide,
                    status = PatientVisitFact.Status.DRAFT,
                    reflectionKept = true,
                    aiGenerated = true,
                    modelVersion = result.model,
                    promptVersion = result.promptVersion,
                )
            )
        }
        for (item in result.dropped) {
            saved += factRepository.save(
                PatientVisitFact(
                    doctorId = doctorId,
                    patientId = patientId,
                    appointmentId = appointmentId,
                    factType = item.factType,
                    text = item.text,
                    quote = item.quote,
                    scheduleHint = item.scheduleHint,
                    timesPerDay = item.timesPerDay,
                    durationDays = item.durationDays,
                    bodyRegion = item.bodyRegion,
                    tooth = item.tooth,
                    bodySide = item.bodySide,
                    status = PatientVisitFact.Status.DROPPED,
                    reflectionKept = false,
                    dropReason = item.dropReason,
                    aiGenerated = true,
                    modelVersion = result.model,
                    promptVersion = result.promptVersion,
                )
            )
        }
        log.info(
            "Visit facts for appointment {}: kept={}, dropped={}",
            appointmentId,
            result.kept.size,
            result.dropped.size,
        )
        return saved.map { toDto(it) }
    }

    @Transactional(readOnly = true)
    fun listForAppointment(appointmentId: Long, doctorId: Long): List<VisitFactDto> {
        return factRepository.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)
            .filter { it.doctorId == doctorId }
            .map { toDto(it) }
    }

    @Transactional(readOnly = true)
    fun patientTimeline(patientId: Long, doctorId: Long): List<VisitFactDto> {
        return factRepository.findCommittedTimeline(doctorId, patientId).map { toDto(it) }
    }

    @Transactional(readOnly = true)
    fun clinicPatterns(doctorId: Long): List<ClinicPatternDto> {
        return patternRepository.findByDoctorIdOrderByOccurrenceCountDesc(doctorId).map {
            ClinicPatternDto(
                key = it.patternKey,
                label = it.patternLabel,
                factType = it.factType.name,
                count = it.occurrenceCount,
            )
        }
    }

    /**
     * Doctor said "document everything": commit kept drafts, create medication remote-care drafts,
     * and bump anonymized clinic patterns.
     */
    @Transactional
    fun commitForAppointment(
        appointmentId: Long,
        doctor: DoctorProfile,
        acceptFactIds: Set<Long>? = null,
        rejectFactIds: Set<Long>? = null,
    ): CommitResult {
        val all = factRepository.findByAppointmentIdOrderByCreatedAtAsc(appointmentId)
            .filter { it.doctorId == doctor.id }
        if (all.isEmpty()) {
            return CommitResult(emptyList(), emptyList(), clinicPatterns(doctor.id))
        }

        rejectFactIds.orEmpty().forEach { id ->
            all.find { it.id == id && it.status == PatientVisitFact.Status.DRAFT }?.let {
                it.status = PatientVisitFact.Status.REJECTED
                factRepository.save(it)
            }
        }

        val toCommit = all.filter { fact ->
            fact.status == PatientVisitFact.Status.DRAFT &&
                fact.reflectionKept &&
                (acceptFactIds == null || acceptFactIds.contains(fact.id))
        }

        val createdTasks = mutableListOf<Long>()
        val committed = mutableListOf<PatientVisitFact>()
        val now = Instant.now()

        for (fact in toCommit) {
            if (fact.factType == PatientVisitFact.FactType.MEDICATION) {
                val taskId = createMedicationDraftTask(doctor, fact)
                if (taskId != null) {
                    fact.remoteTaskId = taskId
                    createdTasks += taskId
                }
            }
            if (fact.factType == PatientVisitFact.FactType.ALLERGY) addAllergyToRecord(fact)
            fact.status = PatientVisitFact.Status.COMMITTED
            fact.committedAt = now
            fact.verifiedByDoctorId = doctor.id
            committed += factRepository.save(fact)
            incrementPattern(doctor.id, fact)
        }

        // Remaining drafts that were not accepted become rejected when an explicit accept set was provided.
        if (acceptFactIds != null) {
            all.filter {
                it.status == PatientVisitFact.Status.DRAFT && !acceptFactIds.contains(it.id)
            }.forEach {
                it.status = PatientVisitFact.Status.REJECTED
                factRepository.save(it)
            }
        }

        // The facts go into the free note only when the visit has no SOAP text from the recording or the doctor:
        // with it, the same content would stand twice in the notes and in the visit summary.
        val noteText = committed.joinToString("\n") { it.text.trim() }.trim()
        if (noteText.isNotEmpty() && !visitLifecycle.visitHasSoapNotes(doctor.id, appointmentId)) {
            runCatching {
                visitLifecycle.appendConsultationNote(doctor, appointmentId, noteText)
            }.onFailure {
                log.warn("Could not copy visit facts into consultation note: {}", it.message)
            }
        }

        return CommitResult(
            committedFacts = committed.map { toDto(it) },
            createdTaskIds = createdTasks,
            patterns = clinicPatterns(doctor.id),
        )
    }

    /** A documented allergy belongs to the patient, not to one visit: it is added to the record's allergies. */
    private fun addAllergyToRecord(fact: PatientVisitFact) {
        val patient = patientProfileRepository.findById(fact.patientId).orElse(null) ?: return
        val merged = VisitFactRules.mergedAllergies(patient.allergies, fact.text) ?: return
        patient.allergies = merged
        patientProfileRepository.save(patient)
    }

    private fun createMedicationDraftTask(doctor: DoctorProfile, fact: PatientVisitFact): Long? {
        val patient = patientProfileRepository.findById(fact.patientId).orElse(null) ?: return null
        val description = buildString {
            append("From visit transcript")
            fact.quote?.let { append(": \"").append(it.take(240)).append("\"") }
            fact.scheduleHint?.let { append(". Schedule: ").append(it) }
        }
        // The spoken schedule when the doctor gave numbers; the old fixed default only when nothing was said.
        val timesPerDay = fact.timesPerDay ?: 1
        val task = RemoteCareTask(
            doctor = doctor,
            patient = patient,
            taskName = fact.text.take(120),
            description = description,
            category = RemoteCareTask.Category.MEDICATION,
            status = RemoteCareTask.Status.DRAFT,
            timesPerDay = timesPerDay,
            startTime = DRAFT_FIRST_DOSE.takeIf { timesPerDay > 1 },
            intervalHours = draftIntervalHours(timesPerDay),
            startDate = VisitFactRules.draftStartDate(Instant.now(), patient.timeZone, doctor.timeZone),
            durationDays = fact.durationDays ?: DRAFT_DEFAULT_DAYS,
            inputType = RemoteCareTask.InputType.BOOLEAN,
            inputLabel = "Taken",
            notesRequired = false,
        )
        return taskRepository.save(task).id
    }

    /** Hours between doses: 12 for two a day, 6 for three, 4 for four; none for a single dose. */
    internal fun draftIntervalHours(timesPerDay: Int): Int? =
        if (timesPerDay < 2) null else (DRAFT_DOSE_WINDOW_HOURS / (timesPerDay - 1)).coerceIn(1, DRAFT_DOSE_WINDOW_HOURS)

    private fun incrementPattern(doctorId: Long, fact: PatientVisitFact) {
        val key = normalizePatternKey(fact.factType, fact.text)
        val label = when (fact.factType) {
            PatientVisitFact.FactType.MEDICATION ->
                "Spoken medication \"${fact.text}\" followed by a remote-care medication task"
            PatientVisitFact.FactType.DIAGNOSIS ->
                "Stated diagnosis \"${fact.text}\" added to patient timeline"
            PatientVisitFact.FactType.THERAPY ->
                "Therapy plan \"${fact.text}\" added to patient timeline"
            PatientVisitFact.FactType.SYMPTOM ->
                "Symptom \"${fact.text}\" recorded on patient timeline"
            PatientVisitFact.FactType.ALLERGY ->
                "Allergy \"${fact.text}\" added to the patient's record and timeline"
            PatientVisitFact.FactType.CURRENT_MEDICATION ->
                "Regular medication \"${fact.text}\" added to patient timeline"
            PatientVisitFact.FactType.FINDING ->
                "Finding \"${fact.text}\" recorded on patient timeline"
            PatientVisitFact.FactType.PROCEDURE ->
                "Treatment \"${fact.text}\" done at the visit and added to patient timeline"
        }
        val existing = patternRepository.findByDoctorIdAndPatternKey(doctorId, key).orElse(null)
        if (existing != null) {
            existing.occurrenceCount += 1
            existing.patternLabel = label
            existing.updatedAt = Instant.now()
            patternRepository.save(existing)
        } else {
            patternRepository.save(
                ClinicVisitPattern(
                    doctorId = doctorId,
                    patternKey = key,
                    patternLabel = label,
                    factType = fact.factType,
                    occurrenceCount = 1,
                )
            )
        }
    }

    private fun normalizePatternKey(type: PatientVisitFact.FactType, text: String): String {
        val normalized = text.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9а-яёўқғҳ\\s-]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(80)
        return "${type.name.lowercase()}:$normalized"
    }

    internal fun toDto(fact: PatientVisitFact) = VisitFactDto(
        id = fact.id,
        appointmentId = fact.appointmentId,
        patientId = fact.patientId,
        factType = fact.factType.name,
        text = fact.text,
        quote = fact.quote,
        scheduleHint = fact.scheduleHint,
        status = fact.status.name,
        reflectionKept = fact.reflectionKept,
        dropReason = fact.dropReason,
        remoteTaskId = fact.remoteTaskId,
        createdAt = fact.createdAt.toString(),
        committedAt = fact.committedAt?.toString(),
        bodyRegion = fact.bodyRegion?.name,
        tooth = fact.tooth,
        bodySide = fact.bodySide?.name,
        source = fact.source.name,
        aiGenerated = fact.aiGenerated,
        modelVersion = fact.modelVersion,
        promptVersion = fact.promptVersion,
        verifiedByDoctorId = fact.verifiedByDoctorId,
        originalText = fact.originalText,
        correctedAt = fact.correctedAt?.toString(),
    )
}
