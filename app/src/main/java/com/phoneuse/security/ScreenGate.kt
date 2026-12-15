package com.phoneuse.security

/**
 * What a step may ask of the lock screen (v0.0.62, the owner's request).
 *
 * A conversation is this app's own screen: the chat reads and answers, the call listens and speaks, and none of it
 * needs the keyguard to go away. Those turns run the same on a locked phone as on an unlocked one — the window is
 * simply drawn over the lock screen (MainActivity · BubbleAskActivity), so an answer is not held back until the phone
 * is unlocked, and a phone that locks in the middle of a conversation keeps talking.
 *
 * Only a step that actually operates another app needs the phone open, because the app it touches sits behind the
 * keyguard. That, and only that, is when the saved PIN is typed for the user — and only with 설정 › 잠금 자동 해제 on.
 *
 * Kept here, without any Android type, so the rule can be read and tested without a device.
 */
object ScreenGate {

    /** What the step about to run is doing. */
    enum class Step {
        /** The chat answering, a card being filled, a voice turn: this app's own screen. */
        CONVERSATION,

        /** Touching another app — a tap, a swipe, a field on its screen. Only this can need the phone open. */
        DEVICE,
    }

    /**
     * Whether this step should unlock the phone before it touches anything.
     *
     * [autoUnlock]: the user turned 잠금 자동 해제 on and saved a PIN. [locked]: the keyguard is up right now.
     */
    fun needsUnlock(step: Step, autoUnlock: Boolean, locked: Boolean): Boolean =
        step == Step.DEVICE && autoUnlock && locked
}
