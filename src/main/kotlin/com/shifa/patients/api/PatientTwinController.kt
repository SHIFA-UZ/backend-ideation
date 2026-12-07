package com.shifa.patients.api

import com.shifa.clinics.application.ClinicAccessService
import com.shifa.patients.api.dto.PatientTwinDto
import com.shifa.patients.api.dto.toDto
import com.shifa.patients.application.PatientTwinService
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** The patient twin: one model of the patient from every doctor's confirmed facts. Doctors only. */
@RestController
@RequestMapping("/api/patients")
class PatientTwinController(
    private val twinService: PatientTwinService,
    private val clinicAccess: ClinicAccessService,
) {
    /**
     * GET /api/patients/{id}/twin
     * A doctor who may see the patient reads the confirmed facts of every doctor; clinic staff get 403.
     */
    @GetMapping("/{id}/twin")
    fun twin(
        @PathVariable id: Long,
        @AuthenticationPrincipal principal: Any,
    ): PatientTwinDto {
        val doctor = clinicAccess.resolveActorDoctorProfile(principal)
            ?: throw ResponseStatusException(HttpStatus.FORBIDDEN, "The patient twin is for doctors")
        clinicAccess.assertPatientVisible(principal, id)
        return twinService.twin(id, doctor.id).toDto()
    }
}
