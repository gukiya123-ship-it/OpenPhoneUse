package com.phoneuse.ui

import androidx.compose.material3.DrawerValue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu takes the keyboard with it: opening the drawer drops the caret, closing it leaves typing alone. */
class DrawerKeyboardTest {

    @Test fun openingTheMenuTakesTheKeyboard() {
        assertTrue(DrawerKeyboard.hides(DrawerValue.Open))
    }

    @Test fun aClosedMenuLeavesTheComposerItsCaret() {
        assertFalse(DrawerKeyboard.hides(DrawerValue.Closed))
    }
}
