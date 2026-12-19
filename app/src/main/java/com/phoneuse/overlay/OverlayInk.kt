package com.phoneuse.overlay

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.WindowManager

/**
 * The SYSTEM_ALERT_WINDOW fallback of the click-through guide layer (v0.0.80).
 *
 * [GuideOverlay] normally draws inside the accessibility service's own window (`TYPE_ACCESSIBILITY_OVERLAY`), which
 * needs no extra grant. While the accessibility service is switched off or reconnecting, live calls and chat answers
 * still want to point at the screen — a box, a circle, an arrow or a text bubble over the app the user is in. This
 * layer is the same renderer ([ScreenGuide]) hosted in a `TYPE_APPLICATION_OVERLAY` window, the one
 * `SYSTEM_ALERT_WINDOW` ("다른 앱 위에 표시") grants, and is added with `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` so
 * the user's finger still reaches the app underneath: it is paint only, exactly like the accessibility layer.
 *
 * The layer is made the first time a mark is shown and removed as soon as the last mark expires, so an idle phone
 * carries no window.
 */
object OverlayInk {
    private const val TAG = "PhoneUse"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var layer: GuideOverlay? = null

    /** Called once at app start with the application context. */
    fun init(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    /** Whether the system lets this app draw over other apps right now. */
    fun canDraw(context: Context? = appContext): Boolean =
        context != null && runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    /**
     * Puts [items] up on the system overlay layer. False when the permission is not granted or the window could not
     * be added; a call made off the main thread cannot know yet and answers true like [GuideOverlay.show].
     */
    fun show(items: List<GuideItem>, replace: Boolean = true, context: Context? = appContext): Boolean {
        if (items.isEmpty()) return true
        val ctx = context ?: return false
        if (!canDraw(ctx)) return false
        if (appContext == null) appContext = ctx.applicationContext
        val existing = layer ?: GuideOverlay(
            ctx.applicationContext,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
        ).also { layer = it }
        return runCatching { existing.show(items, replace) }.getOrElse {
            Log.w(TAG, "the system overlay ink layer could not show marks", it)
            false
        }
    }

    /** Takes every mark down now (the window goes with the last one). */
    fun clear() {
        runCatching { layer?.clear() }
    }

    /** The marks the fallback layer is drawing right now. */
    fun marks(): List<GuideItem> = layer?.marks?.value ?: emptyList()

    /** Keeps the layer out of a capture that would photograph it (same contract as [GuideOverlay.hiddenForCapture]). */
    suspend fun <T> hiddenForCapture(block: suspend () -> T): T = layer?.hiddenForCapture(block) ?: block()

    /** Frees the window and the Compose tree (test reset / full wipe). */
    fun destroy() {
        runCatching { layer?.destroy() }
        layer = null
    }
}
