package com.phoneuse.app

/**
 * Settings › 빠른 스크롤 as the controller reads it (v0.0.55).
 *
 * On, a list that can move itself does: `ACTION_SCROLL_FORWARD` crosses a screen in one step, which is what the owner
 * asked for ("최고 속도"). Off, every scroll is the finger's eased swipe. A view that refuses the action still gets the
 * swipe, so no screen can end up unscrollable because of the setting.
 *
 * A plain flag read by [com.phoneuse.service.AccessibilityDeviceController], set once at startup and again whenever the
 * switch changes; the controller must not read DataStore in the middle of a step.
 */
object FastScroll {
    @Volatile
    var on: Boolean = true
}
