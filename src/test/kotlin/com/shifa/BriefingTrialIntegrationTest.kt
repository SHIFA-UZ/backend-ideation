package com.shifa

import com.shifa.ai.application.BriefingTrialService
import com.shifa.ai.application.TwinBriefingService
import com.shifa.ai.domain.OutputLanguage
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/**
 * The briefing trial against PostgreSQL with the dev seed: the hundred synthetic patients are there as cases, each
 * with confirmed facts a briefing can be written from, and a score is kept per doctor. Same context as
 * [UitQueriesIntegrationTest] (cached). No model is asked: none is set up in a test.
 */
@SpringBootTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.open-in-view=false",
        "logging.file.name=build/shifa-backend-test.log",
        "app.dev-seed=true",
        "app.dev-seed-admin-emails=seed.admin@shifa.dev, Seed.Admin2@shifa.dev",
    ],
)
class BriefingTrialIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var trial: BriefingTrialService
    @Autowired lateinit var twinBriefings: TwinBriefingService

    companion object {
        @JvmStatic
        @BeforeAll
        fun requirePostgres() = ApplicationContextTest.requirePostgres()
    }

    private val zone = ZoneId.of("Asia/Tashkent")

    private fun doctorId(number: Int): Long = jdbc.queryForObject(
        "SELECT d.id FROM doctor_profiles d JOIN users u ON u.id = d.user_id WHERE u.email = 'seed.doctor$number@shifa.dev'",
        Long::class.java,
    )!!

    @Test
    fun `the hundred synthetic patients are cases, 60 Uzbek, 30 Russian and 10 English`() {
        val cases = trial.cases(doctorId(4))
        assertEquals(100, cases.size)
        assertEquals(
            mapOf(OutputLanguage.UZ to 60, OutputLanguage.RU to 30, OutputLanguage.EN to 10),
            cases.groupingBy { it.language }.eachCount(),
        )
        assertTrue(cases.all { it.patientName.isNotBlank() && it.written == 0 && it.scored == 0 })
        val synthetic = jdbc.queryForObject(
            "SELECT count(*) FROM briefing_trial_cases c JOIN patient_profiles p ON p.id = c.patient_id WHERE p.email LIKE 'trial.patient%@shifa.dev'",
            Int::class.java,
        )
        assertEquals(100, synthetic)
    }

    @Test
    fun `every case has confirmed facts to brief, for a doctor who never saw the patient too`() {
        val doctor = doctorId(4)
        trial.cases(doctor).forEach { case ->
            assertTrue(twinBriefings.briefedFacts(case.patientId, doctor, zone).isNotEmpty(), "case ${case.caseId} has no facts")
        }
    }

    @Test
    fun `a case opens without a model as its facts and no briefing`() {
        val case = trial.cases(doctorId(5)).first()
        val opened = trial.open(case.caseId, doctorId(5), zone)
        assertTrue(opened.facts.isNotEmpty())
        // No provider is set up in a test (no keys), so nothing is expected and nothing written.
        assertEquals(0, opened.expected)
        assertTrue(opened.briefings.isEmpty())
    }

    @Test
    fun `every trial patient has an appointment with the general practitioner`() {
        val gp = doctorId(15)
        trial.cases(gp).forEach { case ->
            val visits = jdbc.queryForObject(
                "SELECT count(*) FROM appointments WHERE doctor_id = ? AND patient_id = ?", Long::class.java, gp, case.patientId,
            )!!
            assertTrue(visits > 0, "case ${case.caseId} is not the GP's")
        }
    }

    @Test
    fun `a trial patient opens by the patient's id as the same case, any other patient is not found`() {
        val case = trial.cases(doctorId(5)).first()
        assertEquals(case.caseId, trial.openForPatient(case.patientId, doctorId(5), zone).summary.caseId)
        val outside = trial.cases(doctorId(5)).minOf { it.patientId } - 1
        val refused = org.junit.jupiter.api.assertThrows<org.springframework.web.server.ResponseStatusException> {
            trial.openForPatient(outside, doctorId(5), zone)
        }
        assertEquals(404, refused.statusCode.value())
    }

    @Test
    fun `a doctor's second score of a briefing replaces the first, and another doctor's stands beside it`() {
        val caseId = trial.cases(doctorId(4)).first().caseId
        val briefingId = jdbc.queryForObject(
            "INSERT INTO briefing_trial_briefings (case_id, provider, model, briefing, fact_count, duration_ms) " +
                "VALUES (?, 'test-model', 'test', 'A briefing.', 3, 10) RETURNING id",
            Long::class.java, caseId,
        )!!
        try {
            trial.score(briefingId, doctorId(4), 4, null)
            trial.score(briefingId, doctorId(4), 8, "  clear  ")
            trial.score(briefingId, doctorId(5), 6, null)
            val rows = jdbc.queryForList("SELECT score, comment FROM briefing_trial_scores WHERE briefing_id = ? ORDER BY score", briefingId)
            assertEquals(listOf(6, 8), rows.map { it["score"] })
            assertEquals("clear", rows.last()["comment"])
            val result = trial.results().models.single { it.provider == "test-model" }
            assertEquals(7.0, result.average)
            assertEquals(2, result.scores)
        } finally {
            jdbc.update("DELETE FROM briefing_trial_briefings WHERE id = ?", briefingId)
        }
    }
}
