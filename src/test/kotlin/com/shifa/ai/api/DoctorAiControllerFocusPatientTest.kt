package com.shifa.ai.api

import com.shifa.ai.application.DoctorMorningAiService
import com.shifa.ai.application.PatientAiContextBuilder
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.PatientAiContext
import com.shifa.auth.domain.User
import com.shifa.doctors.domain.DoctorProfile
import com.shifa.shared.security.DoctorPrincipal
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.emptyFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.nullable
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** UIT B14: a focus patient the doctor has no link to must not turn every later turn into INTERNAL. */
class DoctorAiControllerFocusPatientTest {
    private val doctor = DoctorProfile(id = 5, user = User(id = 1, passwordHash = "x"), firstName = "Ada", lastName = "Lovelace")
    private val morning = mock(DoctorMorningAiService::class.java)
    private val contextBuilder = mock(PatientAiContextBuilder::class.java)
    private val controller = DoctorAiController(
        mock(com.shifa.ai.infrastructure.OpenAiResponsesService::class.java),
        morning,
        mock(com.shifa.ai.application.TextToSpeechService::class.java),
        mock(com.shifa.appointments.application.VisitFactService::class.java),
        contextBuilder,
        mock(com.shifa.ai.application.AiDraftNoteService::class.java),
        mock(com.shifa.ai.application.PatientVisitAiSummaryService::class.java),
        mock(tools.jackson.databind.ObjectMapper::class.java),
        mock(com.shifa.payments.application.SubscriptionTierService::class.java),
        mock(com.shifa.ai.application.TranscriptionService::class.java),
        mock(com.shifa.shared.UploadGuard::class.java),
        Executor { it.run() },
        mock(com.shifa.ai.application.AiChatRecorder::class.java),
    )

    @Test
    fun `morning stream with an unlinked focus patient runs without focus`() {
        `when`(contextBuilder.build(999L, 5L)).thenThrow(IllegalArgumentException("Patient not found"))
        val calls = ArrayList<Pair<PatientAiContext?, Long?>>()
        `when`(
            morning.streamMorningAssistant(
                any(DoctorProfile::class.java) ?: doctor,
                nullable(PatientAiContext::class.java),
                anyList(),
                any(OutputLanguage::class.java) ?: OutputLanguage.EN,
                nullable(Long::class.java),
                nullable(String::class.java),
            ),
        ).thenAnswer {
            calls += (it.arguments[1] as PatientAiContext?) to (it.arguments[4] as Long?)
            emptyFlow<com.shifa.ai.application.MorningStreamEvent>()
        }

        controller.streamMorningAi(
            DoctorPrincipal(doctor, emptyList()),
            DoctorAiRequest(patientId = 999L, question = "Show her upcoming appointments", language = OutputLanguage.EN),
        )

        assertEquals(listOf<Pair<PatientAiContext?, Long?>>(null to null), calls)
    }
}
