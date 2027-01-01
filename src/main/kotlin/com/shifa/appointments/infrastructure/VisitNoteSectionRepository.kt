package com.shifa.appointments.infrastructure

import com.shifa.appointments.domain.VisitNote
import com.shifa.appointments.domain.VisitNoteSection
import org.springframework.data.jpa.repository.JpaRepository

interface VisitNoteSectionRepository : JpaRepository<VisitNoteSection, Long> {
    fun findByAppointmentId(appointmentId: Long): List<VisitNoteSection>

    fun findFirstByAppointmentIdAndSection(appointmentId: Long, section: VisitNote.Section): VisitNoteSection?
}
