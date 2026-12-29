package com.phoneuse.app

import androidx.compose.ui.text.input.TextFieldValue
import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.BackgroundOnly
import com.phoneuse.overlay.PipDelta
import com.phoneuse.overlay.PipDragAccumulator
import com.phoneuse.overlay.SystemPipPolicy
import com.phoneuse.ui.chat.FieldEchoGuard
import com.phoneuse.update.PersonalUpdates
import com.phoneuse.update.SemVer
import com.phoneuse.update.UpdateChecker
import com.phoneuse.virtual.ShizukuShellProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.89 — "백그라운드 화면 꽉차게 만들어줘 미카처럼" · "이동이 안된다" · "드래그가 안되" · "백그라운드 화면 꺼도 최소화
 * 상태로 작업은 진행되게":
 *
 * 1. The system-overlay PIP is the screen edge to edge (Mika-like): no padding, no header bar, no size presets row —
 *    the window keeps the frame's own aspect and the picture fills it with ContentScale.Crop, corners 16 dp; the
 *    controls float over the picture as small translucent pills that hide by themselves.
 * 2. Dragging works from anywhere on the picture: the finger's RAW screen travel (MotionEvent getRawX/getRawY, taken
 *    before Compose sees the event) with a sub-pixel remainder (the old dx.toInt() dropped slow drags), clamped on
 *    screen; two fingers pinch, the corner handle resizes diagonally, a tap toggles the controls.
 * 3. × / [화면] off is a MINIMISE: the window and the in-app card go away, the run and the background display go on
 *    (only the frame cadence drops to the low-power preview), and [화면] on brings the same live screen back.
 * 4. The in-app mini card (WorkViewer.PhoneMiniViewer) is full-bleed too.
 * 5. Settings update card: on a personal build the owner's latest.json answers first and the UpToDate line shows the
 *    app's OWN version — a v0.0.88 build no longer says "최신 버전이에요 (v0.0.84)" (GitHub's newest release).
 */
class V089IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun theSystemPipIsTheScreenEdgeToEdge() {
        val pip = main("overlay/SystemPip.kt")
        val card = main("overlay/PipCard.kt")
        assertEquals(16f, SystemPipPolicy.CORNER_DP)
        assertTrue(pip.contains("const val CORNER_DP = 16f"))
        // One shared full-bleed card (PipFullCard) for the overlay PIP and the in-app mini card.
        assertTrue(pip.contains("PipFullCard("))
        assertTrue(card.contains("internal fun PipFullCard("))
        assertTrue(card.contains("RoundedCornerShape(SystemPipPolicy.CORNER_DP.dp)"))
        // The picture fills the whole window; no letterboxing, no 8 dp frame, no header/presets rows.
        assertTrue(card.contains("contentScale = ContentScale.Crop"))
        assertFalse(card.contains("ContentScale.Fit"))
        assertFalse(pip.contains("padding(8.dp)"))
        assertFalse(card.contains("padding(8.dp)"))
        assertFalse(pip.contains("\"작게\""))
        assertFalse(pip.contains("MINI_SMALL_W_DP"))
        assertFalse(pip.contains("Drag to move"))
        // Floating controls that hide by themselves.
        assertEquals(3_500L, SystemPipPolicy.CONTROLS_SHOW_MS)
        assertTrue(pip.contains("delay(SystemPipPolicy.CONTROLS_SHOW_MS)"))
        assertTrue(pip.contains("var controls by remember { mutableStateOf(true) }"))
        assertTrue(pip.contains("if (!dragging && !multi && !childTap) controls = !controls"))
        assertTrue(card.contains("PipGlassAction"))
        assertTrue(card.contains("PipChipIcon"))
        // The window's shape is the frame's own aspect (windowSize is unchanged and tested in SystemPipPolicyTest).
        val (w, h) = SystemPipPolicy.windowSize(widthDp = 180f, density = 3f, aspect = 720f / 1600f)
        assertEquals(540, w)
        assertEquals((540 / (720f / 1600f)).toInt(), h)
    }

    @Test fun thePipDragsFromAnywhereWithRawScreenTravelAndSubPixelRemainder() {
        val pip = main("overlay/SystemPip.kt")
        // Raw screen coordinates taken before Compose sees the touch (local positions of a moving window stall).
        assertTrue(pip.contains("private class PipTouchRoot(context: Context) : android.widget.FrameLayout(context)"))
        assertTrue(pip.contains("override fun dispatchTouchEvent(ev: MotionEvent): Boolean {"))
        assertTrue(pip.contains("SystemPip.observeTouch(ev)"))
        assertTrue(pip.contains("fun observeTouch(event: MotionEvent)"))
        assertTrue(pip.contains("rawXs[i] = event.getRawX(i)"))
        assertTrue(pip.contains("rawYs[i] = event.getRawY(i)"))
        assertTrue(pip.contains("fun rawXOf(id: Long): Float"))
        assertTrue(pip.contains("fun rawYOf(id: Long): Float"))
        // One gesture loop on the whole picture handles drag, pinch and tap.
        assertTrue(pip.contains("awaitEachGesture {"))
        assertTrue(pip.contains("event.calculateZoom()"))
        assertTrue(pip.contains("SystemPipPolicy.pastSlop(startX, startY, rx, ry, viewConfiguration.touchSlop)"))
        assertTrue(pip.contains("onDragBy(rx - prevX, ry - prevY)"))
        assertTrue(pip.contains("private fun dragBy(dx: Float, dy: Float)"))
        assertTrue(pip.contains("val d = dragAcc.step(dx, dy)"))
        assertTrue(pip.contains("SystemPipPolicy.clampWindow(p.x + d.x, p.y + d.y, p.width, p.height, bb.width(), bb.height())"))
        assertTrue(pip.contains("onDragEnd = { persistPosition() }"))
        assertTrue(pip.contains("onPinchEnd = { persistWidth() }"))
        // The corner handle resizes diagonally (aspect kept) — in the one shared card both PIPs draw.
        assertTrue(main("overlay/PipCard.kt").contains("drag.x.toDp().value + drag.y.toDp().value * aspect"))
        // No truncation of the finger travel anymore.
        assertFalse(pip.contains("p.x + dx.toInt()"))

        // Slow drag: fractions below a pixel add up instead of being thrown away.
        val a = PipDragAccumulator()
        assertEquals(PipDelta(0, 0), a.step(0.4f, 0.2f))
        assertEquals(PipDelta(0, 0), a.step(0.4f, 0.2f))
        assertEquals(PipDelta(1, 0), a.step(0.4f, 0.2f))
        assertEquals(PipDelta(0, 0), a.step(0.4f, 0.2f))
        assertEquals(PipDelta(1, 1), a.step(0.4f, 0.2f))
        a.reset()
        assertEquals(PipDelta(0, 0), a.step(-0.6f, -0.6f))
        assertEquals(PipDelta(-1, -1), a.step(-0.6f, -0.6f))

        // The window never leaves the screen.
        assertEquals(0 to 0, SystemPipPolicy.clampWindow(-5, -5, 100, 200, 1000, 2000))
        assertEquals(900 to 1800, SystemPipPolicy.clampWindow(950, 1900, 100, 200, 1000, 2000))
        assertEquals(0 to 10, SystemPipPolicy.clampWindow(10, 10, 1200, 200, 1000, 2000))
        assertEquals(3 to 4, SystemPipPolicy.clampWindow(3, 4, 100, 200, 1000, 2000))

        // A tap within the slop is not a drag.
        assertFalse(SystemPipPolicy.pastSlop(100f, 100f, 105f, 105f, 24f))
        assertTrue(SystemPipPolicy.pastSlop(100f, 100f, 130f, 100f, 24f))
        assertFalse(SystemPipPolicy.pastSlop(Float.NaN, 100f, 130f, 100f, 24f))
    }

    @Test fun closingThePreviewOnlyMinimisesAndTheTaskKeepsRunning() {
        val pip = main("overlay/SystemPip.kt")
        // The close button calls setWanted(false) — the MINIMISE switch.
        val close = pip.substringAfter("onClose = {").substringBefore("},")
        assertTrue(close.contains("setWanted(it, false)"))
        assertFalse(close.contains("stop"))
        assertFalse(close.contains("disable"))
        // setWanted only saves the toggle and recomputes the window — it never touches the run or the display.
        val setWanted = pip.substringAfter("fun setWanted(context: Context, on: Boolean)").substringBefore("fun turnOn(")
        assertFalse(setWanted.contains("stop("))
        assertFalse(setWanted.contains("pause("))
        assertFalse(setWanted.contains("BackgroundDisplay.disable"))
        assertFalse(setWanted.contains("releaseDisplay"))
        // Hiding is only the window + the viewer flag (the background display keeps its low-power frames).
        assertTrue(pip.contains("BackgroundDisplay.setViewerVisible(VIEWER_KEY, show && backgroundShows(i))"))
        val recompute = pip.substringAfter("private fun recompute()").substringBefore("private const val VIEWER_KEY")
        assertFalse(recompute.contains("backgroundShows = "))
        assertFalse(recompute.contains("update {"))
        // The label tells the user it is a minimise (in the shared card both PIPs draw).
        val card = main("overlay/PipCard.kt")
        assertTrue(card.contains("Minimize (the task keeps running)"))
        assertTrue(card.contains("최소화 (작업은 계속 실행돼요)"))
        // Policy: dismissing hides the preview; the background screen/task inputs are untouched, so [화면] on shows it again.
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = true, pcFresh = false, dismissed = true))
        assertFalse(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = true, pcFresh = false, dismissed = true))
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = true, backgroundShows = true, pcFresh = false, dismissed = false))
        assertTrue(SystemPipPolicy.inAppVisible(wanted = true, backgroundShows = true, pcFresh = false, dismissed = false))
    }

    @Test fun theInAppMiniCardIsFullBleedToo() {
        val viewer = main("ui/split/WorkViewer.kt")
        assertFalse(viewer.contains("\"작게\""))
        assertFalse(viewer.contains("MINI_LARGE_W_DP"))
        // The expanded card is the same full-bleed card as the overlay PIP (PipFullCard) — identical look and behaviour.
        val mini = viewer.substringAfter("fun PhoneMiniViewer(").substringBefore("fun ExpandSplitPill(")
        assertTrue(mini.contains("com.phoneuse.overlay.PipFullCard("))
        assertTrue(mini.contains("ContentScale.Crop"))
        assertFalse(mini.contains("padding(8.dp)"))
        assertTrue(mini.contains("var controls by remember { mutableStateOf(true) }"))
        assertTrue(mini.contains("detectTapGestures(onTap = { controls = !controls })"))
        assertTrue(mini.contains("foldLabel = tr(\"Fold the window\", \"접기\")"))
        assertTrue(mini.contains("onFold = { expanded = false }"))
        // Its close button is the same minimise switch.
        assertTrue(mini.contains("SystemPip.setWanted(context, false)"))
        // Both sides draw the one card: the overlay confines its drawing to PipFullCard (no second copy of the card).
        val pip = main("overlay/SystemPip.kt")
        assertFalse(pip.contains("private fun PipGlassAction"))
        assertFalse(pip.contains("private fun PipChipIcon"))
        assertFalse(viewer.contains("private fun MiniGlassAction"))
        assertFalse(viewer.contains("private fun MiniGlassIcon"))
    }

    @Test fun theUpdateCardUsesTheOwnChannelAndShowsTheAppsOwnVersion() {
        val current = SemVer.parse("0.0.89")!!
        val body = """{"versionCode":88,"versionName":"0.0.88","downloadUrl":"https://drive.example/f"}"""
        // latest.json is the same version as the app: up to date with the app's own version (not the file's).
        val up = PersonalUpdates.outcome(body, installedCode = 89, current = current)
        assertTrue(up is UpdateChecker.Outcome.UpToDate)
        assertEquals(current, (up as UpdateChecker.Outcome.UpToDate).latest)
        // A newer entry in the owner's file is an available update.
        val newer = PersonalUpdates.outcome(body, installedCode = 87, current = current)
        assertTrue(newer is UpdateChecker.Outcome.Available)
        assertEquals("0.0.88", (newer as UpdateChecker.Outcome.Available).release.version.toString())
        assertEquals("https://drive.example/f", newer.release.apk?.url)
        // Unreadable file: null, so the GitHub check answers instead.
        assertNull(PersonalUpdates.outcome("not json", 89, current))
        assertNull(PersonalUpdates.outcome("""{"versionCode":88}""", 89, current))

        val card = main("ui/settings/UpdateCard.kt")
        assertTrue(card.contains("PersonalUpdates.url()"))
        assertTrue(card.contains("PersonalUpdates.outcome(body, installed, current)"))
        assertTrue(card.contains("suspend fun fetchPersonal("))
        assertTrue(card.contains("최신 버전이에요 (v\${current})"))
        assertFalse(card.contains("최신 버전이에요 (v\${state.latest})"))
    }

    @Test fun strictBackgroundOnlyRefusesTheUsersScreenToolsAtTheExecutor() {
        assertEquals(BackgroundOnly.Mode.ACTIVE, BackgroundOnly.mode(backgroundPreferred = true, displayUp = true))
        assertEquals(BackgroundOnly.Mode.ACTIVE, BackgroundOnly.mode(backgroundPreferred = true, displayUp = true))
        // Wanted but the display is gone (Shizuku disconnected / creation failed): still no quiet fallback to display 0.
        assertEquals(BackgroundOnly.Mode.UNAVAILABLE, BackgroundOnly.mode(backgroundPreferred = true, displayUp = false))
        assertEquals(BackgroundOnly.Mode.OFF, BackgroundOnly.mode(backgroundPreferred = false, displayUp = false))

        // Every user's-screen tool is refused; the background_* tools and the rest of the agent keep working.
        for (main in listOf("open_app", "tap", "swipe", "long_press", "type_text", "press_key", "get_screen", "screenshot", "scroll", "batch", "batch_actions", "open_uri", "drag", "pinch")) {
            assertTrue(main, BackgroundOnly.blocked(BackgroundOnly.Mode.ACTIVE, main))
            assertTrue(main, BackgroundOnly.blocked(BackgroundOnly.Mode.UNAVAILABLE, main))
            assertFalse(main, BackgroundOnly.blocked(BackgroundOnly.Mode.OFF, main))
        }
        for (bg in listOf("background_open_app", "background_tap", "background_swipe", "background_text", "background_key", "background_screenshot", "background_status", "finish", "remember", "web_search")) {
            assertFalse(bg, BackgroundOnly.blocked(BackgroundOnly.Mode.ACTIVE, bg))
        }
        // Taking the background display down mid-run is refused too.
        assertTrue(BackgroundOnly.blocked(BackgroundOnly.Mode.ACTIVE, "background_mode", """{"on":false}"""))
        assertTrue(BackgroundOnly.blocked(BackgroundOnly.Mode.ACTIVE, "background_mode", """{ "on" : false }"""))
        assertFalse(BackgroundOnly.blocked(BackgroundOnly.Mode.ACTIVE, "background_mode", """{"on":true}"""))
        // The refusal tells the model what to use instead (or, when the display is gone, to tell the user).
        assertTrue(BackgroundOnly.refusal(BackgroundOnly.Mode.ACTIVE).contains("BACKGROUND-ONLY"))
        assertTrue(BackgroundOnly.refusal(BackgroundOnly.Mode.ACTIVE).contains("background_*"))
        assertTrue(BackgroundOnly.refusal(BackgroundOnly.Mode.ACTIVE).contains("Nothing was done on it"))
        assertTrue(BackgroundOnly.refusal(BackgroundOnly.Mode.UNAVAILABLE).contains("Shizuku"))
        assertTrue(BackgroundOnly.refusal(BackgroundOnly.Mode.UNAVAILABLE).contains("tell the user"))
        assertEquals("", BackgroundOnly.refusal(BackgroundOnly.Mode.OFF))

        // The guard sits at the one entry every tool call goes through, before anything touches the phone.
        val executor = main("agent/ToolExecutor.kt")
        assertTrue(executor.contains("private val backgroundOnly: () -> BackgroundOnly.Mode"))
        val exec = executor.substringAfter("suspend fun execute(").substringBefore("// The same step chosen again and again")
        assertTrue(exec.contains("val bgMode = backgroundOnly()"))
        assertTrue(exec.contains("if (BackgroundOnly.blocked(bgMode, call.name, call.argumentsJson))"))
        assertTrue(exec.contains("return ToolResult(BackgroundOnly.refusal(bgMode), null, null, null)"))

        // The runner reads the mode at every call, and the prompt says what strict mode means.
        val runner = main("app/AgentRunner.kt")
        assertTrue(runner.contains("backgroundOnly = {"))
        assertTrue(runner.contains("com.phoneuse.agent.BackgroundOnly.mode("))
        assertTrue(runner.contains("displayUp = com.phoneuse.virtual.BackgroundDisplay.displayId != null"))
        assertTrue(runner.contains("backgroundOnly = backgroundFirst,"))
        val strict = AgentPrompt.build(
            com.phoneuse.agent.Personalization(), memoryOn = false, autoRemember = false,
            backgroundFirst = true, backgroundOnly = true,
        )
        assertTrue(strict.contains(AgentPrompt.BACKGROUND_ONLY_RULES))
        assertTrue(strict.contains("STRICT BACKGROUND-ONLY"))
        assertTrue(strict.contains("background_*"))
        assertFalse(AgentPrompt.build(com.phoneuse.agent.Personalization(), memoryOn = false, autoRemember = false).contains(AgentPrompt.BACKGROUND_ONLY_RULES))
        // Still one fixed text for a mode: the prompt cache keeps hitting.
        assertEquals(strict, AgentPrompt.build(com.phoneuse.agent.Personalization(), memoryOn = false, autoRemember = false, backgroundFirst = true, backgroundOnly = true))
    }

    @Test fun aSentMessageCannotComeBackIntoTheClearedField() {
        // The Korean keyboard's late echo of the sent words is dropped for a short window.
        val g = FieldEchoGuard()
        g.arm("계산기 열어서 15×12 계산해줘", 1_000L)
        assertFalse(g.allow(TextFieldValue("계산기 열어서 15×12 계산해줘"), 1_050L))
        assertFalse(g.allow(TextFieldValue("계산기 열어서 15×12 계산해줘 "), 1_100L))
        // Something else the user typed goes straight through.
        assertTrue(g.allow(TextFieldValue("다른 메시지"), 1_200L))
        // After the window, even the same words are kept (the user really typed them again).
        g.arm("안녕", 2_000L)
        assertTrue(g.allow(TextFieldValue("안녕"), 2_700L))
        // Not armed: everything goes through.
        assertTrue(FieldEchoGuard().allow(TextFieldValue("아무 말"), 1L))

        val chat = main("ui/chat/ChatScreen.kt")
        val cleared = chat.substringAfter("fun clearSent() {").substringBefore("fun submit()")
        assertTrue(cleared.contains("echoGuard.arm(input.text, android.os.SystemClock.uptimeMillis())"))
        assertTrue(cleared.contains("FieldSend.CLEARED_FIELD"))
        assertTrue(cleared.contains("fieldEpoch++"))
        assertTrue(cleared.contains("imeReset()"))
        assertTrue(cleared.contains("focusRequest++"))
        assertTrue(chat.contains("onValueChange = onFieldChange,"))
        assertTrue(chat.contains("if (echoGuard.allow(v, android.os.SystemClock.uptimeMillis())) onInput(v)"))
        // The IME is restarted again after the rebuilt field has focus (Samsung Keyboard's composing syllable).
        val focusFx = chat.substringAfter("LaunchedEffect(focusRequest) {").substringBefore("// The wake word")
        assertTrue(focusFx.contains("focus.requestFocus()"))
        assertTrue(focusFx.contains("delay(60)"))
        assertTrue(focusFx.contains("imeReset()"))
        // The field itself is rebuilt on the epoch bump.
        assertTrue(main("ui/chat/Composer.kt").contains("key(fieldEpoch) {"))
    }

    @Test fun koreanTextOnTheBackgroundDisplayGoesThroughTheClipboardAndPasteKey() {
        // Non-ASCII text (Korean, emoji, symbols) has no key events: it must take the clipboard + KEYCODE_PASTE path.
        assertTrue(ShizukuShellProtocol.needsClipboard("테스트"))
        assertTrue(ShizukuShellProtocol.needsClipboard("카카오톡"))
        assertTrue(ShizukuShellProtocol.needsClipboard("hi 😀"))
        assertFalse(ShizukuShellProtocol.needsClipboard("hello 123 !@#"))
        assertEquals(279, ShizukuShellProtocol.KEYCODE_PASTE)
        assertEquals(150L, ShizukuShellProtocol.PASTE_SETTLE_MS)

        val service = main("virtual/ShizukuShellService.kt")
        val send = service.substringAfter("private fun sendText(displayId: Int, text: String): Boolean {").substringBefore("private fun pasteText(")
        assertTrue(send.contains("if (ShizukuShellProtocol.needsClipboard(text)) return pasteText(displayId, text)"))
        assertTrue(send.contains("KeyCharacterMap.load(ShizukuShellProtocol.VIRTUAL_KEYBOARD)"))
        val paste = service.substringAfter("private fun pasteText(displayId: Int, text: String): Boolean {").substringBefore("private val clipboardService")
        assertTrue(paste.contains("val saved = shellClipboardText()"))
        assertTrue(paste.contains("shellSetClipboard(text)"))
        assertTrue(paste.contains("sendKey(displayId, ShizukuShellProtocol.KEYCODE_PASTE)"))
        assertTrue(paste.contains("input -d \$displayId keyevent \${ShizukuShellProtocol.KEYCODE_PASTE}"))
        assertTrue(paste.contains("input -d \$displayId keycombination 113 50"))
        assertTrue(paste.contains("Thread.sleep(ShizukuShellProtocol.PASTE_SETTLE_MS)"))
        assertTrue(paste.contains("if (saved != null) shellSetClipboard(saved)"))
        // The clipboard is written as the shell user through IClipboard directly (com.android.shell).
        assertTrue(service.contains("private val clipboardService: Any? by lazy {"))
        assertTrue(service.contains("IClipboard\\\$Stub"))
        assertTrue(service.contains("private fun shellSetClipboard(text: String): Boolean {"))
        assertTrue(service.contains("ClipData.newPlainText(\"daisy\", text)"))
        assertTrue(service.contains("private fun shellClipboardText(): String? {"))

        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("if (ShizukuShellProtocol.needsClipboard(value)) {"))
        assertTrue(display.contains("private suspend fun pasteViaClipboard(id: Int, value: String): Result<Unit>"))
        assertTrue(display.contains("ClipData.newPlainText(\"daisy\", value)"))
        assertTrue(display.contains("ShizukuLink.key(id, ShizukuShellProtocol.KEYCODE_PASTE)"))
        assertTrue(display.contains("input -d \$id keyevent \${ShizukuShellProtocol.KEYCODE_PASTE}"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 100"))
        assertTrue(build.contains("versionName = \"0.1.00\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.89] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.88] - 2026-12-25"))
    }
}
