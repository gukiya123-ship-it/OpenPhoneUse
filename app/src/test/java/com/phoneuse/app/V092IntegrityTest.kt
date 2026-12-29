package com.phoneuse.app

import com.phoneuse.overlay.PipDragAccumulator
import com.phoneuse.overlay.PipDelta
import com.phoneuse.overlay.SystemPipPolicy
import com.phoneuse.ui.split.WorkspacePrefs
import com.phoneuse.virtual.BackgroundDisplayPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.92 — the v0.0.91 start crash: record it, recover from it, and take the NaN / bad-size / uncaught-overlay
 * paths out of the launch and preview code.
 *
 * 1. CrashGuard: an uncaught-exception handler writes the stack (file + prefs) before the process ends; the next
 *    start sees the pending flag and turns on SAFE MODE — preview toggle `wanted=false`, background display not
 *    auto-restored (`on=false`) — and posts the recorded stack as a silent notification.
 * 2. Every NaN / infinite / out-of-range value the preview and virtual-display code can meet (stored mini-card
 *    position or width, drag/pinch deltas, frame aspect, window size, viewport) falls back safely instead of
 *    reaching `roundToInt()` ("Cannot round NaN value"), `WindowManager` or `ImageReader`.
 * 3. Overlay / preview / background-display launch work is guarded so one failing piece cannot kill the process.
 */
class V092IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- CrashGuard

    @Test fun theCrashTextKeepsWhenThreadAndTheWholeStack() {
        val error = IllegalStateException("boom", IllegalArgumentException("cause-root"))
        val text = CrashGuardPolicy.describe("main", error, 0L)
        assertTrue(text.contains("time="))
        assertTrue(text.contains("thread=main"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))
        assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException: cause-root"))
        assertTrue(text.contains("at com.phoneuse.app.V092IntegrityTest"))
    }

    @Test fun theNotificationExcerptIsShortAndReadable() {
        val stack = "time=2026-12-26 00:20:00\nthread=main\njava.lang.IllegalArgumentException: Cannot round NaN value.\n" +
            "\tat androidx.compose.ui.unit.DpKt.roundToInt(Dp.kt:1)\n" +
            "\tat com.phoneuse.ui.split.WorkViewerKt.PhoneMiniViewer(WorkViewer.kt:672)\n" +
            "\n\tat line5\n\tat line6\n\tat line7\n\tat line8\n"
        val excerpt = CrashGuardPolicy.excerpt(stack, maxLines = 3, maxChars = 200)
        assertFalse(excerpt.contains("time="))
        assertFalse(excerpt.contains("thread="))
        assertTrue(excerpt.startsWith("java.lang.IllegalArgumentException: Cannot round NaN value."))
        assertTrue(excerpt.lines().size <= 3)
        assertTrue(CrashGuardPolicy.excerpt(stack, maxLines = 20, maxChars = 40).length <= 41)
        assertEquals("abc", CrashGuardPolicy.keep("abc", 10))
        assertEquals(10, CrashGuardPolicy.keep("x".repeat(50), 10).length)
    }

    @Test fun safeModeIsOnlyForARecordedCrash() {
        assertFalse(CrashGuardPolicy.safeMode(false))
        assertTrue(CrashGuardPolicy.safeMode(true))
    }

    @Test fun theGuardIsInstalledFirstAndResetsOnlyThePreviewState() {
        val app = main("PhoneUseApp.kt")
        val installAt = app.indexOf("CrashGuard.install(this)")
        val recoverAt = app.indexOf("CrashGuard.recoverIfNeeded(this)")
        val graphAt = app.indexOf("AppGraph.init(this)")
        assertTrue(installAt > 0 && recoverAt > installAt)
        assertTrue("the crash guard must be in front of every other launch hook", recoverAt < graphAt)

        val guard = main("app/CrashGuard.kt")
        assertTrue(guard.contains("Thread.setDefaultUncaughtExceptionHandler"))
        assertTrue(guard.contains("filesDir, FILE_DIR"))
        assertTrue(guard.contains("writeText(text)"))
        assertTrue(guard.contains(".commit()"))
        // Safe mode: the preview toggle off and the background display not restored at launch...
        assertTrue(guard.contains("putBoolean(PIP_WANTED, false)"))
        assertTrue(guard.contains("putBoolean(BG_ON, false)"))
        assertTrue(guard.contains("remove(BG_ID)"))
        assertTrue(guard.contains("remove(BG_ROUTE)"))
        // ...and nothing of the user's keys, conversations or the background-display preference.
        assertFalse(guard.contains("background_keep_alive"))
        assertFalse(guard.contains("prefer_background"))
        assertFalse(guard.contains("dropAll"))
        assertFalse(guard.contains("clear()"))
        // The stack is posted as a silent, minimum-importance, self-written channel even though ordinary app
        // notifications are switched off.
        assertTrue(guard.contains("IMPORTANCE_MIN"))
        assertTrue(guard.contains("nm.notify(NOTIFY_ID, notification)"))
    }

    @Test fun everyLaunchHookIsGuardedSoOneFailureCannotStopTheAppOpening() {
        val app = main("PhoneUseApp.kt")
        for (hook in listOf(
            "SystemPip.init(this)", "SystemPip.start(this)", "BackgroundDisplay.initState(this)",
            "ShellAccess.init(this)", "AppGraph.init(this)", "BackgroundFeedGuard", // placeholder never matches below
        )) {
            if (hook == "BackgroundFeedGuard") continue
            val at = app.indexOf(hook)
            assertTrue("$hook missing", at > 0)
            val lineStart = app.lastIndexOf('\n', at) + 1
            val line = app.substring(lineStart, app.indexOf('\n', at))
            assertTrue("$hook is not guarded: $line", line.contains("runCatching"))
        }
    }

    // ---------------------------------------------------------------- NaN / bad sizes

    @Test fun aNaNWindowSizeFallsBackToTheDefaultCard() {
        val (w, h) = SystemPipPolicy.windowSize(Float.NaN, 3f, Float.NaN)
        assertEquals((216f * 3f).toInt(), w)
        assertEquals((w / (720f / 1600f)).toInt(), h)
        // Infinity / zero / absurd inputs never reach WindowManager as-is.
        val (w2, h2) = SystemPipPolicy.windowSize(Float.POSITIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY)
        assertTrue(w2 in 1..4096 && h2 in 1..4096)
        val (w3, h3) = SystemPipPolicy.windowSize(-5f, 3f, 0f)
        assertTrue(w3 in 1..4096 && h3 in 1..4096)
        val (w4, h4) = SystemPipPolicy.windowSize(1e9f, 1e9f, 1e9f)
        assertTrue(w4 in 1..4096 && h4 in 1..4096)
        val (w5, h5) = SystemPipPolicy.windowSize(216f, 3f, 0.45f)
        assertEquals((216f * 3f).toInt(), w5)
        assertEquals((w5 / 0.45f).toInt(), h5)
    }

    @Test fun theMiniCardNeverKeepsANaNWidthOrPosition() {
        assertEquals(WorkspacePrefs.MINI_W_DP, WorkspacePrefs.clampMiniWidth(Float.NaN, 400f), 0f)
        assertEquals(WorkspacePrefs.MINI_W_DP, WorkspacePrefs.clampMiniWidth(Float.NaN, Float.NaN), 0f)
        assertEquals(WorkspacePrefs.MINI_MIN_W_DP, WorkspacePrefs.clampMiniWidth(10f, 400f), 0f)
        assertEquals(400f, WorkspacePrefs.clampMiniWidth(9999f, 400f), 0f)
        assertEquals(WorkspacePrefs.MINI_MIN_W_DP, WorkspacePrefs.clampMiniWidth(200f, Float.NaN), 0f)
        // placeIn: the offset later goes through roundToInt(), which throws on NaN.
        assertTrue(WorkspacePrefs.placeIn(Float.NaN, 1000f, 300f).isFinite())
        assertEquals(0f, WorkspacePrefs.placeIn(0.5f, Float.NaN, 300f), 0f)
        assertEquals(0f, WorkspacePrefs.placeIn(0.5f, 1000f, Float.POSITIVE_INFINITY), 0f)
        assertEquals(350f, WorkspacePrefs.placeIn(0.5f, 1000f, 300f), 0f)
        // fractionOf: what gets stored is never NaN.
        assertEquals(0f, WorkspacePrefs.fractionOf(Float.NaN, 1000f, 300f), 0f)
        assertEquals(0f, WorkspacePrefs.fractionOf(100f, Float.NaN, 300f), 0f)
        assertEquals(0f, WorkspacePrefs.fractionOf(100f, 1000f, Float.NaN), 0f)
        assertEquals(0.2f, WorkspacePrefs.fractionOf(140f, 1000f, 300f), 1e-6f)
    }

    @Test fun aNaNDragDeltaMovesNothing() {
        val acc = PipDragAccumulator()
        assertEquals(PipDelta(0, 0), acc.step(Float.NaN, 5f))
        assertEquals(PipDelta(0, 0), acc.step(4f, Float.NEGATIVE_INFINITY))
        // The sub-pixel remainder still works as before.
        assertEquals(PipDelta(0, 0), acc.step(0.4f, 0.4f))
        assertEquals(PipDelta(1, 1), acc.step(0.8f, 0.8f))
        assertEquals(PipDelta(0, 0), acc.step(0.2f, 0.2f))
    }

    @Test fun theVirtualDisplayViewportStaysInsideThePlatformLimits() {
        for ((w, h) in listOf(1 to 1, 79 to 5000, 5000 to 5000, 4000 to 100, 1080 to 2340)) {
            val (vw, vh, dpi) = BackgroundDisplayPolicy.viewportFor(w, h, 480)
            assertTrue("$w x $h -> $vw x $vh", vw in 1..2048 && vh in 1..2048)
            assertTrue(dpi in 72..1000)
        }
        assertEquals(
            Triple(BackgroundDisplayPolicy.DEFAULT_WIDTH, BackgroundDisplayPolicy.DEFAULT_HEIGHT, BackgroundDisplayPolicy.DEFAULT_DPI),
            BackgroundDisplayPolicy.viewportFor(0, 100, 480),
        )
        assertEquals(
            Triple(BackgroundDisplayPolicy.DEFAULT_WIDTH, BackgroundDisplayPolicy.DEFAULT_HEIGHT, BackgroundDisplayPolicy.DEFAULT_DPI),
            BackgroundDisplayPolicy.viewportFor(100, 100, 0),
        )
        // A normal portrait card keeps its size and the phone-like density.
        assertEquals(Triple(648, 1440, 324), BackgroundDisplayPolicy.viewportFor(648, 1440, 480))
    }

    // ---------------------------------------------------------------- guarded code paths

    @Test fun thePreviewAndDisplayPathsAreGuardedAtTheSource() {
        val viewer = main("ui/split/WorkViewer.kt")
        assertTrue(viewer.contains("rawX.isFinite()"))
        assertTrue(viewer.contains("rawY.isFinite()"))
        assertTrue(viewer.contains("aspectRaw.isFinite()"))
        assertTrue(viewer.contains("if (deltaDp.isFinite()) widthDp"))
        assertTrue(viewer.contains("if (zoom.isFinite() && zoom > 0f && zoom != 1f)"))
        assertTrue(viewer.contains("runCatching { com.phoneuse.virtual.BackgroundDisplay.scheduleResize(w, h) }"))

        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("runCatching { showWindowNow() }"))
        assertTrue(pip.contains("runCatching { recomputeNow() }"))
        assertTrue(pip.contains("runCatching { applySizeNow() }"))
        assertTrue(pip.contains("if (!dx.isFinite() || !dy.isFinite()) return"))
        assertTrue(pip.contains("if (!scale.isFinite() || scale <= 0f || scale == 1f) return"))

        val card = main("overlay/PipCard.kt")
        assertTrue(card.contains("if (deltaDp.isFinite()) onResize(deltaDp)"))

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("resize: the virtual display resize failed"))
        assertTrue(display.contains("if (width <= 0 || height <= 0 || dpi <= 0) return@withContext false"))
        assertTrue(display.contains("val bw = rawW.coerceIn(1, 4096)"))

        val owner = main("overlay/OverlayLifecycleOwner.kt")
        assertTrue(owner.contains("runCatching { if (registry.currentState != Lifecycle.State.DESTROYED) registry.currentState = Lifecycle.State.RESUMED }"))
        assertTrue(owner.contains("runCatching { if (registry.currentState != Lifecycle.State.DESTROYED) registry.currentState = Lifecycle.State.CREATED }"))

        val prefs = main("ui/split/WorkspacePrefs.kt")
        assertTrue(prefs.contains("finiteFraction"))
        assertTrue(prefs.contains("if (!x.isFinite() || !y.isFinite()) return"))
        assertTrue(prefs.contains("if (!position.isFinite() || !room.isFinite() || !window.isFinite()) return 0f"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 100"))
        assertTrue(build.contains("versionName = \"0.1.00\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.92] - 2026-12-26"))
        assertTrue(changelog.contains("## [0.0.91] - 2026-12-25"))
    }
}
