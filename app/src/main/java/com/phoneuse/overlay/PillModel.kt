package com.phoneuse.overlay

import com.phoneuse.i18n.tr
import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallState

/** What the floating pill HUD is for right now (v0.0.81). */
enum class PillMode { CALL, TASK }

/**
 * The floating pill HUD's one-line model (v0.0.81, the owner: "완전히 스카이다이브랑 똑같이", "화면보고 실시간으로
 * 움직이는 스카이다이브처럼").
 *
 * It replaces nothing: both a voice call and a plain task (typed request, CheaperInference / OpenLux / GPT Plus)
 * keep their own screens and states. The pill only carries what changes at a glance — what Daisy is doing right
 * now, whether it is speaking or listening, and the buttons that must be one tap away: the microphone (mute on a
 * call; start voice steering on a task — the live session when a real-time key exists, on-device speech
 * recognition otherwise), interrupt / steer, stop the task or the reply, end the call.
 */
data class PillModel(
    val mode: PillMode,
    /** Short state line: 듣는 중 · 실시간 / 말하는 중 / 생각 중 / 음소거됨 / 작업 중 / 일시정지. */
    val status: String,
    /** The words heard or spoken, or the action the task is doing now. */
    val detail: String,
    val speaking: Boolean = false,
    val muted: Boolean = false,
    val live: Boolean = false,
    val listening: Boolean = false,
    val taskRunning: Boolean = false,
    val paused: Boolean = false,
) {
    val showInterrupt: Boolean get() = mode == PillMode.CALL
    val showEndCall: Boolean get() = mode == PillMode.CALL
    val showStopTask: Boolean get() = taskRunning
    val showSteer: Boolean get() = mode == PillMode.TASK
    val showMic: Boolean get() = true
}

/**
 * Decides whether the pill shows and what it says: a call first (it has the stricter buttons), else a running
 * task, else nothing. Pure, so every combination is checked in a unit test.
 */
fun pillModel(
    call: CallState,
    runnerRunning: Boolean,
    steps: List<String>,
    paused: Boolean,
    currentTask: String,
): PillModel? {
    if (call.active) {
        val status = when {
            call.muted -> tr("Muted", "음소거됨")
            call.phase == CallPhase.THINKING -> tr("Thinking", "생각 중")
            call.phase == CallPhase.SPEAKING -> tr("Speaking", "말하는 중")
            call.phase == CallPhase.STARTING -> tr("Starting", "여는 중")
            else -> tr("Listening", "듣는 중")
        } + if (call.live) tr(" · Live", " · 실시간") else ""
        val words = (if (call.phase == CallPhase.SPEAKING) call.reply else call.heard).trim().replace('\n', ' ')
        return PillModel(
            mode = PillMode.CALL,
            status = status,
            detail = words,
            speaking = call.phase == CallPhase.SPEAKING,
            muted = call.muted,
            live = call.live,
            listening = call.phase == CallPhase.LISTENING && !call.muted,
            taskRunning = runnerRunning,
        )
    }
    if (runnerRunning) {
        val last = steps.lastOrNull()?.trim()?.replace('\n', ' ').orEmpty().takeIf { it.isNotEmpty() }
            ?: currentTask.trim().replace('\n', ' ').takeIf { it.isNotEmpty() }
            ?: tr("Working on the phone", "폰을 조작하는 중")
        return PillModel(
            mode = PillMode.TASK,
            status = if (paused) tr("Paused", "일시정지") else tr("Working · tap mic to speak", "작업 중 · 마이크로 말하기"),
            detail = last,
            taskRunning = true,
            paused = paused,
        )
    }
    return null
}

/**
 * A drag's new window position, kept inside the usable screen area: the pill never leaves the screen or hides
 * under the status bar / navigation bar. Pure, for the unit test.
 */
fun clampPillPosition(x: Int, y: Int, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): Pair<Int, Int> {
    val maxX = (right - width).coerceAtLeast(left)
    val maxY = (bottom - height).coerceAtLeast(top)
    return x.coerceIn(left, maxX) to y.coerceIn(top, maxY)
}
