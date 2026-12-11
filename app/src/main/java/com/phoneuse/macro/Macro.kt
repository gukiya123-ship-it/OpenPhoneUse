package com.phoneuse.macro

/**
 * One action of a recorded success route (see [Macro]): what was done, where, and on which screen.
 *
 * A step never holds a password or a card number: the agent refuses those fields before an action runs, so nothing
 * of the kind can reach a recording. A typed search word is kept, because replaying the route without it would open
 * the wrong screen.
 */
data class MacroStep(
    /** "tap", "type", "scroll", "key" or "open". */
    val action: String,
    /** The visible label of the control, as the screen showed it ("검색", "장바구니"). */
    val label: String = "",
    /** type: the words typed. */
    val text: String = "",
    /** tap: where the control was, as a share (0..1) of the display, for a replay when the label is gone. */
    val x: Float = -1f,
    val y: Float = -1f,
    /** scroll: "up" | "down" | "left" | "right"; [fraction] its share of the screen. */
    val direction: String = "",
    val fraction: Float = 0f,
    /** key: "back" | "home" | "recents". */
    val key: String = "",
    /** open: the package the step opens. */
    val packageName: String = "",
) {
    fun line(): String = "S|" + listOf(
        action, escapePart(label), escapePart(text), x.toString(), y.toString(), direction, fraction.toString(),
        key, packageName,
    ).joinToString("|")
}

/**
 * A success route: the taps, typing and scrolls that finished one request in one app, kept so the same request on
 * the same screen can be carried out again by the phone alone — no model call, no thinking, under a second.
 *
 * It is not a script the agent follows blindly: [screen] is the set of labels the start screen showed when the route
 * succeeded. [MacroPlayer] compares it with the live screen and only replays when the app and the screen still look
 * the same; otherwise the request goes to the model exactly as before.
 */
data class Macro(
    val id: String,
    /** What the route does, in the user's words ("쿠팡에서 무선 이어폰 검색"). */
    val title: String,
    val packageName: String,
    /** The app's label as the launcher shows it ("쿠팡"). */
    val appLabel: String,
    /** Labels of the screen the route starts on, most telling first. Empty = any screen of the app. */
    val screen: List<String>,
    val steps: List<MacroStep>,
    val createdAt: Long,
    val lastRunAt: Long = 0L,
    val runs: Int = 0,
    /** How long the route took when it was recorded, for the one-tap button's "0.8초" line. */
    val recordedMs: Long = 0L,
) {
    /** Short enough for a chip under a card. */
    fun shortTitle(max: Int = 18): String = if (title.length <= max) title else title.take(max - 1) + "…"

    companion object {
        const val MAX_STEPS = 20
        const val MAX_SCREEN_LABELS = 14
    }
}

/** How a macro is written to its file: a small, line-based text the user can read and delete. */
/** One field of a macro file: the separators and a newline are escaped, so a label can hold any text. */
internal fun escapePart(raw: String): String = raw
    .replace("\\", "\\\\")
    .replace("|", "\\p")
    .replace(",", "\\c")
    .replace("\n", " ")
    .replace("\r", " ")

/** The inverse of [escapePart]. */
internal fun unescapePart(raw: String): String {
    val out = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (c == '\\' && i + 1 < raw.length) {
            when (raw[i + 1]) {
                '\\' -> out.append('\\')
                'p' -> out.append('|')
                'c' -> out.append(',')
                else -> out.append(raw[i + 1])
            }
            i += 2
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

object MacroFormat {
    private const val HEAD = "M|1"

    fun render(macro: Macro): String = buildString {
        append(HEAD).append('|')
        append(escapePart(macro.id)).append('|')
        append(escapePart(macro.title)).append('|')
        append(escapePart(macro.packageName)).append('|')
        append(escapePart(macro.appLabel)).append('|')
        append(macro.createdAt).append('|')
        append(macro.lastRunAt).append('|')
        append(macro.runs).append('|')
        append(macro.recordedMs).append('|')
        append(macro.screen.joinToString(",") { escapePart(it) })
        append('\n')
        for (step in macro.steps) append(step.line()).append('\n')
    }

    /** The macro in [text], or a failure saying why it cannot be read. */
    fun parse(text: String): Result<Macro> = runCatching {
        val lines = text.replace("\r\n", "\n").split('\n').filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "empty" }
        val head = lines.first().split('|')
        require(head.size >= 11 && head[0] == "M" && head[1] == "1") { "not a macro file" }
        val screen = if (head[10].isBlank()) emptyList() else head[10].split(',').map { unescapePart(it) }
        val steps = lines.drop(1).map { line ->
            val p = line.split('|')
            require(p.size >= 9 && p[0] == "S") { "bad step" }
            MacroStep(
                action = p[1],
                label = unescapePart(p[2]),
                text = unescapePart(p[3]),
                x = p[4].toFloatOrNull() ?: -1f,
                y = p[5].toFloatOrNull() ?: -1f,
                direction = p[6],
                fraction = p[7].toFloatOrNull() ?: 0f,
                key = p[8],
                packageName = p.getOrElse(9) { "" },
            )
        }
        require(steps.isNotEmpty()) { "no steps" }
        Macro(
            id = unescapePart(head[2]),
            title = unescapePart(head[3]),
            packageName = unescapePart(head[4]),
            appLabel = unescapePart(head[5]),
            screen = screen,
            steps = steps,
            createdAt = head[6].toLongOrNull() ?: 0L,
            lastRunAt = head[7].toLongOrNull() ?: 0L,
            runs = head[8].toLongOrNull()?.toInt() ?: 0,
            recordedMs = head[9].toLongOrNull() ?: 0L,
        )
    }

}
