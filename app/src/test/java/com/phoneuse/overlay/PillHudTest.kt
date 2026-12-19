package com.phoneuse.overlay

import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.81: the draggable pill HUD (Skydive/DroidDive's floating pill). Shown for a call and for a plain task
 * alike, carrying the current state and the one-tap controls: microphone, interrupt / steer, stop the task, end
 * the call. The model is pure so every combination is checked here; the wiring is pinned from the sources.
 */
class PillHudTest {
    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    // ---- What the pill says ----

    @Test fun aListeningLiveCallShowsItsStateAndTheHeardWords() {
        val call = CallState(phase = CallPhase.LISTENING, heard = "쿠팡 열어줘", live = true)
        val m = pillModel(call, runnerRunning = false, steps = emptyList(), paused = false, currentTask = "")
        assertNotNull(m)
        m!!
        assertEquals(PillMode.CALL, m.mode)
        assertTrue("listening label", m.status.contains("Listening") || m.status.contains("듣는 중"))
        assertTrue("live badge", m.status.contains("Live") || m.status.contains("실시간"))
        assertEquals("쿠팡 열어줘", m.detail)
        assertTrue(m.listening)
        assertFalse(m.speaking)
        assertTrue(m.showInterrupt)
        assertTrue(m.showEndCall)
        assertFalse(m.showStopTask)
        assertFalse(m.showSteer)
    }

    @Test fun aSpeakingCallShowsTheReplyAndTheInterruptButtonIsThere() {
        val call = CallState(phase = CallPhase.SPEAKING, reply = "열었어요", live = true)
        val m = pillModel(call, runnerRunning = true, steps = listOf("탭: 쿠팡"), paused = false, currentTask = "")!!
        assertEquals(PillMode.CALL, m.mode)
        assertEquals("열었어요", m.detail)
        assertTrue(m.speaking)
        assertTrue(m.showInterrupt)
        // A task running during the call gets its own stop button beside interrupt and end.
        assertTrue(m.showStopTask)
        assertTrue(m.taskRunning)
    }

    @Test fun aMutedCallSaysSoAndATaskOnlyPillHasStopAndSteer() {
        val muted = pillModel(CallState(phase = CallPhase.LISTENING, muted = true), false, emptyList(), false, "")!!
        assertTrue(muted.muted)
        assertTrue(muted.status.contains("Muted") || muted.status.contains("음소거"))
        assertFalse(muted.listening)

        // No call, a plain task working: the pill shows the action now and the stop / steer / mic buttons.
        val task = pillModel(
            CallState(), runnerRunning = true, steps = listOf("열기: 카카오톡", "탭: 검색"), paused = false,
            currentTask = "카카오톡으로 보내줘",
        )!!
        assertEquals(PillMode.TASK, task.mode)
        assertEquals("탭: 검색", task.detail)
        assertTrue(task.showStopTask)
        assertTrue(task.showSteer)
        assertTrue(task.showMic)
        assertFalse(task.showInterrupt)
        assertFalse(task.showEndCall)
        assertFalse(task.live)
    }

    @Test fun aPausedTaskFallsBackToTheTaskLineAndThePillDisappearsWhenNothingRuns() {
        val paused = pillModel(CallState(), true, emptyList(), paused = true, currentTask = "택배 조회")!!
        assertEquals("택배 조회", paused.detail)
        assertTrue(paused.paused)
        assertTrue(paused.status.contains("Paused") || paused.status.contains("일시정지"))
        // Nothing active (an error after a call, or no call and no task): no pill.
        assertNull(pillModel(CallState(), false, emptyList(), false, ""))
        assertNull(pillModel(CallState(phase = CallPhase.ERROR, error = "x"), false, emptyList(), false, ""))
        assertNull(pillModel(CallState(phase = CallPhase.IDLE), false, listOf("old"), false, "old"))
    }

    @Test fun draggingKeepsThePillInsideTheUsableScreen() {
        // 1080x2400 screen with a 80px status bar and 90px navigation bar, a 340x56 pill.
        assertEquals(40 to 100, clampPillPosition(40, 100, 340, 56, 0, 80, 1080, 2310))
        assertEquals(0 to 80, clampPillPosition(-500, -500, 340, 56, 0, 80, 1080, 2310))
        assertEquals(740 to 2254, clampPillPosition(5000, 5000, 340, 56, 0, 80, 1080, 2310))
        // A pill wider than the area stays at the left edge instead of jumping to a negative coordinate.
        assertEquals(0 to 80, clampPillPosition(50, 80, 1200, 56, 0, 80, 1080, 2310))
    }

    // ---- The wiring ----

    @Test fun thePillIsDraggableAndHasTheCallAndTaskControls() {
        val hud = file("src/main/java/com/phoneuse/overlay/PillHud.kt")
        assertTrue(hud.contains("detectDragGestures"))
        assertTrue(hud.contains("onDrag = { change, drag -> change.consume(); onDrag(drag.x, drag.y) }"))
        assertTrue(hud.contains("fun drag("))
        assertTrue(hud.contains("clampPillPosition("))
        assertTrue(hud.contains("updateViewLayout"))
        // The four controls: mic, interrupt (답변 끊기), stop task (작업 중단), end call (통화 끄기), and steer.
        for (label in listOf("데이지에게 말하기", "통화 음소거", "통화 마이크 켜기", "답변 끊기", "작업 중단", "통화 끄기", "끼어들기")) {
            assertTrue("missing button label: $label", hud.contains("\"$label\""))
        }
        assertTrue(hud.contains("CallSession.toggleMute()"))
        assertTrue(hud.contains("CallSession.stopSpeaking()"))
        assertTrue(hud.contains("AppGraph.runner.stop()"))
        assertTrue(hud.contains("CallSession.stop()"))
        // The mic on a task starts the voice line: the live session when a real-time key exists, on-device speech
        // recognition driving the current model otherwise (both live behind CallService.launch → CallSession.run).
        assertTrue(hud.contains("CallService.launch("))
        // 끼어들기 opens the order sheet that steers the run.
        assertTrue(hud.contains("BubbleAskActivity::class.java"))
        // Hosted on the accessibility overlay, else the system overlay layer; and never in a screenshot.
        assertTrue(hud.contains("WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY"))
        assertTrue(hud.contains("WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY"))
        assertTrue(hud.contains("Settings.canDrawOverlays"))
        assertTrue(hud.contains("suspend fun <T> hiddenForCapture("))
        assertTrue(hud.contains("title = \"Daisy HUD\""))
        // The position is remembered between calls and tasks.
        assertTrue(hud.contains("putInt(KEY_X, p.x)"))
    }

    @Test
    fun thePillIsStartedAtAppLaunchAndHiddenFromEveryCaptureRoute() {
        assertTrue(file("src/main/java/com/phoneuse/PhoneUseApp.kt").contains("PillHud.init(this)"))
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        assertTrue(controller.contains("com.phoneuse.overlay.PillHud.hiddenForCapture"))
        // The model watches call, running, steps, paused and the task line — the same sources the app itself uses.
        val hud = file("src/main/java/com/phoneuse/overlay/PillHud.kt")
        assertTrue(hud.contains("CallSession.state"))
        assertTrue(hud.contains("runner.running"))
        assertTrue(hud.contains("runner.liveSteps"))
        assertTrue(hud.contains("runner.paused"))
        assertTrue(hud.contains("runner.currentTask"))
    }
}
