package com.phoneuse.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Who keeps the process awake. The user's own "백그라운드 실행" switch must outlive every task: a run ending gives
 * back the run's reason only, and the switch's reason still holds the service up.
 */
class KeepAliveReasonsTest {

    @Test fun nothingNeedsItUntilSomethingDoes() {
        val held = KeepAliveReasons()
        assertFalse(held.needed())
        held.add(KeepAlive.SETTING_REASON)
        assertTrue(held.needed())
        assertTrue(held.holds(KeepAlive.SETTING_REASON))
    }

    @Test fun aTaskEndingDoesNotStopItWhileTheSwitchIsOn() {
        val held = KeepAliveReasons()
        held.add(KeepAlive.SETTING_REASON)
        held.add("run")
        // The run gives its reason back and the service is still wanted: the switch's reason holds it.
        assertTrue(held.remove("run"))
        assertTrue(held.needed())
        assertFalse(held.holds("run"))
        assertTrue(held.holds(KeepAlive.SETTING_REASON))
    }

    @Test fun theSwitchGoingOffLeavesItToTheTask() {
        val held = KeepAliveReasons()
        held.add(KeepAlive.SETTING_REASON)
        held.add("run")
        assertTrue(held.remove(KeepAlive.SETTING_REASON))
        assertTrue(held.needed())
        assertFalse(held.holds(KeepAlive.SETTING_REASON))
        // …and the last reason going lets it go.
        assertFalse(held.remove("run"))
        assertFalse(held.needed())
    }

    @Test fun droppingAReasonNobodyHeldChangesNothing() {
        val held = KeepAliveReasons()
        assertFalse(held.remove("run"))
        held.add(KeepAlive.SETTING_REASON)
        assertTrue(held.remove("run"))
    }

    @Test fun askingTwiceForOneReasonIsOneReason() {
        val held = KeepAliveReasons()
        held.add("run")
        held.add("run")
        assertFalse(held.remove("run"))
        assertFalse(held.needed())
    }
}
