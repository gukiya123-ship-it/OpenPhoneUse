package com.phoneuse.voice
import com.phoneuse.overlay.JoyOverlay

import android.content.Context
import com.phoneuse.agent.GlobalAction
import com.phoneuse.agent.GuidePlan
import com.phoneuse.agent.int
import com.phoneuse.agent.str
import com.phoneuse.app.AppGraph
import com.phoneuse.app.LiveDeviceController
import com.phoneuse.i18n.tr
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Runs the live call's fast tools on the phone (v0.0.68; v0.0.81 the whole single-session set), shared by both
 * real-time engines ([GeminiLiveCall] and [OpenAiRealtimeCall]).
 *
 * v0.0.81, the owner's "완전히 스카이다이브랑 똑같이": a multi-step job no longer has to be handed to the chat's
 * slower `run_phone_task` loop. The live model can do every step itself, one tool call after another, while it
 * keeps talking — tap a control or tap it by its words, long-press, drag or scroll by direction, type, press back,
 * home, recents, notifications or quick settings, open an app or a link, point, and draw or clear click-through ink.
 * `run_phone_task` stays for what the screen tools cannot do (chat knowledge, calendars, mail and connectors,
 * schedules, memories, the PC, deeper settings). A call whose live line is down still uses the app's own voice and
 * the chat — the text chat mode is untouched.
 */
internal class LiveDirect(
    private val context: Context,
    /** The size of the picture the model is looking at, so a point given in its pixels can be read as one. */
    private val frameSize: () -> Pair<Int, Int>?,
    /** `run_phone_task`: the chat's own brain for what the screen tools cannot do; null when the call cannot take it. */
    private val onToolTask: (suspend (String) -> String)? = null,
    /**
     * v0.0.91: the background virtual display is on (the normal state on this phone). Direct screen actions are
     * refused then — phone work goes through `run_phone_task` to the VirtualDisplay-only agent loop in the
     * background, so the user's own screen is never touched. Marks on the user's screen and steer/stop still work.
     */
    private val liveWindow: LiveWindow? = null,
    private val ownsCall: () -> Boolean = { false },
    private val backgroundOnly: () -> Boolean = { false },
) {
    private fun authorized() = liveWindow?.permits(
        JoyrideSession.window, ownsCall(), android.os.SystemClock.elapsedRealtime(),
    ) == true

    /** One function call the live model made: the one line it hears back. */
    suspend fun answer(name: String, args: JsonObject): String {
        if (liveWindow != null && !authorized()) return "Session ended"
        if (name == GeminiLiveCall.GeminiLiveProtocol.RUN_PHONE_TASK) {
            // A detached agent job could outlive the user's Stop or the session deadline.
            if (liveWindow != null) return "Use the live screen tools directly during screen sharing."
            val instruction = args.str("instruction")?.trim().orEmpty()
            val run = onToolTask
            return when {
                run == null -> tr("The phone cannot take tasks in this call.", "이 통화에서는 폰 작업을 실행할 수 없어요.")
                instruction.isBlank() -> tr("I did not catch what to do.", "무엇을 할지 못 들었어요.")
                else -> runCatching { run(instruction) }
                    .getOrElse { tr("The task could not run.", "작업을 실행하지 못했어요.") }
            }
        }
        if (name in LiveTools.SCREEN_ACTIONS && backgroundOnly()) {
            if (!authorized()) return tr(
                "Refused: the phone's background display is on, so the user's screen is never touched. Hand phone work " +
                    "to run_phone_task with the full instruction instead.",
                "거절: 지금은 폰의 백그라운드 가상화면이 켜져 있어 사용자 화면을 직접 누르지 않아요. 폰 작업은 run_phone_task로 시켜 주세요.",
            )
        }
        if (name !in LiveTools.DIRECT) return tr("This call cannot do that.", "이 통화에서는 그건 못 해요.")
        val frame = frameSize()
        val command = LiveTools.command(name, args, frame?.first, frame?.second)
            ?: return tr(
                "I did not catch that. Give a point on the 0-1000 screen scale, a direction, or the words.",
                "그 동작을 못 알아들었어요. 0~1000 기준 좌표나 방향, 글자를 다시 말해 주세요.",
            )
        val status = when (command) {
            is LiveCommand.Tap -> "탭"
            is LiveCommand.LongPress -> "길게 누르기"
            is LiveCommand.TapText -> "탭 · ${command.text.take(32)}"
            is LiveCommand.Type -> "입력 중"
            is LiveCommand.Swipe, is LiveCommand.Scroll -> "스크롤"
            is LiveCommand.OpenApp -> "앱 여는 중"
            is LiveCommand.OpenUrl -> "링크 여는 중"
            is LiveCommand.Point -> command.label
            else -> null
        }
        status?.let { JoyOverlay.caption(it) }
        return when (command) {
            is LiveCommand.Tap -> tapAt(command.x, command.y)
            is LiveCommand.LongPress -> longPressAt(command.x, command.y)
            is LiveCommand.TapText -> tapText(command.text, command.long)
            is LiveCommand.Swipe -> swipeTo(command)
            is LiveCommand.Scroll -> scroll(command.direction)
            is LiveCommand.Type -> typeText(command)
            LiveCommand.Back -> key(GlobalAction.BACK)
            is LiveCommand.PressKey -> key(
                when (command.key) {
                    "home" -> GlobalAction.HOME
                    "recents" -> GlobalAction.RECENTS
                    "notifications" -> GlobalAction.NOTIFICATIONS
                    else -> GlobalAction.QUICK_SETTINGS
                },
            )
            is LiveCommand.OpenApp -> openApp(command.query)
            is LiveCommand.OpenUrl -> openUrl(command.url)
            is LiveCommand.Steer -> steerTask(command.instruction)
            LiveCommand.StopTask -> {
                runCatching { AppGraph.runner.stop() }
                tr("Stopped the task.", "작업을 멈췄어요.")
            }
            is LiveCommand.Point -> pointAt(command)
            is LiveCommand.Draw -> drawMarks(command)
            LiveCommand.ClearMarks -> {
                JoyOverlay.clear()
                LiveDeviceController.clearGuide()
                tr("Cleared the marks on the screen.", "화면 표시를 지웠어요.")
            }
        }
    }

    // The accessibility controller already draws click-through targets for tap, hold, swipe and scroll.
    private suspend fun tapAt(x: Int, y: Int): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(x, size.first)
        val py = LivePoint.px(y, size.second)
        return if (act { LiveDeviceController.tap(px, py) }) {
            tr("Tapped ($px, $py).", "눌렀어요 (${px}, ${py}).")
        } else {
            tr("The tap did not go through.", "누르기가 안 먹었어요.")
        }
    }

    private suspend fun longPressAt(x: Int, y: Int): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(x, size.first)
        val py = LivePoint.px(y, size.second)
        return if (act { LiveDeviceController.longPress(px, py) }) {
            tr("Long-pressed ($px, $py).", "길게 눌렀어요 (${px}, ${py}).")
        } else {
            tr("The long press did not go through.", "길게 누르기가 안 먹었어요.")
        }
    }

    /** Finds a visible control by its words on the live screen and taps (or long-presses) its centre. */
    private suspend fun tapText(text: String, long: Boolean): String {
        val snap = runCatching { LiveDeviceController.snapshot() }.getOrNull()
            ?: return tr("I cannot read the screen yet.", "아직 화면을 못 읽어요.")
        val compressed = TreeCompressor.compress(snap)
        val want = squash(text)
        if (want.isEmpty()) return tr("Which words should I tap?", "어떤 글자를 누를까요?")
        fun wordsOf(index: Int, node: UiNode): String =
            listOfNotNull(compressed.fullLabels[index], node.text, node.contentDescription, node.hint).joinToString(" ")
        val hit = compressed.elements.entries
            .filter { (index, node) -> squash(wordsOf(index, node)).contains(want) }
            .map { it.value }
            .sortedWith(
                compareBy<UiNode>(
                    { squash(listOfNotNull(it.text, it.contentDescription, it.hint).joinToString(" ")) != want },
                    { !it.isActionable },
                    { (it.bounds.right - it.bounds.left).toLong() * (it.bounds.bottom - it.bounds.top) },
                ),
            )
            .firstOrNull()
            ?: return tr("I could not find \"$text\" on the screen.", "화면에서 \"$text\"을(를) 찾지 못했어요.")
        val b = hit.uncovered ?: hit.bounds
        val result = if (long) act { LiveDeviceController.longPress(b.centerX, b.centerY) }
        else act { LiveDeviceController.tap(b.centerX, b.centerY) }
        return if (result) {
            tr("Pressed \"$text\" at (${b.centerX}, ${b.centerY}).", "\"$text\"을(를) 눌렀어요 (${b.centerX}, ${b.centerY}).")
        } else {
            tr("The press on \"$text\" did not go through.", "\"$text\" 누르기가 안 먹었어요.")
        }
    }

    private fun squash(t: String) = t.lowercase().replace(Regex("\\s+"), "")

    private suspend fun swipeTo(command: LiveCommand.Swipe): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val x1 = LivePoint.px(command.x1, size.first)
        val y1 = LivePoint.px(command.y1, size.second)
        val x2 = LivePoint.px(command.x2, size.first)
        val y2 = LivePoint.px(command.y2, size.second)
        return if (act { LiveDeviceController.swipe(x1, y1, x2, y2, command.durationMs.toLong()) }) {
            tr("Swiped ($x1, $y1) to ($x2, $y2).", "밀었어요 ($x1, $y1) → ($x2, $y2).")
        } else {
            tr("The swipe did not go through.", "미는 게 안 먹었어요.")
        }
    }

    private suspend fun scroll(direction: String): String =
        if (act { LiveDeviceController.scroll(null, direction) }) {
            tr("Moved ${directionWord(direction)}.", "${directionWord(direction)} 했어요.")
        } else {
            tr("The screen did not move.", "화면이 움직이지 않았어요.")
        }

    private suspend fun key(action: GlobalAction): String {
        val word = when (action) {
            GlobalAction.BACK -> tr("Went back.", "뒤로 갔어요.")
            GlobalAction.HOME -> tr("Went home.", "홈으로 갔어요.")
            GlobalAction.RECENTS -> tr("Opened recents.", "최근 앱을 열었어요.")
            GlobalAction.NOTIFICATIONS -> tr("Pulled down notifications.", "알림창을 내렸어요.")
            GlobalAction.QUICK_SETTINGS -> tr("Opened quick settings.", "빠른 설정을 열었어요.")
        }
        return if (act { LiveDeviceController.globalAction(action) }) word
        else tr("That key did not go through.", "그 키가 안 먹었어요.")
    }

    private suspend fun openApp(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return tr("Which app should I open?", "어떤 앱을 열까요?")
        val apps = runCatching { LiveDeviceController.installedApps() }.getOrDefault(emptyList())
        val hit = apps.firstOrNull { it.packageName.equals(q, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.equals(q, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.contains(q, ignoreCase = true) }
            ?: apps.firstOrNull { it.packageName.contains(q, ignoreCase = true) && q.contains('.') }
            ?: return tr("I could not find an app named $q.", "$q 앱을 찾지 못했어요.")
        return if (act { LiveDeviceController.launchApp(hit.packageName, fresh = false) }) {
            tr("Opened ${hit.label}.", "${hit.label} 열었어요.")
        } else {
            tr("${hit.label} did not open.", "${hit.label}을(를) 열지 못했어요.")
        }
    }

    private suspend fun openUrl(url: String): String =
        if (act { LiveDeviceController.openUri(url) }) {
            tr("Opened the link.", "링크를 열었어요.")
        } else {
            tr("The link could not open.", "링크를 열지 못했어요.")
        }

    private suspend fun typeText(command: LiveCommand.Type): String {
        val snap = runCatching { LiveDeviceController.snapshot() }.getOrNull()
            ?: return tr("I cannot read the screen yet.", "아직 화면을 못 읽어요.")
        val field = LiveField.target(snap.roots)
            ?: return tr(
                "There is no field to type into. Tap the field first, then say the words.",
                "입력칸이 없어요. 먼저 입력칸을 누르고 다시 말해 주세요.",
            )
        if (!act { LiveDeviceController.setText(field, command.text) }) {
            return tr("Typing did not go through.", "입력이 안 됐어요.")
        }
        if (command.enter) act { LiveDeviceController.imeEnter(field) }
        return if (command.enter) tr("Typed it and pressed enter.", "입력하고 엔터 눌렀어요.") else tr("Typed it.", "입력했어요.")
    }

    private suspend fun steerTask(instruction: String): String {
        if (runCatching { AppGraph.runner.steer(instruction) }.getOrDefault(false)) {
            return tr("Told the running task.", "진행 중인 작업에 새 지시를 넣었어요.")
        }
        if (liveWindow != null) return "No background task to steer. Use the live screen tools."
        val started = runCatching { AppGraph.runner.steerOrSend(instruction) }.getOrDefault(false)
        return if (started) tr("Started that.", "그걸 새로 시작했어요.")
        else tr("The phone could not take it.", "폰이 지금 그걸 못 받아요.")
    }

    private suspend fun pointAt(command: LiveCommand.Point): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(command.x, size.first)
        val py = LivePoint.px(command.y, size.second)
        if (liveWindow != null && authorized()) {
            JoyOverlay.point(px, py, false)
            return "Pointed ($px, $py)"
        }
        val marks = listOf(
            com.phoneuse.overlay.GuideItem.point(px, py, command.label),
            com.phoneuse.overlay.GuideItem.ripple(px, py),
        )
        return if (act { LiveDeviceController.guide(marks) }) {
            tr("Pointed at it ($px, $py).", "화면에 짚어 줬어요 ($px, $py).")
        } else {
            tr("I could not point at the screen.", "화면에 짚지 못했어요.")
        }
    }

    private suspend fun drawMarks(command: LiveCommand.Draw): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val items = try {
            GuidePlan.live(
                size.first,
                size.second,
                buildJsonObject { put("marks", command.marks) },
                command.seconds,
            )
        } catch (e: IllegalArgumentException) {
            return tr("I did not catch that drawing (${e.message}).", "그리기를 못 알아들었어요 (${e.message}).")
        }
        return if (act { LiveDeviceController.guide(items, replace = true) }) {
            val what = GuidePlan.describe(items)
            tr("Drew $what on the screen.", "화면에 $what 표시했어요.")
        } else {
            tr("I could not draw on the screen.", "화면에 그리지 못했어요.")
        }
    }

    private suspend fun act(block: suspend () -> Boolean): Boolean =
        (liveWindow == null || authorized()) && runCatching { block() }.getOrDefault(false)

    private fun directionWord(direction: String): String = when (direction) {
        "up" -> tr("up", "위로")
        "left" -> tr("left", "왼쪽으로")
        "right" -> tr("right", "오른쪽으로")
        else -> tr("down", "밑으로")
    }
}
