package com.shifa.ai.domain

/**
 * What a fact's own words say about it, in the languages doctors dictate in (Uzbek in Latin script, Russian, English):
 * whether a medicine is taken for good, when needed or for a few days, whether an illness lasts, whether something was
 * an operation or a serious injury. Word lists, not a model: the same words always give the same answer, and what
 * they do not know stays unknown (see [TwinBriefingDigest], which never drops such a diagnosis or medicine silently).
 */
internal object ClinicalWording {
    private const val DAYS_PER_WEEK = 7L
    private const val DAYS_PER_MONTH = 30L

    // Below this a word is too short to tell two medicines apart.
    private const val MIN_NAME = 4
    private const val MIN_STEM = 5

    // Russian and Uzbek endings change with the sentence ("lizinopril", "lizinoprila"): compare without them.
    private const val ENDING = 2

    private val apostrophes = Regex("[‘’ʻʼ`´]")
    private val word = Regex("[\\p{L}'-]+")
    private val clause = Regex("[,;.()]")

    private val course = Regex(
        "(\\d+)\\s*-?\\s*(?:(kun|days?\\b|дн|ден)|(hafta|weeks?\\b|недел)|(oy(?:ga|lik|gacha)?\\b|months?\\b|мес))",
    )
    private val strength = Regex("\\d\\s*(?:mg|mkg|mcg|ml|мг|мкг|мл|g\\b|г\\b|%)")
    private val replaced = listOf(
        Regex("(?:in place of|instead of|replac(?:es|ing))\\s+([\\p{L}-]+)"),
        Regex("(?:вместо|взамен)\\s+([\\p{L}-]+)"),
        Regex("([\\p{L}'-]+)\\s+o'rniga"),
    )

    private val singleDose = listOf("single dose", "bir marta", "однократно")
    private val longTerm = listOf(
        "long term", "long-term", "lifelong", "doimiy", "muntazam", "umrbod", "постоянно", "пожизненно", "длительно", "регулярно",
    )
    private val whenNeeded = listOf(
        "when needed", "as needed", "if needed", "attack", "zarur bo'l", "kerak bo'l", "xuruj", "по требованию", "при необходимости", "приступ",
    )
    private val forSymptom = listOf("for pain", "for fever", "og'riqda", "haroratda", "isitmada", "при боли", "при температуре")
    private val stopped = listOf("stopped", "discontinued", "to'xtatil", "bekor qilin", "отменен", "отменён", "отменить", "прекращ")
    private val dosed = listOf("daily", "kuniga", "в день", "ежедневно", "har kuni")

    // Whole phrases only: "without aura" or "without displacement" denies nothing about the illness itself.
    private val negation = listOf(
        " no ", " ruled out", " excluded", " family history", " yo'q", " istisno", " oilaviy anamnez", " нет", " исключ", " семейный анамнез",
    )
    private val acute = listOf("acute", "o'tkir", "остр")

    private val lastingStems = listOf(
        "chronic", "diabet", "hypertens", "ischaem", "ischem", "angina", "coronary", "heart failure", "fibrillation", "arrhythm",
        "asthma", "thyroid", "goitre", "epilep", "parkinson", "alzheimer", "dementia", "sclerosis", "arthrit", "osteoarthr",
        "osteopor", "psoria", "eczema", "atopic", "migraine", "hepatitis", "cirrho", "kidney disease", "renal failure", "tubercul",
        "cancer", "carcinoma", "tumour", "tumor", "lymphoma", "leukaemia", "leukemia", "ulcerative", "crohn", "degenerative",
        "reflux", "glaucoma", "anaemia", "anemia", "depressi", "schizophren", "bipolar", "allergic rhinitis", "hay fever",
        "surunkali", "gipertenz", "gipertoni", "ishemik", "stenokard", "yetishmovchil", "aritm", "fibrill", "astma", "gipotireoz",
        "gipertireoz", "buqoq", "epileps", "skleroz", "artrit", "artroz", "osteoxondroz", "osteoporoz", "psoriaz", "ekzema",
        "atopik", "migren", "gepatit", "sirroz", "saraton", "o'sma", "leykoz", "podagra", "kolit", "reflyuks", "glaukoma",
        "anemiya", "kamqonlik", "depressiya", "allergik rinit", "pollinoz",
        "хронич", "диабет", "гипертенз", "гипертони", "ишемич", "стенокард", "недостаточн", "аритм", "фибрилл", "астм",
        "гипотиреоз", "гипертиреоз", "эпилеп", "паркинсон", "альцгеймер", "деменц", "склероз", "артрит", "артроз", "остеохондроз",
        "остеопороз", "псориаз", "экзем", "атопич", "мигрен", "гепатит", "цирроз", "туберкул", "карцином", "опухол", "лимфом",
        "лейкоз", "подагр", "колит", "рефлюкс", "глауком", "анеми", "депресси", "шизофрен", "биполяр", "аллергический ринит",
        "поллиноз",
    )
    private val lastingWords = setOf("copd", "hiv", "gout", "oiv", "sil", "рак", "вич", "ибс", "хобл", "зоб")

    private val bigEventStems = listOf(
        "fractur", "broken", "infarct", "heart attack", "stroke", "concussion", "accident", "surgery", "operation", "operated",
        "ectomy", "emulsif", "bypass", "stent", "implant", "prosthe", "transplant", "amputat", "sepsis", "embolism", "thrombos",
        "sinish", "singan", "infarkt", "insult", "miya chayqal", "avariya", "operatsiya", "jarroh", "ektomiya", "emulsifik",
        "shuntlash", "protez", "amputatsiya", "tromboz", "emboliya",
        "перелом", "инфаркт", "инсульт", "сотрясен", "авари", "операци", "эктоми", "эмульсифик", "шунтир", "стент", "имплант",
        "протез", "трансплант", "ампутац", "сепсис", "тромбоз", "эмболи",
    )

    // Words that give a reason. "since" and "uchun" are left out: they mostly mean a time and a purpose.
    private val reason = listOf(
        "because", "due to", "owing to", "as a result of", "caused by", "on account of",
        "sababli", "tufayli", "chunki", "sababidan", "oqibatida", "natijasida", "sabab bo'l",
        "потому что", "так как", "из-за", "поскольку", "вследствие", "в связи с", "по причине",
    )
    private val nothing = setOf("", "-", "no", "none", "n/a", "yo'q", "yoq", "нет", "нету", "отсутствуют", "отсутствует")

    fun plain(text: String): String = text.lowercase().replace(apostrophes, "'")

    /** How many days the words give a course of medicine; null when they name no length. */
    fun courseDays(text: String): Long? {
        val plain = plain(text)
        if (plain.hasAny(singleDose)) return 1
        val found = course.find(plain) ?: return null
        val count = found.groupValues[1].toLongOrNull() ?: return null
        return when {
            found.groupValues[2].isNotEmpty() -> count
            found.groupValues[3].isNotEmpty() -> count * DAYS_PER_WEEK
            else -> count * DAYS_PER_MONTH
        }
    }

    fun isLongTerm(text: String): Boolean = plain(text).hasAny(longTerm)

    fun isWhenNeeded(text: String): Boolean = plain(text).hasAny(whenNeeded)

    fun isForSymptom(text: String): Boolean = plain(text).hasAny(forSymptom)

    fun isStopped(text: String): Boolean = plain(text).hasAny(stopped)

    /** Whether the words give a dose or how often it is taken: a medicine, not an advice such as "drink a lot". */
    fun hasDose(text: String): Boolean = plain(text).let { it.contains(strength) || it.hasAny(dosed) }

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

    fun isLastingIllness(text: String): Boolean {
        val said = affirmed(text)
        if (acute.any { said.trimStart().startsWith(it) }) return false
        return said.hasAny(lastingStems) || word.findAll(said).any { it.value in lastingWords }
    }

    /** Whether the words give a reason for something ("because of a cough"). */
    fun givesReason(text: String): Boolean = plain(text).hasAny(reason)

    /** Whether a free-text answer says "nothing" ("none", "yo'q", "нет", a dash). */
    fun saysNothing(text: String): Boolean = plain(text).trim().trim('.', ' ') in nothing

    fun isBigEvent(text: String): Boolean = affirmed(text).hasAny(bigEventStems)

    // Without the parts that deny something ("no fracture on X-ray") or speak of the family.
    private fun affirmed(text: String): String = plain(text).split(clause).filterNot { " $it ".hasAny(negation) }.joinToString(",")

    private fun stem(name: String): String = if (name.length - ENDING >= MIN_STEM) name.dropLast(ENDING) else name

    private fun String.hasAny(parts: Collection<String>): Boolean = parts.any { it in this }
}
