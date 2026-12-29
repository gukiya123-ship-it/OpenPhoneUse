package com.phoneuse.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.93 — the actual cause of the v0.0.91 start crash, as recorded on the device by the v0.0.92 CrashGuard:
 *
 *   IllegalStateException: ViewTreeLifecycleOwner not found from com.phoneuse.overlay.PipTouchRoot{...}
 *     at androidx.compose.ui.platform.WindowRecomposer_androidKt.createLifecycleAwareWindowRecomposer
 *
 * v0.0.89 wrapped the overlay's ComposeView in the PipTouchRoot FrameLayout (to see raw touch positions) and set the
 * ViewTree owners on the ComposeView only. The overlay window's ROOT view is the PipTouchRoot frame, and Compose's
 * window recomposer looks the owners up from the root view — so composing the system overlay PIP threw, and with
 * `[화면]` on (`wanted=true` persisted) every launch died at once.
 *
 * The fix: the ViewTree owners are set on the PipTouchRoot root view before the ComposeView is added to it.
 */
class V093IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun theOverlayRootViewCarriesTheViewTreeOwnersComposeLooksUp() {
        val pip = main("overlay/SystemPip.kt")
        // The root view of the overlay window is the PipTouchRoot frame, and it gets all three owners...
        val rootBlock = pip.substringAfter("val v = PipTouchRoot(ctx).apply {").substringBefore("manager.addView")
        assertTrue(rootBlock.contains("setViewTreeLifecycleOwner(owner)"))
        assertTrue(rootBlock.contains("setViewTreeSavedStateRegistryOwner(owner)"))
        assertTrue(rootBlock.contains("setViewTreeViewModelStoreOwner(owner)"))
        // ...before the ComposeView is attached inside it.
        assertTrue(rootBlock.contains("addView(compose, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))"))
        assertTrue(
            "the owners must be set before the ComposeView is attached",
            rootBlock.indexOf("setViewTreeLifecycleOwner(owner)") < rootBlock.indexOf("addView(compose"),
        )
        // The ComposeView keeps its own owners as well.
        val composeBlock = pip.substringAfter("val compose = ComposeView(ctx).apply {").substringBefore("val v = PipTouchRoot")
        assertTrue(composeBlock.contains("setViewTreeLifecycleOwner(owner)"))
        assertTrue(composeBlock.contains("setViewTreeSavedStateRegistryOwner(owner)"))
        assertTrue(composeBlock.contains("setViewTreeViewModelStoreOwner(owner)"))
        // The old one-layer form (owners on the ComposeView only, no owners on the root) must never come back.
        assertFalse(pip.contains("val v = PipTouchRoot(ctx).apply { addView(compose, android.widget.FrameLayout.LayoutParams(MATCH, MATCH)) }"))
    }

    @Test fun theCrashGuardFromV092StaysInPlace() {
        val guard = main("app/CrashGuard.kt")
        assertTrue(guard.contains("Thread.setDefaultUncaughtExceptionHandler"))
        assertTrue(guard.contains("putBoolean(PIP_WANTED, false)"))
        val app = main("PhoneUseApp.kt")
        assertTrue(app.contains("CrashGuard.install(this)"))
        assertTrue(app.contains("CrashGuard.recoverIfNeeded(this)"))
        assertEquals(1, Regex("CrashGuard\\.install\\(this\\)").findAll(app).count())
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 100"))
        assertTrue(build.contains("versionName = \"0.1.00\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.93] - 2026-12-26"))
        assertTrue(changelog.contains("## [0.0.92] - 2026-12-26"))
        assertTrue(changelog.contains("ViewTreeLifecycleOwner not found from com.phoneuse.overlay.PipTouchRoot"))
    }
}
