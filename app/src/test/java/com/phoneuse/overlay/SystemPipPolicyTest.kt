package com.phoneuse.overlay

import com.phoneuse.service.ControlsWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.85: the system-overlay mini PIP ("백그라운드 화면인데 왜 데이지 앱에서만 보여?") — it shows above any app while
 * Daisy is not in front, the in-app mini card / split pane draws it inside Daisy, and the [화면] toggle shows it even
 * before an app sits on the background screen ("백그라운드 화면 대기 중").
 */
class SystemPipPolicyTest {
    @Test fun overlayShowsOverOtherAppsOnlyWhileDaisyIsNotInFront() {
        // Wanted by the [화면] toggle: shown outside Daisy, hidden inside (the in-app card draws instead).
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = true, backgroundShows = false, pcFresh = false))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = true, wanted = true, backgroundShows = false, pcFresh = false))
        // Not wanted, but a background screen / fresh PC screenshot is there: it follows outside Daisy too.
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = true, pcFresh = false))
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = true))
        // Nothing at all: no window.
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = false))
    }

    @Test fun inAppShowsForTheToggleOrAnyLivePicture() {
        assertTrue(SystemPipPolicy.inAppVisible(wanted = true, backgroundShows = false, pcFresh = false))
        assertTrue(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = true, pcFresh = false))
        assertTrue(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = true))
        assertFalse(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = false))
    }

    /**
     * v0.0.85 fix ("데이지 앱에서는 백그라운드 화면 못끄는데?"): a manual close (dismissed) hides the preview inside
     * Daisy and above other apps at once, even while a background screen or a fresh PC frame exists.
     */
    @Test fun aManualCloseHidesItEvenWhenABackgroundScreenExists() {
        assertFalse(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = true, pcFresh = true, dismissed = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = true, pcFresh = true, dismissed = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = true, backgroundShows = false, pcFresh = false, dismissed = true))
        // Turning [화면] on (wanted, not dismissed) shows it again at once.
        assertTrue(SystemPipPolicy.inAppVisible(wanted = true, backgroundShows = true, pcFresh = false, dismissed = false))
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = true, backgroundShows = false, pcFresh = false, dismissed = false))
        // A new task clears the close: the background preview returns on its own.
        assertTrue(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = true, pcFresh = false, dismissed = false))
    }

    /**
     * v0.0.87 steering ("폰조작 필요한 작업들은 전부 백그라운드 화면에서 볼 수 있게"): a phone-operation run's live task frame
     * (accessibility fallback) opens the PIP by itself, and a manual close still hides it.
     */
    @Test fun aLiveTaskScreenShowsThePipByItselfUnlessClosed() {
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = true, wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertTrue(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = false, dismissed = true, taskShows = true))
        assertFalse(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = false, dismissed = true, taskShows = true))
    }

    @Test fun theSameToggleStateIsReadFromOneRule() {
        val pip = java.io.File("src/main/java/com/phoneuse/overlay/SystemPip.kt").let { f ->
            if (f.isFile) f else java.io.File("app/src/main/java/com/phoneuse/overlay/SystemPip.kt")
        }.readText()
        assertTrue(pip.contains("fun isVisibleNow(): Boolean = !_dismissed.value && (_wanted.value || backgroundShows(inputs) || inputs.pcFresh || taskShows(inputs))"))
        assertTrue(pip.contains("fun turnOn(context: Context) = setWanted(context, true)"))
        assertTrue(pip.contains("fun turnOff(context: Context) = setWanted(context, false)"))
        assertTrue(pip.contains("val dismissed: StateFlow<Boolean>"))
        // setWanted(false) sets dismissed, setWanted(true) clears it.
        assertTrue(pip.contains("val dismissed = !on"))
        assertTrue(pip.contains("putBoolean(KEY_DISMISSED, dismissed)"))
        // A new run clears the manual close.
        assertTrue(pip.contains("if (v && !prevRunning && _dismissed.value)"))
    }

    @Test fun windowSizeKeepsTheFrameAspect() {
        val (w, h) = SystemPipPolicy.windowSize(widthDp = 200f, density = 2f, aspect = 720f / 1600f)
        assertEquals(400, w)
        assertEquals((400 / (720f / 1600f)).toInt(), h)
        // A broken aspect falls back to the portrait background screen shape.
        val (w2, h2) = SystemPipPolicy.windowSize(100f, 1f, 0f)
        assertEquals(100, w2)
        assertTrue(h2 > w2)
    }

    @Test fun waitingLineIsKorean() {
        assertEquals("백그라운드 화면 대기 중", SystemPipPolicy.waitingText())
    }

    @Test fun controlsWaitMirrorsJoyride() {
        // v0.0.85 (Joyride ControlsWait): a transient accessibility disconnect waits up to 5 s, then gives up.
        val wait = ControlsWait()
        assertEquals(ControlsWait.Result.IDLE, wait.advance(now = 1_000, connected = false, enabled = true))
        wait.begin(now = 1_000)
        assertEquals(5_000L, wait.deadline - 1_000L)
        assertEquals(ControlsWait.Result.WAIT, wait.advance(now = 1_200, connected = false, enabled = true))
        assertEquals(ControlsWait.Result.READY, wait.advance(now = 1_500, connected = true, enabled = true))
        // Ended: the deadline is cleared.
        assertEquals(ControlsWait.Result.IDLE, wait.advance(now = 1_600, connected = false, enabled = true))
        // Switched off in Settings: no waiting at all.
        wait.begin(now = 2_000)
        assertEquals(ControlsWait.Result.ENABLE, wait.advance(now = 2_100, connected = false, enabled = false))
        // Never connected within 5 s: timeout.
        wait.begin(now = 3_000)
        assertEquals(ControlsWait.Result.WAIT, wait.advance(now = 7_999, connected = false, enabled = true))
        assertEquals(ControlsWait.Result.TIMEOUT, wait.advance(now = 8_000, connected = false, enabled = true))
    }
}
