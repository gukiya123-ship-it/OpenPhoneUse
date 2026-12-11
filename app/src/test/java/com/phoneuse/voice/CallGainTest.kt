package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The take's lift: a quiet sentence is brought up to a level recognition works with, and the room is left alone. */
class CallGainTest {
    @Test
    fun `a quiet take is lifted towards the target`() {
        assertEquals(6.0, CallGain.target(500.0), 0.001) // 3000/500, at the cap
        assertEquals(3.0, CallGain.target(1_000.0), 0.001)
        assertEquals(1.5, CallGain.target(2_000.0), 0.001)
    }

    @Test
    fun `a loud take and a silent room are not changed`() {
        assertEquals(1.0, CallGain.target(3_000.0), 0.0)
        assertEquals(1.0, CallGain.target(9_000.0), 0.0)
        assertEquals(1.0, CallGain.target(30.0), 0.0) // the noise floor: lifting it would only lift noise
    }

    @Test
    fun `the gain rises faster than it falls so it does not pump`() {
        val up = CallGain.next(1.0, 4.0)
        val down = CallGain.next(4.0, 1.0)
        assertTrue(up > 1.0)
        assertTrue(down < 4.0)
        assertTrue(4.0 - down < up - 1.0)
    }

    @Test
    fun `it settles at the target it is given`() {
        var gain = 1.0
        repeat(200) { gain = CallGain.next(gain, 3.0) }
        assertEquals(3.0, gain, 0.01)
    }
}
