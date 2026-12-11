package com.phoneuse.macro

import com.phoneuse.agent.SmoothScroll
import com.phoneuse.screen.CompressedScreen

/**
 * Watches one run and keeps the route that worked: the taps, typing and scrolls that the agent carried out
 * successfully, together with the screen each one started on.
 *
 * Nothing here talks to Android or a model. [note] is called by the tool executor after a step that came back OK,
 * [commit] when the run finishes, and a route with fewer than two steps is thrown away — a single tap is not worth a
 * button. A password never gets this far: the executor refuses a password field before typing into it.
 */
object MacroRecorderHub {
    /** The route being kept, or null when no run is held. */
    private var current: Recording? = null

    data class Recording(
        val packageName: String,
        val screen: List<String>,
        val steps: MutableList<MacroStep> = ArrayList(),
        val startedAt: Long,
    )

    /** The labels a screen shows, most telling first: long labels (a title, a row name) before short ones. */
    fun labelsOf(screen: CompressedScreen?): List<String> {
        if (screen == null) return emptyList()
        return screen.fullLabels.values
            .map { it.trim() }
            .filter { it.length in 1..40 }
            .distinct()
            .sortedByDescending { it.length }
            .take(Macro.MAX_SCREEN_LABELS)
    }

    /** Starts holding a run; a second call while one is held is ignored. */
    @Synchronized
    fun begin(packageName: String, screen: List<String>, at: Long = System.currentTimeMillis()) {
        if (current != null) return
        current = Recording(packageName, screen, startedAt = at)
    }

    /** Forgets the route (a failed or stopped run). */
    @Synchronized
    fun cancel() {
        current = null
    }

    @Synchronized
    fun stepCount(): Int = current?.steps?.size ?: 0

    /**
     * Keeps one successful step. [pre] is the screen the step acted on (for the label and the scale), [post] the
     * screen it left, [lastScroll] how the controller moved a list if this was a scroll.
     */
    fun note(
        tool: String,
        index: Int?,
        text: String?,
        direction: String?,
        argsX: Int?,
        argsY: Int?,
        key: String?,
        packageName: String?,
        pre: CompressedScreen?,
        lastScroll: SmoothScroll.Move?,
    ) {
        val step = when (tool) {
            "tap" -> {
                val label = index?.let { pre?.fullLabels?.get(it)?.trim() }.orEmpty()
                val point = index?.let { pre?.tapPoint(it) } ?: point(argsX, argsY)
                val w = pre?.displayWidth ?: 0
                val h = pre?.displayHeight ?: 0
                if (point == null || w <= 0 || h <= 0) return
                MacroStep("tap", label = label, x = point.first.toFloat() / w, y = point.second.toFloat() / h)
            }
            "type_text" -> {
                val label = index?.let { pre?.fullLabels?.get(it)?.trim() }.orEmpty()
                val words = text?.take(80) ?: return
                if (words.isBlank()) return
                MacroStep("type", label = label, text = words)
            }
            "scroll" -> {
                val dir = direction ?: "down"
                val move = lastScroll?.takeIf { it.direction == dir }
                MacroStep("scroll", direction = dir, fraction = move?.fraction ?: SmoothScroll.STEP)
            }
            "press_key" -> MacroStep("key", key = (key ?: return).lowercase())
            "open_app" -> {
                val pkg = packageName ?: return
                MacroStep("open", packageName = pkg)
            }
            else -> return
        }
        synchronized(this) {
            val rec = current ?: run {
                begin(pre?.packageName.orEmpty().ifEmpty { packageName.orEmpty() }, labelsOf(pre))
                current
            } ?: return
            if (rec.steps.size >= Macro.MAX_STEPS) return
            // A double tap or a repeated scroll is one step, not two.
            if (rec.steps.lastOrNull() == step) return
            rec.steps += step
        }
    }

    private fun point(x: Int?, y: Int?): Pair<Int, Int>? {
        if (x == null || y == null) return null
        return x to y
    }

    /**
     * Turns the held route into a macro for [title]: at least two steps, the app it happened in, and the screen it
     * started on. Null when the run did too little to keep. The recording is always dropped.
     */
    @Synchronized
    fun commit(title: String, at: Long = System.currentTimeMillis()): Macro? {
        val rec = current ?: return null
        current = null
        if (rec.steps.size < 2) return null
        val pkg = rec.steps.firstOrNull { it.action == "open" }?.packageName
            ?.takeIf { it.isNotBlank() }
            ?: rec.packageName.takeIf { it.isNotBlank() }
            ?: return null
        val clean = title.trim().replace(Regex("\\s+"), " ").take(60).ifEmpty { pkg }
        return Macro(
            id = "m" + at.toString(36) + "-" + (clean.hashCode() and 0xffff).toString(16),
            title = clean,
            packageName = pkg,
            appLabel = "",
            // A route that starts by opening an app starts anywhere: the app is the screen.
            screen = if (rec.steps.first().action == "open") emptyList() else rec.screen,
            steps = rec.steps.toList(),
            createdAt = at,
            recordedMs = (at - rec.startedAt).coerceAtLeast(0),
        )
    }
}
