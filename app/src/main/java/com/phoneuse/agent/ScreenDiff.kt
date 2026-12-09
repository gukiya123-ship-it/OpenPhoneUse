package com.phoneuse.agent

/**
 * A shorter way to show a screen the model has mostly seen already.
 *
 * Every line the model could act on (one tagged clickable, editable or scrollable) is always listed, with its fresh
 * element number, so nothing it can tap is ever missing and the rule that numbers belong to the latest screen only
 * is untouched. Only plain text lines that are identical to a line of the previous screen are left out, replaced by
 * a count, because the model already has that text in its history.
 *
 * The shortened text is used only when it saves at least [MIN_SAVING] of the screen; otherwise the full one is sent.
 */
object ScreenDiff {
    /** The smallest worthwhile cut, 0 to 1. */
    const val MIN_SAVING = 0.3

    /** Told after a shortened screen, so the model knows why text lines are missing and that numbers are current. */
    val NOTE: String get() = com.phoneuse.i18n.tr(
        "(diff: text lines identical to the previous screen are counted, not repeated; the element numbers are the current ones)",
        "(diff: 직전 화면과 같은 글자줄은 다시 싣지 않고 개수만 표시했어요. 요소 번호는 지금 화면 기준입니다)",
    )

    private val INDEX = Regex("""^\[\d+] """)

    /** The shortened screen, or null when the full one should be sent. */
    fun shorten(previous: String?, current: String): String? {
        if (previous == null) return null
        val before = parse(previous) ?: return null
        val now = parse(current) ?: return null
        if (before.header != now.header) return null
        val seen = HashMap<String, Int>()
        before.lines.forEach { seen.merge(key(it), 1, Int::plus) }

        val out = StringBuilder()
        var omitted = 0
        fun flush() {
            if (omitted > 0) out.append("... ").append(omitted).append(" unchanged text lines omitted\n")
            omitted = 0
        }
        for (line in now.lines) {
            val k = key(line)
            val left = seen[k] ?: 0
            if (!actionable(line) && left > 0) {
                seen[k] = left - 1
                omitted++
            } else {
                flush()
                if (left > 0) seen[k] = left - 1
                out.append(line).append('\n')
            }
        }
        flush()
        val body = out.toString()
        val shortened = now.header.replaceFirst(" | screen ", " | diff | screen ") + "\n" + body
        return if (shortened.length <= current.length * (1 - MIN_SAVING)) shortened else null
    }

    private class Parsed(val header: String, val lines: List<String>)

    private fun parse(text: String): Parsed? {
        val lines = text.split('\n')
        if (lines.size < 2 || !lines.first().startsWith("app: ")) return null
        // A truncated or redacted screen is shown whole.
        if (lines.any { it.startsWith("... (") || it.startsWith("[screen withheld") }) return null
        return Parsed(lines.first(), lines.subList(1, lines.size).filter { it.isNotEmpty() })
    }

    /** The line without its element number, so the same node matches across observations. */
    private fun key(line: String): String = INDEX.replaceFirst(line, "[] ")

    private fun actionable(line: String): Boolean =
        line.contains(" clickable") || line.contains(" editable") || line.contains(" scrollable") ||
            line.contains(" checked") || line.contains(" unchecked") || line.contains(" popup-close")
}
