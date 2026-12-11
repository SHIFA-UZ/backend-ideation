package com.shifa.patients.domain

import java.time.Duration
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PatientTwinRulesTest {
    private val now: Instant = Instant.parse("2026-12-07T10:00:00Z")
    private val regionNames = listOf("GENERAL", "TEETH_MOUTH", "HEART_CIRCULATION", "LUNGS")

    private fun entry(
        id: Long,
        kind: TwinEntryKind,
        region: String,
        at: Instant = now.minus(Duration.ofDays(1)),
        type: String? = "DIAGNOSIS",
        doctorId: Long? = 1,
        title: String = "t",
    ) = TwinEntry(
        key = "${kind.name.lowercase()}-$id", kind = kind, region = region, type = type, title = title, quote = null,
        tooth = null, at = at, doctorId = doctorId, doctorName = null, appointmentId = id * 10, documentId = null,
    )

    private fun allergy(id: Long, doctorId: Long, daysAgo: Long, title: String = "Penitsillinga allergiya") =
        entry(id, TwinEntryKind.FACT, "GENERAL", now.minus(Duration.ofDays(daysAgo)), "ALLERGY", doctorId, title)

    @Test
    fun `an allergy two doctors confirmed is one entry, the oldest, with both confirmations`() {
        val newest = allergy(3, doctorId = 9, daysAgo = 1, title = " penitsillinga  Allergiya. ")
        val oldest = allergy(1, doctorId = 4, daysAgo = 30)
        val other = entry(2, TwinEntryKind.FACT, "LUNGS")

        val merged = PatientTwinRules.mergeRepeated(listOf(newest, other, oldest))

        assertEquals(listOf("fact-2", "fact-1"), merged.map { it.key })
        val one = merged.last()
        assertEquals("Penitsillinga allergiya", one.title)
        assertEquals(oldest.at, one.at)
        assertEquals(listOf(4L, 9L), one.confirmedBy.map { it.doctorId })
        assertEquals(listOf(10L, 30L), one.confirmedBy.map { it.appointmentId })
        assertEquals(emptyList<TwinConfirmation>(), merged.first().confirmedBy)
        assertEquals(1, PatientTwinRules.alwaysRelevant(merged).size)
        assertEquals(1, PatientTwinRules.regions(regionNames, merged, now).first { it.region == "GENERAL" }.factCount)
    }

    @Test
    fun `another wording, another type, a draft and a visit's own facts stay apart`() {
        val entries = listOf(
            allergy(1, doctorId = 4, daysAgo = 30),
            allergy(2, doctorId = 9, daysAgo = 1, title = "Penitsillin allergiyasi"),
            entry(3, TwinEntryKind.FACT, "GENERAL", type = "CURRENT_MEDICATION", title = "Penitsillinga allergiya"),
            entry(4, TwinEntryKind.DRAFT_FACT, "GENERAL", type = "ALLERGY", title = "Penitsillinga allergiya"),
            entry(5, TwinEntryKind.FACT, "LUNGS", type = "SYMPTOM", title = "Yo'tal"),
            entry(6, TwinEntryKind.FACT, "LUNGS", type = "SYMPTOM", title = "Yo'tal"),
        )

        assertEquals(entries, PatientTwinRules.mergeRepeated(entries))
    }

    @Test
    fun `wording is compared without letter case, punctuation and extra spaces`() {
        assertEquals("enalapril 10 mg", PatientTwinRules.wordingKey("  Enalapril, 10 mg. "))
        assertEquals("", PatientTwinRules.wordingKey(" ... "))
    }

    @Test
    fun `a region with confirmed facts holds information and one without holds none`() {
        val regions = PatientTwinRules.regions(regionNames, listOf(entry(1, TwinEntryKind.FACT, "LUNGS")), now)

        assertEquals(regionNames, regions.map { it.region })
        assertEquals(TwinRegionStatus.INFO, regions.first { it.region == "LUNGS" }.status)
        assertEquals(1, regions.first { it.region == "LUNGS" }.factCount)
        assertEquals(TwinRegionStatus.NONE, regions.first { it.region == "TEETH_MOUTH" }.status)
        assertNull(regions.first { it.region == "TEETH_MOUTH" }.lastAt)
    }

    @Test
    fun `facts to confirm need attention and are not counted as known`() {
        val regions = PatientTwinRules.regions(
            regionNames,
            listOf(entry(1, TwinEntryKind.DRAFT_FACT, "TEETH_MOUTH"), entry(2, TwinEntryKind.DRAFT_FACT, "TEETH_MOUTH")),
            now,
        )
        val teeth = regions.first { it.region == "TEETH_MOUTH" }

        assertEquals(TwinRegionStatus.ATTENTION, teeth.status)
        assertEquals(TwinAttention(TwinAttentionReason.TO_CONFIRM, 2, now.minus(Duration.ofDays(1))), teeth.attention)
        assertEquals(0, teeth.factCount)
    }

    @Test
    fun `a visit booked within two weeks needs attention and a later one does not`() {
        val soon = now.plus(Duration.ofDays(5))
        val regions = PatientTwinRules.regions(
            regionNames,
            listOf(
                entry(1, TwinEntryKind.FACT, "TEETH_MOUTH"),
                entry(2, TwinEntryKind.PLANNED_VISIT, "TEETH_MOUTH", at = soon),
                entry(3, TwinEntryKind.FACT, "HEART_CIRCULATION"),
                entry(4, TwinEntryKind.PLANNED_VISIT, "HEART_CIRCULATION", at = now.plus(Duration.ofDays(30))),
            ),
            now,
        )

        val teeth = regions.first { it.region == "TEETH_MOUTH" }
        assertEquals(TwinAttention(TwinAttentionReason.VISIT_PLANNED, 1, soon), teeth.attention)
        assertEquals(1, teeth.factCount)
        assertEquals(TwinRegionStatus.INFO, regions.first { it.region == "HEART_CIRCULATION" }.status)
    }

    @Test
    fun `allergies and regular medication are always relevant, drafts are not`() {
        val entries = listOf(
            entry(1, TwinEntryKind.FACT, "GENERAL", type = "ALLERGY"),
            entry(2, TwinEntryKind.FACT, "HEART_CIRCULATION", type = "CURRENT_MEDICATION"),
            entry(3, TwinEntryKind.FACT, "TEETH_MOUTH", type = "DIAGNOSIS"),
            entry(4, TwinEntryKind.DRAFT_FACT, "GENERAL", type = "ALLERGY"),
        )

        assertEquals(listOf("fact-1", "fact-2"), PatientTwinRules.alwaysRelevant(entries).map { it.key })
    }

    @Test
    fun `a planned visit belongs to the region its doctor documented most`() {
        val facts = listOf(
            entry(1, TwinEntryKind.FACT, "TEETH_MOUTH", doctorId = 7),
            entry(2, TwinEntryKind.FACT, "TEETH_MOUTH", doctorId = 7),
            entry(3, TwinEntryKind.FACT, "GENERAL", doctorId = 7),
            entry(4, TwinEntryKind.FACT, "HEART_CIRCULATION", doctorId = 8),
        )

        assertEquals("TEETH_MOUTH", PatientTwinRules.regionOfDoctor(7, facts))
        assertEquals("HEART_CIRCULATION", PatientTwinRules.regionOfDoctor(8, facts))
        assertEquals("GENERAL", PatientTwinRules.regionOfDoctor(9, facts))
    }

    @Test
    fun `the figure follows the gender on the patient's record, in any letter case`() {
        assertEquals(TwinFigure.FEMALE, PatientTwinRules.figureOf("Female"))
        assertEquals(TwinFigure.FEMALE, PatientTwinRules.figureOf(" f "))
        assertEquals(TwinFigure.MALE, PatientTwinRules.figureOf("male"))
        assertEquals(null, PatientTwinRules.figureOf("Other"))
        assertEquals(null, PatientTwinRules.figureOf(null))
    }
}
