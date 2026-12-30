package com.phoneuse.app

import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.Personalization
import com.phoneuse.ui.chat.FAST_SCREEN_MODELS
import com.phoneuse.virtual.BackgroundDisplayPolicy
import com.phoneuse.virtual.ShizukuShellProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.88 — Mika's background structure ported, and gpt-6-luna as the fast screen-control pick:
 *
 * 1. Input injection straight into the virtual display (Mika's ShellInputOps): a binder call to the shell service
 *    sets the event's displayId and calls InputManager.injectInputEvent (touch async, keys targeted by the top task's
 *    uid, ASCII text by KeyCharacterMap), with the `input -d` shell command kept as the fallback.
 * 2. Frame engine (Mika's AgentDisplay): a frame that arrives inside the interval is processed LATER (never dropped),
 *    one whole-frame bitmap is reused, the preview is rendered upright at a short-side limit (360 px rest / 720 px
 *    while a viewer is open, 10 fps / 30 fps) and re-published at once when a viewer opens on a static screen.
 * 3. Awake (Mika's DisplayAwake/DisplayWake): with the main screen off the display's own group is woken by
 *    wakeUpWithDisplayId and the input waits out the settle time.
 * 4. The background display is brought up at the start of the run (BackgroundDisplay.ensureForTask) so the model goes
 *    straight to background_open_app — no background_mode(on=true) step in the prompt.
 * 5. Model picker: gpt-6-luna stays at the top of the list as 빠른 화면조작 추천 (it measured PASS on vision + tool
 *    calls on APIMaster #275, 2026-12-25).
 */
class V088IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun inputIsInjectedIntoTheVirtualDisplayWithTheShellCommandAsFallback() {
        assertEquals(5, ShizukuShellProtocol.TRANSACTION_INPUT)
        assertEquals(1, ShizukuShellProtocol.INPUT_TAP)
        assertEquals(2, ShizukuShellProtocol.INPUT_STROKE)
        assertEquals(3, ShizukuShellProtocol.INPUT_KEY)
        assertEquals(4, ShizukuShellProtocol.INPUT_TEXT)
        assertEquals(0, ShizukuShellProtocol.INJECT_MODE_ASYNC)
        assertEquals(1, ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_RESULT)
        assertEquals(2, ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_FINISH)

        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("ShizukuShellProtocol.TRANSACTION_INPUT -> {"))
        assertTrue(service.contains("inputManagerInstance"))
        assertTrue(service.contains("android.hardware.input.InputManagerGlobal"))
        assertTrue(service.contains("injectInputEvent"))
        assertTrue(service.contains("getMethod(\"setDisplayId\", Int::class.java)"))
        assertTrue(service.contains("private fun sendTap("))
        assertTrue(service.contains("private fun sendStroke("))
        assertTrue(service.contains("private fun sendKey("))
        assertTrue(service.contains("private fun sendText("))
        // Keys follow the input focus, not the displayId: the top task's own uid is tried first (Mika's sendKey).
        assertTrue(service.contains("private fun topTaskUid("))
        assertTrue(service.contains("getPackageUidAsUser"))
        assertTrue(service.contains("private fun injectTo("))
        // ASCII text by KeyCharacterMap (Korean and other IME text returns false → the shell command).
        assertTrue(service.contains("KeyCharacterMap.load(ShizukuShellProtocol.VIRTUAL_KEYBOARD).getEvents("))
        // A stroke is paced like a finger (~16 ms a point).
        assertTrue(service.contains("val steps = (dur / 16L).toInt().coerceIn(2, 60)"))

        val link = main("virtual/ShizukuLink.kt")
        assertTrue(link.contains("ShizukuShellProtocol.TRANSACTION_INPUT"))
        assertTrue(link.contains("suspend fun tap(displayId: Int, x: Int, y: Int): Boolean?"))
        assertTrue(link.contains("suspend fun stroke(displayId: Int, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean?"))
        assertTrue(link.contains("suspend fun key(displayId: Int, keyCode: Int): Boolean?"))
        assertTrue(link.contains("suspend fun text(displayId: Int, text: String): Boolean?"))

        val display = main("virtual/BackgroundDisplay.kt")
        // Direct injection first on the virtual display, the `input -d` command when it could not inject.
        val inject = display.substringAfter("private suspend fun injectOrInput(").substringBefore("fun noShellMessage")
        assertTrue(inject.contains("if (route == Route.VIRTUAL_DISPLAY)"))
        assertTrue(inject.contains("if (direct(id) == true) return Result.success(Unit)"))
        assertTrue(inject.contains("ShellAccess.exec(\"input -d \$id \$command\", 15_000)"))
        assertTrue(display.contains("ShizukuLink.tap(id, x, y)"))
        assertTrue(display.contains("ShizukuLink.stroke(id, x, y, x, y, 700)"))
        assertTrue(display.contains("ShizukuLink.key(id, code)"))
        assertTrue(display.contains("ShizukuLink.text(id, value)"))
    }

    @Test fun framesAreScheduledNotDroppedAndThePreviewFollowsTheViewer() {
        // Pure rules: short-side preview scaling, and the awake settle wait.
        assertEquals(0.5f, BackgroundDisplayPolicy.previewScale(720, 1600, 360), 0.0001f)
        assertEquals(1f, BackgroundDisplayPolicy.previewScale(720, 1600, 720), 0.0001f)
        assertEquals(1f, BackgroundDisplayPolicy.previewScale(320, 640, 360), 0.0001f)
        // Landscape is limited by its short side too (not a thin strip).
        assertEquals(1600 to 720, BackgroundDisplayPolicy.logicalSize(720, 1600, android.view.Surface.ROTATION_90))
        assertEquals(720 to 1600, BackgroundDisplayPolicy.logicalSize(720, 1600, android.view.Surface.ROTATION_0))
        assertTrue(ShizukuShellProtocol.mainDisplayStateOn(android.view.Display.STATE_ON) == true)
        assertTrue(ShizukuShellProtocol.mainDisplayStateOn(android.view.Display.STATE_OFF) == false)
        assertTrue(ShizukuShellProtocol.mainDisplayStateOn(android.view.Display.STATE_DOZE) == false)
        assertEquals(null, ShizukuShellProtocol.mainDisplayStateOn(99))
        assertEquals(500L, ShizukuShellProtocol.settleWait(1000L, 1000L))
        assertEquals(200L, ShizukuShellProtocol.settleWait(1300L, 1000L))
        assertEquals(0L, ShizukuShellProtocol.settleWait(2000L, 1000L))
        assertEquals(0L, ShizukuShellProtocol.settleWait(1000L, null))

        val display = main("virtual/BackgroundDisplay.kt")
        // Mika's AgentDisplay scheduling: a frame inside the interval is posted later, not closed and dropped.
        assertTrue(display.contains("private const val VIRTUAL_FRAME_GAP_MS = 100L"))
        assertTrue(display.contains("private const val INTERACTIVE_FRAME_GAP_MS = 33L"))
        assertTrue(display.contains("private const val PREVIEW_SHORT_SIDE = 360"))
        assertTrue(display.contains("private const val INTERACTIVE_SHORT_SIDE = 720"))
        val schedule = display.substringAfter("private fun scheduleFrame()").substringBefore("private val processFrame")
        assertTrue(schedule.contains("if (framePending) return"))
        assertTrue(schedule.contains("handler.postDelayed(processFrame, wait) else handler.post(processFrame)"))
        assertFalse(display.contains("if (now - lastVirtualFrameAt < VIRTUAL_FRAME_GAP_MS) return"))
        // One stride-width whole frame reused; upright + scaled in one draw; re-rendered for the interactive size.
        assertTrue(display.contains("private fun copyStridedFrame("))
        assertTrue(display.contains("private fun renderUpright("))
        assertTrue(display.contains("private val refreshPreview = Runnable {"))
        assertTrue(display.contains("fun setViewerVisible(viewer: String, visible: Boolean)"))
        assertTrue(display.contains("if (after && !before) readerHandler?.post(refreshPreview)"))
        assertTrue(display.contains("fun frameIntervalMs(): Long"))
        assertTrue(display.contains("fun previewShortSide(): Int"))

        // Every viewer tells the frame engine it is showing the background screen.
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("BackgroundDisplay.setViewerVisible(VIEWER_KEY, show && backgroundShows(i))"))
        val viewer = main("ui/split/WorkViewer.kt")
        assertTrue(viewer.contains("BackgroundDisplay.setViewerVisible(\"split_pane\", mode == WorkViewerMode.BACKGROUND)"))
        assertTrue(viewer.contains("BackgroundDisplay.setViewerVisible(\"mini_card\", show && showBg)"))
    }

    @Test fun theMainScreenOffWakeWakesOnlyOurDisplayGroup() {
        val service = main("virtual/ShizukuShellService.kt")
        assertTrue(service.contains("wakeUpWithDisplayId"))
        assertTrue(service.contains("private fun mainScreenOn()"))
        assertTrue(service.contains("private fun wakeDisplayGroup(id: Int)"))
        assertTrue(service.contains("private fun awakeBeforeUse(id: Int)"))
        assertTrue(service.contains("ShizukuShellProtocol.settleWait("))
        assertTrue(service.contains("ShellContext.SHELL_PACKAGE, id)"))
        // Woken before injecting and before starting an app, and cleared when the main screen is on.
        val inject = service.substringAfter("private fun inject(event: android.view.InputEvent").substringBefore("private fun injectTo(")
        assertTrue(inject.contains("awakeBeforeUse(displayId)"))
        val start = service.substringAfter("private fun startApp(displayId: Int, packageName: String): Int {").substringBefore("val intent = try")
        assertTrue(start.contains("awakeBeforeUse(displayId)"))
        assertTrue(service.contains("if (!mainScreenOn()) wakeDisplayGroup(id)"))
    }

    @Test fun theBackgroundDisplayIsUpBeforeTheModelsFirstStep() {
        val first = AgentPrompt.build(Personalization(), memoryOn = false, autoRemember = false, backgroundFirst = true)
        assertTrue(first.contains("the background display is already up — go straight to background_open_app"))
        assertTrue(first.contains("no background_mode(on=true) step is needed"))
        assertTrue(first.contains("the user's-screen tools are not the first move"))
        assertTrue(first.contains("background display first: background_open_app"))
        assertTrue(first.contains("background first: background_open_app"))

        val runner = main("app/AgentRunner.kt")
        val bg = runner.substringAfter("val backgroundFirst = ").substringBefore("val instructions = AgentPrompt.build(")
        assertTrue(bg.contains("com.phoneuse.virtual.BackgroundDisplay.preferBackground(context) &&"))
        assertTrue(bg.contains("com.phoneuse.virtual.ShizukuLink.isReady() &&"))
        assertTrue(bg.contains("runCatching { com.phoneuse.virtual.BackgroundDisplay.ensureForTask(context) }.getOrDefault(false)"))
        val build = runner.substringAfter("val instructions = AgentPrompt.build(").substringBefore("val memoryNote")
        assertTrue(build.contains("backgroundFirst = backgroundFirst"))
        assertEquals(1, Regex("AgentPrompt\\.build\\(").findAll(runner).count())

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("suspend fun ensureForTask(context: Context): Boolean"))
        val ensure = display.substringAfter("suspend fun ensureForTask(context: Context): Boolean").substringBefore("internal fun noteCaptureResult")
        assertTrue(ensure.contains("ensureViewerDefault(context)"))
        assertTrue(ensure.contains("return displayId != null && route == Route.VIRTUAL_DISPLAY"))
    }

    @Test fun gpt6LunaStaysAtTheTopOfTheModelListAsTheFastScreenPick() {
        assertEquals(listOf("gpt-6-luna"), FAST_SCREEN_MODELS)
        val sheet = main("ui/chat/ModelSheet.kt")
        assertTrue(sheet.contains("val FAST_SCREEN_MODELS = listOf(\"gpt-6-luna\")"))
        assertTrue(sheet.contains("FAST_SCREEN_MODELS.filter { it in everyId } + ModelCatalog.latest(everyId, keep = model).filter { it !in FAST_SCREEN_MODELS }"))
        assertTrue(sheet.contains("tr(\"Fast screen control\", \"빠른 화면조작 추천\")"))
        // The model list of the default server still offers it as a chip.
        assertTrue(CompatibleEndpoints.modelPresets(CompatibleEndpoints.APIMASTER_BASE_URL).contains("gpt-6-luna"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 103"))
        assertTrue(build.contains("versionName = \"0.1.03\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.88] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.87] - 2026-12-25"))
    }
}
