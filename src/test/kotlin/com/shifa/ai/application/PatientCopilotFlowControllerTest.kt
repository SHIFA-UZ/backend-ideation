package com.shifa.ai.application

import com.shifa.ai.api.AiMessageDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** UIT B12: a step with no tool can never complete, so every later tool in that flow was rejected. */
class PatientCopilotFlowControllerTest {
    private val flows = PatientCopilotFlowController()

    @Test
    fun `every flow step is completable through a tool`() {
        PatientCopilotFlowController.FlowType.entries.forEach { flow ->
            flows.definitionFor(flow).orderedSteps.forEach { step ->
                assertTrue(step.tool != null, "$flow step ${step.name} has no tool")
            }
        }
    }

    @Test
    fun `the chat cannot book appointments`() {
        val decision = flows.decideFlow(listOf(AiMessageDto("user", "A video consultation tomorrow morning would suit me.")))
        assertEquals(PatientCopilotFlowController.FlowType.APPOINTMENT_BOOKING, decision.flowType)
        assertEquals(setOf("find_doctors", "get_doctor_availability"), decision.allowedTools)
    }
}
