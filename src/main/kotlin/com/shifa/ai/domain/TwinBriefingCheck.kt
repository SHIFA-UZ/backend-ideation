package com.shifa.ai.domain

import com.shifa.shared.util.MedicineWording
import java.time.LocalDate

/**
 * Reads a written briefing or answer against the facts it was written from, without a model: whether it tells
 * everything a doctor must hear whatever the visit is about (every allergy, every medicine taken now, every lasting
 * illness), and whether it gives a reason for replacing a medicine that the record does not give. The same check
 * runs on every briefing before the doctor sees it and on the trial patients before a change to Sevara is shipped.
 */
internal object TwinBriefingCheck {
    /** What the model said and the numbers of the facts it said it told. */
    data class Told(val text: String, val numbers: List<Int>)

    data class Problems(
        /** What must be told and is not. */
        val untold: List<TwinBriefingDigest.Numbered> = emptyList(),
        /** The replaced medicines told with a reason the record does not give. */
        val unfoundedReasons: List<TwinBriefingDigest.Numbered> = emptyList(),
    ) {
        val none: Boolean get() = untold.isEmpty() && unfoundedReasons.isEmpty()
        val count: Int get() = untold.size + unfoundedReasons.size
    }

    /** The problems of a whole-patient briefing. */
    fun briefing(facts: List<TwinBriefingFact>, told: List<Told>, today: LocalDate): Problems =
        Problems(untold(facts, told, today), unfoundedReasons(facts, told, today))

    /**
     * The allergies, medicines taken now and lasting illnesses that no step tells. A fact is told when a step lists
     * its number or the number of a fact with the same words; a medicine also when its name is in the words.
     */
    fun untold(facts: List<TwinBriefingFact>, told: List<Told>, today: LocalDate): List<TwinBriefingDigest.Numbered> {
        val digest = TwinBriefingDigest.of(facts, today)
        val listed = told.flatMap { it.numbers }.toSet()
        val listedWords = listed.mapNotNull { facts.getOrNull(it - 1) }.map { ClinicalWording.plain(it.text) }.toSet()
        val words = told.joinToString(" ") { it.text }
        fun listed(entry: TwinBriefingDigest.Numbered) = entry.number in listed || ClinicalWording.plain(entry.fact.text) in listedWords
        val medicines = digest.medicines.now.filterNot { entry ->
            listed(entry) || MedicineWording.medicine(entry.fact.text)?.let { MedicineWording.names(words, it) } == true
        }
        return (digest.allergies.filterNot(::listed) + medicines + digest.lasting.filterNot(::listed)).distinct()
    }

    /**
     * The entries that put one medicine in the place of another, told in a step whose words give a reason, when
     * neither the entry nor what the same doctor noted that day gives one. The record then holds only that both
     * happened on one day; "because of the cough" is the model's guess.
     */
    fun unfoundedReasons(facts: List<TwinBriefingFact>, told: List<Told>, today: LocalDate): List<TwinBriefingDigest.Numbered> {
        val all = TwinBriefingDigest.numbered(facts).filter { it.fact.trust == TwinTrust.DOCTOR_CONFIRMED }
        val digest = TwinBriefingDigest.of(facts, today)
        return digest.medicines.replacing.filter { change ->
            val noted = TwinBriefingDigest.notedWith(change, all, digest.lasting)
            val recorded = (noted + change).any { ClinicalWording.givesReason(it.fact.text) }
            !recorded && told.any { change.number in it.numbers && ClinicalWording.givesReason(it.text) }
        }
    }

    /** What the model is told to put right, in a second try. */
    fun correction(problems: Problems): String = listOfNotNull(
        "Your answer has to be put right.",
        problems.untold.takeIf { it.isNotEmpty() }?.joinToString("; ", "It leaves these out, and each of them must be told and listed: ", ".") {
            "[${it.number}] ${it.fact.text}"
        },
        problems.unfoundedReasons.takeIf { it.isNotEmpty() }?.joinToString("; ", "It gives a reason for replacing a medicine (", ")") {
            "[${it.number}] ${it.fact.text}"
        }?.plus(
            ", but the record does not give the reason. Say what was replaced and, in a sentence of its own, what was " +
                "noted that day, with no word of cause such as \"because\" or \"due to\".",
        ),
        "Write the whole answer again, by the same rules and in the same JSON.",
    ).joinToString(" ")
}
