package com.shifa.devseed

import com.shifa.ai.domain.OutputLanguage
import com.shifa.appointments.domain.BodyRegion
import com.shifa.appointments.domain.BodySide
import com.shifa.appointments.domain.PatientVisitFact.FactType
import com.shifa.devseed.BriefingTrialCatalog.L
import com.shifa.devseed.BriefingTrialCatalog.Step
import com.shifa.devseed.BriefingTrialCatalog.Story
import java.time.LocalDate
import java.util.Random

/**
 * The briefing trial's synthetic patients: nobody real, put together from [BriefingTrialCatalog] the way records
 * look in a polyclinic. Each has an age, between one and twelve years of history, the lasting illnesses that go
 * with the age (few when young, several when old) with their yearly checks, and the colds, teeth and sprains in
 * between; some came in the last weeks, some have a visit booked. 60 histories are in Uzbek, 30 in Russian and 10
 * in English.
 *
 * The same number always gives the same patient (the randomness is seeded by it), so every environment and every
 * run has the same hundred.
 */
internal object BriefingTrialPatients {
    const val COUNT = 100
    private const val UZBEK = 60
    private const val RUSSIAN = 30
    private const val MAX_YEARS = 12
    private const val MONTHS = 12
    private const val ADULT = 18

    class Fact(val type: FactType, val region: BodyRegion, val text: String, val tooth: Int?, val side: BodySide?)

    /** A visit on [day] with seed doctor [doctor]; one without facts is still ahead. */
    class Visit(val day: LocalDate, val doctor: Int, val reason: String, val facts: List<Fact>)

    class Patient(
        /** 1 to [COUNT]. */
        val number: Int,
        val name: String,
        val gender: String,
        val birthDate: LocalDate,
        val language: OutputLanguage,
        val allergy: String?,
        /** The lasting illnesses, for the profile's line. */
        val lasting: List<String>,
        /** Oldest first. */
        val visits: List<Visit>,
    )

    fun all(today: LocalDate): List<Patient> = (1..COUNT).map { patient(it, today) }

    fun language(number: Int): OutputLanguage = when {
        number <= UZBEK -> OutputLanguage.UZ
        number <= UZBEK + RUSSIAN -> OutputLanguage.RU
        else -> OutputLanguage.EN
    }

    fun patient(number: Int, today: LocalDate): Patient {
        val random = Random(SEED + number)
        val language = language(number)
        val female = random.nextBoolean()
        val gender = if (female) "female" else "male"
        val age = age(random)
        val years = (1 + random.nextInt(MAX_YEARS)).coerceAtMost(age - ADULT + 1)
        val months = years * MONTHS
        val builder = Builder(random, language, today, months)

        val allergy = BriefingTrialCatalog.ALLERGIES.takeIf { random.nextInt(4) == 0 }?.let { it[random.nextInt(it.size)] }
        if (allergy != null) {
            builder.visit(
                months, BriefingTrialCatalog.GENERAL_PRACTITIONER, BriefingTrialCatalog.FIRST_VISIT_REASON,
                listOf(Fact(FactType.ALLERGY, BodyRegion.GENERAL, allergy.of(language), null, null)),
            )
        }

        val lasting = pick(random, BriefingTrialCatalog.LASTING.filter { it.fits(age, gender) }, lastingCount(random, age))
        lasting.forEach { builder.lasting(it) }

        val episodes = BriefingTrialCatalog.EPISODES.filter { it.fits(age, gender) }
        val wanted = (years * 9 / 10 + random.nextInt(3)).coerceIn(1, 10)
        val used = HashMap<String, Int>()
        repeat(wanted) {
            val story = episodes[random.nextInt(episodes.size)]
            val times = used.getOrDefault(story.id, 0)
            if (story.tooth || times < (if (story.id in RETURNING) 2 else 1)) {
                used[story.id] = times + 1
                builder.episode(story, random.nextInt(months + 1))
            }
        }
        // Something of the last weeks for a good third: a briefing has to tell what is new.
        if (random.nextInt(100) < RECENT_PERCENT) builder.recent(episodes[random.nextInt(episodes.size)])
        // A visit still ahead for some of those with a lasting illness.
        if (lasting.isNotEmpty() && random.nextInt(100) < PLANNED_PERCENT) builder.planned(lasting.first())

        return Patient(
            number = number,
            name = name(random, female, language),
            gender = gender,
            birthDate = today.minusYears(age.toLong()).minusDays(random.nextInt(360).toLong()),
            language = language,
            allergy = allergy?.of(language),
            lasting = lasting.mapNotNull { it.lasting?.of(language) },
            visits = builder.visits.sortedBy { it.day },
        )
    }

    private const val SEED = 20_261_213L
    private const val RECENT_PERCENT = 35
    private const val PLANNED_PERCENT = 25

    /** Episodes a person has more than once in some years. */
    private val RETURNING = setOf("flu", "bronchitis", "gastroenteritis", "tonsillitis")

    private fun L.of(language: OutputLanguage): String = when (language) {
        OutputLanguage.UZ -> uz
        OutputLanguage.RU -> ru
        OutputLanguage.EN -> en
    }

    private fun Story.fits(age: Int, gender: String): Boolean = age in minAge..maxAge && (sex == null || sex == gender)

    // A polyclinic's adults: most between 35 and 70.
    private fun age(random: Random): Int = when (random.nextInt(100)) {
        in 0..24 -> 18 + random.nextInt(17)
        in 25..59 -> 35 + random.nextInt(20)
        in 60..84 -> 55 + random.nextInt(15)
        else -> 70 + random.nextInt(13)
    }

    private fun lastingCount(random: Random, age: Int): Int = when {
        age < 35 -> random.nextInt(2)
        age < 55 -> 1 + random.nextInt(2)
        age < 70 -> 2 + random.nextInt(2)
        else -> 2 + random.nextInt(3)
    }

    private fun <T> pick(random: Random, from: List<T>, count: Int): List<T> {
        val left = from.toMutableList()
        return List(count.coerceAtMost(left.size)) { left.removeAt(random.nextInt(left.size)) }
    }

    private class Builder(val random: Random, val language: OutputLanguage, val today: LocalDate, val months: Int) {
        val visits = ArrayList<Visit>()
        private val teeth = BriefingTrialCatalog.TEETH.toMutableList()

        fun visit(monthsAgo: Int, doctor: Int, reason: L, facts: List<Fact>) {
            // Not on the day of seeding itself: a finished visit lies behind.
            val day = today.minusMonths(monthsAgo.toLong()).minusDays(1L + random.nextInt(DAYS_OF_MONTH))
            visits += Visit(day, doctor, reason.of(language), facts)
        }

        /** A lasting illness: begun somewhere in the history, checked every year since. */
        fun lasting(story: Story) {
            val begun = months * 3 / 10 + random.nextInt(months * 7 / 10 + 1)
            var last = begun
            story.steps.forEach { step ->
                val at = begun - step.afterMonths
                if (at >= 0) {
                    visit(at, story.doctor, step.reason, facts(story, step, null))
                    last = at
                }
            }
            val yearly = story.yearly ?: return
            var at = last - yearly.afterMonths
            while (at >= 0) {
                visit(at, story.doctor, yearly.reason, facts(story, yearly, null))
                at -= MONTHS_OF_YEAR - 1 + random.nextInt(3)
            }
        }

        fun episode(story: Story, begun: Int) {
            val tooth = tooth(story) ?: if (story.tooth) return else null
            story.steps.forEach { step ->
                val at = begun - step.afterMonths
                if (at >= 0) visit(at, story.doctor, step.reason, facts(story, step, tooth))
            }
        }

        /** The first visit of [story] in the last weeks. */
        fun recent(story: Story) {
            val tooth = tooth(story) ?: if (story.tooth) return else null
            val step = story.steps.first()
            visits += Visit(today.minusDays(2L + random.nextInt(RECENT_DAYS)), story.doctor, step.reason.of(language), facts(story, step, tooth))
        }

        /** The next yearly check of [story], booked for the coming weeks. */
        fun planned(story: Story) {
            val reason = (story.yearly ?: story.steps.last()).reason
            visits += Visit(today.plusDays(3L + random.nextInt(PLANNED_DAYS)), story.doctor, reason.of(language), emptyList())
        }

        // A tooth is treated once: the next tooth storyline gets another one.
        private fun tooth(story: Story): Int? =
            if (story.tooth && teeth.isNotEmpty()) teeth.removeAt(random.nextInt(teeth.size)) else null

        // A fact is about the tooth when its text names it (the painkiller after an extraction is not).
        private fun facts(story: Story, step: Step, tooth: Int?): List<Fact> = step.facts.map {
            val text = it.text.of(language)
            val named = tooth?.takeIf { TOOTH in text }
            Fact(it.type, story.region, text.replace(TOOTH, named?.toString().orEmpty()), named, it.side)
        }

        private companion object {
            const val DAYS_OF_MONTH = 27
            const val MONTHS_OF_YEAR = 12
            const val RECENT_DAYS = 24
            const val PLANNED_DAYS = 18
            const val TOOTH = "{tooth}"
        }
    }

    private fun name(random: Random, female: Boolean, language: OutputLanguage): String {
        // In the Russian and English groups a part of the names is not Uzbek, as among a city clinic's patients.
        val local = language == OutputLanguage.UZ || random.nextInt(100) < LOCAL_NAME_PERCENT
        val first = when {
            local && female -> UZ_FEMALE
            local -> UZ_MALE
            female -> RU_FEMALE
            else -> RU_MALE
        }
        val last = if (local) UZ_LAST else RU_LAST
        val family = last[random.nextInt(last.size)]
        return "${first[random.nextInt(first.size)]} ${if (female) family + "a" else family}"
    }

    private const val LOCAL_NAME_PERCENT = 55

    private val UZ_FEMALE = listOf(
        "Nilufar", "Zarina", "Gulnora", "Malika", "Shahnoza", "Dildora", "Feruza", "Nodira", "Mohira", "Sevinch",
        "Madina", "Lola", "Barno", "Nargiza", "Umida", "Kamola", "Oydin", "Sitora", "Munisa", "Hilola",
    )
    private val UZ_MALE = listOf(
        "Aziz", "Jasur", "Bobur", "Sardor", "Otabek", "Rustam", "Sherzod", "Farrux", "Ulug'bek", "Anvar",
        "Dilshod", "Jahongir", "Akmal", "Nodir", "Sanjar", "Baxtiyor", "Ravshan", "Alisher", "Zafar", "Timur",
    )
    private val UZ_LAST = listOf(
        "Karimov", "Yusupov", "Rahimov", "Toshpo'latov", "Abdullayev", "Ismoilov", "Nazarov", "Qodirov", "Mirzayev",
        "Saidov", "Xolmatov", "Ergashev", "Tursunov", "Sultonov", "Hamidov", "Jo'rayev", "Normatov", "Usmonov",
    )
    private val RU_FEMALE = listOf("Elena", "Olga", "Natalya", "Irina", "Svetlana", "Tatyana", "Anna", "Marina", "Yuliya", "Galina")
    private val RU_MALE = listOf("Sergey", "Andrey", "Aleksandr", "Dmitriy", "Vladimir", "Igor", "Oleg", "Nikolay", "Viktor", "Pavel")
    private val RU_LAST = listOf("Ivanov", "Petrov", "Kim", "Sokolov", "Kuznetsov", "Popov", "Pak", "Morozov", "Volkov", "Tsoy")
}
