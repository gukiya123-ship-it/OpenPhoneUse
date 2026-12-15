package com.phoneuse.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.63: the lock-screen behaviour is only real if the manifest says it, not just the code. The three screens the user
 * talks to Daisy through — the chat, the floating button's order sheet, the assistant's sheet — and the widgets' ask
 * sheet are declared over the keyguard, and MainActivity asks for the window again whenever the display comes back.
 */
class LockScreenConfigTest {

    @Test fun everyScreenTheUserTalksThroughIsDeclaredOverTheKeyguard() {
        val manifest = file("src/main/AndroidManifest.xml").readText()
        val activities = manifest.split("<activity").drop(1).associateBy { block ->
            Regex("android:name=\"([^\"]+)\"").find(block)?.groupValues?.get(1).orEmpty()
        }
        for (name in listOf(
            ".ui.MainActivity",
            ".overlay.BubbleAskActivity",
            ".assist.AssistVoiceActivity",
            ".widget.QuickAskActivity",
        )) {
            val block = activities[name] ?: error("no <activity> for $name")
            assertTrue(
                "$name must be declared android:showWhenLocked=\"true\"",
                Regex("android:showWhenLocked=\"true\"").containsMatchIn(block.substringBefore('>')),
            )
        }
    }

    @Test fun theDisplayComingBackAsksForTheWindowAgain() {
        val source = file("src/main/java/com/phoneuse/ui/MainActivity.kt").readText()
        // The receiver and both halves of it.
        assertTrue(source.contains("Intent.ACTION_SCREEN_OFF"))
        assertTrue(source.contains("Intent.ACTION_SCREEN_ON"))
        assertTrue(source.contains("LockScreenFront.wasUpWhenDisplayWentOff"))
        assertTrue(source.contains("LockScreenFront.reclaimsScreen"))
        // The request itself is made again: in onCreate, on every resume, and when the display comes back.
        assertTrue(source.contains("window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)"))
        assertTrue(source.contains("setShowWhenLocked(true)"))
        val onCreate = source.substringAfter("override fun onCreate").substringBefore("override fun onNewIntent")
        assertTrue("onCreate must keep the window over the keyguard", onCreate.contains("keepOverKeyguard()"))
        val onResume = source.substringAfter("override fun onResume").substringBefore("override fun onPause")
        assertTrue("onResume must ask again", onResume.contains("keepOverKeyguard()"))
        val comesBack = source.substringAfter("private fun onDisplayComesBack").substringBefore("private fun bringForwardIntent")
        assertTrue("the display coming back must ask again", comesBack.contains("keepOverKeyguard()"))
    }

    @Test fun theScreenIsNotWokenUpByTheLockHandlingItself() {
        // turnScreenOn belongs to the wake word alone: the lock handling only runs when the display is already on.
        val source = file("src/main/java/com/phoneuse/ui/LockScreenFront.kt").readText()
        assertTrue(!source.contains("turnScreenOn"))
    }

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")
}
