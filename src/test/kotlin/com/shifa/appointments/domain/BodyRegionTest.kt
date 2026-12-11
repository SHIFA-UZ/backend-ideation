package com.shifa.appointments.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BodyRegionTest {
    @Test
    fun `a region is read whatever the case or separator`() {
        assertEquals(BodyRegion.HEART_CIRCULATION, BodyRegion.parse("heart_circulation"))
        assertEquals(BodyRegion.TEETH_MOUTH, BodyRegion.parse(" Teeth mouth "))
        assertEquals(BodyRegion.BONES_JOINTS, BodyRegion.parse("bones-joints"))
    }

    @Test
    fun `an unknown or missing region is none`() {
        assertNull(BodyRegion.parse("TAIL"))
        assertNull(BodyRegion.parse(""))
        assertNull(BodyRegion.parse(null))
    }

    @Test
    fun `only fdi tooth numbers are kept`() {
        assertEquals(46, BodyRegion.fdiTooth(46))
        assertEquals(11, BodyRegion.fdiTooth(11))
        assertEquals(85, BodyRegion.fdiTooth(85))
        assertNull(BodyRegion.fdiTooth(49))
        assertNull(BodyRegion.fdiTooth(10))
        assertNull(BodyRegion.fdiTooth(56))
        assertNull(BodyRegion.fdiTooth(6))
        assertNull(BodyRegion.fdiTooth(null))
    }

    @Test
    fun `every place but general belongs to one view and its name fits the column`() {
        assertNull(BodyRegion.GENERAL.view)
        assertTrue(BodyRegion.entries.filter { it != BodyRegion.GENERAL }.all { it.view != null })
        assertTrue(BodyRegion.entries.all { it.name.length <= 32 })
        assertEquals(BodyView.SKELETON, BodyRegion.TEETH_MOUTH.view)
        assertEquals(BodyView.MUSCLES, BodyRegion.parse("muscles upper arm")?.view)
        assertEquals(BodyView.ORGANS, BodyRegion.parse("breast")?.view)
    }

    @Test
    fun `the names of the first twin are kept`() {
        val first = listOf(
            "GENERAL", "BRAIN_NERVES", "EYES", "EARS_NOSE_THROAT", "TEETH_MOUTH", "HEART_CIRCULATION", "LUNGS", "LIVER",
            "DIGESTIVE", "KIDNEYS_URINARY", "SPINE", "BONES_JOINTS", "MUSCLES", "SKIN", "ENDOCRINE", "REPRODUCTIVE",
        )

        assertTrue(BodyRegion.entries.map { it.name }.containsAll(first))
    }

    @Test
    fun `a view lists its places for the prompt`() {
        assertEquals("SKIN, SKIN_HEAD_NECK, SKIN_ARMS, SKIN_TRUNK, SKIN_LEGS", BodyRegion.namesOf(BodyView.SKIN))
        assertTrue(BodyRegion.namesOf(BodyView.SKELETON).contains("TEETH_MOUTH"))
    }

    @Test
    fun `a side is read only when it is one of ours`() {
        assertEquals(BodySide.LEFT, BodySide.parse(" left "))
        assertEquals(BodySide.BOTH, BodySide.parse("BOTH"))
        assertNull(BodySide.parse("null"))
        assertNull(BodySide.parse(null))
    }
}
