package com.phoneuse.agent

import com.phoneuse.screen.PopupGuard

/**
 * Whether the app may close a [PopupGuard] interruption by itself instead of spending a step on it.
 *
 * The header hint stays the model's way to close anything, and the app only takes the narrow case where waiting
 * for a model would mean the popup is read, decided on and tapped again: an interruption whose close control is an
 * unambiguous skip-style one ("건너뛰기", "나중에", "오늘 그만 보기", "No thanks"), or a full-screen interstitial.
 * A small window over the app is never closed here — a dialog the task itself opened (a save prompt, a payment
 * confirmation) can look like one, and closing it would undo the task's own step.
 *
 * It is also rate-limited ([COOLDOWN_MS], [MAX_PER_RUN]): a screen the app read wrongly cannot be cleared over and
 * over on every read, and after the limit the model decides.
 */
class PopupAutoClose(
    private val cooldownMs: Long = COOLDOWN_MS,
    private val maxPerRun: Int = MAX_PER_RUN,
) {
    private var closedCount = 0
    private var lastAt = 0L

    /** Popups closed by the app in this run. */
    val count: Int get() = closedCount

    /** Whether [popup] may be closed now, [now] being [System.currentTimeMillis]. */
    fun allows(popup: PopupGuard.Popup, now: Long): Boolean {
        if (closedCount >= maxPerRun) return false
        if (closedCount > 0 && now - lastAt < cooldownMs) return false
        if (popup.kind == PopupGuard.Kind.INTERSTITIAL) return true
        return PopupGuard.skipLabel(popup.label)
    }

    /** Records a close at [now]. */
    fun closed(now: Long) {
        closedCount++
        lastAt = now
    }

    companion object {
        /** The least time between two closes by the app itself. */
        const val COOLDOWN_MS = 15_000L

        /** Closes by the app itself in one run; after this the model handles popups. */
        const val MAX_PER_RUN = 3
    }
}
