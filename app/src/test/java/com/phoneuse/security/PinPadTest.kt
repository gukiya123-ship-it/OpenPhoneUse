package com.phoneuse.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinPadTest {
    @Test
    fun digitKeysAreRead() {
        assertEquals(1, PinPad.digit("1"))
        assertEquals(0, PinPad.digit("0"))
        assertEquals(7, PinPad.digit(null, "7"))
        // Some keypads name the key rather than showing the number alone.
        assertEquals(3, PinPad.digit("3번"))
        assertEquals(9, PinPad.digit("9키"))
    }

    @Test
    fun otherKeysAreNeverDigits() {
        for (label in listOf("PIN", "비밀번호", "지우기", "Delete", "Emergency", "긴급 전화", "PIN 4자리", "10", "1 2", "자리", "", "  ")) {
            assertNull(label, PinPad.digit(label))
        }
    }

    @Test
    fun plansThePressesInOrder() {
        assertEquals(listOf(0, 4, 8, 2, 1), PinPad.plan("04821"))
        assertEquals(emptyList<Int>(), PinPad.plan(""))
    }
}
