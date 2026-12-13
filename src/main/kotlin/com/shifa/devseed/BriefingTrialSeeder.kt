package com.shifa.devseed

import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.application.BriefingTrialStore
import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.auth.domain.Role
import com.shifa.auth.domain.SubscriptionTier
import com.shifa.auth.domain.User
import com.shifa.auth.domain.UserRole
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.util.PhoneNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * The hundred synthetic patients of the briefing trial ([BriefingTrialPatients]): each with its finished visits to
 * the twelve twin demo specialists ([TwinDemoSeeder], seed doctors 4 to 15) and their confirmed facts, and each a
 * case of the trial in the language of its history. Accounts trial.patient001@shifa.dev to trial.patient100@shifa.dev.
 *
 * Called by [DevSeedRunner] inside its transaction, after [TwinDemoSeeder]. A patient that exists is left as it is,
 * so a start that was cut short is finished by the next one; nothing happens while the specialists are missing.
 */
@Component
@ConditionalOnProperty("app.dev-seed", havingValue = "true")
class BriefingTrialSeeder(
    private val users: com.shifa.auth.application.Users,
    private val userRoles: com.shifa.auth.application.UserRoles,
    private val doctors: com.shifa.doctors.application.DoctorProfiles,
    private val patients: com.shifa.patients.application.PatientProfiles,
    private val appointments: com.shifa.appointments.application.Appointments,
    private val facts: com.shifa.appointments.application.PatientVisitFacts,
    private val trial: BriefingTrialStore,
) {
    private val log = LoggerFactory.getLogger(BriefingTrialSeeder::class.java)

    fun seed(passwordHash: String, today: LocalDate = LocalDate.now(ZONE)) {
        val specialists = (FIRST_SPECIALIST..LAST_SPECIALIST).associateWith { doctor(it) }
        if (specialists.values.any { it == null }) {
            log.warn("Briefing trial patients not seeded: the twin demo specialists are missing")
            return
        }
        var added = 0
        BriefingTrialPatients.all(today).forEach { synthetic ->
            if (users.findByEmail(email(synthetic.number)).isPresent) return@forEach
            val patient = seedPatient(synthetic, passwordHash)
            synthetic.visits.forEach { seedVisit(it, requireNotNull(specialists[it.doctor]), patient, synthetic.number) }
            trial.addCase(requireNotNull(patient.id), synthetic.language)
            added++
        }
        if (added > 0) log.warn("Briefing trial: $added synthetic patients seeded")
        bookWithGeneralPractitioner(requireNotNull(specialists[BriefingTrialCatalog.GENERAL_PRACTITIONER]), today)
    }

    /**
     * Every trial patient is in the general practitioner's patient list, so one login walks through all hundred:
     * a patient who never saw her gets a check-up booked for the coming weeks (no facts, so no briefing changes).
     */
    private fun bookWithGeneralPractitioner(gp: DoctorProfile, today: LocalDate) {
        var booked = 0
        trial.cases().forEach { case ->
            if (appointments.existsByDoctorIdAndPatientId(gp.id, case.patientId)) return@forEach
            val patient = patients.findById(case.patientId).orElse(null) ?: return@forEach
            val number = (case.id % CHECK_UP_DAYS).toInt()
            val start = today.plusDays(CHECK_UP_FROM_DAY + number).atTime(FIRST_HOUR + number % HOURS, 0).atZone(ZONE).toInstant()
            appointments.save(
                Appointment(
                    doctor = gp,
                    patient = patient,
                    bookedByUser = gp.user,
                    startAt = start,
                    endAt = start.plus(VISIT_MINUTES, ChronoUnit.MINUTES),
                    location = TwinLongHistorySeeder.CLINIC,
                    reason = checkUpReason(case.language),
                    status = Appointment.Status.CONFIRMED,
                ),
            )
            booked++
        }
        if (booked > 0) log.warn("Briefing trial: $booked check-ups booked with the general practitioner")
    }

    private fun checkUpReason(language: OutputLanguage): String = BriefingTrialCatalog.FIRST_VISIT_REASON.let {
        when (language) {
            OutputLanguage.RU -> it.ru
            OutputLanguage.EN -> it.en
            else -> it.uz
        }
    }

    private fun doctor(number: Int): DoctorProfile? =
        users.findByEmail("seed.doctor$number@shifa.dev").flatMap { doctors.findByUserId(it.id) }.orElse(null)

    private fun seedPatient(synthetic: BriefingTrialPatients.Patient, passwordHash: String): PatientProfile {
        val phone = phone(synthetic.number)
        val user = users.save(
            User(
                email = email(synthetic.number),
                phone = phone,
                passwordHash = passwordHash,
                role = Role.PATIENT,
                // Patients are PRO or PREMIUM only (SubscriptionTierService rejects BASIC for patients).
                subscriptionTier = SubscriptionTier.PRO,
            ),
        )
        userRoles.save(UserRole(user = user, role = Role.PATIENT))
        return patients.save(
            PatientProfile(
                fullName = synthetic.name,
                phone = phone,
                phoneNormalized = PhoneNormalizer.normalize(phone),
                email = email(synthetic.number),
                user = user,
                birthDate = synthetic.birthDate,
                gender = synthetic.gender,
                language = synthetic.language.isoCode,
                timeZone = ZONE.id,
                chronicDisease = synthetic.lasting.joinToString(", ").ifEmpty { null },
                allergies = synthetic.allergy,
            ),
        )
    }

    private fun seedVisit(visit: BriefingTrialPatients.Visit, doctor: DoctorProfile, patient: PatientProfile, number: Int) {
        // Spread over the day, so a specialist's old days are not a pile at one hour.
        val start = visit.day.atTime(FIRST_HOUR + number % HOURS, if (number % 2 == 0) 0 else HALF_HOUR).atZone(ZONE).toInstant()
        val appointment = appointments.save(
            Appointment(
                doctor = doctor,
                patient = patient,
                bookedByUser = doctor.user,
                startAt = start,
                endAt = start.plus(VISIT_MINUTES, ChronoUnit.MINUTES),
                location = TwinLongHistorySeeder.CLINIC,
                reason = visit.reason,
                status = if (visit.facts.isEmpty()) Appointment.Status.CONFIRMED else Appointment.Status.COMPLETED,
            ),
        )
        val patientId = requireNotNull(patient.id)
        visit.facts.forEachIndexed { index, fact ->
            // A minute apart, so a visit's facts keep their order.
            val at = start.plus(index.toLong(), ChronoUnit.MINUTES)
            facts.save(
                PatientVisitFact(
                    doctorId = doctor.id,
                    patientId = patientId,
                    appointmentId = appointment.id,
                    factType = fact.type,
                    text = fact.text,
                    bodyRegion = fact.region,
                    tooth = fact.tooth,
                    bodySide = fact.side,
                    status = PatientVisitFact.Status.COMMITTED,
                    createdAt = at,
                    committedAt = at,
                ),
            )
        }
    }

    internal companion object {
        const val FIRST_SPECIALIST = 4
        const val LAST_SPECIALIST = 15
        const val FIRST_HOUR = 9
        const val HOURS = 8
        const val HALF_HOUR = 30
        const val VISIT_MINUTES = 30L
        const val CHECK_UP_FROM_DAY = 3L
        const val CHECK_UP_DAYS = 20L
        val ZONE: ZoneId = ZoneId.of("Asia/Tashkent")

        fun email(number: Int): String = "trial.patient%03d@shifa.dev".format(number)

        // Its own block of made-up numbers, away from the other seed patients' (+99890000010x).
        fun phone(number: Int): String = "+99890001%04d".format(number)
    }
}
