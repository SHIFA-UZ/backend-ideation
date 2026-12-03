package com.shifa.doctors.api

import com.shifa.shared.security.DoctorPrincipal
import com.shifa.doctors.application.DoctorAnalyticsService
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ResponseEntity
import java.time.LocalDate
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.http.HttpStatus

/**
 * Doctor-scoped analytics API. Authenticated doctors only; aggregate data, no PII.
 * TODO: Add feature flag to hide analytics when no data; date range enum (LAST_7_DAYS, LAST_30_DAYS)
 * for future expansion; navigation stub for full "Analytics" screen.
 */
@RestController
@RequestMapping("/api/doctor/analytics")
class DoctorAnalyticsController(
    private val analytics: DoctorAnalyticsService
) {

    /** `from`/`to` (ISO dates, practice time zone, inclusive, both or neither) on overview, consultation-types and engagement (BE-19). */
    @GetMapping("/overview")
    fun overview(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ) =
        principal.profile?.let { doctor ->
            ResponseEntity.ok(analytics.overview(doctor, from, to))
        } ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")

    /** The last `days` days, or `from`..`to` when both are given (at most the last 90 days of it); `days` is then ignored. */
    @GetMapping("/appointments-trend")
    fun appointmentsTrend(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(defaultValue = "7") days: Int,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ) =
        principal.profile?.let { doctor ->
            val safeDays = days.coerceIn(1, 90)
            ResponseEntity.ok(analytics.appointmentsTrend(doctor, safeDays, from, to))
        } ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")

    @GetMapping("/consultation-types")
    fun consultationTypes(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ) =
        principal.profile?.let { doctor ->
            ResponseEntity.ok(analytics.consultationTypes(doctor, from, to))
        } ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")

    @GetMapping("/engagement")
    fun engagement(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ) =
        principal.profile?.let { doctor ->
            ResponseEntity.ok(analytics.engagement(doctor, from, to))
        } ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")

    @GetMapping("/sms-usage")
    fun smsUsage(
        @AuthenticationPrincipal principal: DoctorPrincipal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ): ResponseEntity<DoctorSmsUsageDto> =
        principal.profile?.let { doctor ->
            ResponseEntity.ok(analytics.smsUsage(doctor, from, to))
        } ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "Doctor profile not found")
}
