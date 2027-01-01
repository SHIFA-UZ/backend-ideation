package com.shifa.appointments.domain

import jakarta.persistence.*
import java.time.Instant

/** What the doctor typed himself under one section of a visit's note; kept apart from the facts. */
@Entity
@Table(name = "visit_note_sections")
class VisitNoteSection(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(name = "appointment_id", nullable = false)
    val appointmentId: Long,

    @Column(name = "doctor_id", nullable = false)
    val doctorId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    val section: VisitNote.Section,

    @Column(nullable = false, columnDefinition = "TEXT")
    var text: String,

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now(),
)
