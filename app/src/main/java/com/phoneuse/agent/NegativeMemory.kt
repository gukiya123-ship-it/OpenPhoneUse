package com.phoneuse.agent

/**
 * What not to try again in an app: one short line per wasted step ("검색 화면에서 '광고' 배너 → Δ unchanged"), kept
 * with the app's task memories and put in front of a later run that reaches that app.
 *
 * The app already learns the paths that worked ([com.phoneuse.memory.MemoryManager.learn]); this is the other half.
 * A cheap worker model repeats a step that changed nothing far more often than a strong one, and the same dead end
 * (an ad banner that looks like the result, a menu item that opens a store page, a permission wall) is there next
 * time too. The hint is one line, has no typed text and names the place, not the user.
 *
 * Only the shape of a failure is kept: the step in words (never its arguments, so nothing typed is stored) and why it
 * failed. A step that failed because the app was still loading is not a lesson; a step that failed twice in a run is.
 */
object NegativeMemory {
    /** Prefix of these lines where task memories are stored and read, so they never mix with a "how it worked" line. */
    const val MARK = "AVOID"

    /** Longest line kept. */
    const val MAX_LINE = 120

    /** A wasted step: [packageName] the app it was in, [line] the hint. */
    data class Lesson(val packageName: String, val line: String)

    /**
     * The hint for a step that did not work, or null when the output says nothing about the app's layout (a model
     * error, a decline, a wait). [action] is the step in the app language ("탭: 검색"), never its arguments.
     */
    fun lesson(packageName: String?, action: String, output: String): Lesson? {
        if (packageName.isNullOrBlank() || action.isBlank()) return null
        val reason = when {
            output.startsWith("ERROR: invalid arguments") || output.startsWith("ERROR: no element") -> return null
            output.startsWith("CANCELLED") || output.startsWith("NOT RUN") -> return null
            output.contains(ScreenJournal.DELTA_UNCHANGED) -> "changes nothing"
            output.startsWith("STOPPED") -> "does not work here"
            output.startsWith("ERROR") -> "fails"
            else -> return null
        }
        // The step's own words, without anything the user typed in this run and without a quoted label.
        val step = action.substringBefore(" — ").replace(QUOTED, "…").replace(Regex("\\s+"), " ").trim().take(MAX_STEP)
        if (step.length < 3) return null
        val line = "$step $reason — take another route".take(MAX_LINE)
        return Lesson(packageName, line)
    }

    /** Whether a stored task memory is one of these hints. */
    fun isAvoid(content: String): Boolean = content.startsWith(MARK)

    /** The hint of a stored line, without its marker. */
    fun text(content: String): String = content.removePrefix(MARK).trim().trim('·', '-', ':').trim()

    /** The note for a run that reaches an app with [lines] of these hints; null when there are none. */
    fun note(lines: List<String>): String? {
        val clean = lines.map { text(it) }.filter { it.isNotBlank() }.distinct().take(MAX_IN_NOTE)
        if (clean.isEmpty()) return null
        return buildString {
            append("[Avoid in this app] ")
            append("Steps that did nothing or failed in this app before. Do not repeat them; go around them ")
            append("(scroll, another element, the app's own search, a deep link).\n")
            clean.forEach { append("- ").append(it).append('\n') }
        }.trimEnd()
    }

    /** The line as a task memory stores it, so [isAvoid] finds it again. */
    fun stored(line: String): String = "$MARK · ${line.take(MAX_LINE)}"

    private const val MAX_STEP = 70
    private const val MAX_IN_NOTE = 4
    private val QUOTED = Regex("""["“'‘「][^"”'’」]*["”'’」]""")
}
