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

    private fun fact(id: Long, daysAgo: Long, title: String, type: String = "CURRENT_MEDICATION") =
        entry(id, TwinEntryKind.FACT, "HEART_CIRCULATION", now.minus(Duration.ofDays(daysAgo)), type, 1, title)

    private fun taken(vararg facts: TwinEntry) =
        PatientTwinRules.alwaysRelevant(PatientTwinRules.endMedicines(facts.toList())).map { it.title }

    @Test
    fun `a regular medicine that a later fact stopped, replaced or gave anew is no longer always relevant`() {
        val oldDose = fact(1, 900, "Lizinopril 10 mg, kuniga 1 mahal")
        val newDose = fact(2, 100, "Lizinopril 20 mg, kuniga 1 mahal")
        val stop = fact(3, 8, "Lizinopril yo'tal sababli to'xtatildi", type = "THERAPY")
        val losartan = fact(4, 8, "Lozartan 50 mg, kuniga 1 mahal")
        val statin = fact(5, 400, "Atorvastatin 40 mg, kechqurun")

        val ended = PatientTwinRules.endMedicines(listOf(losartan, stop, newDose, statin, oldDose))

        assertEquals(listOf("Lozartan 50 mg, kuniga 1 mahal", "Atorvastatin 40 mg, kechqurun"), PatientTwinRules.alwaysRelevant(ended).map { it.title })
        assertEquals(newDose.at, ended.first { it.key == oldDose.key }.endedAt)
        assertEquals(stop.at, ended.first { it.key == newDose.key }.endedAt)
        assertEquals(5, ended.size)

        assertEquals(
            listOf("Лозартан 50 мг вместо лизиноприла"),
            taken(fact(6, 300, "Лизиноприл 10 мг постоянно"), fact(7, 20, "Лозартан 50 мг вместо лизиноприла")),
        )
        assertEquals(
            listOf("Losartan 50 mg daily in place of lisinopril"),
            taken(fact(8, 300, "Lisinopril 10 mg daily"), fact(9, 20, "Losartan 50 mg daily in place of lisinopril")),
        )
    }

    @Test
    fun `what the words do not end stays taken`() {
        // A stop of another medicine, an older stop, a short course of the same medicine, an unknown wording.
        assertEquals(
            listOf("Metformin 1000 mg, kuniga 2 mahal"),
            taken(
                fact(1, 300, "Metformin 1000 mg, kuniga 2 mahal"),
                fact(2, 20, "Lizinopril to'xtatildi", type = "THERAPY"),
                fact(3, 500, "Metformin to'xtatildi", type = "THERAPY"),
                fact(4, 10, "Metformin dozasi muhokama qilindi", type = "THERAPY"),
            ),
        )
        // A stop that is denied, conditional or for a time, and a stop of the other medicine in the same sentence.
        assertEquals(
            listOf("Lizinopril 10 mg", "Lozartan 50 mg"),
            taken(
                fact(11, 300, "Lizinopril 10 mg"),
                fact(12, 300, "Lozartan 50 mg"),
                fact(13, 20, "Lizinoprilni to'xtatmaslik", type = "THERAPY"),
                fact(14, 19, "Lizinopril 5 kunga to'xtatildi", type = "THERAPY"),
                fact(15, 18, "Amlodipin to'xtatildi, lozartan davom ettiriladi", type = "THERAPY"),
            ),
        )
        // A medicine confirmed again after the stop is taken again.
        val again = fact(5, 300, "Bisoprolol 5 mg, ertalab").copy(
            confirmedBy = listOf(
                TwinConfirmation(1, null, now.minus(Duration.ofDays(300)), 50),
                TwinConfirmation(1, null, now.minus(Duration.ofDays(5)), 51),
            ),
        )
        assertEquals(listOf("Bisoprolol 5 mg, ertalab"), taken(again, fact(6, 30, "Bisoprolol to'xtatildi", type = "THERAPY")))
        // An entry that lists several medicines is not ended by a fact about one of them.
        val several = "Bisoprolol 5 mg, atorvastatin 20 mg"
        assertEquals(listOf(several, "Atorvastatin 40 mg"), taken(fact(7, 300, several), fact(8, 30, "Atorvastatin 40 mg")))
        // An allergy is never ended.
        assertEquals(listOf("Penitsillin"), taken(allergy(9, 1, 300, "Penitsillin"), fact(10, 3, "Penitsillin to'xtatildi", type = "THERAPY")))
    }
}
