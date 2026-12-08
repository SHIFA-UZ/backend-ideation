package com.shifa.ai.api

import tools.jackson.databind.ObjectMapper
import com.shifa.ai.application.PatientCopilotBookingService
import com.shifa.ai.application.PatientCopilotContextService
import com.shifa.ai.application.TranscriptionPurpose
import com.shifa.ai.application.TranscriptionService
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.SpecialtyTaxonomy
import com.shifa.ai.domain.SymptomMatcher
import com.shifa.ai.infrastructure.OpenAiResponsesService
import com.shifa.appointments.application.PatientDaySlotsService
import com.shifa.auth.domain.SubscriptionFeature
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.patients.domain.PatientProfile
import com.shifa.payments.application.SubscriptionTierService
import com.shifa.shared.api.SseIoSupport
import com.shifa.shared.security.PatientPrincipal
import jakarta.validation.Valid
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter


@RestController
@RequestMapping("/api/patients/me/copilot")
class PatientCopilotController(
    private val aiService: OpenAiResponsesService,
    private val transcriptionService: TranscriptionService,
    private val doctorProfiles: com.shifa.doctors.application.DoctorProfiles,
    private val reviewRepository: com.shifa.doctors.application.DoctorReviews,
    private val copilotBookingService: PatientCopilotBookingService,
    private val copilotContextService: PatientCopilotContextService,
    private val daySlotsService: PatientDaySlotsService,
    private val objectMapper: ObjectMapper,
    private val subscriptionTierService: SubscriptionTierService,
    private val uploadGuard: com.shifa.shared.UploadGuard,
    @org.springframework.beans.factory.annotation.Qualifier("sseTaskExecutor") private val sseExecutor: Executor,
    private val currentPatient: com.shifa.patients.application.CurrentPatientResolver,
    private val publicUrls: com.shifa.shared.PublicUrls,
    private val chatRecorder: com.shifa.ai.application.AiChatRecorder,
) {
    private companion object {
        /** A stream that is still open after five minutes is stuck; close it instead of holding the thread forever. */
        const val SSE_TIMEOUT_MS = 5L * 60 * 1000
    }
    /** Starts an SSE worker; when all stream slots are busy the client gets 503 instead of a 500 from the executor. */
    private fun stream(block: () -> Unit) {
        try {
            sseExecutor.execute(block)
        } catch (e: org.springframework.core.task.TaskRejectedException) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Shifa AI is busy, please try again in a moment")
        }
    }


    private fun currentPatientProfile(principal: PatientPrincipal): PatientProfile = currentPatient.resolve(principal)

    /** Patient-side Shifa AI requires PREMIUM tier on the patient account. */
    private fun requireCopilotAccess(principal: PatientPrincipal) {
        subscriptionTierService.requireFeature(
            principal.user,
            SubscriptionFeature.PATIENT_SHIFA_AI
        )
    }

    private fun normalizeAvatarUrl(avatarUrl: String?): String? = publicUrls.absolute(avatarUrl)

    private fun parseJsonList(jsonString: String?): List<String>? {
        if (jsonString.isNullOrBlank()) return null
        return try {
            objectMapper.readValue(jsonString, Array<String>::class.java).toList()
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeCertificateUrl(certUrl: String?): String? = publicUrls.absolute(certUrl)

    private fun toDoctorDto(doc: DoctorProfile, distanceKm: Double? = null): Map<String, Any?> {
        val id = doc.id!!
        val avgRating = reviewRepository.findAverageRatingByDoctorId(id)
        val reviewCount = reviewRepository.countByDoctorId(id)
        val certList = parseJsonList(doc.certificates)
        val normalizedCerts: List<String>? = certList?.mapNotNull { normalizeCertificateUrl(it) }
        return mapOf(
            "id" to id,
            "firstName" to doc.firstName,
            "lastName" to doc.lastName,
            "fullName" to "${doc.firstName} ${doc.lastName}".trim(),
            "profession" to doc.profession,
            "clinic" to doc.clinic,
            "address" to doc.address,
            "phone" to doc.user.phone,
            "email" to doc.user.email,
            "photoUrl" to normalizeAvatarUrl(doc.avatarUrl),
            "averageRating" to avgRating,
            "reviewCount" to reviewCount,
            "biography" to doc.biography,
            "services" to parseJsonList(doc.services),
            "certificates" to normalizedCerts,
            "telegram" to doc.telegram,
            "instagram" to doc.instagram,
            "specializations" to null,
            "furtherInformation" to doc.biography,
            "latitude" to doc.latitude,
            "longitude" to doc.longitude,
            "distanceKm" to distanceKm,
            "locationRegion" to doc.locationRegion,
            "locationCity" to doc.locationCity,
            "locationStreetAddress" to doc.locationStreetAddress
        )
    }

    @PostMapping(
        "/stream",
        produces = [MediaType.TEXT_EVENT_STREAM_VALUE]
    )
    fun streamCopilot(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid request: PatientCopilotAiRequest
    ): SseEmitter {
        requireCopilotAccess(principal)
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        val profile = currentPatientProfile(principal)
        val requestId = com.shifa.shared.ErrorBodies.requestId() // the stream runs on another thread, without the MDC

        stream {
            try {
                var clientConnected = true
                val answer = StringBuilder()
                val conversation = try {
                    request.resolvedMessages()
                } catch (ex: IllegalArgumentException) {
                    throw AiStreamException("VALIDATION", ex.message ?: "Invalid AI request")
                }
                val latestUser = conversation.asReversed().firstOrNull { it.role == "user" }?.content.orEmpty()
                runBlocking {
                    val intent = copilotContextService.detectIntent(latestUser)
                    val coreContext = copilotContextService.getPatientContextJson(profile, intent)
                    val docsContext = if (intent == PatientCopilotContextService.Intent.DOCUMENTS) {
                        copilotContextService.getPatientDocumentsJson(profile, includeSnippets = true, limit = 4)
                    } else {
                        emptyMap<String, Any?>()
                    }
                    val extraContext = objectMapper.writeValueAsString(
                        mapOf(
                            "intent" to intent.name,
                            "patientContext" to coreContext,
                            "documents" to docsContext["documents"]
                        )
                    )
                    aiService.streamPatientCopilot(
                        patient = profile,
                        messages = conversation,
                        language = request.language,
                        extraContext = extraContext
                    ).collect { token ->
                        if (!clientConnected) return@collect
                        answer.append(token)
                        clientConnected = SseIoSupport.sendText(emitter, token)
                    }
                }
                if (clientConnected) {
                    // The whole answer reached the patient: keep the turn with their chats (only when the app named the chat).
                    val saved = chatRecorder.record(
                        com.shifa.ai.application.AiChatOwner(principal.user.id, com.shifa.ai.domain.AiChatAudience.PATIENT),
                        com.shifa.ai.application.AiChatTurn(
                            conversationId = request.conversationId,
                            language = request.language.isoCode,
                            question = latestUser,
                            answer = answer.toString(),
                            requestId = requestId,
                        ),
                    )
                    if (saved != null && request.savedEvent == true) {
                        SseIoSupport.sendEvent(emitter, SseEmitter.event().name("saved").data(objectMapper.writeValueAsString(saved)))
                    }
                    SseIoSupport.completeQuietly(emitter)
                }
            } catch (ex: AiStreamException) {
                try {
                    // `code` stays the legacy value the patient app matches (RATE_LIMIT); BE-08 adds errorCode, requestId.
                    val payload = objectMapper.writeValueAsString(ex.ssePayload(requestId))
                    SseIoSupport.sendEvent(emitter, SseEmitter.event().name("error").data(payload))
                } catch (_: Exception) {
                }
                SseIoSupport.completeQuietly(emitter)
            } catch (ex: Exception) {
                SseIoSupport.finish(emitter, ex)
            }
        }

        return emitter
    }

    /**
     * Multipart field name: [file]. Optional [languageHint] overrides profile language for Whisper (en/uz/ru).
     */
    @PostMapping("/transcribe")
    fun transcribe(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestParam("file") file: MultipartFile,
        @RequestParam(required = false) languageHint: String?
    ): ResponseEntity<Map<String, String>> {
        requireCopilotAccess(principal)
        currentPatientProfile(principal)
        if (file.isEmpty) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "file is required")
        }
        if (file.size > 25 * 1024 * 1024) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Audio file exceeds 25 MB limit")
        }
        uploadGuard.check(com.shifa.shared.UploadPolicy.Kind.AUDIO, file)
        val suffix = file.originalFilename?.let { "_" + it.replace(Regex("[^a-zA-Z0-9._-]"), "_") } ?: ".m4a"
        val temp = Files.createTempFile("copilot_stt_", suffix)
        try {
            file.transferTo(temp.toFile())
            val hint = languageHint?.takeIf { it.isNotBlank() }
            val result = try {
                transcriptionService.transcribe(temp, hint, TranscriptionPurpose.VOICE_UPLOAD)
            } catch (e: TranscriptionService.TranscriptionFailedException) {
                throw ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Speech recognition failed. Please try again."
                )
            }
            return ResponseEntity.ok(mapOf("text" to result.transcript))
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /**
     * Grounded doctor suggestions from symptom text (SymptomMatcher phrases + full-text search). Real doctors from DB only.
     */
    @PostMapping("/suggest-doctors")
    fun suggestDoctors(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid body: PatientCopilotSuggestDoctorsRequest
    ): List<Map<String, Any?>> {
        requireCopilotAccess(principal)
        currentPatientProfile(principal)
        val text = body.symptomsText.trim()
        if (text.isBlank()) return emptyList()

        val seen = linkedSetOf<Long>()
        val collected = mutableListOf<DoctorProfile>()

        val matches = SymptomMatcher.findMatches(text)
        for (m in matches) {
            val term = m.phrase.trim().take(80)
            if (term.isBlank()) continue
            for (d in doctorProfiles.searchWithFilters(term, null)) {
                val id = d.id ?: continue
                if (seen.add(id)) collected.add(d)
            }
        }

        if (collected.size < 8) {
            val chunk = text.take(120).trim()
            if (chunk.isNotEmpty()) {
                for (d in doctorProfiles.searchWithFilters(chunk, null)) {
                    val id = d.id ?: continue
                    if (seen.add(id)) collected.add(d)
                }
            }
        }

        // If symptom terms do not map well, fall back to enabled doctors from platform
        // so users still receive practical suggestions instead of an empty result.
        if (collected.isEmpty()) {
            for (d in doctorProfiles.findAllByUserEnabled()) {
                val id = d.id ?: continue
                if (seen.add(id)) collected.add(d)
            }
        }

        // Prefer higher-rated doctors when many matches/fallback candidates are present
        val sorted = collected.sortedByDescending { doc ->
            reviewRepository.findAverageRatingByDoctorId(doc.id!!) ?: 0.0
        }

        return sorted.take(12).map { toDoctorDto(it, null) }
    }

    /**
     * Smart doctor suggestions from the whole chat history. The server asks OpenAI to infer the likely medical
     * specialty and clinical keywords, filters enabled doctors by profession (case-insensitive), and ranks them
     * by rating → soonest available slot → proximity to the patient.
     *
     * Response shape:
     *  {
     *    "needsMoreInfo": Boolean,
     *    "clarifyingQuestion": String?,    // localized follow-up when the copilot should ask for more details
     *    "specialties": List<String>,
     *    "doctors": List<DoctorDto>        // empty when needsMoreInfo == true or nothing matched
     *  }
     */
    @PostMapping("/suggest-doctors-chat")
    fun suggestDoctorsFromChat(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid body: PatientCopilotSuggestFromChatRequest
    ): Map<String, Any?> {
        requireCopilotAccess(principal)
        val profile = currentPatientProfile(principal)
        val cleaned = body.messages
            .mapNotNull { msg ->
                val role = msg.role.trim().lowercase()
                val content = msg.content.trim()
                if (content.isBlank()) return@mapNotNull null
                if (role != "user" && role != "assistant" && role != "system") return@mapNotNull null
                com.shifa.ai.api.AiMessageDto(role = role, content = content)
            }
        if (cleaned.none { it.role == "user" }) {
            return mapOf(
                "needsMoreInfo" to true,
                "clarifyingQuestion" to null,
                "specialties" to emptyList<String>(),
                "doctors" to emptyList<Map<String, Any?>>()
            )
        }

        val inference = aiService.inferSpecialtiesAndClarification(cleaned, body.language)
        if (!inference.hasEnoughInfo) {
            return mapOf(
                "needsMoreInfo" to true,
                "clarifyingQuestion" to inference.clarifyingQuestion,
                "specialties" to inference.specialties,
                "doctors" to emptyList<Map<String, Any?>>()
            )
        }

        val seen = linkedSetOf<Long>()
        val candidates = mutableListOf<DoctorProfile>()

        // 1) Profession-based match (exact or substring match on DB profession field).
        val allEnabled = doctorProfiles.findAllByUserEnabled()
        val normalizedTargets = inference.specialties
            .mapNotNull { SpecialtyTaxonomy.normalize(it) }
            .toSet()
        for (specialty in inference.specialties) {
            val needle = specialty.lowercase().trim()
            if (needle.isBlank()) continue
            for (d in allEnabled) {
                val prof = d.profession?.lowercase()?.trim() ?: continue
                val profNorm = SpecialtyTaxonomy.normalize(prof)
                val taxonomyMatch = profNorm != null && profNorm in normalizedTargets
                if (taxonomyMatch) {
                    val id = d.id ?: continue
                    if (seen.add(id)) candidates.add(d)
                }
            }
        }

        // 2) Fallback: free-text search with LLM keywords if profession filter was empty.
        if (candidates.isEmpty()) {
            for (term in inference.searchTerms) {
                val needle = term.trim().take(80)
                if (needle.isBlank()) continue
                for (d in doctorProfiles.searchWithFilters(needle, null)) {
                    val id = d.id ?: continue
                    if (seen.add(id)) candidates.add(d)
                }
            }
        }

        if (candidates.isEmpty()) {
            return mapOf(
                "needsMoreInfo" to false,
                "clarifyingQuestion" to null,
                "specialties" to inference.specialties,
                "doctors" to emptyList<Map<String, Any?>>()
            )
        }

        val now = Instant.now()
        val patientLat = profile.latitude
        val patientLng = profile.longitude

        data class Scored(
            val doctor: DoctorProfile,
            val rating: Double,
            val nextSlotAt: Instant?,  // null when no free slot within window
            val distanceKm: Double?,   // null when coordinates unknown
            val reason: String
        )

        // Cap how many doctors we score to keep request fast (slot scan is O(days * rules) each).
        val capped = candidates.take(20)

        val scored = capped.map { d ->
            val rating = reviewRepository.findAverageRatingByDoctorId(d.id!!) ?: 0.0
            val next = daySlotsService.nextAvailableStartAt(d, now, lookaheadDays = 14)
            val distKm = if (patientLat != null && patientLng != null && d.latitude != null && d.longitude != null) {
                haversineKm(patientLat, patientLng, d.latitude!!, d.longitude!!)
            } else null
            val prof = d.profession?.trim().orEmpty()
            val reason = if (inference.specialties.isNotEmpty()) {
                "Matched specialty ${inference.specialties.first()} with doctor profession ${if (prof.isNotBlank()) prof else "N/A"}."
            } else {
                "Matched by symptom terms: ${inference.searchTerms.joinToString(", ")}"
            }
            Scored(d, rating, next, distKm, reason)
        }

        // Sort: bucket rating to 0.5 so strong candidates aren't edged out by 0.1 rating differences;
        // then prefer soonest free slot; then closest distance; raw rating as final tiebreaker.
        val sorted = scored.sortedWith(
            compareByDescending<Scored> { kotlin.math.floor(it.rating * 2.0) / 2.0 }
                .thenBy { it.nextSlotAt?.toEpochMilli() ?: Long.MAX_VALUE }
                .thenBy { it.distanceKm ?: Double.MAX_VALUE }
                .thenByDescending { it.rating }
        )

        val doctors = sorted.take(12).map { s ->
            toDoctorDto(s.doctor, s.distanceKm) + mapOf(
                "nextAvailableStartAt" to s.nextSlotAt?.toString(),
                "recommendationReason" to s.reason,
                "triggeredBySymptoms" to inference.searchTerms
            )
        }
        val symptomClarity = when {
            inference.searchTerms.size >= 3 -> 1.0
            inference.searchTerms.isNotEmpty() -> 0.7
            else -> 0.3
        }
        val specialtyCertainty = when {
            normalizedTargets.isNotEmpty() -> 1.0
            inference.specialties.isNotEmpty() -> 0.6
            else -> 0.2
        }
        val dataCompleteness = when {
            doctors.isNotEmpty() -> 1.0
            candidates.isNotEmpty() -> 0.6
            else -> 0.2
        }
        val confidenceScore = (symptomClarity * 0.4 + specialtyCertainty * 0.35 + dataCompleteness * 0.25).coerceIn(0.0, 1.0)

        return mapOf(
            "needsMoreInfo" to false,
            "clarifyingQuestion" to null,
            "specialties" to inference.specialties,
            "doctors" to doctors,
            "confidenceScore" to confidenceScore,
            "uncertaintyMessage" to if (confidenceScore < 0.55) {
                "I am not fully certain yet. Please clarify key symptoms or preferred doctor/time."
            } else null,
            "diagnostics" to mapOf(
                "normalizedSpecialties" to normalizedTargets.toList(),
                "llmSpecialties" to inference.specialties,
                "llmSearchTerms" to inference.searchTerms,
                "candidateCount" to candidates.size,
                "scoredCount" to scored.size
            )
        )
    }

    private fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) *
            kotlin.math.sin(dLng / 2).let { it * it }
        val c = 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
        return r * c
    }

    /**
     * After a co-pilot turn, infer from the transcript whether the patient authorized auto-booking with
     * enough detail; if so, book the nearest slot and return a short follow-up line for the UI.
     */
    @PostMapping("/resolve-booking")
    fun resolveBookingFromChat(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid body: PatientCopilotResolveBookingRequest
    ): Map<String, Any?> {
        requireCopilotAccess(principal)
        val profile = currentPatientProfile(principal)
        val intent = aiService.resolvePatientBookingIntent(
            messages = body.messages,
            language = body.language,
            patientTimeZone = profile.timeZone,
            allowedDoctorIds = body.allowedDoctorIds
        )
        val effectiveDoctorId = intent.doctorId ?: parseDoctorIdFallback(body.messages, body.allowedDoctorIds)
        val effectivePreferred = parsePreferredInstantFallback(intent.preferredStartAtUtc, body.messages, profile.timeZone)
        val effectiveIsVideo = intent.isVideo ?: parseVisitTypeFallback(body.messages)

        if (!intent.userExplicitConsentToAutoBook) {
            return mapOf(
                "booked" to false,
                "reasonCode" to "NO_CONSENT_OR_INCOMPLETE",
                "message" to "Please confirm doctor, date/time, and visit type (video or in person)."
            )
        }
        val doctorId = effectiveDoctorId ?: return mapOf(
            "booked" to false,
            "reasonCode" to "DOCTOR_MISSING",
            "message" to "Please choose one doctor from the suggested list."
        )
        val allowed = body.allowedDoctorIds
        if (allowed != null) {
            if (allowed.isEmpty()) {
                return mapOf(
                    "booked" to false,
                    "reasonCode" to "NO_SUGGESTED_DOCTORS",
                    "message" to "No suggested doctors on platform for this chat"
                )
            }
            if (doctorId !in allowed.toSet()) {
                return mapOf(
                    "booked" to false,
                    "reasonCode" to "DOCTOR_NOT_IN_SUGGESTED_LIST",
                    "message" to "Doctor not in suggested list"
                )
            }
        }
        val doctor = doctorProfiles.findById(doctorId).orElse(null)
        if (doctor == null || !doctorProfiles.isListed(doctor)) {
            return mapOf(
                "booked" to false,
                "reasonCode" to "DOCTOR_NOT_FOUND",
                "message" to "Doctor not found"
            )
        }
        val preferred = effectivePreferred ?: return mapOf(
            "booked" to false,
            "reasonCode" to "TIME_MISSING",
            "message" to "Please share your preferred date and time."
        )
        val video = effectiveIsVideo ?: return mapOf(
            "booked" to false,
            "reasonCode" to "VISIT_TYPE_MISSING",
            "message" to "Do you prefer a video visit or an in-person clinic visit?"
        )
        if (preferred.isBefore(Instant.now().minusSeconds(60))) {
            return mapOf(
                "booked" to false,
                "reasonCode" to "PREFERRED_TIME_IN_PAST",
                "message" to "Preferred time is in the past. Please provide a future date and time."
            )
        }
        val upcomingSlot = daySlotsService.nextAvailableStartAt(doctor, preferred.minusSeconds(3 * 3600), lookaheadDays = 28)
        if (upcomingSlot == null) {
            return mapOf(
                "booked" to false,
                "reasonCode" to "NO_UPCOMING_SLOTS",
                "message" to "No available slots were found for this doctor in the next 28 days."
            )
        }
        val tzRaw = profile.timeZone?.trim().orEmpty()
        val patientZone = try {
            if (tzRaw.isNotEmpty()) ZoneId.of(tzRaw) else ZoneId.of("UTC")
        } catch (_: Exception) {
            ZoneId.of("UTC")
        }
        val doctorName = "${doctor.firstName} ${doctor.lastName}".trim()
        val localWhen = ZonedDateTime.ofInstant(preferred, patientZone)
        val locale = Locale.forLanguageTag(body.language.isoCode)
        val whenFmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
        val modeLabel = if (video) {
            when (body.language) {
                OutputLanguage.RU -> "видео"
                OutputLanguage.UZ -> "video"
                else -> "video"
            }
        } else {
            when (body.language) {
                OutputLanguage.RU -> "очно"
                OutputLanguage.UZ -> "klinikada"
                else -> "in person"
            }
        }
        val preview = "$doctorName — ${localWhen.format(whenFmt)} ($modeLabel)"
        if (body.confirmAutoBook != true) {
            return mapOf(
                "booked" to false,
                "needsClientConfirmation" to true,
                "previewMessage" to preview
            )
        }
        return try {
            val appt = copilotBookingService.bookNearestToPreferred(
                patient = profile,
                doctorId = doctorId,
                preferredStartAt = preferred,
                isVideo = video,
                reason = "Booked via Shifa AI (chat)",
                consentConfirmed = true
            )
            val mode = if (video) "video" else "in person"
            val followUp = "Your appointment is booked with ${appt.doctorName} on ${appt.startAt} ($mode)."
            mapOf(
                "booked" to true,
                "followUpMessage" to followUp,
                "appointment" to mapOf(
                    "id" to appt.id,
                    "doctorId" to appt.doctorId,
                    "doctorName" to appt.doctorName,
                    "startAt" to appt.startAt,
                    "endAt" to appt.endAt,
                    "location" to appt.location,
                    "status" to appt.status
                )
            )
        } catch (e: ResponseStatusException) {
            mapOf("booked" to false, "message" to (e.reason ?: e.message ?: "Booking failed"))
        } catch (e: Exception) {
            mapOf("booked" to false, "message" to (e.message ?: "Booking failed"))
        }
    }

    private fun parseDoctorIdFallback(messages: List<com.shifa.ai.api.AiMessageDto>, allowed: List<Long>?): Long? {
        if (allowed.isNullOrEmpty()) return null
        val latestUser = messages.asReversed().firstOrNull { it.role.equals("user", true) }?.content ?: return null
        val idsMentioned = Regex("""\b\d+\b""").findAll(latestUser).mapNotNull { it.value.toLongOrNull() }.toSet()
        val matched = allowed.filter { it in idsMentioned }
        return if (matched.size == 1) matched.first() else null
    }

    private fun parsePreferredInstantFallback(
        llmPreferredUtc: String?,
        messages: List<com.shifa.ai.api.AiMessageDto>,
        patientTimeZone: String?
    ): Instant? {
        llmPreferredUtc?.trim()?.let {
            runCatching { return Instant.parse(it) }
        }
        val latestUser = messages.asReversed().firstOrNull { it.role.equals("user", true) }?.content?.lowercase() ?: return null
        val zone = try {
            ZoneId.of(patientTimeZone?.trim().takeUnless { it.isNullOrBlank() } ?: "UTC")
        } catch (_: Exception) {
            ZoneId.of("UTC")
        }
        val now = ZonedDateTime.now(zone)
        val date = when {
            "tomorrow" in latestUser -> now.toLocalDate().plusDays(1)
            "today" in latestUser -> now.toLocalDate()
            else -> now.toLocalDate()
        }
        val hhmm = Regex("""\b([01]?\d|2[0-3])[:.]([0-5]\d)\b""").find(latestUser)
        val hour = hhmm?.groupValues?.getOrNull(1)?.toIntOrNull()
        val minute = hhmm?.groupValues?.getOrNull(2)?.toIntOrNull()
        if (hour == null || minute == null) return null
        return date.atTime(hour, minute).atZone(zone).toInstant()
    }

    private fun parseVisitTypeFallback(messages: List<com.shifa.ai.api.AiMessageDto>): Boolean? {
        val latestUser = messages.asReversed().firstOrNull { it.role.equals("user", true) }?.content?.lowercase() ?: return null
        if (listOf("video", "online", "remote").any { latestUser.contains(it) }) return true
        if (listOf("in person", "onsite", "clinic").any { latestUser.contains(it) }) return false
        return null
    }

    /**
     * Auto-book the nearest available slot to the patient's preferred time (UTC).
     * Requires [PatientCopilotBookAppointmentRequest.consentConfirmed] == true.
     */
    @PostMapping("/book-appointment")
    fun bookAppointment(
        @AuthenticationPrincipal principal: PatientPrincipal,
        @RequestBody @Valid body: PatientCopilotBookAppointmentRequest
    ): Map<String, Any?> {
        requireCopilotAccess(principal)
        val profile = currentPatientProfile(principal)
        val preferred = Instant.parse(body.preferredStartAt.trim())
        val booked = copilotBookingService.bookNearestToPreferred(
            patient = profile,
            doctorId = body.doctorId,
            preferredStartAt = preferred,
            isVideo = body.isVideo,
            reason = body.reason,
            consentConfirmed = body.consentConfirmed
        )
        return mapOf(
            "id" to booked.id,
            "doctorId" to booked.doctorId,
            "doctorName" to booked.doctorName,
            "doctorProfession" to booked.doctorProfession,
            "doctorClinic" to booked.doctorClinic,
            "doctorPhotoUrl" to booked.doctorPhotoUrl,
            "startAt" to booked.startAt,
            "endAt" to booked.endAt,
            "location" to booked.location,
            "reason" to booked.reason,
            "status" to booked.status,
            "paymentStatus" to booked.paymentStatus,
            "paymentAmountMinor" to booked.paymentAmountMinor,
            "paymentCurrency" to booked.paymentCurrency
        )
    }
}
