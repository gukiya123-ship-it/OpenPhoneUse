package com.phoneuse.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The volume-key chord asks the accessibility service for every key event, which costs a little on every keystroke
 * of the phone. v0.0.57 keeps that flag off until the user turns the chord on, so this checks the flag is only ever
 * added and removed, never anything else.
 */
class KeyFilterTest {
    @Test
    fun turningTheChordOnAsksForKeyEvents() {
        val flags = KeyFilter.with(0, on = true)
        assertTrue(KeyFilter.enabled(flags))
        assertEquals(KeyFilter.FLAG, flags)
    }

    @Test
    fun turningItOffLeavesTheOtherFlagsAsTheyWere() {
        val others = 0x00000091 // made-up flags that do not include the key filter's bit
        val on = KeyFilter.with(others, on = true)
        assertEquals(others or KeyFilter.FLAG, on)
        assertEquals(others, KeyFilter.with(on, on = false))
        assertFalse(KeyFilter.enabled(KeyFilter.with(on, on = false)))
    }

    @Test
    fun aSettingThatIsOffIsLeftAlone() {
        assertEquals(0, KeyFilter.with(0, on = false))
        assertFalse(KeyFilter.enabled(0))
    }
}
