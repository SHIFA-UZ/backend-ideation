package com.shifa.appointments.api

import com.shifa.appointments.api.dto.CorrectVisitFactRequest
import com.shifa.appointments.api.dto.VisitNoteDto
import com.shifa.appointments.api.dto.VisitNoteSectionTextRequest
import com.shifa.appointments.application.VisitNoteService
import com.shifa.appointments.domain.VisitNote
import com.shifa.shared.security.DoctorPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/**
 * The visit note built from the visit's facts. Doctor only (`/api/consultations/` is the doctor's), and only the doctor of the
 * visit: another doctor's visit answers 404.
 */
@RestController
@RequestMapping("/api/consultations")
class VisitNoteController(
    private val visitNotes: VisitNoteService,
) {
    /** GET /api/consultations/{appointmentId}/visit-note */
    @GetMapping("/{appointmentId}/visit-note")
    fun note(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable appointmentId: Long,
    ): VisitNoteDto = VisitNoteDto.of(appointmentId, visitNotes.noteFor(principal.profile.id, appointmentId))

    /** PUT /api/consultations/{appointmentId}/visit-note/sections/{section}: the doctor's own text under a section. */
    @PutMapping("/{appointmentId}/visit-note/sections/{section}")
    fun saveSectionText(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable appointmentId: Long,
        @PathVariable section: String,
        @RequestBody @Valid request: VisitNoteSectionTextRequest,
    ): VisitNoteDto {
        val parsed = VisitNote.Section.parse(section)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown section")
        return VisitNoteDto.of(
            appointmentId,
            visitNotes.saveSectionText(principal.profile.id, appointmentId, parsed, request.text),
        )
    }

    /** PUT /api/consultations/{appointmentId}/visit-note/facts/{factId}: the doctor's wording of a suggested fact. */
    @PutMapping("/{appointmentId}/visit-note/facts/{factId}")
    fun correctFact(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @PathVariable appointmentId: Long,
        @PathVariable factId: Long,
        @RequestBody @Valid request: CorrectVisitFactRequest,
    ): VisitNoteDto =
        VisitNoteDto.of(appointmentId, visitNotes.correctFact(principal.profile.id, appointmentId, factId, request.text))
}
