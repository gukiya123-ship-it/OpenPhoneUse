package com.phoneuse.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.63, the owner: "패치했는데도 왜 잠금화면 걸려? 화면 껐다 켜면 그렇게 걸려." The rules that decide whether the
 * display coming back comes back to Daisy instead of the lock screen.
 */
class LockScreenFrontTest {

    @Test fun aScreenThatStillHadTheFocusWasTheOneUp() {
        assertTrue(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = true, leftByUser = false, finishing = false, sincePauseMs = 9_000,
            ),
        )
    }

    @Test fun theKeyguardStoppingTheScreenOnTheWayToADarkDisplayIsNotTheUserLeaving() {
        // The display going off stops the activity a moment before the broadcast: a fresh pause, no leave hint.
        assertTrue(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = false, leftByUser = false, finishing = false, sincePauseMs = 240,
            ),
        )
    }

    @Test fun aScreenTheUserLeftThemselvesDoesNotComeBack() {
        assertFalse(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = false, leftByUser = true, finishing = false, sincePauseMs = 90,
            ),
        )
    }

    @Test fun anAppThatWasBehindAnotherOneStaysBehind() {
        // The agent went into KakaoTalk ten seconds ago: the phone locking must not put Daisy over it, and unlocking
        // shows the app that was really in front.
        assertFalse(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = false, leftByUser = false, finishing = false, sincePauseMs = 10_000,
            ),
        )
    }

    @Test fun aScreenThatIsGoingAwayAnywayIsNotBroughtBack() {
        assertFalse(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = true, leftByUser = false, finishing = true, sincePauseMs = 100,
            ),
        )
    }

    @Test fun aPauseWithNoTimeBehindItIsNotAnOff() {
        // The activity was never paused (or the clock has not moved): nothing to decide from, so it is not "up".
        assertFalse(
            LockScreenFront.wasUpWhenDisplayWentOff(
                hadFocus = false, leftByUser = false, finishing = false, sincePauseMs = -5,
            ),
        )
    }

    @Test fun aCallComesBackToItsOwnScreenEvenWhenItWasBehind() {
        assertTrue(LockScreenFront.comesBackToDaisy(wasUp = false, callActive = true))
        assertTrue(LockScreenFront.comesBackToDaisy(wasUp = true, callActive = false))
        assertFalse(LockScreenFront.comesBackToDaisy(wasUp = false, callActive = false))
    }

    @Test fun onlyALockedPhoneIsAskedForItsScreen() {
        assertTrue(LockScreenFront.reclaimsScreen(comesBackToDaisy = true, keyguardLocked = true))
        // An unlocked phone has nothing in the way; asking would only pull the app forward for nothing.
        assertFalse(LockScreenFront.reclaimsScreen(comesBackToDaisy = true, keyguardLocked = false))
        assertFalse(LockScreenFront.reclaimsScreen(comesBackToDaisy = false, keyguardLocked = true))
    }
}
