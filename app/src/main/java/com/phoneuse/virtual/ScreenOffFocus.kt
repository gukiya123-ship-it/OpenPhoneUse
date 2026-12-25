package com.phoneuse.virtual

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.WindowManager

/**
 * v0.0.90 (Mika's `ScreenOffFocusActivity`): the blank window shown on the tiny temporary display while the main
 * screen is off. It shows nothing and takes no touches — it only exists so the system has a focused window on
 * Android 16+ (v0.0.90 live check: Android 17 / SDK 37) when display 0 is dark.
 */
class ScreenOffFocusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 36 || display?.name != ScreenOffFocus.NAME) {
            finishAndRemoveTask()
            return
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
                WindowManager.LayoutParams.FLAG_SECURE,
        )
    }
}

/**
 * v0.0.90 (Mika's `ScreenOffFocus`): with the main screen off, Android 16+ can be left with no focused window, and
 * the accessibility controller then skips window updates for every display — a background task would stop seeing
 * the screen it works on. The task display must not steal focus (the user's screen still has to work when it comes
 * back on), so while the main screen is off a tiny temporary display holding one blank focusable window of ours
 * provides the focus window instead. It is shared by every task display, and closed as soon as the main screen is
 * on again or the last task display is released. State changes run one at a time on this object's own thread.
 *
 * [registerMainWatch] is called on that thread with a handler of its looper; it returns how to stop watching.
 */
internal class ScreenOffFocus(
    private val ownDisplay: (Int) -> Boolean,
    private val mainOn: () -> Boolean,
    private val registerMainWatch: (Handler, () -> Unit) -> () -> Unit,
    private val openFocus: () -> AutoCloseable?,
) {
    private val thread = HandlerThread("daisy-screen-off-focus").apply { start() }
    private val handler = Handler(thread.looper)
    private val active = HashSet<Int>()
    private var unwatch: (() -> Unit)? = null
    private var focus: AutoCloseable? = null

    fun add(id: Int) {
        handler.post {
            if (!ownDisplay(id)) return@post
            active.add(id)
            if (unwatch == null) unwatch = registerMainWatch(handler) { update() }
            update()
        }
    }

    fun remove(id: Int) {
        handler.post { if (active.remove(id)) update() }
    }

    fun clear() {
        handler.post {
            active.clear()
            update()
        }
    }

    private fun update() {
        if (active.isEmpty()) {
            unwatch?.invoke()
            unwatch = null
        }
        if (active.isEmpty() || mainOn()) {
            val old = focus
            focus = null
            runCatching { old?.close() }
        } else if (focus == null) {
            // Without another virtual display this build keeps the task display as before; the screen read shows whether it works.
            focus = runCatching { openFocus() }
                .onFailure { Log.w(TAG, "screen-off focus unavailable: ${it.message}") }
                .getOrNull()
        }
    }

    companion object {
        const val NAME = "daisy-screen-off-focus"
        private const val TAG = "PhoneUse"
    }
}
