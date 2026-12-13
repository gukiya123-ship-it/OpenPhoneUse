package com.phoneuse.ui.chat

import androidx.compose.material3.DrawerValue
import com.phoneuse.ui.DrawerKeyboard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The menu: the daisy at the top, the conversations in between, and the settings button pinned at the bottom-left
 * where a thumb reaches it — with the keyboard behaviour of the previous build left alone.
 */
class DrawerContentTest {

    private val source: String by lazy { file("src/main/java/com/phoneuse/ui/chat/DrawerContent.kt").readText() }

    @Test fun theMenuOpensWithTheDaisy() {
        assertTrue(source.contains("DaisyAvatar("))
        assertTrue(source.contains("DaisyBrand.name()"))
        assertTrue(source.contains("DaisyBrand.tagline()"))
        // The menu no longer says the old name anywhere.
        assertFalse(source.contains("OpenPhoneUse"))
        assertFalse(source.contains("\"폰유즈\""))
    }

    @Test fun settingsSitsBelowTheConversationList() {
        // The list scrolls; settings is the fixed row under it, so it is written after the list in the layout and
        // takes the user straight to the settings screen.
        val list = source.indexOf("LazyColumn(")
        val settings = source.indexOf("onClick = onSettings")
        assertTrue("the conversation list is missing", list >= 0)
        assertTrue("the settings button is missing", settings >= 0)
        assertTrue("settings must come after the list", settings > list)
        // It is the account line's row that holds it, at the bottom of the column.
        assertTrue(source.contains("onSettings: () -> Unit"))
    }

    @Test fun theDrawerStillTakesTheKeyboardDownWithIt() {
        // Commit aedcb09's behaviour: opening the menu drops the caret and the soft keyboard.
        assertTrue(DrawerKeyboard.hides(DrawerValue.Open))
        assertFalse(DrawerKeyboard.hides(DrawerValue.Closed))
    }

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")
}
