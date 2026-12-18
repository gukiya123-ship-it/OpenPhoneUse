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

    /** No reasoning setting at all: the provider is asked with the field left out (see StepEffort.NONE). */
    const val NONE = "none"

    /** The ladder, cheapest first, as a provider is asked for it (Settings "추론 강도"). */
    val LADDER = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max")

    /**
     * Where [effort] sits on [LADDER]; null when a backend's own value is not one of them. "middle" is the middle of
     * the three steps older builds used, and the two levels below LOW are the app's own fast steps ([StepEffort]).
     */
    fun step(effort: String): Int? = when (val e = effort.lowercase()) {
        // The middle of the older three steps.
        "middle" -> 3
        else -> LADDER.indexOf(e).takeIf { it >= 0 }
    }

    /**
     * What a run already uses, raised one level; MAX stays MAX. An unknown value starts from the middle step.
     * v0.0.78: `minimal` is skipped — none → low (it measured 8.38 s on the phone's server against 2.46 s for none).
     */
    fun raise(effort: String): String {
        val at = step(effort) ?: return "medium"
        var next = minOf(at + 1, LADDER.lastIndex)
        if (LADDER[next] == StepEffort.MINIMAL) next = minOf(next + 1, LADDER.lastIndex)
        return LADDER[next]
    }

    /** The levels a provider is asked to step down through: the app's own fast steps below low are not its. */
    private val PROVIDER_LADDER = listOf("low", "medium", "high", "xhigh", "max")

    /**
     * [effort] lowered to [cap] when it sits above it: a backend that refused xhigh or max the first time is asked
     * for at most the step it did take, so thinking stays on instead of being dropped from the request.
     */
    /**
     * The step one below [effort] as a provider takes it; null at the bottom (the backend takes no effort at all).
     * The app's fast steps ([StepEffort.MINIMAL]/[StepEffort.NONE]) are not offered to a provider, so they step down
     * to null instead of to a name it would only reject again.
     */
    fun down(effort: String): String? {
        val at = PROVIDER_LADDER.indexOf(effort.lowercase())
        return if (at <= 0) null else PROVIDER_LADDER[at - 1]
    }

    fun atMost(effort: String, cap: String): String {
        val at = step(effort) ?: return effort
        val top = step(cap) ?: return effort
        return LADDER[minOf(at, top)]
    }
}
