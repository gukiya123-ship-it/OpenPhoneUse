package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen

/**
 * Where the run has been. Only the newest screen is sent in full, so without this a step cannot tell that it has
 * seen a screen before. The journal adds facts, never rules: an older screen keeps a one-line [digest] instead of
 * vanishing, and a screen that looks like an earlier one says so ([revisit]). The model judges what that means.
 *
 * Screens are compared without digits, so a live price or clock does not make a revisited screen look new.
 */
class ScreenJournal {
    private class Visit(val screen: Int, val step: Int, val action: String)

    private val visits = ArrayList<Visit>()

    /**
     * Records that [action] at [step] led to [screen]. Returns a note when that screen was seen before, naming
     * the earlier steps and actions; null for a new screen.
     */
    fun revisit(step: Int, action: String, screen: CompressedScreen): String? {
        val print = fingerprint(screen)
        val before = visits.filter { it.screen == print }
        visits += Visit(print, step, action)
        if (before.isEmpty()) return null
        val shown = before.takeLast(MAX_NAMED).joinToString(", ") { "step ${it.step} (${it.action})" }
        val more = if (before.size > MAX_NAMED) " and ${before.size - MAX_NAMED} more" else ""
        return "Seen before: this screen looks the same as after $shown$more (${before.size + 1} visits)."
    }

    companion object {
        /** The first characters of a [delta] line, so the loop can drop it along with a screen it cuts down. */
        const val DELTA_MARK = "Δ "

        /** The [delta] of a step that left the screen exactly as it was; the harness reads a run of them as being stuck. */
        const val DELTA_UNCHANGED = "Δ unchanged"

        private const val MAX_NAMED = 4
        private const val DIGEST_LABELS = 6
        private const val DIGEST_LABEL_CHARS = 20

        fun fingerprint(screen: CompressedScreen): Int =
            (screen.packageName + "\n" + screen.text.replace(Regex("[0-9]"), "")).hashCode()

        /**
         * [output] (a tool result) with [note] just before its screen tree, or at the end when it has none. A candidate
         * box block goes after the note and before the tree, so the tree stays the last thing in the item.
         */
        fun withNote(output: String, note: String): String {
            val boxes = output.lastIndexOf(com.phoneuse.screen.CandidateBoxes.MARK)
            val at = if (boxes >= 0) boxes else output.lastIndexOf(SCREEN_HEADER)
            return if (at < 0) "$output\n$note" else output.substring(0, at) + note + "\n\n" + output.substring(at)
        }

        /**
         * One line saying what the action did to the screen, for a model that does not diff two long trees by itself:
         * "unchanged" is the one that matters, because it means the step failed and must not be repeated as it is.
         */
        fun delta(before: CompressedScreen?, after: CompressedScreen): String? {
            val from = before ?: return null
            val sameApp = from.packageName == after.packageName
            return when {
                sameApp && fingerprint(from) == fingerprint(after) ->
                    "$DELTA_UNCHANGED: the screen is exactly as it was before your last action, so that action did nothing. " +
                        "Do not send it again — change the step (another element, a scroll, back) or take another route."
                !sameApp -> "Δ screen changed: now in ${after.packageName}."
                else -> "Δ screen changed: the same app shows a new screen."
            }
        }

        private const val SCREEN_HEADER = "# Screen"

        /** One line for an older screen: its app and first labels, so the model remembers what was there. */
        fun digest(screen: CompressedScreen): String {
            val labels = screen.labels.values.asSequence().filter { it.isNotBlank() }
                .take(DIGEST_LABELS).joinToString(" | ") { it.take(DIGEST_LABEL_CHARS) }
            return "[earlier screen: ${screen.packageName} · $labels]"
        }
    }
}
