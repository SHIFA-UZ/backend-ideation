package com.shifa.devseed

import com.shifa.appointments.domain.BodyRegion
import com.shifa.appointments.domain.BodySide
import com.shifa.appointments.domain.PatientVisitFact.FactType

/**
 * What the briefing trial's synthetic histories are made of: common illnesses and episodes as they run through a
 * record (a first visit, what follows, the yearly check of a lasting illness), each in Uzbek, Russian and English.
 * Nothing rare: what a polyclinic sees every week. [BriefingTrialPatients] puts them together into patients.
 */
internal object BriefingTrialCatalog {

    /** One text in the trial's three languages. */
    class L(val uz: String, val ru: String, val en: String)

    class F(val type: FactType, val text: L, val side: BodySide? = null)

    /** A visit of a storyline, [afterMonths] after its first one. */
    class Step(val afterMonths: Int, val reason: L, val facts: List<F>)

    /**
     * A storyline with one specialist. A [lasting] illness stays: its [yearly] check comes back every year until
     * today. [tooth] storylines are about one tooth, written into the texts in place of `{tooth}`.
     */
    class Story(
        val id: String,
        val doctor: Int,
        val region: BodyRegion,
        val steps: List<Step>,
        val lasting: L? = null,
        val yearly: Step? = null,
        val minAge: Int = 18,
        val maxAge: Int = 90,
        val sex: String? = null,
        val tooth: Boolean = false,
    )

    // The twin demo specialists' seed numbers (TwinDemoSeeder).
    private const val CARDIO = 4
    private const val NEURO = 5
    private const val ORTHO = 6
    private const val DENTIST = 7
    private const val EYE = 8
    private const val ENT = 9
    private const val PULMO = 10
    private const val GASTRO = 11
    private const val URO = 12
    private const val ENDO = 13
    private const val DERMA = 14
    private const val GP = 15

    private fun dx(uz: String, ru: String, en: String, side: BodySide? = null) = F(FactType.DIAGNOSIS, L(uz, ru, en), side)
    private fun sx(uz: String, ru: String, en: String, side: BodySide? = null) = F(FactType.SYMPTOM, L(uz, ru, en), side)
    private fun rx(uz: String, ru: String, en: String) = F(FactType.MEDICATION, L(uz, ru, en))
    private fun cur(uz: String, ru: String, en: String) = F(FactType.CURRENT_MEDICATION, L(uz, ru, en))
    private fun tx(uz: String, ru: String, en: String, side: BodySide? = null) = F(FactType.THERAPY, L(uz, ru, en), side)
    private fun step(afterMonths: Int, uz: String, ru: String, en: String, vararg facts: F) =
        Step(afterMonths, L(uz, ru, en), facts.toList())

    /** An allergy a patient may have; told at the first visit to the general practitioner. */
    val ALLERGIES: List<L> = listOf(
        L("Penitsillin", "Пенициллин", "Penicillin"),
        L("Aspirin va boshqa yallig'lanishga qarshi dorilar", "Аспирин и другие НПВС", "Aspirin and other NSAIDs"),
        L("Gul changi (bahorgi pollinoz)", "Пыльца растений (весенний поллиноз)", "Pollen (spring hay fever)"),
        L("Sulfanilamidlar", "Сульфаниламиды", "Sulfonamides"),
        L("Yod saqlovchi kontrast modda", "Йодсодержащее контрастное вещество", "Iodinated contrast"),
    )

    const val GENERAL_PRACTITIONER = GP

    val FIRST_VISIT_REASON = L("Umumiy ko'rik", "Общий осмотр", "General check-up")

    /** Illnesses that stay. */
    val LASTING: List<Story> = listOf(
        Story(
            "hypertension", CARDIO, BodyRegion.HEART_CIRCULATION, minAge = 38,
            lasting = L("Arterial gipertenziya", "Артериальная гипертензия", "Arterial hypertension"),
            steps = listOf(
                step(
                    0, "Bosh og'rig'i, qon bosimi ko'tarilishi", "Головная боль, повышение давления", "Headache, raised blood pressure",
                    sx(
                        "Ensa sohasida bosh og'rig'i, qon bosimi 160/100",
                        "Головная боль в затылке, давление 160/100",
                        "Occipital headache, blood pressure 160/100",
                    ),
                    dx(
                        "Arterial gipertenziya, 2-daraja",
                        "Артериальная гипертензия 2 степени",
                        "Arterial hypertension, grade 2",
                    ),
                    rx(
                        "Lizinopril 10 mg, ertalab 1 mahal, doimiy",
                        "Лизиноприл 10 мг утром, постоянно",
                        "Lisinopril 10 mg every morning, long term",
                    ),
                ),
                step(
                    2, "Qon bosimi nazorati", "Контроль давления", "Blood pressure check",
                    sx(
                        "Qon bosimi 145/90, quruq yo'tal paydo bo'lgan",
                        "Давление 145/90, появился сухой кашель",
                        "Blood pressure 145/90, a dry cough has appeared",
                    ),
                    rx(
                        "Lizinopril o'rniga losartan 50 mg, kuniga 1 mahal",
                        "Вместо лизиноприла лозартан 50 мг 1 раз в день",
                        "Losartan 50 mg once daily in place of lisinopril",
                    ),
                ),
            ),
            yearly = step(
                12, "Gipertenziya bo'yicha yillik nazorat", "Ежегодный контроль гипертензии", "Yearly hypertension review",
                cur("Losartan 50 mg, kuniga 1 mahal", "Лозартан 50 мг 1 раз в день", "Losartan 50 mg once daily"),
                sx(
                    "Qon bosimi 130/85, shikoyat yo'q",
                    "Давление 130/85, жалоб нет",
                    "Blood pressure 130/85, no complaints",
                ),
            ),
        ),
        Story(
            "diabetes", ENDO, BodyRegion.ENDOCRINE, minAge = 40,
            lasting = L("2-tur qandli diabet", "Сахарный диабет 2 типа", "Type 2 diabetes"),
            steps = listOf(
                step(
                    0, "Chanqash, tez charchash", "Жажда, быстрая утомляемость", "Thirst, tiring quickly",
                    sx(
                        "Kuchli chanqash va tez-tez siyish",
                        "Сильная жажда и частое мочеиспускание",
                        "Strong thirst and frequent urination",
                    ),
                    dx(
                        "2-tur qandli diabet, HbA1c 8,1%",
                        "Сахарный диабет 2 типа, HbA1c 8,1%",
                        "Type 2 diabetes, HbA1c 8.1%",
                    ),
                    rx(
                        "Metformin 500 mg, kuniga 2 mahal ovqat bilan, doimiy",
                        "Метформин 500 мг 2 раза в день с едой, постоянно",
                        "Metformin 500 mg twice daily with food, long term",
                    ),
                    tx(
                        "Parhez: shirinlik va un mahsulotlarini cheklash, har kuni 30 daqiqa yurish",
                        "Диета: ограничить сладкое и мучное, ходьба 30 минут в день",
                        "Diet: less sugar and flour, a 30-minute walk every day",
                    ),
                ),
                step(
                    3, "Qand miqdori nazorati", "Контроль сахара", "Blood sugar check",
                    sx(
                        "HbA1c 7,2%, och qoringa qand 7,4 mmol/l",
                        "HbA1c 7,2%, глюкоза натощак 7,4 ммоль/л",
                        "HbA1c 7.2%, fasting glucose 7.4 mmol/l",
                    ),
                    rx(
                        "Metformin 1000 mg, kuniga 2 mahal",
                        "Метформин 1000 мг 2 раза в день",
                        "Metformin 1000 mg twice daily",
                    ),
                ),
            ),
            yearly = step(
                12, "Diabet bo'yicha yillik nazorat", "Ежегодный контроль диабета", "Yearly diabetes review",
                cur(
                    "Metformin 1000 mg, kuniga 2 mahal",
                    "Метформин 1000 мг 2 раза в день",
                    "Metformin 1000 mg twice daily",
                ),
                sx(
                    "HbA1c 6,9%, oyoqlarda sezuvchanlik saqlangan",
                    "HbA1c 6,9%, чувствительность стоп сохранена",
                    "HbA1c 6.9%, sensation in the feet intact",
                ),
            ),
        ),
        Story(
            "hypothyroidism", ENDO, BodyRegion.ENDOCRINE, minAge = 28,
            lasting = L("Gipotireoz", "Гипотиреоз", "Hypothyroidism"),
            steps = listOf(
                step(
                    0, "Holsizlik, vazn ortishi", "Слабость, прибавка веса", "Weakness, weight gain",
                    sx(
                        "Holsizlik, sovuqqa chidamsizlik, 6 oyda 5 kg vazn ortishi",
                        "Слабость, зябкость, прибавка 5 кг за 6 месяцев",
                        "Weakness, feeling cold, 5 kg gained in 6 months",
                    ),
                    dx(
                        "Birlamchi gipotireoz, TTG 9,8 mIU/l",
                        "Первичный гипотиреоз, ТТГ 9,8 мМЕ/л",
                        "Primary hypothyroidism, TSH 9.8 mIU/l",
                    ),
                    rx(
                        "Levotiroksin 50 mkg, ertalab och qoringa, doimiy",
                        "Левотироксин 50 мкг утром натощак, постоянно",
                        "Levothyroxine 50 mcg in the morning on an empty stomach, long term",
                    ),
                ),
            ),
            yearly = step(
                12, "Qalqonsimon bez nazorati", "Контроль щитовидной железы", "Thyroid review",
                cur(
                    "Levotiroksin 75 mkg, ertalab och qoringa",
                    "Левотироксин 75 мкг утром натощак",
                    "Levothyroxine 75 mcg in the morning on an empty stomach",
                ),
                sx(
                    "TTG 2,4 mIU/l, o'zini yaxshi his qiladi",
                    "ТТГ 2,4 мМЕ/л, самочувствие хорошее",
                    "TSH 2.4 mIU/l, feels well",
                ),
            ),
        ),
        Story(
            "asthma", PULMO, BodyRegion.LUNGS, maxAge = 60,
            lasting = L("Bronxial astma", "Бронхиальная астма", "Bronchial asthma"),
            steps = listOf(
                step(
                    0, "Nafas qisishi xurujlari", "Приступы одышки", "Attacks of breathlessness",
                    sx(
                        "Tunda xirillash va nafas qisishi, haftada 2-3 marta",
                        "Ночные хрипы и одышка 2–3 раза в неделю",
                        "Wheezing and breathlessness at night, 2 to 3 times a week",
                    ),
                    dx(
                        "Bronxial astma, yengil persistent",
                        "Бронхиальная астма, лёгкая персистирующая",
                        "Bronchial asthma, mild persistent",
                    ),
                    rx(
                        "Budesonid 200 mkg ingalyator, kuniga 2 mahal, doimiy",
                        "Будесонид 200 мкг ингаляционно 2 раза в день, постоянно",
                        "Budesonide 200 mcg inhaler twice daily, long term",
                    ),
                    rx(
                        "Salbutamol ingalyator, xuruj paytida 1-2 nafas",
                        "Сальбутамол ингалятор, 1–2 вдоха при приступе",
                        "Salbutamol inhaler, 1 to 2 puffs during an attack",
                    ),
                ),
            ),
            yearly = step(
                12, "Astma nazorati", "Контроль астмы", "Asthma review",
                cur(
                    "Budesonid 200 mkg ingalyator, kuniga 2 mahal",
                    "Будесонид 200 мкг ингаляционно 2 раза в день",
                    "Budesonide 200 mcg inhaler twice daily",
                ),
                sx(
                    "Xurujlar oyiga 1 martadan kam, spirometriya me'yorda",
                    "Приступы реже 1 раза в месяц, спирометрия в норме",
                    "Attacks less than once a month, spirometry normal",
                ),
            ),
        ),
        Story(
            "gerd", GASTRO, BodyRegion.DIGESTIVE, minAge = 25,
            lasting = L("Surunkali gastrit, reflyuks", "Хронический гастрит, рефлюкс", "Chronic gastritis, reflux"),
            steps = listOf(
                step(
                    0, "Jig'ildon qaynashi, qorin og'rig'i", "Изжога, боль в животе", "Heartburn, stomach pain",
                    sx(
                        "Ovqatdan keyin jig'ildon qaynashi va to'sh ostida og'riq",
                        "Изжога и боль под ложечкой после еды",
                        "Heartburn and upper stomach pain after meals",
                    ),
                    dx(
                        "Surunkali gastrit, gastroezofageal reflyuks",
                        "Хронический гастрит, гастроэзофагеальный рефлюкс",
                        "Chronic gastritis, gastro-oesophageal reflux",
                    ),
                    rx(
                        "Omeprazol 20 mg, ertalab ovqatdan oldin, 4 hafta",
                        "Омепразол 20 мг утром до еды, 4 недели",
                        "Omeprazole 20 mg before breakfast for 4 weeks",
                    ),
                ),
                step(
                    2, "Gastroskopiya natijasi", "Результат гастроскопии", "Gastroscopy result",
                    dx(
                        "Helicobacter pylori musbat, eroziv gastrit",
                        "Helicobacter pylori положительный, эрозивный гастрит",
                        "Helicobacter pylori positive, erosive gastritis",
                    ),
                    rx(
                        "Eradikatsiya: amoksitsillin 1000 mg + klaritromitsin 500 mg + omeprazol 20 mg, kuniga 2 mahal, 14 kun",
                        "Эрадикация: амоксициллин 1000 мг + кларитромицин 500 мг + омепразол 20 мг 2 раза в день, 14 дней",
                        "Eradication: amoxicillin 1000 mg + clarithromycin 500 mg + omeprazole 20 mg twice daily for 14 days",
                    ),
                ),
            ),
            yearly = step(
                14, "Oshqozon bo'yicha nazorat", "Контроль желудка", "Stomach review",
                sx(
                    "Jig'ildon qaynashi kam, faqat yog'li ovqatdan keyin",
                    "Изжога редко, только после жирной пищи",
                    "Heartburn seldom, only after fatty food",
                ),
                rx("Omeprazol 20 mg, zarur bo'lganda", "Омепразол 20 мг по требованию", "Omeprazole 20 mg when needed"),
            ),
        ),
        Story(
            "knee-arthrosis", ORTHO, BodyRegion.THIGH_KNEE_SHIN, minAge = 48,
            lasting = L("Tizza bo'g'imi artrozi", "Артроз коленного сустава", "Knee osteoarthritis"),
            steps = listOf(
                step(
                    0, "Tizzada og'riq", "Боль в колене", "Knee pain",
                    sx(
                        "Zinadan tushganda o'ng tizzada og'riq, ertalab qotishlik",
                        "Боль в правом колене при спуске по лестнице, утренняя скованность",
                        "Pain in the right knee going down stairs, morning stiffness",
                        BodySide.RIGHT,
                    ),
                    dx(
                        "O'ng tizza bo'g'imi artrozi, 2-bosqich",
                        "Артроз правого коленного сустава 2 стадии",
                        "Osteoarthritis of the right knee, stage 2",
                        BodySide.RIGHT,
                    ),
                    rx(
                        "Diklofenak gel, kuniga 3 mahal, 2 hafta",
                        "Диклофенак гель 3 раза в день, 2 недели",
                        "Diclofenac gel three times daily for 2 weeks",
                    ),
                    tx(
                        "Davolash gimnastikasi, vaznni kamaytirish",
                        "Лечебная гимнастика, снижение веса",
                        "Exercise therapy, weight loss",
                    ),
                ),
            ),
            yearly = step(
                12, "Tizza bo'g'imi nazorati", "Контроль коленного сустава", "Knee review",
                sx(
                    "Uzoq yurganda og'riq, shish yo'q",
                    "Боль при долгой ходьбе, отёка нет",
                    "Pain on long walks, no swelling",
                    BodySide.RIGHT,
                ),
                tx(
                    "Fizioterapiya kursi, 10 muolaja",
                    "Курс физиотерапии, 10 процедур",
                    "A course of physiotherapy, 10 sessions",
                    BodySide.RIGHT,
                ),
            ),
        ),
        Story(
            "back-pain", NEURO, BodyRegion.SPINE, minAge = 30,
            lasting = L("Bel osteoxondrozi", "Остеохондроз поясничного отдела", "Lumbar degenerative disc disease"),
            steps = listOf(
                step(
                    0, "Bel og'rig'i", "Боль в пояснице", "Low back pain",
                    sx(
                        "Og'ir ko'targandan keyin belda o'tkir og'riq, oyoqqa bermaydi",
                        "Острая боль в пояснице после подъёма тяжести, в ногу не отдаёт",
                        "Sharp low back pain after lifting, not going down the leg",
                    ),
                    dx(
                        "Bel osteoxondrozi, lyumbalgiya",
                        "Остеохондроз поясничного отдела, люмбалгия",
                        "Lumbar degenerative disc disease, lumbago",
                    ),
                    rx(
                        "Meloksikam 15 mg, kuniga 1 mahal, 7 kun",
                        "Мелоксикам 15 мг 1 раз в день, 7 дней",
                        "Meloxicam 15 mg once daily for 7 days",
                    ),
                ),
                step(
                    1, "Bel og'rig'i, qayta ko'rik", "Боль в пояснице, повторный осмотр", "Low back pain, follow-up",
                    sx(
                        "Og'riq kamaygan, egilganda saqlanadi",
                        "Боль уменьшилась, сохраняется при наклоне",
                        "Pain is less, still there on bending",
                    ),
                    tx(
                        "Davolash gimnastikasi, og'ir ko'tarmaslik",
                        "Лечебная гимнастика, не поднимать тяжести",
                        "Exercise therapy, no heavy lifting",
                    ),
                ),
            ),
            yearly = step(
                15, "Bel og'rig'i qaytalanishi", "Обострение боли в пояснице", "Low back pain again",
                sx(
                    "Uzoq o'tirgandan keyin belda og'riq",
                    "Боль в пояснице после долгого сидения",
                    "Low back pain after sitting for long",
                ),
                rx(
                    "Meloksikam 15 mg, kuniga 1 mahal, 5 kun",
                    "Мелоксикам 15 мг 1 раз в день, 5 дней",
                    "Meloxicam 15 mg once daily for 5 days",
                ),
            ),
        ),
        Story(
            "migraine", NEURO, BodyRegion.BRAIN_NERVES, maxAge = 55,
            lasting = L("Migren", "Мигрень", "Migraine"),
            steps = listOf(
                step(
                    0, "Bosh og'rig'i xurujlari", "Приступы головной боли", "Headache attacks",
                    sx(
                        "Boshning bir tomonida lo'qillovchi og'riq, ko'ngil aynishi, oyiga 2-3 marta",
                        "Пульсирующая боль в одной половине головы, тошнота, 2–3 раза в месяц",
                        "Throbbing one-sided headache with nausea, 2 to 3 times a month",
                    ),
                    dx("Aurasiz migren", "Мигрень без ауры", "Migraine without aura"),
                    rx(
                        "Sumatriptan 50 mg, xuruj boshida",
                        "Суматриптан 50 мг в начале приступа",
                        "Sumatriptan 50 mg at the start of an attack",
                    ),
                ),
            ),
            yearly = step(
                12, "Migren nazorati", "Контроль мигрени", "Migraine review",
                sx(
                    "Xurujlar oyiga 1 marta, sumatriptan yordam beradi",
                    "Приступы 1 раз в месяц, суматриптан помогает",
                    "One attack a month, sumatriptan helps",
                ),
            ),
        ),
        Story(
            "anemia", GP, BodyRegion.GENERAL, maxAge = 50, sex = "female",
            lasting = L("Temir tanqisligi anemiyasi", "Железодефицитная анемия", "Iron deficiency anaemia"),
            steps = listOf(
                step(
                    0, "Holsizlik, bosh aylanishi", "Слабость, головокружение", "Weakness, dizziness",
                    sx(
                        "Holsizlik, bosh aylanishi, teri rangparligi",
                        "Слабость, головокружение, бледность кожи",
                        "Weakness, dizziness, pale skin",
                    ),
                    dx(
                        "Temir tanqisligi anemiyasi, gemoglobin 94 g/l",
                        "Железодефицитная анемия, гемоглобин 94 г/л",
                        "Iron deficiency anaemia, haemoglobin 94 g/l",
                    ),
                    rx(
                        "Temir (III) gidroksid polimaltozat 100 mg, kuniga 2 mahal, 3 oy",
                        "Железа (III) гидроксид полимальтозат 100 мг 2 раза в день, 3 месяца",
                        "Iron (III) hydroxide polymaltose 100 mg twice daily for 3 months",
                    ),
                ),
                step(
                    3, "Qon tahlili nazorati", "Контроль анализа крови", "Blood test check",
                    sx(
                        "Gemoglobin 118 g/l, holsizlik o'tgan",
                        "Гемоглобин 118 г/л, слабость прошла",
                        "Haemoglobin 118 g/l, the weakness has gone",
                    ),
                ),
            ),
            yearly = step(
                12, "Qon tahlili, yillik", "Анализ крови, ежегодный", "Yearly blood test",
                sx(
                    "Gemoglobin 121 g/l, ferritin me'yorning pastki chegarasida",
                    "Гемоглобин 121 г/л, ферритин на нижней границе нормы",
                    "Haemoglobin 121 g/l, ferritin at the lower limit",
                ),
            ),
        ),
        Story(
            "rhinitis", ENT, BodyRegion.EARS_NOSE_THROAT, maxAge = 55,
            lasting = L("Allergik rinit", "Аллергический ринит", "Allergic rhinitis"),
            steps = listOf(
                step(
                    0, "Burun bitishi, aksirish", "Заложенность носа, чихание", "Blocked nose, sneezing",
                    sx(
                        "Har bahorda burun bitishi, aksirish, ko'z qichishi",
                        "Каждую весну заложенность носа, чихание, зуд в глазах",
                        "Blocked nose, sneezing and itchy eyes every spring",
                    ),
                    dx("Mavsumiy allergik rinit", "Сезонный аллергический ринит", "Seasonal allergic rhinitis"),
                    rx(
                        "Setirizin 10 mg, kechqurun, mavsum davomida",
                        "Цетиризин 10 мг вечером в течение сезона",
                        "Cetirizine 10 mg in the evening through the season",
                    ),
                    rx(
                        "Mometazon burun spreyi, kuniga 1 mahal",
                        "Мометазон назальный спрей 1 раз в день",
                        "Mometasone nasal spray once daily",
                    ),
                ),
            ),
            yearly = step(
                12, "Allergik rinit nazorati", "Контроль аллергического ринита", "Allergic rhinitis review",
                sx(
                    "Mavsumda yana burun bitishi va aksirish bo'lgan",
                    "В сезон снова были заложенность носа и чихание",
                    "Blocked nose and sneezing again in the season",
                ),
                rx(
                    "Setirizin 10 mg, kechqurun, 4 hafta",
                    "Цетиризин 10 мг вечером, 4 недели",
                    "Cetirizine 10 mg in the evening for 4 weeks",
                ),
            ),
        ),
        Story(
            "copd", PULMO, BodyRegion.LUNGS, minAge = 55, sex = "male",
            lasting = L("O'pkaning surunkali obstruktiv kasalligi", "Хроническая обструктивная болезнь лёгких", "Chronic obstructive pulmonary disease"),
            steps = listOf(
                step(
                    0, "Yo'tal, hansirash", "Кашель, одышка", "Cough, breathlessness",
                    sx(
                        "Ertalabki balg'amli yo'tal, tez yurganda hansirash; 30 yil chekadi",
                        "Утренний кашель с мокротой, одышка при быстрой ходьбе; курит 30 лет",
                        "Morning cough with phlegm, breathless on fast walking; has smoked for 30 years",
                    ),
                    dx("O'SOK, o'rta og'irlikda", "ХОБЛ средней тяжести", "COPD, moderate"),
                    rx(
                        "Tiotropiy 18 mkg ingalyator, kuniga 1 mahal, doimiy",
                        "Тиотропий 18 мкг ингаляционно 1 раз в день, постоянно",
                        "Tiotropium 18 mcg inhaler once daily, long term",
                    ),
                    tx("Chekishni tashlash tavsiya etildi", "Рекомендован отказ от курения", "Advised to stop smoking"),
                ),
            ),
            yearly = step(
                12, "O'SOK nazorati", "Контроль ХОБЛ", "COPD review",
                cur(
                    "Tiotropiy 18 mkg ingalyator, kuniga 1 mahal",
                    "Тиотропий 18 мкг ингаляционно 1 раз в день",
                    "Tiotropium 18 mcg inhaler once daily",
                ),
                sx(
                    "Yil davomida 1 marta qo'zigan, hansirash avvalgidek",
                    "За год одно обострение, одышка прежняя",
                    "One flare-up in the year, breathlessness unchanged",
                ),
            ),
        ),
        Story(
            "angina", CARDIO, BodyRegion.HEART_CIRCULATION, minAge = 58,
            lasting = L("Yurak ishemik kasalligi", "Ишемическая болезнь сердца", "Ischaemic heart disease"),
            steps = listOf(
                step(
                    0, "Ko'krakda og'riq", "Боль в груди", "Chest pain",
                    sx(
                        "Tez yurganda to'sh ortida siquvchi og'riq, dam olganda 5 daqiqada o'tadi",
                        "Сжимающая боль за грудиной при быстрой ходьбе, проходит в покое за 5 минут",
                        "Squeezing pain behind the breastbone on fast walking, gone after 5 minutes of rest",
                    ),
                    dx(
                        "Yurak ishemik kasalligi, zo'riqish stenokardiyasi, II funksional sinf",
                        "ИБС, стенокардия напряжения II функционального класса",
                        "Ischaemic heart disease, stable angina, class II",
                    ),
                    rx(
                        "Atsetilsalitsil kislota 75 mg, kechqurun, doimiy",
                        "Ацетилсалициловая кислота 75 мг вечером, постоянно",
                        "Acetylsalicylic acid 75 mg in the evening, long term",
                    ),
                    rx(
                        "Atorvastatin 20 mg, kechqurun, doimiy",
                        "Аторвастатин 20 мг вечером, постоянно",
                        "Atorvastatin 20 mg in the evening, long term",
                    ),
                    rx(
                        "Bisoprolol 5 mg, ertalab, doimiy",
                        "Бисопролол 5 мг утром, постоянно",
                        "Bisoprolol 5 mg in the morning, long term",
                    ),
                ),
            ),
            yearly = step(
                12, "Yurak bo'yicha yillik nazorat", "Ежегодный контроль сердца", "Yearly heart review",
                cur(
                    "Bisoprolol 5 mg ertalab, atorvastatin 20 mg va atsetilsalitsil kislota 75 mg kechqurun",
                    "Бисопролол 5 мг утром, аторвастатин 20 мг и ацетилсалициловая кислота 75 мг вечером",
                    "Bisoprolol 5 mg in the morning, atorvastatin 20 mg and acetylsalicylic acid 75 mg in the evening",
                ),
                sx(
                    "Og'riq xurujlari kam, EKG avvalgidek",
                    "Приступы боли редкие, ЭКГ без динамики",
                    "Pain attacks are rare, ECG unchanged",
                ),
            ),
        ),
        Story(
            "bph", URO, BodyRegion.KIDNEYS_URINARY, minAge = 56, sex = "male",
            lasting = L("Prostata bezining xavfsiz giperplaziyasi", "Доброкачественная гиперплазия простаты", "Benign prostatic hyperplasia"),
            steps = listOf(
                step(
                    0, "Tunda tez-tez siyish", "Частое мочеиспускание ночью", "Passing urine often at night",
                    sx(
                        "Tunda 3-4 marta siyish, siydik oqimi sust",
                        "Мочеиспускание 3–4 раза за ночь, вялая струя",
                        "Passing urine 3 to 4 times a night, weak stream",
                    ),
                    dx(
                        "Prostata bezining xavfsiz giperplaziyasi, PSA 2,1 ng/ml",
                        "Доброкачественная гиперплазия простаты, ПСА 2,1 нг/мл",
                        "Benign prostatic hyperplasia, PSA 2.1 ng/ml",
                    ),
                    rx(
                        "Tamsulozin 0,4 mg, kechqurun, doimiy",
                        "Тамсулозин 0,4 мг вечером, постоянно",
                        "Tamsulosin 0.4 mg in the evening, long term",
                    ),
                ),
            ),
            yearly = step(
                12, "Prostata bezi nazorati", "Контроль простаты", "Prostate review",
                cur("Tamsulozin 0,4 mg, kechqurun", "Тамсулозин 0,4 мг вечером", "Tamsulosin 0.4 mg in the evening"),
                sx(
                    "Tunda 1-2 marta siyish, PSA 2,3 ng/ml",
                    "Мочеиспускание 1–2 раза за ночь, ПСА 2,3 нг/мл",
                    "Passing urine 1 to 2 times a night, PSA 2.3 ng/ml",
                ),
            ),
        ),
        Story(
            "dermatitis", DERMA, BodyRegion.GENERAL, maxAge = 50,
            lasting = L("Atopik dermatit", "Атопический дерматит", "Atopic dermatitis"),
            steps = listOf(
                step(
                    0, "Teri qichishi, toshma", "Зуд кожи, сыпь", "Itchy skin, rash",
                    sx(
                        "Tirsak va tizza bukilmalarida qichiydigan quruq toshma",
                        "Зудящая сухая сыпь в локтевых и подколенных сгибах",
                        "Itchy dry rash in the elbow and knee folds",
                    ),
                    dx(
                        "Atopik dermatit, yengil kechishi",
                        "Атопический дерматит лёгкого течения",
                        "Atopic dermatitis, mild",
                    ),
                    rx(
                        "Gidrokortizon 1% malham, kuniga 2 mahal, 7 kun",
                        "Гидрокортизон 1% мазь 2 раза в день, 7 дней",
                        "Hydrocortisone 1% ointment twice daily for 7 days",
                    ),
                    tx(
                        "Har kuni namlovchi krem, issiq suvda cho'milmaslik",
                        "Увлажняющий крем ежедневно, не мыться горячей водой",
                        "Moisturiser every day, no hot baths",
                    ),
                ),
            ),
            yearly = step(
                12, "Dermatit qo'zishi", "Обострение дерматита", "Dermatitis flare",
                sx(
                    "Qishda toshma qaytalangan, qichishish o'rtacha",
                    "Зимой сыпь вернулась, зуд умеренный",
                    "The rash came back in winter, moderate itching",
                ),
                rx(
                    "Gidrokortizon 1% malham, kuniga 2 mahal, 7 kun",
                    "Гидрокортизон 1% мазь 2 раза в день, 7 дней",
                    "Hydrocortisone 1% ointment twice daily for 7 days",
                ),
            ),
        ),
        Story(
            "myopia", EYE, BodyRegion.EYES, maxAge = 45,
            lasting = L("Miopiya", "Миопия", "Myopia"),
            steps = listOf(
                step(
                    0, "Uzoqni yomon ko'rish", "Плохое зрение вдаль", "Poor distance vision",
                    sx(
                        "Uzoqdagi yozuvni ko'rish qiyinlashgan",
                        "Стало трудно читать надписи вдали",
                        "Finds it hard to read signs at a distance",
                    ),
                    dx(
                        "O'rta darajali miopiya, ikkala ko'z -3,0 D",
                        "Миопия средней степени, оба глаза -3,0 D",
                        "Moderate myopia, both eyes -3.0 D",
                        BodySide.BOTH,
                    ),
                    tx("Ko'zoynak yozib berildi", "Выписаны очки", "Glasses prescribed", BodySide.BOTH),
                ),
            ),
            yearly = step(
                18, "Ko'rishni tekshirish", "Проверка зрения", "Eye test",
                sx(
                    "Ko'rish o'tkirligi ko'zoynak bilan 1,0, o'zgarish yo'q",
                    "Острота зрения в очках 1,0, без изменений",
                    "Vision 1.0 with glasses, no change",
                    BodySide.BOTH,
                ),
            ),
        ),
        Story(
            "cataract", EYE, BodyRegion.EYES, minAge = 62,
            steps = listOf(
                step(
                    0, "Ko'rishning xiralashishi", "Затуманивание зрения", "Blurred vision",
                    sx(
                        "O'ng ko'zda ko'rish xiralashgan, yorug'likda ko'z qamashadi",
                        "Затуманивание зрения правого глаза, слепит свет",
                        "Blurred vision in the right eye, glare in bright light",
                        BodySide.RIGHT,
                    ),
                    dx(
                        "O'ng ko'zning yoshga bog'liq kataraktasi",
                        "Возрастная катаракта правого глаза",
                        "Age-related cataract of the right eye",
                        BodySide.RIGHT,
                    ),
                ),
                step(
                    4, "Katarakta operatsiyasi", "Операция по поводу катаракты", "Cataract surgery",
                    tx(
                        "O'ng ko'zda fakoemulsifikatsiya, sun'iy gavhar qo'yildi",
                        "Факоэмульсификация правого глаза с имплантацией искусственного хрусталика",
                        "Phacoemulsification of the right eye with an artificial lens",
                        BodySide.RIGHT,
                    ),
                    rx(
                        "Deksametazon ko'z tomchisi, kuniga 4 mahal, 3 hafta",
                        "Дексаметазон глазные капли 4 раза в день, 3 недели",
                        "Dexamethasone eye drops four times daily for 3 weeks",
                    ),
                ),
                step(
                    5, "Operatsiyadan keyingi ko'rik", "Осмотр после операции", "Check after surgery",
                    sx(
                        "O'ng ko'z ko'rish o'tkirligi 0,8, shikoyat yo'q",
                        "Острота зрения правого глаза 0,8, жалоб нет",
                        "Right eye vision 0.8, no complaints",
                        BodySide.RIGHT,
                    ),
                ),
            ),
        ),
        Story(
            "gallstones", GASTRO, BodyRegion.LIVER, minAge = 35,
            steps = listOf(
                step(
                    0, "O'ng qovurg'a ostida og'riq", "Боль в правом подреберье", "Pain under the right ribs",
                    sx(
                        "Yog'li ovqatdan keyin o'ng qovurg'a ostida xurujsimon og'riq",
                        "Приступообразная боль в правом подреберье после жирной пищи",
                        "Attacks of pain under the right ribs after fatty food",
                    ),
                    dx(
                        "O't-tosh kasalligi, UTTda o't pufagida toshlar",
                        "Желчнокаменная болезнь, на УЗИ камни в желчном пузыре",
                        "Gallstones seen in the gallbladder on ultrasound",
                    ),
                ),
                step(
                    3, "O't pufagi operatsiyasi", "Операция на желчном пузыре", "Gallbladder surgery",
                    tx(
                        "Laparoskopik xoletsistektomiya, asoratsiz",
                        "Лапароскопическая холецистэктомия, без осложнений",
                        "Laparoscopic cholecystectomy, no complications",
                    ),
                ),
                step(
                    4, "Operatsiyadan keyingi ko'rik", "Осмотр после операции", "Check after surgery",
                    sx("Og'riq yo'q, chandiqlar bitgan", "Боли нет, рубцы зажили", "No pain, the scars have healed"),
                    tx(
                        "Parhez: yog'li va qovurilgan ovqatni cheklash",
                        "Диета: ограничить жирное и жареное",
                        "Diet: less fatty and fried food",
                    ),
                ),
            ),
        ),
    )

    /** Episodes that come and go. */
    val EPISODES: List<Story> = listOf(
        Story(
            "bronchitis", GP, BodyRegion.LUNGS,
            steps = listOf(
                step(
                    0, "Yo'tal va isitma", "Кашель и температура", "Cough and fever",
                    sx(
                        "5 kundan beri balg'amli yo'tal, harorat 37,8",
                        "Кашель с мокротой 5 дней, температура 37,8",
                        "Cough with phlegm for 5 days, temperature 37.8",
                    ),
                    dx("O'tkir bronxit", "Острый бронхит", "Acute bronchitis"),
                    rx(
                        "Ambroksol 30 mg, kuniga 3 mahal, 7 kun",
                        "Амброксол 30 мг 3 раза в день, 7 дней",
                        "Ambroxol 30 mg three times daily for 7 days",
                    ),
                ),
            ),
        ),
        Story(
            "tonsillitis", ENT, BodyRegion.EARS_NOSE_THROAT, maxAge = 50,
            steps = listOf(
                step(
                    0, "Tomoq og'rig'i", "Боль в горле", "Sore throat",
                    sx(
                        "Yutinganda kuchli og'riq, harorat 38,5, bodomsimon bezlarda karash",
                        "Сильная боль при глотании, температура 38,5, налёты на миндалинах",
                        "Strong pain on swallowing, temperature 38.5, coating on the tonsils",
                    ),
                    dx("O'tkir lakunar tonzillit", "Острый лакунарный тонзиллит", "Acute lacunar tonsillitis"),
                    rx(
                        "Azitromitsin 500 mg, kuniga 1 mahal, 3 kun",
                        "Азитромицин 500 мг 1 раз в день, 3 дня",
                        "Azithromycin 500 mg once daily for 3 days",
                    ),
                ),
            ),
        ),
        Story(
            "otitis", ENT, BodyRegion.EARS_NOSE_THROAT,
            steps = listOf(
                step(
                    0, "Quloq og'rig'i", "Боль в ухе", "Earache",
                    sx(
                        "Shamollashdan keyin chap quloqda og'riq va bitish",
                        "Боль и заложенность левого уха после простуды",
                        "Pain and a blocked feeling in the left ear after a cold",
                        BodySide.LEFT,
                    ),
                    dx(
                        "Chap tomonlama o'tkir o'rta otit",
                        "Острый средний отит слева",
                        "Acute otitis media, left",
                        BodySide.LEFT,
                    ),
                    rx(
                        "Ibuprofen 400 mg, og'riqda kuniga 3 mahalgacha, 5 kun",
                        "Ибупрофен 400 мг при боли до 3 раз в день, 5 дней",
                        "Ibuprofen 400 mg for pain up to three times daily for 5 days",
                    ),
                ),
            ),
        ),
        Story(
            "cystitis", URO, BodyRegion.KIDNEYS_URINARY, sex = "female",
            steps = listOf(
                step(
                    0, "Siyishda achishish", "Жжение при мочеиспускании", "Burning on passing urine",
                    sx(
                        "Tez-tez va og'riqli siyish, qorin pastida og'riq",
                        "Частое болезненное мочеиспускание, боль внизу живота",
                        "Frequent painful urination, pain low in the abdomen",
                    ),
                    dx("O'tkir sistit", "Острый цистит", "Acute cystitis"),
                    rx("Fosfomitsin 3 g, bir marta", "Фосфомицин 3 г однократно", "Fosfomycin 3 g, a single dose"),
                ),
            ),
        ),
        Story(
            "ankle-sprain", ORTHO, BodyRegion.ANKLE_FOOT, maxAge = 65,
            steps = listOf(
                step(
                    0, "Oyoq qayrilishi", "Подвернул ногу", "Twisted ankle",
                    sx(
                        "Qayrilgandan keyin chap to'piqda og'riq va shish",
                        "Боль и отёк левого голеностопа после подворачивания",
                        "Pain and swelling of the left ankle after twisting it",
                        BodySide.LEFT,
                    ),
                    dx(
                        "Chap to'piq bo'g'imi boylamlarining cho'zilishi, rentgenda sinish yo'q",
                        "Растяжение связок левого голеностопа, на рентгене перелома нет",
                        "Sprain of the left ankle, no fracture on X-ray",
                        BodySide.LEFT,
                    ),
                    tx(
                        "Elastik bint, 2 hafta yuklamani cheklash",
                        "Эластичный бинт, ограничить нагрузку на 2 недели",
                        "Elastic bandage, less weight on it for 2 weeks",
                        BodySide.LEFT,
                    ),
                ),
            ),
        ),
        Story(
            "wrist-fracture", ORTHO, BodyRegion.WRIST_HAND,
            steps = listOf(
                step(
                    0, "Yiqilgandan keyin qo'lda og'riq", "Боль в руке после падения", "Arm pain after a fall",
                    sx(
                        "Qo'lga yiqilgan, o'ng bilakda og'riq va shish",
                        "Падение на руку, боль и отёк правого запястья",
                        "Fell on the hand, pain and swelling of the right wrist",
                        BodySide.RIGHT,
                    ),
                    dx(
                        "O'ng bilak suyagining siljishsiz sinishi",
                        "Перелом правой лучевой кости без смещения",
                        "Fracture of the right radius, not displaced",
                        BodySide.RIGHT,
                    ),
                    tx(
                        "Gips bog'lami, 5 hafta",
                        "Гипсовая повязка на 5 недель",
                        "Plaster cast for 5 weeks",
                        BodySide.RIGHT,
                    ),
                ),
                step(
                    1, "Gipsni yechish", "Снятие гипса", "Cast removal",
                    sx(
                        "Sinish bitgan, bilakda harakat cheklangan",
                        "Перелом сросся, движения в запястье ограничены",
                        "The fracture has healed, wrist movement is limited",
                        BodySide.RIGHT,
                    ),
                    tx(
                        "Qo'l uchun mashqlar, 3 hafta",
                        "Упражнения для кисти, 3 недели",
                        "Hand exercises for 3 weeks",
                        BodySide.RIGHT,
                    ),
                ),
            ),
        ),
        Story(
            "caries", DENTIST, BodyRegion.TEETH_MOUTH, tooth = true,
            steps = listOf(
                step(
                    0, "Tish og'rig'i", "Зубная боль", "Toothache",
                    sx(
                        "{tooth}-tishda shirin va sovuqdan og'riq",
                        "Боль в {tooth} зубе от сладкого и холодного",
                        "Tooth {tooth} hurts with sweet and cold",
                    ),
                    dx("{tooth}-tish o'rta kariyesi", "Средний кариес {tooth} зуба", "Medium caries of tooth {tooth}"),
                    tx(
                        "{tooth}-tishga kompozit plomba qo'yildi",
                        "Композитная пломба на {tooth} зуб",
                        "Composite filling of tooth {tooth}",
                    ),
                ),
            ),
        ),
        Story(
            "pulpitis", DENTIST, BodyRegion.TEETH_MOUTH, tooth = true,
            steps = listOf(
                step(
                    0, "Kuchli tish og'rig'i", "Сильная зубная боль", "Severe toothache",
                    sx(
                        "{tooth}-tishda tunda kuchayadigan o'tkir og'riq",
                        "Острая боль в {tooth} зубе, усиливается ночью",
                        "Sharp pain in tooth {tooth}, worse at night",
                    ),
                    dx("{tooth}-tish o'tkir pulpiti", "Острый пульпит {tooth} зуба", "Acute pulpitis of tooth {tooth}"),
                    tx(
                        "{tooth}-tish kanallari davolandi va plombalandi",
                        "Лечение и пломбирование каналов {tooth} зуба",
                        "Root canal treatment and filling of tooth {tooth}",
                    ),
                ),
                step(
                    1, "Tishni tiklash", "Восстановление зуба", "Restoring the tooth",
                    tx(
                        "{tooth}-tishga doimiy plomba qo'yildi",
                        "Постоянная пломба на {tooth} зуб",
                        "Permanent filling of tooth {tooth}",
                    ),
                ),
            ),
        ),
        Story(
            "extraction", DENTIST, BodyRegion.TEETH_MOUTH, tooth = true, minAge = 30,
            steps = listOf(
                step(
                    0, "Tish og'rig'i, milk shishi", "Зубная боль, отёк десны", "Toothache, swollen gum",
                    sx(
                        "{tooth}-tish atrofida milk shishgan, chaynaganda og'riq",
                        "Отёк десны у {tooth} зуба, боль при жевании",
                        "Swollen gum at tooth {tooth}, pain on chewing",
                    ),
                    dx(
                        "{tooth}-tish surunkali periodontiti, tish tiklab bo'lmaydi",
                        "Хронический периодонтит {tooth} зуба, зуб не подлежит восстановлению",
                        "Chronic periodontitis of tooth {tooth}, the tooth cannot be restored",
                    ),
                    tx("{tooth}-tish olib tashlandi", "Удаление {tooth} зуба", "Tooth {tooth} extracted"),
                    rx(
                        "Ibuprofen 400 mg, og'riqda, 3 kungacha",
                        "Ибупрофен 400 мг при боли, до 3 дней",
                        "Ibuprofen 400 mg for pain, up to 3 days",
                    ),
                ),
            ),
        ),
        Story(
            "gingivitis", DENTIST, BodyRegion.TEETH_MOUTH,
            steps = listOf(
                step(
                    0, "Milk qonashi", "Кровоточивость дёсен", "Bleeding gums",
                    sx(
                        "Tish yuvganda milklar qonaydi",
                        "Дёсны кровоточат при чистке зубов",
                        "Gums bleed when brushing",
                    ),
                    dx(
                        "Surunkali kataral gingivit, tish toshi",
                        "Хронический катаральный гингивит, зубной камень",
                        "Chronic gingivitis, tartar",
                    ),
                    tx("Professional tish tozalash", "Профессиональная чистка зубов", "Professional teeth cleaning"),
                    rx(
                        "Xlorgeksidin 0,12% bilan og'iz chayish, kuniga 2 mahal, 10 kun",
                        "Полоскание хлоргексидином 0,12% 2 раза в день, 10 дней",
                        "Chlorhexidine 0.12% mouth rinse twice daily for 10 days",
                    ),
                ),
            ),
        ),
        Story(
            "conjunctivitis", EYE, BodyRegion.EYES,
            steps = listOf(
                step(
                    0, "Ko'z qizarishi", "Покраснение глаз", "Red eyes",
                    sx(
                        "Ikkala ko'z qizargan, ertalab yiringli ajralma",
                        "Покраснение обоих глаз, гнойное отделяемое по утрам",
                        "Both eyes red, pus in the morning",
                        BodySide.BOTH,
                    ),
                    dx(
                        "O'tkir bakterial kon'yunktivit",
                        "Острый бактериальный конъюнктивит",
                        "Acute bacterial conjunctivitis",
                        BodySide.BOTH,
                    ),
                    rx(
                        "Tobramitsin ko'z tomchisi, kuniga 4 mahal, 7 kun",
                        "Тобрамицин глазные капли 4 раза в день, 7 дней",
                        "Tobramycin eye drops four times daily for 7 days",
                    ),
                ),
            ),
        ),
        Story(
            "gastroenteritis", GP, BodyRegion.DIGESTIVE,
            steps = listOf(
                step(
                    0, "Ich ketishi, qusish", "Понос, рвота", "Diarrhoea, vomiting",
                    sx(
                        "2 kundan beri ich ketishi va qusish, harorat 37,6",
                        "Понос и рвота 2 дня, температура 37,6",
                        "Diarrhoea and vomiting for 2 days, temperature 37.6",
                    ),
                    dx("O'tkir gastroenterit", "Острый гастроэнтерит", "Acute gastroenteritis"),
                    rx(
                        "Regidratatsiya eritmasi, ko'p suyuqlik ichish",
                        "Регидратационный раствор, обильное питьё",
                        "Oral rehydration solution, plenty of fluids",
                    ),
                ),
            ),
        ),
        Story(
            "urticaria", DERMA, BodyRegion.GENERAL,
            steps = listOf(
                step(
                    0, "Qichiydigan toshma", "Зудящая сыпь", "Itchy rash",
                    sx(
                        "Badanda to'satdan qichiydigan qavariq toshma",
                        "Внезапная зудящая волдырная сыпь на теле",
                        "Sudden itchy raised rash on the body",
                    ),
                    dx("O'tkir eshakemi", "Острая крапивница", "Acute urticaria"),
                    rx(
                        "Loratadin 10 mg, kuniga 1 mahal, 7 kun",
                        "Лоратадин 10 мг 1 раз в день, 7 дней",
                        "Loratadine 10 mg once daily for 7 days",
                    ),
                ),
            ),
        ),
        Story(
            "flu", GP, BodyRegion.GENERAL,
            steps = listOf(
                step(
                    0, "Isitma, badan og'rig'i", "Температура, ломота в теле", "Fever, body aches",
                    sx(
                        "Harorat 38,9, badan og'rig'i, quruq yo'tal",
                        "Температура 38,9, ломота в теле, сухой кашель",
                        "Temperature 38.9, body aches, dry cough",
                    ),
                    dx("Gripp", "Грипп", "Influenza"),
                    rx(
                        "Paratsetamol 500 mg, haroratda kuniga 4 mahalgacha",
                        "Парацетамол 500 мг при температуре до 4 раз в день",
                        "Paracetamol 500 mg for fever up to four times daily",
                    ),
                ),
            ),
        ),
        Story(
            "kidney-stone", URO, BodyRegion.KIDNEYS_URINARY, minAge = 28,
            steps = listOf(
                step(
                    0, "Belda kuchli og'riq", "Сильная боль в пояснице", "Severe flank pain",
                    sx(
                        "O'ng belda xurujsimon kuchli og'riq, siydikda qon",
                        "Приступообразная сильная боль в правой пояснице, кровь в моче",
                        "Attacks of severe pain in the right flank, blood in the urine",
                        BodySide.RIGHT,
                    ),
                    dx(
                        "Buyrak sanchig'i, o'ng siydik yo'lida 5 mm tosh",
                        "Почечная колика, камень 5 мм в правом мочеточнике",
                        "Renal colic, a 5 mm stone in the right ureter",
                        BodySide.RIGHT,
                    ),
                    rx(
                        "Diklofenak 75 mg mushak ichiga, og'riqda",
                        "Диклофенак 75 мг внутримышечно при боли",
                        "Diclofenac 75 mg into the muscle for pain",
                    ),
                    rx(
                        "Tamsulozin 0,4 mg, kechqurun, 2 hafta",
                        "Тамсулозин 0,4 мг вечером, 2 недели",
                        "Tamsulosin 0.4 mg in the evening for 2 weeks",
                    ),
                ),
                step(
                    1, "Tosh chiqqandan keyingi ko'rik", "Осмотр после отхождения камня", "Check after the stone passed",
                    sx(
                        "Tosh o'zi chiqqan, og'riq yo'q, UTT me'yorda",
                        "Камень отошёл самостоятельно, боли нет, УЗИ в норме",
                        "The stone passed by itself, no pain, ultrasound normal",
                        BodySide.RIGHT,
                    ),
                    tx(
                        "Kuniga 2 litrdan ko'p suv ichish",
                        "Пить более 2 литров воды в день",
                        "More than 2 litres of water a day",
                    ),
                ),
            ),
        ),
        Story(
            "sinusitis", ENT, BodyRegion.EARS_NOSE_THROAT,
            steps = listOf(
                step(
                    0, "Burun bitishi, yuzda og'riq", "Заложенность носа, боль в лице", "Blocked nose, facial pain",
                    sx(
                        "10 kundan beri burun bitishi, yonoq sohasida og'riq",
                        "Заложенность носа 10 дней, боль в области щёк",
                        "Blocked nose for 10 days, pain over the cheeks",
                    ),
                    dx("O'tkir gaymorit", "Острый гайморит", "Acute maxillary sinusitis"),
                    rx(
                        "Amoksitsillin-klavulanat 875/125 mg, kuniga 2 mahal, 7 kun",
                        "Амоксициллин-клавуланат 875/125 мг 2 раза в день, 7 дней",
                        "Amoxicillin-clavulanate 875/125 mg twice daily for 7 days",
                    ),
                ),
            ),
        ),
        Story(
            "tension-headache", NEURO, BodyRegion.BRAIN_NERVES,
            steps = listOf(
                step(
                    0, "Bosh og'rig'i", "Головная боль", "Headache",
                    sx(
                        "Ish kunining oxirida boshni siquvchi og'riq, uyqu yomon",
                        "Сдавливающая головная боль к концу рабочего дня, плохой сон",
                        "Tight band-like headache at the end of the working day, poor sleep",
                    ),
                    dx("Zo'riqish bosh og'rig'i", "Головная боль напряжения", "Tension-type headache"),
                    tx(
                        "Uyqu tartibi, ekran oldida tanaffuslar, bo'yin mashqlari",
                        "Режим сна, перерывы при работе за экраном, упражнения для шеи",
                        "Regular sleep, screen breaks, neck exercises",
                    ),
                ),
            ),
        ),
        Story(
            "palpitations", CARDIO, BodyRegion.HEART_CIRCULATION, maxAge = 50,
            steps = listOf(
                step(
                    0, "Yurak urishi", "Сердцебиение", "Palpitations",
                    sx(
                        "Hayajonlanganda yurak tez urishi, og'riq yo'q",
                        "Учащённое сердцебиение при волнении, боли нет",
                        "Fast heartbeat when anxious, no pain",
                    ),
                    dx(
                        "Sinus taxikardiyasi, EKG va exokardiografiya me'yorda",
                        "Синусовая тахикардия, ЭКГ и эхокардиография в норме",
                        "Sinus tachycardia, ECG and echocardiogram normal",
                    ),
                    tx(
                        "Qahva va energetik ichimliklarni cheklash",
                        "Ограничить кофе и энергетические напитки",
                        "Less coffee and energy drinks",
                    ),
                ),
            ),
        ),
    )

    /** Teeth a tooth storyline may be about (FDI): the ones that most often need care. */
    val TEETH: List<Int> = listOf(16, 17, 26, 27, 36, 37, 46, 47, 14, 15, 24, 25, 35, 45)
}
