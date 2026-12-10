package com.phoneuse.agent

import java.util.Collections

/**
 * What a run learned while it worked, kept for the run's end (see com.phoneuse.memory.PostRunReflector): a step
 * that failed and, once the run got past it, the step that did. The loop fills it; nothing here is shown to the
 * model during the run.
 */
class RunLearnings {
    private data class Entry(val packageName: String?, val step: String, val error: String, var fixedBy: String? = null)

    private val entries = Collections.synchronizedList(ArrayList<Entry>())

    /** A tool call that answered with an error. */
    fun fail(packageName: String?, step: String, error: String) {
        val first = error.lineSequence().firstOrNull { it.isNotBlank() } ?: return
        entries += Entry(packageName, step, first.take(160))
    }

    /** A tool call that worked: it closes the newest unresolved failure in the same app, if any. */
    fun pass(packageName: String?, step: String) {
        synchronized(entries) {
            val open = entries.lastOrNull { it.fixedBy == null && it.packageName == packageName } ?: return
            open.fixedBy = step
        }
    }

    /** Every failure of the run, with how it was got past (null: never). */
    fun failures(): List<com.phoneuse.memory.PostRunReflector.Failure> = synchronized(entries) {
        entries.map { com.phoneuse.memory.PostRunReflector.Failure(it.step, it.error, it.fixedBy) }
    }

    val isEmpty: Boolean get() = entries.isEmpty()
}

/**
 * A finish the model asked for, given to the run's completion check before it is accepted. [screenshot] is the
 * screen the last step saw (JPEG) when screenshots are on; [screen] the same screen as text.
 */
data class FinishCheck(
    val summary: String,
    val ok: Boolean,
    val screen: com.phoneuse.screen.CompressedScreen?,
    val screenshot: ByteArray?,
    /** The run acted on the phone (not only answered). */
    val acted: Boolean,
)

/**
 * When to raise the run's reasoning effort mid-run (Settings: adaptive reasoning). A run starts at the effort the
 * settings choose; a step that pays or touches security, two failures in a row, or a run whose screen stopped
 * changing is the point where thinking harder is cheaper than going in circles.
 */
object EffortPolicy {
    /** Failures in a row that mean the current approach is not working. */
    const val FAILURES = 2

    /** Steps in a row whose action left the screen exactly as it was. */
    const val STUCK_STEPS = 3

    fun escalate(consecutiveFailures: Int, unchangedSteps: Int, riskyStep: Boolean): Boolean =
        riskyStep || consecutiveFailures >= FAILURES || unchangedSteps >= STUCK_STEPS

    /** What a run already uses, raised one level; HIGH stays HIGH. */
    fun raise(effort: String): String = when (effort.lowercase()) {
        "high" -> "high"
        "medium" -> "high"
        else -> "medium"
    }
}
