package com.phoneuse.voice

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rule that decides whether the microphone may be opened. It is time-based on purpose: whatever a system
 * recording list says, the microphone comes back by itself, which is what a wake word needs to survive a phone
 * that keeps system entries listed.
 */
class MicGateTest {

    @Test fun ourOwnSessionIsAlwaysAllowed() {
        assertTrue(MicGate.free(AudioManager.MODE_IN_CALL, listening = true, blockedUntil = Long.MAX_VALUE, now = 0))
    }

    @Test fun aCallHoldsTheMicrophone() {
        assertFalse(MicGate.free(AudioManager.MODE_IN_CALL, listening = false, blockedUntil = 0, now = 1_000))
        assertFalse(MicGate.free(AudioManager.MODE_IN_COMMUNICATION, listening = false, blockedUntil = 0, now = 1_000))
    }

    @Test fun aRecordingAppCoolsDownAndIsThenRetried() {
        assertFalse(MicGate.free(AudioManager.MODE_NORMAL, listening = false, blockedUntil = 5_000, now = 4_999))
        assertTrue("the cool-down must end on its own", MicGate.free(AudioManager.MODE_NORMAL, listening = false, blockedUntil = 5_000, now = 5_000))
    }

    @Test fun anIdlePhoneIsFree() {
        assertTrue(MicGate.free(AudioManager.MODE_NORMAL, listening = false, blockedUntil = 0, now = 9))
        assertTrue(MicGate.free(null, listening = false, blockedUntil = 0, now = 9))
    }
}
