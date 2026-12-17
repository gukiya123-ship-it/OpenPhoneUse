package com.phoneuse.overlay

import com.phoneuse.screen.Bounds

/**
 * What one guide mark draws on top of the app's screen (v0.0.73, the Freefall/Tappy "point it out" layer):
 *
 * - [BOX] an outline around a control, with the number the screen list gave it and its label;
 * - [POINT] an arrow/pointer at a spot, with an optional label;
 * - [UNDERLINE] a thick line under a row or a word, when a box would hide too much;
 * - [RIPPLE] the expanding ring of a tap, so the user sees where the finger would land.
 *
 * Nothing here takes a touch: the window that draws these is not touchable, so the app underneath keeps every
 * press. That is the whole point of the layer — the assistant can show the user where to press while the user's own
 * finger (or the agent's next step) still reaches the app.
 */
enum class GuideKind { BOX, POINT, UNDERLINE, RIPPLE }

/**
 * One mark, in display pixels. [at] is the clock reading it was put up (`SystemClock.elapsedRealtime`), 0 for "when
 * it is shown"; [ttlMs] is how long it stays. A mark whose time is up is dropped by [GuideSheet] and fades out in the
 * window before that.
 */
data class GuideItem(
    val kind: GuideKind,
    val bounds: Bounds,
    val text: String? = null,
    /** The element number from the screen list, for a box the user is being told to press. */
    val number: Int? = null,
    val at: Long = 0L,
    val ttlMs: Long = DEFAULT_TTL,
) {
    /** The point a pointer or a ripple sits on. */
    val x: Int get() = if (bounds.isEmpty) bounds.left else bounds.centerX
    val y: Int get() = if (bounds.isEmpty) bounds.top else bounds.centerY

    fun expired(now: Long): Boolean = at > 0L && now >= at + ttlMs

    /** How far into its life this mark is, 0..1, for the fade; 0 before it was stamped. */
    fun age(now: Long): Float {
        if (at <= 0L || ttlMs <= 0L) return 0f
        return ((now - at).toFloat() / ttlMs).coerceIn(0f, 1f)
    }

    companion object {
        /** How long a box or a label stays: long enough to read, short enough not to sit over the app. */
        const val DEFAULT_TTL = 4_000L

        /** A tap ring is a flash, not a label: it is gone before the app's own animation is. */
        const val RIPPLE_TTL = 800L

        /** A label is one short line: anything longer is cut, so a mark never covers the screen. */
        const val MAX_TEXT = 80

        /** At most this many marks at once: a wall of boxes hides the thing it points at. */
        const val MAX_MARKS = 12

        fun clean(text: String?): String? =
            text?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.length > MAX_TEXT) it.take(MAX_TEXT) + "…" else it }

        fun box(bounds: Bounds, text: String? = null, number: Int? = null, at: Long = 0L, ttlMs: Long = DEFAULT_TTL) =
            GuideItem(GuideKind.BOX, bounds, clean(text), number, at, ttlMs)

        fun point(x: Int, y: Int, text: String? = null, at: Long = 0L, ttlMs: Long = DEFAULT_TTL) =
            GuideItem(GuideKind.POINT, Bounds(x, y, x, y), clean(text), null, at, ttlMs)

        fun ripple(x: Int, y: Int, at: Long = 0L) =
            GuideItem(GuideKind.RIPPLE, Bounds(x, y, x, y), null, null, at, RIPPLE_TTL)

        fun underline(bounds: Bounds, text: String? = null, at: Long = 0L, ttlMs: Long = DEFAULT_TTL) =
            GuideItem(GuideKind.UNDERLINE, bounds, clean(text), null, at, ttlMs)
    }
}

/**
 * The marks that are up right now. Pure (the clock is handed in) so the expiry rule — a mark is gone the moment its
 * own time is up, and a new set replaces the old one — is checked without a phone.
 *
 * A new set replaces the previous one, because every guide a run shows is about the screen it just read: leaving an
 * old box under a new one would point the user at a control that is no longer there. A ripple is the exception: taps
 * add rings to what is already up, so a run that steps twice shows both places for their own few frames.
 */
class GuideSheet(private val now: () -> Long) {
    private val items = ArrayList<GuideItem>()

    /** Puts [marks] up at [at] (default: now) and returns what is on screen after it. */
    fun show(marks: List<GuideItem>, at: Long = now(), replace: Boolean = true): List<GuideItem> {
        if (replace) items.clear()
        for (m in marks.map { it.copy(at = if (it.at > 0L) it.at else at) }) {
            if (m.ttlMs <= 0L) continue
            if (m.kind != GuideKind.RIPPLE && items.size >= GuideItem.MAX_MARKS) break
            items.add(m)
        }
        // Drop the pair a ripple of the same spot would duplicate: the newest ring is the one to watch.
        dropExpired(at)
        return items.toList()
    }

    /** The marks still alive at [at]; expired ones are removed as they are found. */
    fun live(at: Long = now()): List<GuideItem> {
        dropExpired(at)
        return items.toList()
    }

    fun clear() = items.clear()

    fun isEmpty(): Boolean = live().isEmpty()

    /** Milliseconds until the next mark expires, or -1 when nothing is up. */
    fun nextExpiry(at: Long = now()): Long {
        val alive = live(at)
        if (alive.isEmpty()) return -1L
        return alive.minOf { it.at + it.ttlMs - at }.coerceAtLeast(1L)
    }

    private fun dropExpired(at: Long) = items.removeAll { it.expired(at) }
}
