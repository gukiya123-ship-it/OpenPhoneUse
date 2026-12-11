package com.phoneuse.overlay

import android.view.accessibility.AccessibilityEvent
import com.phoneuse.AppId

/**
 * The app the user was looking at, kept from the accessibility events the service already receives: no screen read,
 * no model call, so the order sheet can offer chips for the right app the moment it opens.
 *
 * The sheet itself is an activity of this app, and the floating button is an accessibility overlay, so a screen read
 * taken while the sheet is up can no longer see what is behind it. This is the last app window that was in front
 * before that, which is exactly what the user is asking about.
 *
 * The launcher, the system UI and our own app are not "the app in front": a home screen means the generic chips.
 */
object ForegroundApp {
    /** The package of the last app window in front; null on a home screen or before the first event. */
    @Volatile
    var packageName: String? = null
        private set

    /** When that was seen (epoch ms), so a very old reading can be distrusted. */
    @Volatile
    var at: Long = 0L
        private set

    /** How long a reading stays usable; past it the chips fall back to the generic set. */
    const val FRESH_MS = 10 * 60 * 1000L

    /** From the service's event stream: the package of a window that became the active app window. */
    fun onEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        remember(pkg)
    }

    /** Records [pkg] as the app in front, unless it is the launcher, the system UI or our own app. */
    fun remember(pkg: String) {
        if (pkg.isBlank() || pkg == AppId.PACKAGE || pkg in IGNORED) return
        packageName = pkg
        at = System.currentTimeMillis()
    }

    /** The app in front when it was seen recently enough to be about, else null. */
    fun recent(now: Long = System.currentTimeMillis()): String? {
        val pkg = packageName ?: return null
        if (at <= 0 || now - at > FRESH_MS) return null
        return pkg
    }

    /** Packages that are never the app a request is about. */
    private val IGNORED = setOf(
        "com.android.systemui",
        "com.android.settings.intelligence",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.honeyboard",
        "com.sec.android.app.launcher",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.sec.android.app.SecSetupWizard",
    )
}
