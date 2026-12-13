package com.shifa.ai.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** A synthetic patient of the briefing trial, with the language its history and briefings are in. */
@Entity
@Table(name = "briefing_trial_cases")
class BriefingTrialCase(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "patient_id", nullable = false, unique = true)
    val patientId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    val language: OutputLanguage,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)

/** One case briefed by one model; written once, so every doctor scores the same text. */
@Entity
@Table(name = "briefing_trial_briefings")
class BriefingTrialBriefing(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "case_id", nullable = false)
    val caseId: Long,

    @Column(nullable = false, length = 32)
    val provider: String,

    @Column(length = 128)
    val model: String? = null,

    @Column(nullable = false, columnDefinition = "TEXT")
    val briefing: String,

    @Column(name = "fact_count", nullable = false)
    val factCount: Int,

    @Column(name = "duration_ms", nullable = false)
    val durationMs: Long,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)

/** A doctor's score (1 to 10) of one briefing. */
@Entity
@Table(name = "briefing_trial_scores")
class BriefingTrialScore(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "briefing_id", nullable = false)
    val briefingId: Long,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Column(nullable = false)
    var score: Int,

    @Column(columnDefinition = "TEXT")
    var comment: String? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)

/** The pure rules of the trial. */
object BriefingTrialRules {
    const val MIN_SCORE = 1
    const val MAX_SCORE = 10
    const val MAX_COMMENT = 1000

    /**
     * The order a doctor reads a case's briefings in, as the letters A, B, ...: fixed for one doctor and one case (the
     * letters do not move between two visits), and different from doctor to doctor and case to case, so a letter
     * says nothing about the model.
     */
    fun <T> blindOrder(briefings: List<T>, caseId: Long, doctorId: Long, id: (T) -> Long): List<T> {
        if (briefings.size < 2) return briefings
        val sorted = briefings.sortedBy(id)
        val shift = Math.floorMod(mix(caseId * 31 + doctorId), sorted.size.toLong()).toInt()
        return sorted.drop(shift) + sorted.take(shift)
    }

    fun label(index: Int): String = ('A' + index).toString()

    // A 64-bit mixer (SplitMix64's finalizer): neighbouring cases must not get the same order.
    private fun mix(value: Long): Long {
        var z = value + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }
}
