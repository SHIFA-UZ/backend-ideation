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
import java.time.LocalDate

enum class TwinBriefingKind { BRIEFING, CHANGES, ANSWER }

/** What a doctor made of a kept text. No value at all means that no doctor looked at it. */
enum class TwinBriefingReview { APPROVED, CORRECTED }

enum class TwinCorrectionKind { WRONG, MISSING }

/**
 * A text Sevara wrote from a patient's twin, kept with the facts as the model read them, the model and the version
 * of the instructions. It is what a doctor's correction refers to, and what is reused when the same doctor asks for
 * the same thing again on the same day with nothing changed.
 */
@Entity
@Table(name = "twin_briefings")
class TwinBriefingRecord(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "patient_id", nullable = false)
    val patientId: Long,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val kind: TwinBriefingKind,

    @Column(length = 64)
    val region: String? = null,

    val tooth: Int? = null,

    @Column(name = "since_date")
    val sinceDate: LocalDate? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    val language: OutputLanguage,

    @Column(columnDefinition = "TEXT")
    val question: String? = null,

    @Column(nullable = false, columnDefinition = "TEXT")
    val input: String,

    @Column(name = "input_hash", nullable = false, length = 64)
    val inputHash: String,

    @Column(name = "prompt_version", nullable = false, length = 64)
    val promptVersion: String,

    @Column(length = 32)
    val provider: String? = null,

    @Column(length = 128)
    val model: String? = null,

    @Column(nullable = false, columnDefinition = "TEXT")
    val steps: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    val text: String,

    @Column(name = "fact_count", nullable = false)
    val factCount: Int,

    @Column(name = "untold_count", nullable = false)
    val untoldCount: Int = 0,

    @Column(nullable = false)
    val retried: Boolean = false,

    @Column(name = "duration_ms", nullable = false)
    val durationMs: Long = 0,

    @Column(name = "trial_patient", nullable = false)
    val trialPatient: Boolean = false,

    @Column(name = "training_allowed", nullable = false)
    val trainingAllowed: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var review: TwinBriefingReview? = null,

    @Column(name = "reviewed_at")
    var reviewedAt: Instant? = null,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)

/** A doctor's correction of one step of a kept text, or of the whole of it. */
@Entity
@Table(name = "twin_briefing_corrections")
class TwinBriefingCorrection(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "briefing_id", nullable = false)
    val briefingId: Long,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    val step: Int? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val kind: TwinCorrectionKind,

    @Column(name = "ai_text", columnDefinition = "TEXT")
    val aiText: String? = null,

    @Column(name = "doctor_text", nullable = false, columnDefinition = "TEXT")
    val doctorText: String,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = Instant.now(),
)
