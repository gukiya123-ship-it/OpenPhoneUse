package com.phoneuse.virtual

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Pairs by itself the moment the system's "Pair device with pairing code" window opens.
 *
 * The accessibility service hands every event here; only the system Settings packages are looked at. When a code (and
 * the port, when the window shows it) is read off that window, the pairing runs in the background — the user keeps the
 * window open and watches the notification instead of retyping the digits. A window that shows no code is ignored, so
 * the plain wireless debugging page (which has an address and no code) never starts a pairing.
 *
 * Every code is tried once: a code is spent by the first attempt, and re-reading the same window must not spend it
 * twice.
 */
object PairingWatch {
    private const val TAG = "PhoneUsePairing"

    /** System Settings as different builds name it. */
    private val SETTINGS_PACKAGES = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.google.android.settings",
        "com.android.settings.intelligence",
    )

    /** The window's text often arrives in several events; read once it has settled. */
    private const val SETTLE_MS = 250L

    /** At most one read per this interval, however many events the screen sends. */
    private const val THROTTLE_MS = 500L

    private const val MAX_NODES = 400

    /** Codes already tried (and the port they were tried on), newest last. */
    private const val REMEMBER = 8

    private val main = Handler(Looper.getMainLooper())
    private val tried = ArrayDeque<String>()
    private var lastRead = 0L
    private var reading = false

    /** Whether this event comes from a Settings screen that might be the pairing window. */
    fun isSettings(packageName: String?): Boolean = packageName != null && packageName in SETTINGS_PACKAGES

    /** Called for every accessibility event; it decides whether the screen is worth reading. */
    fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (!isSettings(event.packageName?.toString())) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            -> Unit
            else -> return
        }
        val now = SystemClock.uptimeMillis()
        if (reading || now - lastRead < THROTTLE_MS) return
        lastRead = now
        reading = true
        main.postDelayed({ read(service) }, SETTLE_MS)
    }

    /** Forgets nothing; only used by tests of the parsing path. */
    internal fun forget() {
        tried.clear()
        lastRead = 0L
    }

    private fun read(service: AccessibilityService) {
        reading = false
        val texts = try {
            windowTexts(service)
        } catch (e: Exception) {
            Log.w(TAG, "could not read the Settings window", e)
            return
        }
        if (texts.isEmpty()) return
        if (!PairingScreenText.pairingWindow(texts)) return
        val screen = PairingScreenText.read(texts)
        val code = screen.code ?: return
        val key = (screen.port ?: 0).toString() + ":" + code
        if (key in tried) return
        remember(key)
        Log.i(TAG, "read a pairing code on screen (port ${screen.port ?: "not shown"}); pairing")
        AdbAutoPair.start(service, screen.port, code, AdbAutoPair.SOURCE_ACCESSIBILITY)
    }

    private fun remember(key: String) {
        tried.addLast(key)
        while (tried.size > REMEMBER) tried.removeFirst()
    }

    /**
     * Every text of every Settings window, plus the active window's own tree: the dialog can be its own window, and on
     * some builds the code sits in the single active root only.
     */
    private fun windowTexts(service: AccessibilityService): List<String> {
        val out = LinkedHashSet<String>()
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        for (window in windows) {
            val root = runCatching { window.root }.getOrNull() ?: continue
            if (!isSettings(root.packageName?.toString())) continue
            out += texts(root)
        }
        val active = runCatching { service.rootInActiveWindow }.getOrNull()
        if (active != null && isSettings(active.packageName?.toString())) out += texts(active)
        return out.toList()
    }

    /** The words of one window: every node's text, in breadth-first order, up to [MAX_NODES] nodes. */
    private fun texts(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            for (i in 0 until node.childCount) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.addLast(it) }
            }
        }
        return out
    }
}
