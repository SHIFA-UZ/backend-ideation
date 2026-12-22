package com.shifa

import com.shifa.ai.application.TwinBriefingStore
import com.shifa.ai.domain.OutputLanguage
import com.shifa.ai.domain.TwinBriefingKind
import com.shifa.ai.domain.TwinBriefingRecord
import com.shifa.ai.domain.TwinCorrectionKind
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.server.ResponseStatusException

/**
 * What is kept of Sevara's twin texts, against PostgreSQL with the dev seed (the same cached context as
 * [BriefingTrialIntegrationTest]): a kept text is found again for the same request, only its doctor may judge it,
 * and "approved", "corrected" and "never looked at" stay apart.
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
class TwinBriefingStoreIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var store: TwinBriefingStore

    companion object {
        @JvmStatic
        @BeforeAll
        fun requirePostgres() = ApplicationContextTest.requirePostgres()
    }

    private fun doctorId(number: Int): Long = jdbc.queryForObject(
        "SELECT d.id FROM doctor_profiles d JOIN users u ON u.id = d.user_id WHERE u.email = 'seed.doctor$number@shifa.dev'",
        Long::class.java,
    )!!

    private fun patientId(email: String): Long =
        jdbc.queryForObject("SELECT id FROM patient_profiles WHERE email = ?", Long::class.java, email)!!

    private fun record(patientId: Long, doctorId: Long, hash: String) = TwinBriefingRecord(
        patientId = patientId,
        doctorId = doctorId,
        kind = TwinBriefingKind.BRIEFING,
        language = OutputLanguage.UZ,
        input = "Today: 2026-12-22\n\nALLERGIES\n[1] Penitsillinga allergiya",
        inputHash = hash,
        promptVersion = "test",
        provider = "gemini",
        model = "gemini-test",
        steps = "[{\"text\":\"Bir.\",\"entries\":[\"fact-1\"],\"reported\":[]}]",
        text = "Bir.",
        factCount = 1,
    )

    @Test
    fun `a kept text is found again for the same request, and a corrected one is not reused`() {
        val doctor = doctorId(4)
        val patient = patientId("trial.patient001@shifa.dev")
        val hash = "h".repeat(64)
        val before = Instant.now().minusSeconds(60)

        val id = store.keep(record(patient, doctor, hash))

        assertEquals(id, store.kept(patient, doctor, hash, before)?.id)
        assertNull(store.kept(patient, doctor, hash, Instant.now().plusSeconds(60)))
        assertNull(store.kept(patient, doctorId(5), hash, before))
        assertTrue(store.isTrialPatient(patient))

        store.approve(id, doctor)
        assertEquals("APPROVED", jdbc.queryForObject("SELECT review FROM twin_briefings WHERE id = ?", String::class.java, id))

        store.correct(id, doctor, 0, TwinCorrectionKind.MISSING, "Bir.", "  Metformin ham bor.  ")
        assertEquals("CORRECTED", jdbc.queryForObject("SELECT review FROM twin_briefings WHERE id = ?", String::class.java, id))
        assertEquals(
            "Metformin ham bor.",
            jdbc.queryForObject(
                "SELECT doctor_text FROM twin_briefing_corrections WHERE briefing_id = ? AND step = 0 AND kind = 'MISSING'",
                String::class.java,
                id,
            ),
        )
        // An approval after a correction changes nothing, and the corrected text is written anew next time.
        store.approve(id, doctor)
        assertEquals("CORRECTED", jdbc.queryForObject("SELECT review FROM twin_briefings WHERE id = ?", String::class.java, id))
        assertNull(store.kept(patient, doctor, hash, before))
    }

    @Test
    fun `only the doctor who got a text may judge it, and a text nobody judged has no review`() {
        val patient = patientId("seed.patient7@shifa.dev")
        val id = store.keep(record(patient, doctorId(4), "i".repeat(64)))

        assertThrows(ResponseStatusException::class.java) { store.approve(id, doctorId(5)) }
        assertThrows(ResponseStatusException::class.java) { store.correct(id, doctorId(5), null, TwinCorrectionKind.WRONG, null, "No") }
        assertNull(jdbc.queryForObject("SELECT review FROM twin_briefings WHERE id = ?", String::class.java, id))
        assertFalse(store.isTrialPatient(patient))
    }
}
