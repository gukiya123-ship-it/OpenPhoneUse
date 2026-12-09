package com.phoneuse.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternLockTest {
    @Test
    fun fourToNineDistinctDots() {
        for (ok in listOf("0123", "0187", "012345678", "8402", "2468")) {
            assertTrue(ok, PatternLock.valid(ok))
        }
        for (bad in listOf("", "012", "0123456789", "0012", "0121", "0129", "01a3", "-123", "１２３４")) {
            assertFalse(bad, PatternLock.valid(bad))
        }
    }

    @Test
    fun pointsAreReadInDrawingOrder() {
        assertEquals(listOf(0, 4, 8, 2), PatternLock.parse("0482"))
        assertNull(PatternLock.parse("048"))
        assertEquals("0482", PatternLock.of(listOf(0, 4, 8, 2)))
        assertNull(PatternLock.of(listOf(0, 0, 4, 8)))
        assertNull(PatternLock.of(listOf(0, 4, 9, 2)))
    }

    @Test
    fun oneBasedNumberingIsTheLockScreens() {
        // Android's lock screen counts the dots 1–9; the vault keeps 0–8.
        assertEquals("0485", PatternLock.fromOneBased("1596"))
        assertEquals("1596", PatternLock.toOneBased("0485"))
        assertEquals("0482", PatternLock.fromOneBased(PatternLock.toOneBased("0482").orEmpty()))
        assertNull(PatternLock.fromOneBased("1590"))
        assertNull(PatternLock.fromOneBased("15"))
        assertNull(PatternLock.fromOneBased("1599"))
    }

    @Test
    fun tappingAddsInOrderAndHalfwayRepeatsRestart() {
        var p = ""
        for (point in listOf(0, 4, 8, 2)) p = PatternLock.tap(p, point)
        assertEquals("0482", p)
        // A finger resting on the dot it just reached adds nothing.
        assertEquals("0482", PatternLock.tap(p, 2))
        // Touching an earlier dot starts the pattern over from it, as a lock screen does.
        assertEquals("4", PatternLock.tap(p, 4))
        // Off the grid is ignored.
        assertEquals("0482", PatternLock.tap(p, 9))
        assertEquals("0482", PatternLock.tap(p, -1))
        // A full pattern cannot grow past nine dots: only the resting last dot is ignored.
        assertEquals("012345678", PatternLock.tap("01234567", 8))
        assertEquals("012345678", PatternLock.tap("012345678", 8))
    }
}
