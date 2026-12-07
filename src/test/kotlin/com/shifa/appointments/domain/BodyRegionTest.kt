package com.shifa.appointments.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
}
