package com.shifa.ai.domain

import jakarta.persistence.*
import java.time.Instant

/**
 * What was said in a visit, as the speech service returned it: one row per scribe run. Kept apart from the
 * consultation note so the note can be edited or shortened without losing the spoken record.
 */
@Entity
@Table(name = "visit_transcripts")
class VisitTranscript(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "appointment_id", nullable = false)
    val appointmentId: Long,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Column(name = "patient_id", nullable = false)
    val patientId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val source: Source,

    /** The language the speech service was told to expect (uz, ru, en). */
    @Column(name = "language_hint", length = 16)
    val languageHint: String? = null,

    /** The language the speech service reported, as it reported it. */
    @Column(name = "detected_language", length = 16)
    val detectedLanguage: String? = null,

    @Column(length = 32)
    val provider: String? = null,

    @Column(length = 64)
    val model: String? = null,

    @Column(name = "duration_seconds")
    val durationSeconds: Double? = null,

    /** The speech service's text before the medical clean-up pass; null when it is the same as [transcript]. */
    @Column(name = "raw_text", columnDefinition = "TEXT")
    val rawText: String? = null,

    /** The text the note and the visit facts were made from. */
    @Column(nullable = false, columnDefinition = "TEXT")
    val transcript: String,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
) {
    enum class Source {
        IN_PERSON,
        VIDEO,
    }
}
