package com.phoneuse.security

import com.phoneuse.security.ScreenGate.Step
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.62, the owner's request: a conversation goes on while the phone is locked, so a chat or a voice turn must
 * never be the thing that stops and asks for an unlock. Only a step that operates another app — the app behind the
 * keyguard — may unlock, and only with 설정 › 잠금 자동 해제 on.
 */
class ScreenGateTest {

    @Test fun aChatOrVoiceTurnNeverWaitsForThePhoneToBeUnlocked() {
        assertFalse(ScreenGate.needsUnlock(Step.CONVERSATION, autoUnlock = true, locked = true))
        assertFalse(ScreenGate.needsUnlock(Step.CONVERSATION, autoUnlock = true, locked = false))
        assertFalse(ScreenGate.needsUnlock(Step.CONVERSATION, autoUnlock = false, locked = true))
    }

    @Test fun aStepThatOperatesAnotherAppUnlocksOnlyWhenTheUserAskedForIt() {
        assertTrue(ScreenGate.needsUnlock(Step.DEVICE, autoUnlock = true, locked = true))
        assertFalse(ScreenGate.needsUnlock(Step.DEVICE, autoUnlock = false, locked = true))
        assertFalse(ScreenGate.needsUnlock(Step.DEVICE, autoUnlock = true, locked = false))
    }
}
