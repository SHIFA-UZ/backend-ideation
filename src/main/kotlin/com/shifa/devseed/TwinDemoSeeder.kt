package com.shifa.devseed

import com.shifa.appointments.domain.WeeklyScheduleRule
import com.shifa.auth.domain.Role
import com.shifa.auth.domain.SubscriptionTier
import com.shifa.auth.domain.User
import com.shifa.auth.domain.UserRole
import com.shifa.doctors.domain.DoctorLocation
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.doctors.domain.DoctorService
import com.shifa.doctors.domain.ServicePaymentType
import com.shifa.patients.domain.PatientProfile
import com.shifa.shared.util.PhoneNormalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * Accounts for the patient twin's demo on the development environment: twelve specialists and one clean demo
 * patient. No visits and no facts are seeded: in the demo each doctor books a visit, records it, and Sevara's notes
 * and facts fill the patient's twin for real.
 *
 * The doctors are seed.doctor4..15@shifa.dev with the seed password, PREMIUM (AI notes need it), each with one
 * location, a free "Consultation" service and a schedule that is open every day around the clock, so a visit can be
 * booked whenever the demo runs. The patient is seed.patient6@shifa.dev, a man of 48 whose language is Uzbek (visit
 * recordings are transcribed in the patient's language).
 *
 * Called by [DevSeedRunner] inside its transaction, also on an environment that was seeded before this existed.
 * Does nothing once seed doctor 4 exists.
 */
@Component
@ConditionalOnProperty("app.dev-seed", havingValue = "true")
class TwinDemoSeeder(
    private val users: com.shifa.auth.application.Users,
    private val userRoles: com.shifa.auth.application.UserRoles,
    private val doctors: com.shifa.doctors.application.DoctorProfiles,
    private val locations: com.shifa.doctors.application.DoctorLocations,
    private val rules: com.shifa.appointments.application.WeeklyScheduleRules,
    private val validityPeriods: com.shifa.appointments.application.ScheduleValidityPeriods,
    private val services: com.shifa.doctors.application.DoctorServices,
    private val patients: com.shifa.patients.application.PatientProfiles,
) {
    private val log = LoggerFactory.getLogger(TwinDemoSeeder::class.java)

    fun seed(passwordHash: String) {
        if (users.findByEmail(doctorEmail(FIRST_DOCTOR)).isPresent) return
        SPECIALISTS.forEachIndexed { i, (firstName, lastName, profession) ->
            seedDoctor(FIRST_DOCTOR + i, firstName, lastName, profession, passwordHash)
        }
        seedPatient(passwordHash)
        log.warn("Twin demo accounts seeded: ${SPECIALISTS.size} specialists (seed.doctor$FIRST_DOCTOR and up), 1 demo patient")
    }

    private fun seedDoctor(number: Int, firstName: String, lastName: String, profession: String, passwordHash: String) {
        val user = users.save(
            User(
                email = doctorEmail(number),
                phone = "+9989000002%02d".format(number),
                passwordHash = passwordHash,
                role = Role.DOCTOR,
                subscriptionTier = SubscriptionTier.PREMIUM,
            ),
        )
        userRoles.save(UserRole(user = user, role = Role.DOCTOR))
        val doctor = doctors.save(
            DoctorProfile(
                user = user,
                firstName = firstName,
                lastName = lastName,
                profession = profession,
                clinic = CLINIC,
                address = ADDRESS,
                locationCity = "Tashkent",
                locationCountry = "Uzbekistan",
                biography = "$profession, demo account for the patient twin.",
            ),
        )
        val location = locations.save(
            DoctorLocation(
                doctor = doctor,
                label = CLINIC,
                clinic = CLINIC,
                address = ADDRESS,
                locationCity = "Tashkent",
                locationCountry = "Uzbekistan",
                isPrimary = true,
            ),
        )
        DayOfWeek.entries.forEach { day ->
            rules.save(
                WeeklyScheduleRule(
                    doctor = doctor,
                    location = location,
                    weekday = day.value,
                    startTime = LocalTime.MIN,
                    endTime = LAST_SLOT_END,
                    slotMinutes = SLOT_MINUTES,
                ),
            )
        }
        validityPeriods.save(DevSeedRunner.validityPeriodFor(doctor))
        services.save(
            DoctorService(doctor = doctor, title = "Consultation", isFreeConsultation = true, paymentType = ServicePaymentType.PAY_LATER),
        )
    }

    private fun seedPatient(passwordHash: String) {
        val user = users.save(
            User(
                email = PATIENT_EMAIL,
                phone = PATIENT_PHONE,
                passwordHash = passwordHash,
                role = Role.PATIENT,
                // Patients are PRO or PREMIUM only (SubscriptionTierService rejects BASIC for patients).
                subscriptionTier = SubscriptionTier.PRO,
            ),
        )
        userRoles.save(UserRole(user = user, role = Role.PATIENT))
        patients.save(
            PatientProfile(
                fullName = PATIENT_NAME,
                phone = PATIENT_PHONE,
                phoneNormalized = PhoneNormalizer.normalize(PATIENT_PHONE),
                email = PATIENT_EMAIL,
                user = user,
                birthDate = PATIENT_BIRTH_DATE,
                gender = "male",
                language = "uz",
                timeZone = "Asia/Tashkent",
            ),
        )
    }

    private companion object {
        const val CLINIC = "Shifa Demo Clinic"
        const val ADDRESS = "Amir Temur 1, Tashkent"
        const val FIRST_DOCTOR = 4
        const val SLOT_MINUTES = 30
        const val PATIENT_EMAIL = "seed.patient6@shifa.dev"
        const val PATIENT_PHONE = "+998900000106"
        const val PATIENT_NAME = "Anvar Sobirov"
        val PATIENT_BIRTH_DATE: LocalDate = LocalDate.of(1978, 3, 14)

        /** The schedule runs from midnight to 23:30, so the last half-hour slot ends before the day does. */
        val LAST_SLOT_END: LocalTime = LocalTime.of(23, 30)

        fun doctorEmail(n: Int) = "seed.doctor$n@shifa.dev"

        /** First name, last name, profession; seed doctor numbers follow this order from [FIRST_DOCTOR]. */
        val SPECIALISTS = listOf(
            Triple("Alisher", "Rakhimov", "Cardiologist"),
            Triple("Farrukh", "Nazarov", "Neurologist"),
            Triple("Rustam", "Yuldashev", "Orthopedist"),
            Triple("Madina", "Usmanova", "Dentist"),
            Triple("Nodira", "Saidova", "Ophthalmologist"),
            Triple("Sherzod", "Mirzaev", "ENT specialist"),
            Triple("Kamola", "Abdullaeva", "Pulmonologist"),
            Triple("Jamshid", "Ergashev", "Gastroenterologist"),
            Triple("Otabek", "Hamidov", "Urologist"),
            Triple("Zarina", "Karimova", "Endocrinologist"),
            Triple("Laylo", "Tursunova", "Dermatologist"),
            Triple("Bobur", "Ismoilov", "General practitioner"),
        )
    }
}
