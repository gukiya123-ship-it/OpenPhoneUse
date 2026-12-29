package com.phoneuse.voice
import kotlinx.coroutines.launch

import com.phoneuse.agent.bool
import com.phoneuse.agent.int
import com.phoneuse.agent.str
import com.phoneuse.screen.UiNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The live screen half of a call (v0.0.68), kept without Android types so every rule here can be checked on the JVM:
 * when a frame is due, which screens are never sent, what a normalized point means, and how the model's fast tools
 * are read.
 *
 * The idea is OpenAI's "Skydive" turn: while the call is up the model is looking at the phone, so "오른쪽 위 닫기
 * 눌러" can be a tap it aims itself rather than a task sentence that waits for the agent to plan it.
 */

/**
 * When a fresh picture goes up the call's socket. A screen that keeps changing is re-sent at most once a
 * [MIN_GAP_MS]; a screen that has not changed is still refreshed every [REFRESH_MS], so the model is never acting on
 * a picture from a minute ago after the app quietly redrew itself.
 */
internal object LiveFrame {
    /** How often the live screen loop looks at the phone (v0.0.80: 250→120 ms, so a changed screen goes at once). */
    const val TICK_MS = 120L

    /** At most one frame a second: 1 fps is what a person watching over a shoulder needs, and it keeps the socket light. */
    const val MIN_GAP_MS = 1_000L

    /** A still screen is re-sent this often anyway (a redraw the element tree did not see, a video, a spinner). */
    const val REFRESH_MS = 4_000L

    /**
     * While a task is running the dock covers part of the screen, and every picture means hiding it and putting it
     * back for the capture: at a second apart that is a visible blink. A running task's own steps are the detailed
     * view anyway, so the live picture slows down until the task is done.
     */
    const val BUSY_GAP_MS = 3_000L

    /**
     * The frame's resolution and compression (v0.0.81, Skydive's default): 1280 px on the long side, JPEG quality 70.
     * The picture is scaled so its longest side is at most [MAX_EDGE] — a 1080×2400 phone sends 576×1280, about
     * 100-200 KB, which still uploads once a second on mobile data while keeping small labels readable.
     */
    const val MAX_EDGE = 1280
    const val QUALITY = 70

    /**
     * Whether a frame is sent now. [lastAt] is when the last one went up (0 for none), [changed] whether the screen
     * looks different from the one already sent. The first frame always goes; after that the gap decides, and past
     * [REFRESH_MS] a frame goes even when nothing changed.
     */
    fun due(now: Long, lastAt: Long, changed: Boolean, minGap: Long = MIN_GAP_MS): Boolean {
        if (lastAt <= 0L) return true
        val gap = now - lastAt
        if (gap < minGap) return false
        return changed || gap >= REFRESH_MS
    }
}

/**
 * What is never sent: our own app's screens, which hold the user's keys (the settings screen shows the Gemini and
 * CheaperInference keys in plain text).
 *
 * v0.0.69: a screen with a password field in focus (a PIN, a card number, a bank login) is sent like any other. The
 * owner asked for those screens to be handled in the call too ("카드 결제 비번 이런거 … 하지말라니까" and "풀 권한"),
 * so the picture is no longer cut at the moment the caret enters a password field, which used to freeze the model's
 * view of the very screen it was working on. A screen Android refuses to photograph (FLAG_SECURE) still sends nothing
 * — the capture itself is empty — and the voice carries on from the accessibility tree instead.
 */
internal object LiveScreenGuard {
    fun sends(ownAppInFront: Boolean): Boolean = !ownAppInFront
}

/**
 * A live model that will not take pictures answers an image frame with an error naming what it did not understand.
 * That is not a broken call: the pictures stop and the voice goes on (v0.0.68). A refused key, a quota and every
 * other error are the call's own and still reach the bar.
 */
internal object LiveReject {
    private val IMAGE_WORDS = listOf(
        "mime", "image/", "video", "realtimeinput", "realtime_input", "media_chunk", "mediachunk", "inline_data",
    )

    fun imageRefused(message: String): Boolean {
        val text = message.lowercase()
        return IMAGE_WORDS.any { text.contains(it) }
    }
}

/**
 * The model answers a point as `x`/`y` on a 0..1000 scale of the screen, the convention Gemini uses for boxes. A
 * model that answers in the pixels of the picture it was just looking at (wider than 1000 on no phone, but 540 by
 * 1170 here) is read as those pixels and turned into the same scale rather than clamped to the screen's right edge.
 */
internal object LivePoint {
    const val SCALE = 1000

    /** A point the model gave, on the 0..1000 scale. [framePixels] is the width (or height) of the picture it saw. */
    fun of(value: Int, framePixels: Int?): Int {
        val scaled = if (value > SCALE && framePixels != null && framePixels > 0) {
            (value.toLong() * SCALE / framePixels).toInt()
        } else {
            value
        }
        return scaled.coerceIn(0, SCALE)
    }

    /** A point on the 0..1000 scale as a screen pixel along [size]. */
    fun px(normalized: Int, size: Int): Int {
        if (size <= 0) return 0
        return ((size - 1).toLong() * normalized.coerceIn(0, SCALE) / SCALE).toInt()
    }
}

/** The editable field a spoken "type this" goes into: the one with the caret, else the only field on the screen. */
internal object LiveField {
    fun flatten(roots: List<UiNode>): List<UiNode> {
        val all = ArrayList<UiNode>()
        fun walk(nodes: List<UiNode>) {
            for (n in nodes) {
                all.add(n)
                walk(n.children)
            }
        }
        walk(roots)
        return all
    }

    /** The field with the caret, else the first field the user could type into; null when the screen has none. */
    fun target(roots: List<UiNode>): UiNode? {
        val fields = flatten(roots).filter { it.editable && it.enabled && !it.covered && it.visibleToUser }
        return fields.firstOrNull { it.focused } ?: fields.singleOrNull()
    }
}

/** One fast action the model asked for, already read and checked. */
internal sealed interface LiveCommand {
    /** A tap at (x, y) on the 0..1000 scale. */
    data class Tap(val x: Int, val y: Int) : LiveCommand

    /** A long press at (x, y) on the 0..1000 scale (v0.0.81). */
    data class LongPress(val x: Int, val y: Int) : LiveCommand

    /** A swipe from (x1, y1) to (x2, y2) on the same scale. */
    data class Swipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val durationMs: Int) : LiveCommand

    /** A list moved in a direction ("up" | "down" | "left" | "right"), through the engine's own scroll. */
    data class Scroll(val direction: String) : LiveCommand

    /** Words typed into the field with the caret ([enter] also presses the keyboard's enter). */
    data class Type(val text: String, val enter: Boolean) : LiveCommand

    /** The system back gesture. */
    data object Back : LiveCommand

    /** A system key other than back: home, recents, notifications, quick_settings (v0.0.81). */
    data class PressKey(val key: String) : LiveCommand

    /** Open an installed app by its name or package (v0.0.81). */
    data class OpenApp(val query: String) : LiveCommand

    /** Open a link or deep link (v0.0.81). */
    data class OpenUrl(val url: String) : LiveCommand

    /** Find a visible control by its words and tap (or long-press) its centre (v0.0.81). */
    data class TapText(val text: String, val long: Boolean) : LiveCommand

    /** An arrow at (x, y) on the 0..1000 scale, with an optional label: pointing, not pressing (v0.0.73). */
    data class Point(val x: Int, val y: Int, val label: String?) : LiveCommand

    /** Click-through ink drawn while the call is live (v0.0.80): box, circle, arrow, point, text bubble or line. */
    data class Draw(val marks: JsonArray, val seconds: Int) : LiveCommand

    /** Take every mark off the screen now (v0.0.80). */
    data object ClearMarks : LiveCommand

    /** A new instruction for the task that is already running. */
    data class Steer(val instruction: String) : LiveCommand

    /** Stop the task that is running. */
    data object StopTask : LiveCommand
}

/**
 * Reads one function call of the live protocol into a [LiveCommand]. Pure: the same frame a test hands in is the one
 * the call executes. A call this build does not know, or one missing what it needs, reads as null and is answered
 * with a line saying so rather than dropped (the server is waiting for a response to every call).
 */
internal object LiveTools {
    const val TAP_SCREEN = "tap_screen"
    const val SWIPE_SCREEN = "swipe_screen"
    const val TYPE_TEXT = "type_text"
    const val PRESS_BACK = "press_back"
    const val STEER_TASK = "steer_task"
    const val STOP_TASK = "stop_task"

    /** Pointing at the screen instead of pressing it (v0.0.73). */
    const val POINT_SCREEN = "point_screen"

    /** Drawing click-through ink (box, circle, arrow, text, line) over the live screen (v0.0.80). */
    const val DRAW_SCREEN = "draw_screen"

    /** Clearing every ink mark on the screen now (v0.0.80). */
    const val CLEAR_SCREEN = "clear_screen"

    // ---- v0.0.81: the rest of the phone's hands, so a multi-step job stays in the live session ----

    const val LONG_PRESS_SCREEN = "long_press_screen"
    const val TAP_TEXT = "tap_text"
    const val SCROLL_SCREEN = "scroll_screen"
    const val PRESS_KEY = "press_key"
    const val OPEN_APP = "open_app"
    const val OPEN_URL = "open_url"

    val DIRECT = setOf(
        TAP_SCREEN, LONG_PRESS_SCREEN, TAP_TEXT, SWIPE_SCREEN, SCROLL_SCREEN, TYPE_TEXT, PRESS_BACK, PRESS_KEY,
        OPEN_APP, OPEN_URL, STEER_TASK, STOP_TASK, POINT_SCREEN, DRAW_SCREEN, CLEAR_SCREEN,
    )

    /**
     * v0.0.91: the tools that touch the user's own screen (a press, a swipe, typing, an app or a link). With the
     * background display on they are refused ([LiveDirect]): phone work goes to `run_phone_task`, the
     * VirtualDisplay-only agent loop. Marks on the screen (point/draw/clear) and steer/stop are not in this set.
     */
    val SCREEN_ACTIONS = DIRECT - setOf(STEER_TASK, STOP_TASK, POINT_SCREEN, DRAW_SCREEN, CLEAR_SCREEN)

    /** The system keys `press_key` accepts besides back. */
    val KEYS = setOf("back", "home", "recents", "notifications", "quick_settings")

    /** Swipe lengths, in milliseconds: a flick that still moves a list rather than being read as a tap. */
    const val DEFAULT_SWIPE_MS = 260
    const val MAX_TEXT = 2_000

    fun command(name: String, args: JsonObject, frameWidth: Int? = null, frameHeight: Int? = null): LiveCommand? =
        try {
            when (name) {
                TAP_SCREEN -> {
                    val x = args.int("x")
                    val y = args.int("y")
                    if (x == null || y == null) null
                    else LiveCommand.Tap(
                        LivePoint.of(x, frameWidth),
                        LivePoint.of(y, frameHeight),
                    )
                }
                SWIPE_SCREEN -> {
                    val direction = args.str("direction")?.lowercase()?.takeIf { it in DIRECTIONS }
                    val x1 = args.int("x")
                    val y1 = args.int("y")
                    val x2 = args.int("to_x")
                    val y2 = args.int("to_y")
                    when {
                        direction != null -> LiveCommand.Scroll(direction)
                        x1 != null && y1 != null && x2 != null && y2 != null -> LiveCommand.Swipe(
                            LivePoint.of(x1, frameWidth),
                            LivePoint.of(y1, frameHeight),
                            LivePoint.of(x2, frameWidth),
                            LivePoint.of(y2, frameHeight),
                            (args.int("duration_ms") ?: DEFAULT_SWIPE_MS).coerceIn(80, 2_000),
                        )
                        else -> null
                    }
                }
                LONG_PRESS_SCREEN -> {
                    val x = args.int("x")
                    val y = args.int("y")
                    if (x == null || y == null) null
                    else LiveCommand.LongPress(LivePoint.of(x, frameWidth), LivePoint.of(y, frameHeight))
                }
                TAP_TEXT -> {
                    val text = (args.str("text") ?: args.str("label"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                    LiveCommand.TapText(text.take(160), args.bool("long") == true)
                }
                TYPE_TEXT -> {
                    val text = args.str("text")?.takeIf { it.isNotEmpty() } ?: return null
                    LiveCommand.Type(text.take(MAX_TEXT), args.bool("enter") == true)
                }
                PRESS_BACK -> LiveCommand.Back
                SCROLL_SCREEN -> {
                    val direction = args.str("direction")?.lowercase()?.takeIf { it in DIRECTIONS } ?: return null
                    LiveCommand.Scroll(direction)
                }
                PRESS_KEY -> {
                    val key = args.str("key")?.trim()?.lowercase()?.takeIf { it in KEYS } ?: return null
                    if (key == "back") LiveCommand.Back else LiveCommand.PressKey(key)
                }
                OPEN_APP -> {
                    val query = (args.str("name") ?: args.str("app") ?: args.str("package"))?.trim()?.takeIf { it.isNotEmpty() }
                        ?: return null
                    LiveCommand.OpenApp(query.take(80))
                }
                OPEN_URL -> {
                    val url = (args.str("url") ?: args.str("uri"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                    LiveCommand.OpenUrl(url.take(2_000))
                }
                STEER_TASK -> args.str("instruction")?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { LiveCommand.Steer(it) }
                STOP_TASK -> LiveCommand.StopTask
                POINT_SCREEN -> {
                    val x = args.int("x")
                    val y = args.int("y")
                    if (x == null || y == null) null
                    else LiveCommand.Point(
                        LivePoint.of(x, frameWidth),
                        LivePoint.of(y, frameHeight),
                        args.str("label")?.trim()?.takeIf { it.isNotEmpty() }?.take(60),
                    )
                }
                DRAW_SCREEN -> {
                    val marks = args["marks"] as? JsonArray
                    val seconds = (args.int("seconds") ?: com.phoneuse.agent.GuidePlan.LIVE_DEFAULT_SECONDS)
                        .coerceIn(1, com.phoneuse.agent.GuidePlan.MAX_SECONDS)
                    if (marks == null || marks.isEmpty()) null else LiveCommand.Draw(marks, seconds)
                }
                CLEAR_SCREEN -> LiveCommand.ClearMarks
                else -> null
            }
        } catch (_: IllegalArgumentException) {
            // An argument of the wrong type (see ToolArgs): answered as a call that could not be read.
            null
        }

    private val DIRECTIONS = setOf("up", "down", "left", "right")
}

// A partial can prepare routing and a fresh frame. Only a final transcript may enter
// the agent or confirmation gate. The public sockets do not expose Skydive's token stream.
internal class PartialCommand {
    private var previous = ""
    private var prepared = ""
    fun offer(words: String): Boolean {
        val next = words.trim().lowercase()
        val stable = previous == next && next != prepared
        previous = next
        if (!stable || next !in navigation) return false
        prepared = next
        return true
    }
    fun reset() {
        previous = ""
        prepared = ""
    }
    companion object {
        private val navigation = setOf("스크롤", "아래로 스크롤", "위로 스크롤", "설정 열어", "설정 열어줘",
            "scroll down", "scroll up", "open settings")
    }
}

/** De-duplicating StateFlow and delta-only sockets may emit a complete phrase just once. */
internal class PartialPreparation(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val prepare: (String) -> Unit,
) {
    private var pending: kotlinx.coroutines.Job? = null
    private var previous = ""

    fun update(words: String) {
        val candidate = words.trim()
        if (candidate == previous) return
        previous = candidate
        pending?.cancel()
        if (candidate.isEmpty()) return
        pending = scope.launch {
            val stable = PartialCommand()
            stable.offer(candidate)
            kotlinx.coroutines.delay(LiveFrame.TICK_MS)
            if (stable.offer(candidate)) prepare(candidate)
        }
    }
}
