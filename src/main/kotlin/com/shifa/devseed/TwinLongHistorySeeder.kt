package com.shifa.devseed

import com.shifa.appointments.domain.Appointment
import com.shifa.appointments.domain.BodyRegion
import com.shifa.appointments.domain.BodySide
import com.shifa.appointments.domain.PatientVisitFact
import com.shifa.appointments.domain.PatientVisitFact.FactType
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
 * A synthetic patient with ten years of history, to try the twin and its briefing on a long record (the briefing
 * tells the last month in detail, the last half-year briefly and of older years only what matters). Nobody real:
 * Dilfuza Rahimova, a woman born in 1968, seed.patient7@shifa.dev.
 *
 * Her history is made of finished visits with the twelve twin demo specialists ([TwinDemoSeeder], seed doctors 4 to
 * 15), so each of them sees her, and of the confirmed facts of those visits, in Uzbek as a visit's facts are. It has
 * what a long history has: an allergy, two chronic illnesses with their regular medicines, a car accident with an
 * operation, a heart attack with a stent, a gallbladder operation, many small things that are over, a few facts of
 * the last half-year and a dental problem of the last days with a visit still booked. Dates count back from the day
 * of seeding, so the ages hold on any environment.
 *
 * Called by [DevSeedRunner] inside its transaction, after [TwinDemoSeeder]. Does nothing once the patient exists, or
 * while the specialists are missing.
 */
@Component
@ConditionalOnProperty("app.dev-seed", havingValue = "true")
class TwinLongHistorySeeder(
    private val users: com.shifa.auth.application.Users,
    private val userRoles: com.shifa.auth.application.UserRoles,
    private val doctors: com.shifa.doctors.application.DoctorProfiles,
    private val patients: com.shifa.patients.application.PatientProfiles,
    private val appointments: com.shifa.appointments.application.Appointments,
    private val facts: com.shifa.appointments.application.PatientVisitFacts,
) {
    private val log = LoggerFactory.getLogger(TwinLongHistorySeeder::class.java)

    fun seed(passwordHash: String, today: LocalDate = LocalDate.now(ZONE)) {
        if (users.findByEmail(PATIENT_EMAIL).isPresent) return
        val specialists = HISTORY.map { it.doctor }.distinct().associateWith { doctor(it) }
        val missing = specialists.filterValues { it == null }.keys
        if (missing.isNotEmpty()) {
            log.warn("Long-history patient not seeded: seed doctors {} are missing", missing)
            return
        }
        val patient = seedPatient(passwordHash)
        HISTORY.forEach { visit -> seedVisit(visit, requireNotNull(specialists[visit.doctor]), patient, today) }
        log.warn("Long-history patient seeded: ${HISTORY.size} visits, ${HISTORY.sumOf { it.facts.size }} confirmed facts")
    }

    private fun doctor(number: Int): DoctorProfile? =
        users.findByEmail("seed.doctor$number@shifa.dev").flatMap { doctors.findByUserId(it.id) }.orElse(null)

    private fun seedPatient(passwordHash: String): PatientProfile {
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
        return patients.save(
            PatientProfile(
                fullName = PATIENT_NAME,
                phone = PATIENT_PHONE,
                phoneNormalized = PhoneNormalizer.normalize(PATIENT_PHONE),
                email = PATIENT_EMAIL,
                user = user,
                birthDate = LocalDate.of(1968, 5, 9),
                gender = "female",
                language = "uz",
                timeZone = ZONE.id,
                chronicDisease = "2-tur qandli diabet, arterial gipertenziya",
                allergies = "Penitsillin",
            ),
        )
    }

    private fun seedVisit(visit: Visit, doctor: DoctorProfile, patient: PatientProfile, today: LocalDate) {
        val start = visit.day(today).atTime(VISIT_HOUR, 0).atZone(ZONE).toInstant()
        val planned = visit.facts.isEmpty()
        val appointment = appointments.save(
            Appointment(
                doctor = doctor,
                patient = patient,
                bookedByUser = doctor.user,
                startAt = start,
                endAt = start.plus(VISIT_MINUTES, ChronoUnit.MINUTES),
                location = CLINIC,
                reason = visit.reason,
                status = if (planned) Appointment.Status.CONFIRMED else Appointment.Status.COMPLETED,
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
                    quote = fact.quote,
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

    /** A visit [years], [months] and [days] before the day of seeding (after it when [days] is negative). */
    internal data class Visit(
        val years: Long,
        val months: Long,
        val days: Long,
        /** The seed doctor's number. */
        val doctor: Int,
        val reason: String,
        val facts: List<Fact> = emptyList(),
    ) {
        fun day(today: LocalDate): LocalDate = today.minusYears(years).minusMonths(months).minusDays(days)
    }

    internal data class Fact(
        val type: FactType,
        val region: BodyRegion,
        val text: String,
        val quote: String,
        val tooth: Int? = null,
        val side: BodySide? = null,
    )

    internal companion object {
        const val PATIENT_EMAIL = "seed.patient7@shifa.dev"
        const val PATIENT_PHONE = "+998900000107"
        const val PATIENT_NAME = "Dilfuza Rahimova"
        const val CLINIC = "Shifa Demo Clinic"
        const val VISIT_HOUR = 10
        const val VISIT_MINUTES = 30L
        val ZONE: ZoneId = ZoneId.of("Asia/Tashkent")

        // The twin demo specialists' seed numbers.
        private const val CARDIOLOGIST = 4
        private const val NEUROLOGIST = 5
        private const val ORTHOPEDIST = 6
        private const val DENTIST = 7
        private const val OPHTHALMOLOGIST = 8
        private const val ENT = 9
        private const val PULMONOLOGIST = 10
        private const val GASTROENTEROLOGIST = 11
        private const val UROLOGIST = 12
        private const val ENDOCRINOLOGIST = 13
        private const val DERMATOLOGIST = 14
        private const val GENERAL_PRACTITIONER = 15

        private fun f(type: FactType, region: BodyRegion, text: String, quote: String, tooth: Int? = null, side: BodySide? = null) =
            Fact(type, region, text, quote, tooth, side)

        /** Ten years, oldest first. */
        val HISTORY: List<Visit> = listOf(
            Visit(
                10, 0, 0, GENERAL_PRACTITIONER, "Yo'tal va isitma",
                listOf(
                    f(FactType.ALLERGY, BodyRegion.GENERAL, "Penitsillin", "Penitsillindan badanimga toshma toshgan, bolaligimdan beri ichmayman."),
                    f(FactType.DIAGNOSIS, BodyRegion.LUNGS, "O'tkir bronxit", "O'pkada xirillash bor, bu o'tkir bronxit."),
                    f(
                        FactType.MEDICATION, BodyRegion.LUNGS, "Ambroksol 30 mg, kuniga 3 mahal, 7 kun",
                        "Ambroksolni kuniga uch mahal, bir hafta ichasiz.",
                    ),
                ),
            ),
            Visit(
                9, 8, 0, ENDOCRINOLOGIST, "Chanqash, tez charchash",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.ENDOCRINE, "Kuchli chanqash va tez-tez siyish",
                        "Oxirgi oylarda juda chanqayman, tunda ham turaman.",
                    ),
                    f(
                        FactType.DIAGNOSIS, BodyRegion.ENDOCRINE, "2-tur qandli diabet",
                        "Qonda qand 9,8, glikirlangan gemoglobin 7,9. Bu ikkinchi tur qandli diabet.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.ENDOCRINE, "Metformin 500 mg, kuniga 2 mahal",
                        "Metforminni ertalab va kechqurun, ovqat bilan doimiy ichasiz.",
                    ),
                ),
            ),
            Visit(
                9, 0, 0, CARDIOLOGIST, "Bosh og'rig'i, bosim ko'tarilishi",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.HEART_CIRCULATION, "Arterial gipertenziya, 2-daraja",
                        "Bosim 165 ga 100. Bu ikkinchi darajali gipertenziya.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.HEART_CIRCULATION, "Lizinopril 10 mg, kuniga 1 mahal",
                        "Lizinoprilni har kuni ertalab bir tabletkadan ichasiz.",
                    ),
                ),
            ),
            Visit(
                8, 6, 0, DENTIST, "Tish og'rig'i",
                listOf(
                    f(FactType.DIAGNOSIS, BodyRegion.TEETH_MOUTH, "Karies", "O'n oltinchi tishda o'rtacha karies bor.", tooth = 16),
                    f(FactType.THERAPY, BodyRegion.TEETH_MOUTH, "Kompozit plomba", "O'n oltinchi tishni tozalab, plomba qo'ydik.", tooth = 16),
                ),
            ),
            Visit(
                8, 0, 0, OPHTHALMOLOGIST, "Ko'z charchashi",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.EYES, "Kompyuterda ishlaganda ko'z charchashi",
                        "Kechga borib ko'zlarim achishadi, xira ko'raman.", side = BodySide.BOTH,
                    ),
                    f(
                        FactType.DIAGNOSIS, BodyRegion.EYES, "Yengil miopiya, -1,0",
                        "Ikkala ko'zda minus bir, yengil yaqindan ko'rish.", side = BodySide.BOTH,
                    ),
                ),
            ),
            Visit(
                7, 4, 0, ORTHOPEDIST, "Avtohalokatdan keyin oyoq jarohati",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.THIGH_KNEE_SHIN, "Avtohalokat: o'ng katta boldir suyagining siljigan sinishi",
                        "Avtohalokatda o'ng boldir suyagi singan, bo'laklar siljigan.", side = BodySide.RIGHT,
                    ),
                    f(
                        FactType.THERAPY, BodyRegion.THIGH_KNEE_SHIN, "Operatsiya: plastina bilan osteosintez",
                        "Operatsiya qilib, suyakni plastina va vintlar bilan mahkamladik.", side = BodySide.RIGHT,
                    ),
                ),
            ),
            Visit(
                7, 0, 0, ORTHOPEDIST, "Operatsiyadan keyingi nazorat",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.THIGH_KNEE_SHIN, "Ob-havo o'zgarganda o'ng boldirda og'riq",
                        "Havo aynisa, o'ng oyog'im simillab og'riydi.", side = BodySide.RIGHT,
                    ),
                    f(
                        FactType.THERAPY, BodyRegion.THIGH_KNEE_SHIN, "Reabilitatsiya mashqlari, 6 hafta",
                        "Suyak bitgan. Olti hafta mashqlarni davom ettirasiz.", side = BodySide.RIGHT,
                    ),
                ),
            ),
            Visit(
                6, 6, 0, GASTROENTEROLOGIST, "Oshqozon og'rig'i",
                listOf(
                    f(FactType.DIAGNOSIS, BodyRegion.DIGESTIVE, "Surunkali gastrit", "Gastroskopiyada surunkali gastrit, yara yo'q."),
                    f(
                        FactType.MEDICATION, BodyRegion.DIGESTIVE, "Omeprazol 20 mg, kuniga 1 mahal, 4 hafta",
                        "Omeprazolni ertalab och qoringa, to'rt hafta ichasiz.",
                    ),
                ),
            ),
            Visit(
                6, 0, 0, ENT, "Burun bitishi, yuz og'rig'i",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.EARS_NOSE_THROAT, "O'tkir gaymorit",
                        "Rentgenda o'ng gaymor bo'shlig'ida yallig'lanish bor.", side = BodySide.RIGHT,
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.EARS_NOSE_THROAT, "Azitromitsin 500 mg, kuniga 1 mahal, 3 kun",
                        "Penitsillinga allergiya bo'lgani uchun azitromitsin beramiz, uch kun.",
                    ),
                ),
            ),
            Visit(
                5, 6, 0, GENERAL_PRACTITIONER, "Gripp",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.GENERAL, "Isitma 38,5 va badan og'rig'i, 3 kun",
                        "Uch kundan beri isitmam bor, badanim qaqshaydi.",
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.GENERAL, "Paratsetamol 500 mg, isitmada, 5 kun",
                        "Isitma ko'tarilsa paratsetamol iching, ko'p suyuqlik iching.",
                    ),
                ),
            ),
            Visit(
                5, 0, 0, GASTROENTEROLOGIST, "O'ng qovurg'a ostida xurujsimon og'riq",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.LIVER, "O't-tosh kasalligi, o't pufagida toshlar",
                        "UTTda o't pufagida bir nechta tosh ko'rindi.",
                    ),
                    f(
                        FactType.THERAPY, BodyRegion.LIVER, "Operatsiya: laparoskopik xoletsistektomiya (o't pufagi olib tashlangan)",
                        "O't pufagi laparoskopik usulda olib tashlandi, asoratsiz o'tdi.",
                    ),
                ),
            ),
            Visit(
                4, 6, 0, DERMATOLOGIST, "Qo'llarda toshma",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.SKIN_ARMS, "Kontakt dermatit",
                        "Yangi yuvish vositasidan qo'l terisida kontakt dermatit.", side = BodySide.BOTH,
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.SKIN_ARMS, "Gidrokortizon malhami 1%, kuniga 2 mahal, 10 kun",
                        "Malhamni kuniga ikki mahal, o'n kun surtasiz.", side = BodySide.BOTH,
                    ),
                ),
            ),
            Visit(
                4, 0, 0, CARDIOLOGIST, "Ko'krakda siquvchi og'riq, shoshilinch",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.HEART_CIRCULATION, "Miokard infarkti (ST ko'tarilishisiz)",
                        "EKG va troponin bo'yicha bu miokard infarkti.",
                    ),
                    f(
                        FactType.THERAPY, BodyRegion.CORONARY_VESSELS, "Koronar arteriyaga stent qo'yilgan",
                        "Oldingi tushuvchi arteriya toraygan edi, stent qo'ydik.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.HEART_CIRCULATION, "Aspirin 75 mg, kuniga 1 mahal",
                        "Aspirinni endi umrbod, har kuni ichasiz.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.HEART_CIRCULATION, "Atorvastatin 40 mg, kechqurun",
                        "Atorvastatinni har kuni kechqurun ichasiz.",
                    ),
                ),
            ),
            Visit(
                3, 6, 0, CARDIOLOGIST, "Stentdan keyingi nazorat",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.HEART_CIRCULATION, "Zo'riqishda ko'krak og'rig'i yo'q",
                        "Yurganda ham, zinada ham ko'kragim og'rimayapti.",
                    ),
                    f(
                        FactType.DIAGNOSIS, BodyRegion.HEART_CIRCULATION, "ExoKG: otish fraksiyasi 52%",
                        "Exokardiografiyada otish fraksiyasi ellik ikki foiz, yurak yaxshi qisqaryapti.",
                    ),
                ),
            ),
            Visit(
                3, 0, 0, UROLOGIST, "Siyishda achishish",
                listOf(
                    f(FactType.DIAGNOSIS, BodyRegion.KIDNEYS_URINARY, "O'tkir sistit", "Siydik tahlilida yallig'lanish, bu o'tkir sistit."),
                    f(FactType.MEDICATION, BodyRegion.KIDNEYS_URINARY, "Fosfomitsin 3 g, bir marta", "Fosfomitsinni bir marta, kechqurun ichasiz."),
                ),
            ),
            Visit(
                2, 6, 0, NEUROLOGIST, "Bosh og'rig'i",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.BRAIN_NERVES, "Zo'riqish tipidagi bosh og'rig'i",
                        "Nevrologik o'zgarish yo'q, bu zo'riqish bosh og'rig'i.",
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.BRAIN_NERVES, "Paratsetamol 500 mg, og'riqda",
                        "Og'riganda paratsetamol iching, uyquni tartibga soling.",
                    ),
                ),
            ),
            Visit(
                2, 0, 0, ENDOCRINOLOGIST, "Diabet nazorati",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.ENDOCRINE, "Diabet yetarli nazoratda emas, HbA1c 8,4%",
                        "Glikirlangan gemoglobin sakkiz butun o'ndan to'rt, bu yuqori.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.ENDOCRINE, "Metformin 1000 mg, kuniga 2 mahal",
                        "Metformin dozasini ming milligrammga oshiramiz, kuniga ikki mahal.",
                    ),
                ),
            ),
            Visit(
                1, 6, 0, PULMONOLOGIST, "Yo'tal, isitma, nafas qisishi",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.LUNGS, "O'ng o'pka pastki bo'lagi pnevmoniyasi",
                        "Rentgenda o'ng o'pkaning pastki bo'lagida pnevmoniya.", side = BodySide.RIGHT,
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.LUNGS, "Levofloksatsin 500 mg, kuniga 1 mahal, 7 kun",
                        "Penitsillin mumkin emas, levofloksatsin beramiz, yetti kun.",
                    ),
                ),
            ),
            Visit(
                1, 0, 0, DENTIST, "Milk qonashi, tish qimirlashi",
                listOf(
                    f(FactType.DIAGNOSIS, BodyRegion.TEETH_MOUTH, "Surunkali parodontit", "Milklar yallig'langan, bu surunkali parodontit."),
                    f(
                        FactType.THERAPY, BodyRegion.TEETH_MOUTH, "Tish olib tashlangan",
                        "O'ttiz oltinchi tishni saqlab bo'lmadi, olib tashladik.", tooth = 36,
                    ),
                    f(FactType.THERAPY, BodyRegion.TEETH_MOUTH, "Professional tozalash", "Tish toshlarini tozaladik, olti oyda bir keling."),
                ),
            ),
            Visit(
                0, 8, 0, OPHTHALMOLOGIST, "Ko'rish xiralashishi",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.EYES, "Diabetik retinopatiyaning boshlang'ich bosqichi",
                        "Ko'z tubida diabetik retinopatiyaning boshlang'ich belgilari bor.", side = BodySide.BOTH,
                    ),
                ),
            ),
            Visit(
                0, 5, 0, ENDOCRINOLOGIST, "Diabet nazorati",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.ENDOCRINE, "HbA1c 7,6%, yaxshilangan",
                        "Glikirlangan gemoglobin yetti butun o'ndan olti, oldingidan yaxshi.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.ENDOCRINE, "Empagliflozin 10 mg, kuniga 1 mahal",
                        "Metforminga qo'shimcha empagliflozin, har kuni ertalab.",
                    ),
                ),
            ),
            Visit(
                0, 3, 0, CARDIOLOGIST, "Zinada nafas qisishi",
                listOf(
                    f(FactType.SYMPTOM, BodyRegion.HEART_CIRCULATION, "Zinadan chiqqanda nafas qisishi", "Uchinchi qavatga chiqsam, nafasim qisadi."),
                    f(
                        FactType.DIAGNOSIS, BodyRegion.HEART_CIRCULATION, "Qon bosimi 150/95, nazorat yetarli emas",
                        "Bosim bir yuz ellikka to'qson besh, dori yetarli bo'lmayapti.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.HEART_CIRCULATION, "Lizinopril 20 mg, kuniga 1 mahal",
                        "Lizinoprilni yigirma milligrammga oshiramiz.",
                    ),
                ),
            ),
            Visit(
                0, 2, 0, ORTHOPEDIST, "O'ng tizza og'rig'i",
                listOf(
                    f(
                        FactType.DIAGNOSIS, BodyRegion.THIGH_KNEE_SHIN, "O'ng tizza osteoartrozi, 2-daraja",
                        "Rentgenda o'ng tizzada ikkinchi darajali artroz.", side = BodySide.RIGHT,
                    ),
                    f(
                        FactType.THERAPY, BodyRegion.THIGH_KNEE_SHIN, "Fizioterapiya, 10 seans",
                        "O'n seans fizioterapiya va tizza uchun mashqlar.", side = BodySide.RIGHT,
                    ),
                ),
            ),
            Visit(
                0, 0, 21, GENERAL_PRACTITIONER, "Ikki haftadan beri quruq yo'tal",
                listOf(
                    f(FactType.SYMPTOM, BodyRegion.LUNGS, "Quruq yo'tal, 2 hafta, isitmasiz", "Ikki haftadan beri quruq yo'talaman, isitma yo'q."),
                    f(
                        FactType.DIAGNOSIS, BodyRegion.LUNGS, "Lizinoprildan yo'tal bo'lishi mumkin, o'pka toza",
                        "O'pka toza. Yo'tal lizinoprildan bo'lishi mumkin, kardiologga boring.",
                    ),
                ),
            ),
            Visit(
                0, 0, 14, CARDIOLOGIST, "Yo'tal sababli dorini almashtirish",
                listOf(
                    f(
                        FactType.THERAPY, BodyRegion.HEART_CIRCULATION, "Lizinopril yo'tal sababli to'xtatildi",
                        "Lizinoprilni to'xtatamiz, yo'tal shundan.",
                    ),
                    f(
                        FactType.CURRENT_MEDICATION, BodyRegion.HEART_CIRCULATION, "Lozartan 50 mg, kuniga 1 mahal",
                        "O'rniga lozartan, har kuni ertalab ellik milligramm.",
                    ),
                ),
            ),
            Visit(
                0, 0, 6, DENTIST, "Chaynaganda tish og'rig'i",
                listOf(
                    f(
                        FactType.SYMPTOM, BodyRegion.TEETH_MOUTH, "Chaynaganda va sovuqdan kuchli og'riq",
                        "Qirq yettinchi tish chaynasam ham, sovuq suvdan ham qattiq og'riydi.", tooth = 47,
                    ),
                    f(FactType.DIAGNOSIS, BodyRegion.TEETH_MOUTH, "O'tkir pulpit", "Qirq yettinchi tishda o'tkir pulpit.", tooth = 47),
                    f(
                        FactType.THERAPY, BodyRegion.TEETH_MOUTH, "Ildiz kanallarini davolash boshlandi, vaqtinchalik plomba",
                        "Kanallarni tozaladik, vaqtinchalik plomba qo'ydik. Ikkinchi qabulga kelasiz.", tooth = 47,
                    ),
                    f(
                        FactType.MEDICATION, BodyRegion.TEETH_MOUTH, "Paratsetamol 500 mg, og'riqda, 3 kungacha",
                        "Og'risa paratsetamol iching, uch kundan oshirmang.", tooth = 47,
                    ),
                ),
            ),
            // Still booked: the second visit for tooth 47.
            Visit(0, 0, -5, DENTIST, "Ildiz kanali, ikkinchi qabul"),
        )
    }
}
