package com.shifa.appointments.domain

/** The views of the patient twin's figure. Every place of the body belongs to one; [BodyRegion.GENERAL] to none. */
enum class BodyView { ORGANS, SKELETON, MUSCLES, VESSELS, SKIN }

/** The side of the body a fact names, when the speaker said it. */
enum class BodySide {
    LEFT,
    RIGHT,
    BOTH,
    ;

    companion object {
        /** The side under [raw] as the model wrote it, or null when it is none of ours. */
        fun parse(raw: String?): BodySide? {
            val key = raw?.trim()?.uppercase().orEmpty()
            return BodySide.entries.firstOrNull { it.name == key }
        }
    }
}

/**
 * Where in the body a documented fact belongs: the places of the patient twin. Each place is a group of one view of
 * the figure ([view]); the first of a view's places with no exact part (BONES_JOINTS, MUSCLES, LIMB_VESSELS, SKIN)
 * takes what concerns the whole or a part the figure does not show. A name is stored with the fact (32 characters
 * at most), so names are never changed, only added.
 */
enum class BodyRegion(val view: BodyView?) {
    /** Belongs to no single place: allergies, blood tests, general findings. Shown in every view. */
    GENERAL(null),

    BRAIN_NERVES(BodyView.ORGANS),
    EYES(BodyView.ORGANS),
    EARS_NOSE_THROAT(BodyView.ORGANS),
    LUNGS(BodyView.ORGANS),

    /** The heart, blood pressure and the circulation as a whole; a named vessel has its own place. */
    HEART_CIRCULATION(BodyView.ORGANS),
    LIVER(BodyView.ORGANS),
    DIGESTIVE(BodyView.ORGANS),
    KIDNEYS_URINARY(BodyView.ORGANS),
    ENDOCRINE(BodyView.ORGANS),
    REPRODUCTIVE(BodyView.ORGANS),

    /** The breast (mammary gland), of women and of men. */
    BREAST(BodyView.ORGANS),

    /** Bones and joints in general or in several places (osteoporosis). */
    BONES_JOINTS(BodyView.SKELETON),
    SKULL(BodyView.SKELETON),

    /** Teeth, gums and jaw; a fact about one tooth also carries its FDI number. */
    TEETH_MOUTH(BodyView.SKELETON),
    SPINE(BodyView.SKELETON),
    RIBS_STERNUM(BodyView.SKELETON),

    /** Collarbone, shoulder blade, shoulder, upper arm, elbow, forearm. */
    SHOULDER_ARM(BodyView.SKELETON),
    WRIST_HAND(BodyView.SKELETON),
    PELVIS_HIP(BodyView.SKELETON),
    THIGH_KNEE_SHIN(BodyView.SKELETON),
    ANKLE_FOOT(BodyView.SKELETON),

    /** Muscles and tendons in general or in several places. */
    MUSCLES(BodyView.MUSCLES),
    MUSCLES_HEAD_NECK(BodyView.MUSCLES),
    MUSCLES_SHOULDER(BodyView.MUSCLES),
    MUSCLES_CHEST(BodyView.MUSCLES),
    MUSCLES_UPPER_ARM(BodyView.MUSCLES),
    MUSCLES_FOREARM_HAND(BodyView.MUSCLES),
    MUSCLES_ABDOMEN(BodyView.MUSCLES),
    MUSCLES_BACK(BodyView.MUSCLES),
    MUSCLES_HIP(BodyView.MUSCLES),
    MUSCLES_THIGH(BodyView.MUSCLES),
    MUSCLES_LOWER_LEG(BodyView.MUSCLES),

    AORTA(BodyView.VESSELS),
    CORONARY_VESSELS(BodyView.VESSELS),
    LUNG_VESSELS(BodyView.VESSELS),

    /** Carotid, jugular and subclavian vessels. */
    NECK_VESSELS(BodyView.VESSELS),
    VENA_CAVA(BodyView.VESSELS),

    /** Renal, mesenteric and portal vessels. */
    ABDOMINAL_VESSELS(BodyView.VESSELS),

    /** Iliac vessels. */
    PELVIC_VESSELS(BodyView.VESSELS),

    /** Vessels of the arms, legs and head (varicose veins, a thrombosis of the leg). */
    LIMB_VESSELS(BodyView.VESSELS),

    /** The skin as a whole, or in several places. */
    SKIN(BodyView.SKIN),
    SKIN_HEAD_NECK(BodyView.SKIN),
    SKIN_ARMS(BodyView.SKIN),
    SKIN_TRUNK(BodyView.SKIN),
    SKIN_LEGS(BodyView.SKIN),
    ;

    companion object {
        private val PERMANENT_TEETH = 1..8
        private val PRIMARY_TEETH = 1..5
        private val PERMANENT_QUADRANTS = 1..4
        private val PRIMARY_QUADRANTS = 5..8
        private const val FDI_BASE = 10

        /** The names of the places of [view], as a prompt lists them. */
        fun namesOf(view: BodyView): String = BodyRegion.entries.filter { it.view == view }.joinToString(", ") { it.name }

        /** The region under [raw] as the model wrote it (any case, spaces or dashes), or null when it is none of ours. */
        fun parse(raw: String?): BodyRegion? {
            val key = raw?.trim()?.uppercase()?.replace(Regex("[\\s-]+"), "_").orEmpty()
            return BodyRegion.entries.firstOrNull { it.name == key }
        }

        /** [number] when it is an FDI tooth number (11 to 48 permanent, 51 to 85 primary), else null. */
        fun fdiTooth(number: Int?): Int? {
            if (number == null) return null
            val quadrant = number / FDI_BASE
            val position = number % FDI_BASE
            val permanent = quadrant in PERMANENT_QUADRANTS && position in PERMANENT_TEETH
            val primary = quadrant in PRIMARY_QUADRANTS && position in PRIMARY_TEETH
            return number.takeIf { permanent || primary }
        }
    }
}
