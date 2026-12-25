package com.phoneuse.virtual

import android.content.pm.ActivityInfo

/**
 * v0.0.90 (Mika's `DisplayOrientation`): the rotation the background display should take for the app on top of it.
 *
 * `STEAL_TOP_FOCUS_DISABLED` keeps the user's main screen focus, but on some builds the system then stops honouring
 * the background activity's rotation request — a landscape app (a video, a game, a wide dialog) stays squeezed into
 * the portrait buffer. The shell watches the top task's window (its letterboxed app bounds, or the orientation the
 * activity asked for) and freezes our own display to the matching rotation; frames come upright and the PIP window
 * takes the landscape shape by itself (see `BackgroundDisplay.currentRotation` / `SystemPip.applySize`).
 *
 * Pure logic (no Android classes at runtime): rotation is 0/1/2/3 for ROTATION_0/90/180/270; a quarter turn swaps
 * the logical width and height of the fixed physical buffer. Returns the rotation to freeze to, or null when the
 * display is already right (or nothing tells us what the app wants).
 */
object DisplayOrientation {
    fun rotation(
        bufferWidth: Int,
        bufferHeight: Int,
        current: Int,
        appWidth: Int,
        appHeight: Int,
        requestedOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
    ): Int? {
        if (bufferWidth == bufferHeight) return null
        val appLandscape = when {
            appWidth > 0 && appHeight > 0 && appWidth != appHeight -> appWidth > appHeight
            else -> requestedLandscape(requestedOrientation) ?: return null
        }
        val naturalLandscape = bufferWidth > bufferHeight
        val currentLandscape = if (current % 2 == 0) naturalLandscape else !naturalLandscape
        if (currentLandscape == appLandscape) return null
        return if (naturalLandscape == appLandscape) 0 else 1
    }

    private fun requestedLandscape(orientation: Int): Boolean? = when (orientation) {
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE -> true
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT -> false
        else -> null
    }
}
