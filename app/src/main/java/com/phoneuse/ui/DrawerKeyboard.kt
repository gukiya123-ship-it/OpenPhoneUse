package com.phoneuse.ui

import androidx.compose.material3.DrawerValue

/**
 * The conversation list covers the composer while the menu is out, so the composer must not keep the caret: when
 * the menu opens — tapped with `≡` or swiped in — the caret lets go and the soft keyboard goes down, instead of
 * staying up over the list.
 */
object DrawerKeyboard {

    /**
     * Whether the drawer moving to [target] takes the keyboard with it. It is asked of the target (where the
     * drawer is heading) rather than of its settled value, so the keyboard is already down while the list slides
     * in, not after it has arrived.
     */
    fun hides(target: DrawerValue): Boolean = target == DrawerValue.Open
}
