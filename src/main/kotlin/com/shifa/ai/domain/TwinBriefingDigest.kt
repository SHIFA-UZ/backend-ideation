package com.shifa.ai.domain

import com.shifa.shared.util.MedicineWording
import java.time.LocalDate

/**
 * Sorts a whole patient's confirmed facts before a model tells them: allergies, the medicines taken now, lasting
 * illnesses, operations and serious injuries, then the visits of the last half-year. A model left to work this out
 * from the bare list calls finished courses current and leaves out regular medicines (MedGemma trial, 22 Dec 2026).
 *
 * Every line keeps the number of its fact in the list it came from, so a told step still finds its twin entries.
 * What the words do not settle is said as such: a medicine with no end is listed as unclear, and an old diagnosis
 * that is not known to last stays under "older". Old symptoms, treatments and finished courses are not sent.
 */
internal object TwinBriefingDigest {
    private const val TEETH = "TEETH_MOUTH"
    private const val GENERAL = "GENERAL"

    /** One fact with its number in the whole list, from 1. */
    data class Numbered(val number: Int, val fact: TwinBriefingFact)

    data class Medicines(
        val now: List<Numbered>,
        val whenNeeded: List<Numbered>,
        val unclear: List<Numbered>,
        /** The entries that put another medicine in the place of a regular one. */
        val replacing: List<Numbered> = emptyList(),
    )

    /** A regular medicine that was replaced, with what the same doctor noted that day. */
    data class Change(val entry: Numbered, val noted: List<Numbered>)

    data class Digest(
        val allergies: List<Numbered>,
        val medicines: Medicines,
        val changes: List<Change>,
        val lasting: List<Numbered>,
        val lastChecks: List<Numbered>,
        val bigEvents: List<Numbered>,
        val halfYear: List<Numbered>,
        val recent: List<Numbered>,
        val older: List<Numbered>,
    )

    fun of(facts: List<TwinBriefingFact>, today: LocalDate): Digest {
        // Only what a doctor confirmed is sorted; documents and the profile's words keep their numbers and are told apart.
        val all = numbered(facts).filter { it.fact.trust == TwinTrust.DOCTOR_CONFIRMED }.sortedBy { it.fact.date }
        val (old, half) = all.partition { TwinBriefingPrompt.age(it.fact.date, today) == "older" }
        val diagnoses = all.filter { it.fact.type == "DIAGNOSIS" && it.fact.region != TEETH }
        val lasting = diagnoses.filter { ClinicalWording.isLastingIllness(it.fact.text) }.distinctBy { ClinicalWording.plain(it.fact.text) }
        val bigEvents = old.filter {
            it.fact.type in setOf("DIAGNOSIS", "THERAPY") && it.fact.region != TEETH &&
                it !in lasting && ClinicalWording.isBigEvent(it.fact.text)
        }
        val told = (lasting + bigEvents).toSet()
        val (recent, halfYear) = half.partition { TwinBriefingPrompt.age(it.fact.date, today) == "recent" }
        val medicines = medicines(all, today)
        return Digest(
            allergies = all.filter { it.fact.type == "ALLERGY" }.distinctBy { ClinicalWording.plain(it.fact.text) },
            medicines = medicines,
            changes = medicines.replacing.filter { it in old }.map { Change(it, notedWith(it, all, lasting)) }
                .filter { it.noted.isNotEmpty() || it.entry !in medicines.now },
            lasting = lasting,
            lastChecks = lastChecks(all, lasting).filter { it in old },
            bigEvents = bigEvents,
            halfYear = halfYear.filterNot { it.fact.type == "ALLERGY" },
            recent = recent.filterNot { it.fact.type == "ALLERGY" },
            older = diagnoses.filter { it in old && it !in told }.asReversed().distinctBy { ClinicalWording.plain(it.fact.text) }.asReversed(),
        )
    }

    /**
     * Which medicines the patient takes now. The entries are read oldest first: a newer entry of the same medicine
     * takes the place of the older one (a new dose), "losartan in place of lisinopril" ends lisinopril, and a course
     * with a length is over when its days are. A stop is often noted as a treatment ("lisinopril stopped because of
     * a cough"), so those are read too. A medicine is taken now when its entry says so (its kind or its words), or
     * when it follows one that was.
     */
    fun medicines(facts: List<Numbered>, today: LocalDate): Medicines {
        val now = mutableListOf<Numbered>()
        val whenNeeded = mutableListOf<Numbered>()
        val unclear = mutableListOf<Numbered>()
        val replacing = mutableListOf<Numbered>()
        facts.filter { it.isMedicine() || (it.fact.type == "THERAPY" && MedicineWording.isStopped(it.fact.text)) }.forEach { entry ->
            val text = entry.fact.text
            val stated = entry.fact.type == "CURRENT_MEDICATION"
            val followed = MedicineWording.replacedMedicines(text).map { now.end(it) }.any { it }
            if (followed) replacing.add(entry)
            when {
                MedicineWording.isStopped(text) -> listOf(now, whenNeeded, unclear).forEach { it.stop(entry) }
                !stated && ClinicalWording.courseDays(text) != null -> Unit
                !stated && ClinicalWording.isWhenNeeded(text) -> whenNeeded.renew(entry)
                stated || followed || ClinicalWording.isLongTerm(text) || now.any { it.sameMedicine(entry) } -> {
                    now.renew(entry)
                    unclear.removeAll { it.sameMedicine(entry) }
                }
                ClinicalWording.isForSymptom(text) || !ClinicalWording.hasDose(text) -> Unit
                else -> unclear.renew(entry)
            }
        }
        // One of this half-year is told with its visit, where its date speaks for itself.
        return Medicines(now, whenNeeded, unclear.filter { TwinBriefingPrompt.age(it.fact.date, today) == "older" }, replacing)
    }

    // What the doctor who replaced a medicine noted that day. The record does not say that it was the reason, so
    // neither does the digest. Teeth are another matter, and a lasting illness is told under its own heading.
    internal fun notedWith(change: Numbered, all: List<Numbered>, lasting: List<Numbered>): List<Numbered> = all.filter {
        it.fact.date == change.fact.date && it.fact.doctor == change.fact.doctor && it.fact.region != TEETH &&
            it.fact.type in setOf("SYMPTOM", "DIAGNOSIS") && it !in lasting
    }

    // The newest follow-up of a lasting illness: a finding in its place in the body, on a day that brought no new
    // diagnosis there. GENERAL is no place, so it has none.
    private fun lastChecks(all: List<Numbered>, lasting: List<Numbered>): List<Numbered> =
        lasting.map { it.fact.region }.distinct().filter { it != GENERAL }.mapNotNull { region ->
            val there = all.filter { it.fact.region == region }
            val diagnosed = there.filter { it.fact.type == "DIAGNOSIS" }.map { it.fact.date }.toSet()
            there.lastOrNull { it.fact.type == "SYMPTOM" && it.fact.date !in diagnosed }
        }

    private fun Numbered.sameMedicine(newer: Numbered): Boolean =
        MedicineWording.medicine(fact.text)?.let { MedicineWording.names(newer.fact.text, it) } == true

    // An entry that lists several medicines stays when only one of them changed; the newer entry stands beside it.
    private fun MutableList<Numbered>.renew(newer: Numbered) {
        removeAll { it.sameMedicine(newer) && (!MedicineWording.listsSeveral(it.fact.text) || MedicineWording.listsSeveral(newer.fact.text)) }
        add(newer)
    }

    // Ends what [stop] says was stopped. The medicine stands beside the word that stops it; a medicine entry may also
    // name it earlier ("lisinopril 10 mg, stopped"). An entry of the same day is the new dose, not what was stopped.
    private fun MutableList<Numbered>.stop(stop: Numbered) {
        val earlier = filter { it.fact.date.isBefore(stop.fact.date) && !MedicineWording.listsSeveral(it.fact.text) }
        val named = earlier.filter { taken -> MedicineWording.medicine(taken.fact.text)?.let { MedicineWording.stopNames(stop.fact.text, it) } == true }
        removeAll(named.ifEmpty { if (stop.isMedicine()) earlier.filter { it.sameMedicine(stop) } else emptyList() })
    }

    private fun Numbered.isMedicine(): Boolean = fact.type == "MEDICATION" || fact.type == "CURRENT_MEDICATION"

    // Ends the medicine of [stem]; true when it was being taken.
    private fun MutableList<Numbered>.end(stem: String): Boolean {
        val taken = any { MedicineWording.names(it.fact.text, stem) }
        removeAll { MedicineWording.names(it.fact.text, stem) && !MedicineWording.listsSeveral(it.fact.text) }
        return taken
    }

    /** Each fact with its number in [facts], from 1: what a step or an answer names it by. */
    fun numbered(facts: List<TwinBriefingFact>): List<Numbered> = facts.mapIndexed { index, fact -> Numbered(index + 1, fact) }

    private const val ALLERGIES = "ALLERGIES"
    private const val TAKEN_NOW = "MEDICINES TAKEN NOW"
    private const val REPLACED = "REGULAR MEDICINES REPLACED, AND WHAT WAS NOTED THAT DAY"
    private const val WHEN_NEEDED = "MEDICINES TAKEN ONLY WHEN NEEDED"
    private const val UNCLEAR = "OLD MEDICINES, NOT RECORDED WHETHER STILL TAKEN"
    private const val LASTING = "LASTING ILLNESSES"
    private const val LAST_CHECK = "LAST CHECK OF A LASTING ILLNESS"
    private const val BIG_EVENTS = "OPERATIONS AND SERIOUS INJURIES, OLDER"
    private const val HALF_YEAR = "VISITS OF THIS HALF-YEAR"
    private const val LAST_MONTH = "VISITS OF THE LAST MONTH"
    private const val OLDER = "OLDER ILLNESSES, PROBABLY OVER"
    const val PROFILE = "WRITTEN IN THE PATIENT'S PROFILE, NOT CONFIRMED BY A DOCTOR"
    const val DOCUMENTS = "DOCUMENTS ON FILE, KNOWN ONLY BY TITLE AND DATE"

    // What is true of the patient today, whatever a briefing or a question is about.
    private val CURRENT = setOf(ALLERGIES, TAKEN_NOW)
    private val OVERVIEW = setOf(ALLERGIES, TAKEN_NOW, REPLACED, WHEN_NEEDED, UNCLEAR, LASTING, LAST_CHECK, BIG_EVENTS, PROFILE)

    /** The digest as the model reads it: a heading, then one line per fact or visit. A heading with nothing is left out. */
    fun lines(facts: List<TwinBriefingFact>, today: LocalDate): String = text(sections(facts, today))

    /** Only what is true today (allergies, medicines taken now): what a briefing of one place in the body starts with. */
    fun current(facts: List<TwinBriefingFact>, today: LocalDate): String = text(sections(facts, today).filter { it.first in CURRENT })

    /** What is current and what lasts, without the visits: what an answer or a "what is new" goes by. */
    fun overview(facts: List<TwinBriefingFact>, today: LocalDate): String = text(sections(facts, today).filter { it.first in OVERVIEW })

    /** [entries] as one line per visit, as the visits of the digest are written. */
    fun visitLines(entries: List<Numbered>, today: LocalDate): List<String> = visits(entries.sortedBy { it.fact.date }, today)

    /** One line per document on file: its title, kind, date and who added it. Never what it shows: nobody read it. */
    fun documentLines(entries: List<Numbered>): List<String> = entries.map { entry ->
        listOfNotNull("[${entry.number}] ${entry.fact.text}", entry.fact.type, entry.fact.date.toString(), entry.fact.doctor?.let { "added by $it" })
            .joinToString(" | ")
    }

    private fun sections(facts: List<TwinBriefingFact>, today: LocalDate): List<Pair<String, List<String>>> {
        val digest = of(facts, today)
        val others = numbered(facts)
        return listOf(
            ALLERGIES to digest.allergies.map(::line),
            TAKEN_NOW to digest.medicines.now.map(::line),
            REPLACED to digest.changes.map(::changed),
            WHEN_NEEDED to digest.medicines.whenNeeded.map(::line),
            UNCLEAR to digest.medicines.unclear.map(::line),
            LASTING to digest.lasting.map(::line),
            LAST_CHECK to digest.lastChecks.map(::line),
            BIG_EVENTS to digest.bigEvents.map(::line),
            PROFILE to others.filter { it.fact.trust == TwinTrust.PATIENT_REPORTED }.map { "[${it.number}] ${it.fact.text}" },
            HALF_YEAR to visits(digest.halfYear, today),
            LAST_MONTH to visits(digest.recent, today),
            OLDER to digest.older.map(::line),
            DOCUMENTS to documentLines(others.filter { it.fact.trust == TwinTrust.DOCUMENT }),
        ).filter { it.second.isNotEmpty() }
    }

    private fun text(sections: List<Pair<String, List<String>>>): String =
        sections.joinToString("\n\n") { (heading, lines) -> "$heading\n${lines.joinToString("\n")}" }

    private fun line(entry: Numbered): String = listOfNotNull(
        "[${entry.number}] ${entry.fact.text}",
        entry.fact.date.toString(),
        entry.fact.doctor,
    ).joinToString(" | ")

    private fun changed(change: Change): String = listOfNotNull(
        line(change.entry),
        change.noted.takeIf { it.isNotEmpty() }?.joinToString(", ", "${noted(change)}: ") { "[${it.number}] ${it.fact.text}" },
    ).joinToString(" | ")

    // The record holds what was noted on the day of a change, never that it was the reason: the line says so.
    private const val NOTED = "noted that day (the record does not say it was the reason)"

    private fun noted(change: Change): String = if (ClinicalWording.givesReason(change.entry.fact.text)) "noted that day" else NOTED

    // One line per visit: the same day, doctor and place in the body.
    private fun visits(entries: List<Numbered>, today: LocalDate): List<String> =
        entries.groupBy { Triple(it.fact.date, it.fact.doctor, it.fact.region) }.map { (visit, told) ->
            val (date, doctor, region) = visit
            val parts = listOf(
                "allergy" to told.filter { it.fact.type == "ALLERGY" },
                "found" to told.filter { it.fact.type == "DIAGNOSIS" },
                "complaint or check" to told.filter { it.fact.type == "SYMPTOM" },
                "done" to told.filter { it.fact.type == "THERAPY" },
                "medicine" to told.filter { it.isMedicine() },
            ).filter { it.second.isNotEmpty() }.joinToString("; ") { (label, of) -> "$label: ${of.joinToString(", ") { said(it, today) }}" }
            listOfNotNull(date.toString(), doctor, region, parts).joinToString(" | ")
        }

    private fun said(entry: Numbered, today: LocalDate): String {
        val fact = entry.fact
        val details = listOfNotNull(fact.tooth?.let { "tooth $it" }, fact.side?.let { "side ${it.lowercase()}" }, course(fact, today))
        return "[${entry.number}] ${fact.text}" + if (details.isEmpty()) "" else " (${details.joinToString(", ")})"
    }

    private fun course(fact: TwinBriefingFact, today: LocalDate): String? {
        if (fact.type != "MEDICATION") return null
        val end = ClinicalWording.courseDays(fact.text)?.let { fact.date.plusDays(it) } ?: return null
        return if (end.isBefore(today)) "course finished" else "course runs until $end"
    }
}
