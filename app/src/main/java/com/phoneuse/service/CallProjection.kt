package com.phoneuse.service

/**
 * Screen capture for a live view (v0.0.81; v0.0.82 for plain tasks too): when a call, the on-device voice line or a
 * plain task ([TaskScreenStream]) starts and no real-time picture route is up yet, the system's screen-share consent
 * dialog is put up once per session so the continuous MediaProjection mirror starts at once and screen frames
 * arrive at 1 fps without any further setup. A refusal leaves the existing accessibility-screenshot fallback.
 *
 * Skipped when the mirror is already attached, and on Android 14+ when the accessibility window capture is ready:
 * that route photographs the app's own window with nothing to consent to and nothing to flicker. Pure decision
 * function [shouldPrompt], so the rule is tested without a phone.
 */
object CallProjection {
    @Volatile
    private var asked = false
    private var liveProjection: android.media.projection.MediaProjection? = null

    internal fun attachedLive(projection: android.media.projection.MediaProjection?) {
        liveProjection = projection
    }

    internal fun endLive(context: android.content.Context) {
        if (liveProjection != null && liveProjection === VirtualDisplaySupport.projection) {
            ProjectionService.stop(context)
        }
        liveProjection = null
        reset()
    }

    /** A new session (a call or a plain task) starts: allow one consent prompt again (v0.0.82). */
    fun reset() {
        asked = false
    }

    /** Whether this session already put the consent dialog up (for tests and debugging). */
    val askedThisSession: Boolean get() = asked

    /** True when the consent dialog should be put up: no mirror yet and no flicker-free window capture. */
    fun shouldPrompt(projectionActive: Boolean, windowCaptureReady: Boolean): Boolean =
        !projectionActive && !windowCaptureReady

    /**
     * Puts up the screen-share consent once per call when needed. Returns true when the dialog was started.
     * Never throws: a refused activity start (background restrictions) leaves the accessibility screenshot fallback.
     */
    fun maybeStart(context: android.content.Context): Boolean {
        if (asked) return false
        val active = runCatching { VirtualDisplaySupport.isActive() }.getOrDefault(false)
        val windowReady = runCatching {
            val svc = PhoneUseAccessibilityService.instance
            svc != null && svc.isConnectionLive() && svc.controller.windowCaptureReady()
        }.getOrDefault(false)
        if (!shouldPrompt(active, windowReady)) return false
        asked = true
        return runCatching {
            val live = com.phoneuse.voice.JoyrideSession.window
            if (live == null) ProjectionPermissionActivity.start(context.applicationContext)
            else ProjectionPermissionActivity.start(context.applicationContext, live.deadline)
            true
        }.getOrDefault(false)
    }
}
