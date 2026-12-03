package com.shifa.ai

import com.shifa.ApplicationContextTest
import com.shifa.ai.application.Icd10Service
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

/** UIT B56: an exact dotted ICD-10 code ranks first, not after its siblings (seed V53 has K04.0, K04.1, K04.5). */
@SpringBootTest(properties = ["spring.jpa.hibernate.ddl-auto=validate", "logging.file.name=build/shifa-backend-test.log"])
class Icd10SearchRankingIntegrationTest {
    @Autowired lateinit var icd10: Icd10Service

    companion object {
        @JvmStatic
        @BeforeAll
        fun requirePostgres() = ApplicationContextTest.requirePostgres()
    }

    @Test
    fun `an exact dotted code is ranked first`() {
        assertThat(icd10.searchByQuery("K04.5").first().code).isEqualTo("K04.5")
        assertThat(icd10.searchByQuery("K04").map { it.code }).contains("K04.0", "K04.1", "K04.5")
    }
}
