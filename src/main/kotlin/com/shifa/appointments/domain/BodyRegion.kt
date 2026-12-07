package com.shifa.appointments.domain

/** Where in the body a documented fact belongs: the regions of the patient twin. */
enum class BodyRegion {
    /** Belongs to no single region: allergies, blood tests, general findings. */
    GENERAL,
    BRAIN_NERVES,
    EYES,
    EARS_NOSE_THROAT,
    TEETH_MOUTH,
    HEART_CIRCULATION,
    LUNGS,
    LIVER,
    DIGESTIVE,
    KIDNEYS_URINARY,
    SPINE,
    BONES_JOINTS,
    MUSCLES,
    SKIN,
    ENDOCRINE,
    REPRODUCTIVE,
    ;

    companion object {
        private val PERMANENT_TEETH = 1..8
        private val PRIMARY_TEETH = 1..5
        private val PERMANENT_QUADRANTS = 1..4
        private val PRIMARY_QUADRANTS = 5..8
        private const val FDI_BASE = 10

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
