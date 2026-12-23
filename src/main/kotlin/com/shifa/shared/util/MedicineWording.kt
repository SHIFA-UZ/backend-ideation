package com.shifa.shared.util

/**
 * What an entry's own words say about a medicine being stopped or replaced, in the languages doctors dictate in (Uzbek
 * in Latin script, Russian, English). Word lists, not a model. The one place for these rules: the twin and Sevara's
 * briefings both go by them, so they never disagree on which medicines are taken now.
 */
object MedicineWording {
    // Below this a word is too short to tell two medicines apart.
    private const val MIN_NAME = 4
    private const val MIN_STEM = 5

    // Russian and Uzbek endings change with the sentence ("lizinopril", "lizinoprila"): compare without them.
    private const val ENDING = 2

    private val apostrophes = Regex("[‘’ʻʼ`´]")
    private val word = Regex("[\\p{L}'-]+")
    private val strength = Regex("\\d\\s*(?:mg|mkg|mcg|ml|мг|мкг|мл|g\\b|г\\b|%)")
    private val replaced = listOf(
        Regex("(?:in place of|instead of|replac(?:es|ing))\\s+([\\p{L}-]+)"),
        Regex("(?:вместо|взамен)\\s+([\\p{L}-]+)"),
        Regex("([\\p{L}'-]+)\\s+o'rniga"),
    )
    private val clause = Regex("[;()]|[,.](?!\\d)")
    private val course = Regex(
        "(\\d+)\\s*-?\\s*(?:kun|days?\\b|дн|ден|hafta|weeks?\\b|недел|oy(?:ga|lik|gacha)?\\b|months?\\b|мес)",
    )
    private val singleDose = listOf("single dose", "bir marta", "однократно")

    // Ending a medicine that is still taken is the worse mistake: words that deny a stop, make it depend on something
    // or limit it to a time leave the medicine where it is.
    private val stopped = listOf("stopped", "discontinued", "to'xtat", "bekor qil", "отмен", "прекращ")
    private val notStopped = listOf(
        " not ", "n't ", " never ", " without ", " if ", " unless ", " temporar", " until ",
        "to'xtatma", "to'xtatilma", "bekor qilma", "bekor qilinma", " agar ", "bo'lsa", " vaqtincha",
        " не ", " без ", " если ", " при ", " временн",
    )
    private val continued = listOf("continu", "davom", "продолж")
    private val conjunction = Regex("\\s(?:and|but|va|lekin|ammo|и|но|а)\\s")

    fun plain(text: String): String = text.lowercase().replace(apostrophes, "'")

    /** Whether the words say that something was stopped for good. */
    fun isStopped(text: String): Boolean = stops(text).isNotEmpty()

    /** Whether the words that stop something name the medicine of this [stem] ("lisinopril stopped, continue losartan"). */
    fun stopNames(text: String, stem: String): Boolean = stops(text).any { names(it, stem) }

    // The parts of [text] that say something was stopped for good.
    private fun stops(text: String): List<String> = plain(text).split(clause)
        .flatMap { part -> if (part.hasAny(continued)) part.split(conjunction).filterNot { it.hasAny(continued) } else listOf(part) }
        .filter { it.hasAny(stopped) && !" $it ".hasAny(notStopped) && !it.hasAny(singleDose) && !it.contains(course) }

    /** Whether one entry lists several medicines ("bisoprolol 5 mg, atorvastatin 20 mg and ..."). */
    fun listsSeveral(text: String): Boolean = strength.findAll(plain(text)).count() > 1

    /** The medicines these words say were replaced, as stems. */
    fun replacedMedicines(text: String): List<String> =
        replaced.flatMap { rule -> rule.findAll(plain(text)).map { stem(it.groupValues[1]) } }

    /** The first medicine an entry names, as a stem; null when there is no word long enough. */
    fun medicine(text: String): String? {
        val own = replaced.fold(plain(text)) { rest, rule -> rest.replace(rule, " ") }
        return word.findAll(own).map { it.value }.firstOrNull { it.length >= MIN_NAME }?.let(::stem)
    }

    /** Whether [text] names the medicine of this [stem]. */
    fun names(text: String, stem: String): Boolean = word.findAll(plain(text)).any { it.value.startsWith(stem) }

    private fun String.hasAny(parts: Collection<String>): Boolean = parts.any { it in this }

    private fun stem(name: String): String = if (name.length - ENDING >= MIN_STEM) name.dropLast(ENDING) else name
}
