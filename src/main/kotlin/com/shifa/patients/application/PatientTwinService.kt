package com.shifa.patients.application

import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.BodyRegion
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.documents.domain.PatientDocument
import com.shifa.patients.domain.PatientTwin
import com.shifa.patients.domain.PatientTwinRules
import com.shifa.patients.domain.TwinEntry
import com.shifa.patients.domain.TwinEntryKind
import java.time.Instant
import java.time.ZoneOffset
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Builds the patient twin for one doctor: every confirmed fact of the patient from every doctor, the viewer's own
 * facts still to confirm, the documents the viewer may open, and the visits that are booked. Who may ask is the
 * controller's check; a transcript is never part of it.
 */
@Service
class PatientTwinService(
    private val facts: com.shifa.appointments.application.PatientVisitFacts,
    private val appointments: com.shifa.appointments.application.Appointments,
    private val documents: com.shifa.documents.application.PatientDocumentService,
    private val doctors: com.shifa.doctors.application.DoctorProfiles,
    private val patients: PatientProfiles,
) {
    private companion object {
        val PLANNED = setOf(Appointment.Status.REQUESTED, Appointment.Status.CONFIRMED, Appointment.Status.PENDING_PAYMENT)

        /** The view of the figure each place is a group of. */
        val VIEWS: Map<String, String?> = BodyRegion.entries.associate { it.name to it.view?.name }
    }

    @Transactional(readOnly = true)
    fun twin(patientId: Long, viewerDoctorId: Long): PatientTwin {
        val now = Instant.now()
        val committed = facts.findCommittedOfPatient(patientId)
        val drafts = facts.findDraftsOfDoctor(patientId, viewerDoctorId)
        val names = doctorNames((committed + drafts).map { it.doctorId }.toSet())

        // An allergy or a regular medicine confirmed at several visits is one entry with its confirmations.
        val everyFact = committed.map { factEntry(it, TwinEntryKind.FACT, names) }
        val factEntries = PatientTwinRules.endMedicines(PatientTwinRules.mergeRepeated(everyFact))
        val draftEntries = drafts.map { factEntry(it, TwinEntryKind.DRAFT_FACT, names) }
        val documentEntries = documents.listDocumentsWithAccess(patientId, viewerDoctorId).mapNotNull { documentEntry(it) }
        val plannedEntries = appointments.findByPatientId(patientId)
            .filter { it.status in PLANNED && it.startAt.isAfter(now) }
            .map { plannedEntry(it, everyFact) }

        val entries = (factEntries + draftEntries + documentEntries + plannedEntries).sortedByDescending { it.at }
        return PatientTwin(
            patientId = patientId,
            alwaysRelevant = PatientTwinRules.alwaysRelevant(entries),
            regions = PatientTwinRules.regions(BodyRegion.entries.map { it.name }, entries, now)
                .map { it.copy(view = VIEWS[it.region]) },
            entries = entries,
            figure = PatientTwinRules.figureOf(patients.findById(patientId).map { it.gender }.orElse(null)),
        )
    }

    private fun factEntry(fact: PatientVisitFact, kind: TwinEntryKind, names: Map<Long, String>) = TwinEntry(
        key = "fact-${fact.id}",
        kind = kind,
        region = (fact.bodyRegion ?: BodyRegion.GENERAL).name,
        type = fact.factType.name,
        title = fact.text,
        quote = fact.quote,
        tooth = fact.tooth,
        at = fact.committedAt ?: fact.createdAt,
        doctorId = fact.doctorId,
        doctorName = names[fact.doctorId],
        appointmentId = fact.appointmentId,
        documentId = null,
        side = fact.bodySide?.name,
    )

    /** Documents are placed under GENERAL until an agent reads what they are about. */
    private fun documentEntry(document: PatientDocument): TwinEntry? {
        val id = document.id ?: return null
        val uploader = document.uploadedByDoctor
        return TwinEntry(
            key = "document-$id",
            kind = TwinEntryKind.DOCUMENT,
            region = PatientTwinRules.GENERAL,
            type = document.category,
            title = document.title,
            quote = null,
            tooth = null,
            at = document.date.atStartOfDay(ZoneOffset.UTC).toInstant(),
            doctorId = uploader?.id,
            doctorName = uploader?.let { displayName(it) },
            appointmentId = document.appointment?.id,
            documentId = id,
        )
    }

    private fun plannedEntry(appointment: Appointment, factEntries: List<TwinEntry>) = TwinEntry(
        key = "visit-${appointment.id}",
        kind = TwinEntryKind.PLANNED_VISIT,
        region = PatientTwinRules.regionOfDoctor(appointment.doctor.id, factEntries),
        type = null,
        title = appointment.reason?.trim().orEmpty(),
        quote = null,
        tooth = null,
        at = appointment.startAt,
        doctorId = appointment.doctor.id,
        doctorName = displayName(appointment.doctor),
        appointmentId = appointment.id,
        documentId = null,
    )

    private fun doctorNames(ids: Set<Long>): Map<Long, String> =
        ids.mapNotNull { id -> doctors.findById(id).orElse(null)?.let { id to displayName(it) } }.toMap()

    private fun displayName(doctor: DoctorProfile): String =
        listOf(doctor.firstName, doctor.lastName).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
}
