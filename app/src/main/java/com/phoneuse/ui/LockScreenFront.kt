package com.phoneuse.ui

/**
 * Whether Daisy's own screen comes back over the lock screen when the display comes back (v0.0.63, the owner:
 * "패치했는데도 왜 잠금화면 걸려? 화면 껐다 켜면 그렇게 걸려").
 *
 * v0.0.62 asked the window to be drawn over the keyguard once, in `onCreate`. On a Galaxy that is not enough: the
 * screen going off stops the activity and the keyguard comes up first when the display does, so the app has to ask
 * again at that moment — and, when the phone locked while this screen was the one up, it has to be the one that asks
 * for the screen back instead of leaving the keyguard there.
 *
 * The rules are kept here, without an Android type, so they can be read and tested without a phone.
 */
object LockScreenFront {

    /**
     * How recently the screen has to have been paused for the display going off to count as "this screen was up".
     * A display that goes dark pauses the activity as it does so; a screen the user (or the agent) left for another
     * app was paused long before the phone locked, so it never comes back by itself.
     */
    const val PAUSED_AT_OFF_MS = 1_500L

    /**
     * Whether this screen was the one up when the display went off.
     *
     * [hadFocus]: the window still had the focus. [leftByUser]: the user went somewhere else themselves (Home, the
     * recents, another app), which is not a lock. [finishing]: the screen is going away anyway.
     * [sincePauseMs]: how long ago the activity paused.
     */
    fun wasUpWhenDisplayWentOff(
        hadFocus: Boolean,
        leftByUser: Boolean,
        finishing: Boolean,
        sincePauseMs: Long,
    ): Boolean {
        if (finishing) return false
        if (hadFocus) return true
        // The keyguard stops the activity on the way to a dark screen, so the pause is only a moment old; a pause
        // that old and not the user's own leaving is what a lock looks like from here.
        return !leftByUser && sincePauseMs in 0..PAUSED_AT_OFF_MS
    }

    /**
     * Whether the display coming back should come back to Daisy: it was this screen that was up, or a call is going
     * (the call screen is where the user talks, and only this app can show it).
     */
    fun comesBackToDaisy(wasUp: Boolean, callActive: Boolean): Boolean = wasUp || callActive

    /**
     * Whether the screen should ask for itself back above the keyguard: only when the keyguard is actually up.
     * On an unlocked phone there is nothing in the way, and asking would only pull the app forward for nothing.
     */
    fun reclaimsScreen(comesBackToDaisy: Boolean, keyguardLocked: Boolean): Boolean =
        comesBackToDaisy && keyguardLocked
}
