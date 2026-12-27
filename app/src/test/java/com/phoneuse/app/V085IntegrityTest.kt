package com.phoneuse.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.85 wiring pins (source-level, like UpdateIntegrityTest): APIMaster default, the system-overlay PIP, the top-bar
 * [화면] / [음성호출] toggles, wake word on by default, the default digital assistant, parallel web sessions and the
 * Joyride-style additions (Quick Settings tile, one-tap widget, mute, default-display projection, ControlsWait).
 */
class V085IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun apiMasterIsTheDefaultServerAndSeed() {
        val endpoints = main("app/CompatibleEndpoints.kt")
        assertTrue(endpoints.contains("const val APIMASTER_BASE_URL = \"https://apimaster.ai/v1/\""))
        assertTrue(endpoints.contains("const val APIMASTER_MODEL = \"gpt-6.2-sol\""))
        assertTrue(endpoints.contains("const val APIMASTER_LIGHT_MODEL = \"gpt-6-luna\""))
        // v0.0.97: the default server is UnoRouter (the owner moved the default API again); APIMaster stays a preset.
        assertTrue(endpoints.contains("const val UNOROUTER_BASE_URL = \"https://api.unorouter.com/v1/\""))
        assertTrue(endpoints.contains("const val DEFAULT_BASE_URL = UNOROUTER_BASE_URL"))
        assertTrue(endpoints.contains("const val DEFAULT_MODEL = UNOROUTER_MODEL"))
        assertTrue(endpoints.contains("Preset(\"APIMaster\", \"https://apimaster.ai/v1/\")"))
        val seed = main("app/ApiMasterSeed.kt")
        assertTrue(seed.contains("apimasterKey") && seed.contains("applyApiMaster"))
        val graph = main("app/AppGraph.kt")
        assertTrue(graph.contains("PersonalSeed.get(\"apimaster.apiKey\")"))
        assertTrue(graph.contains("settings.applyApiMaster(plan, apimaster)"))
        assertTrue(graph.contains("PersonalSeed.get(\"unorouter.apiKey\")"))
        assertTrue(graph.contains("settings.applyUnoRouter(unorouterPlan, unorouter)"))
        // The old OpenLux / CheaperInference seeding is gone from the startup defaults.
        assertTrue(!graph.contains("settings.applyOpenLux(plan, openlux)"))
        assertTrue(!graph.contains("settings.setProviderKey(AuthMode.COMPATIBLE, seeded)"))
        // The personal build's packaged file lands in the build config too, empty for a public build.
        val gradle = file("build.gradle.kts")
        assertTrue(gradle.contains("APIMASTER_KEY"))
        assertTrue(gradle.contains("apimaster.apiKey"))
    }

    @Test fun systemOverlayPipAndTopBarTogglesAreWired() {
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("TYPE_APPLICATION_OVERLAY"))
        assertTrue(pip.contains("WindowManager.LayoutParams"))
        assertTrue(pip.contains("updateViewLayout"))
        assertTrue(pip.contains("SystemPipPolicy.shouldShow"))
        val screen = main("ui/chat/ChatScreen.kt")
        assertTrue(screen.contains("TopToggleButton("))
        assertTrue(screen.contains("PuIcons.Screen"))
        assertTrue(screen.contains("PuIcons.Mic"))
        assertTrue(screen.contains("onTogglePip"))
        assertTrue(screen.contains("onToggleHotword"))
        val main = main("ui/MainActivity.kt")
        assertTrue(main.contains("com.phoneuse.overlay.SystemPip.setWanted(context, true)"))
        assertTrue(main.contains("HotwordService.start(context)"))
        assertTrue(main.contains("onTogglePip = togglePip"))
        assertTrue(main.contains("onToggleHotword = toggleHotword"))
        // The in-app mini card follows the same toggle and shows the waiting line.
        val viewer = main("ui/split/WorkViewer.kt")
        assertTrue(viewer.contains("SystemPipPolicy.inAppVisible"))
        assertTrue(viewer.contains("SystemPipPolicy.waitingText()"))
        // Registered overlay permission and started at app launch.
        assertTrue(file("src/main/AndroidManifest.xml").contains("android.permission.SYSTEM_ALERT_WINDOW"))
        assertTrue(main("PhoneUseApp.kt").contains("SystemPip.start(this)"))
    }

    @Test fun wakeWordIsOnByDefaultAndTheAssistantIsOneTapAway() {
        assertEquals(true, SettingsStore.DEFAULT_HOTWORD)
        val store = main("app/SettingsStore.kt")
        assertTrue(store.contains("it[HOTWORD] ?: DEFAULT_HOTWORD"))
        val settings = main("ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("settings.hotword.collectAsState(SettingsStore.DEFAULT_HOTWORD)"))
        assertTrue(settings.contains("기본 디지털 어시스턴트 (빅스비 대신)"))
        assertTrue(settings.contains("Permissions.open(context, PermissionKey.ASSISTANT)"))
        // ACTION_ASSIST still goes straight into the voice sheet.
        val assist = main("assist/AssistLaunchActivity.kt")
        assertTrue(assist.contains("AssistVoiceActivity::class.java"))
        assertTrue(file("src/main/AndroidManifest.xml").contains("android.intent.action.ASSIST"))
    }

    @Test fun parallelWebIsWiredToTheChatAndTrimMemory() {
        val app = main("app/AppGraph.kt")
        assertTrue(app.contains("parallelWeb = com.phoneuse.parallel.ParallelWeb("))
        val vm = main("ui/chat/ChatViewModel.kt")
        assertTrue(vm.contains("fun parallelWeb(text: String)"))
        assertTrue(vm.contains("parallelSessions"))
        val screen = main("ui/chat/ChatScreen.kt")
        assertTrue(screen.contains("ParallelBanner("))
        val composer = main("ui/chat/Composer.kt")
        assertTrue(composer.contains("onParallel"))
        assertTrue(composer.contains("병렬 웹"))
        val phoneApp = main("PhoneUseApp.kt")
        assertTrue(phoneApp.contains("override fun onTrimMemory(level: Int)"))
        assertTrue(phoneApp.contains("AppGraph.parallelWeb.onTrimMemory(level)"))
    }

    @Test fun joyrideStyleAdditionsAreWired() {
        // Quick Settings tile + add button, one-tap widget + pin button.
        val tile = main("assist/SessionTileService.kt")
        assertTrue(tile.contains("class SessionTileService : TileService()"))
        assertTrue(tile.contains("CallSession.state.value"))
        val quick = main("assist/QuickAdd.kt")
        assertTrue(quick.contains("requestAddTileService"))
        assertTrue(quick.contains("requestPinAppWidget"))
        val widget = main("widget/OneTapWidget.kt")
        assertTrue(widget.contains("class OneTapWidget : GlanceAppWidget()"))
        assertTrue(widget.contains("WidgetLinks.sessionStart(context)"))
        val manifest = file("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains(".assist.SessionTileService"))
        assertTrue(manifest.contains(".widget.OneTapWidgetReceiver"))
        val settings = main("ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("QuickAdd.addTile(context)"))
        assertTrue(settings.contains("QuickAdd.pinWidget(context)"))
        // One-tap start opens the app and starts a call/voice session; the call's mute keeps screen share going.
        val main = main("ui/MainActivity.kt")
        assertTrue(main.contains("WidgetLinks.sessionStartOf(this, intent)"))
        assertTrue(main.contains("startCall()"))
        assertTrue(main("voice/CallSession.kt").contains("fun toggleMute()"))
        // Android 14+ full-display screen share consent.
        assertTrue(main("service/ProjectionPermissionActivity.kt").contains("MediaProjectionConfig.createConfigForDefaultDisplay()"))
        // ControlsWait reconnect guard in the accessibility device controller.
        assertTrue(main("service/ControlsWait.kt").contains("RECONNECT_MS = 5_000L"))
        val ctrl = main("service/AccessibilityDeviceController.kt")
        assertTrue(ctrl.contains("private suspend fun awaitService()"))
        assertTrue(ctrl.contains("ControlsWait.Result.READY"))
        // Joyride-style pointer + live caption in the action overlay.
        val spot = main("overlay/ActionSpot.kt")
        assertTrue(spot.contains("Alignment.BottomCenter"))
        assertTrue(spot.contains("데이지"))
        assertTrue(main("overlay/TouchMarks.kt").contains("drawPointer"))
    }

    @Test fun theSystemPipResizesFreelyAndRemembersIt() {
        val pip = main("overlay/SystemPip.kt")
        // v0.0.85 steering: "크기를 그냥 내맘대로 조절하게" — no 440 dp cap; up to screen width - 8 dp, min 96 dp.
        assertTrue(!pip.contains("440f"))
        assertTrue(pip.contains("maxWidthDp()"))
        assertTrue(pip.contains("sw - 8f"))
        // v0.0.89: the pinch is read inside the one raw-coordinate gesture loop (calculateZoom) instead of a separate
        // detectTransformGestures modifier.
        assertTrue(pip.contains("calculateZoom()"))
        assertTrue(pip.contains("onPinch"))
        assertTrue(main("overlay/PipCard.kt").contains("drag.x.toDp().value + drag.y.toDp().value * aspect"))
        // The size is saved (dp) and read back when the window opens again.
        val prefs = main("ui/split/WorkspacePrefs.kt")
        assertTrue(prefs.contains("const val MINI_MIN_W_DP = 96f"))
        assertTrue(prefs.contains("fun maxMiniWidthDp(context: Context)"))
        assertTrue(prefs.contains("widthPixels / dm.density - 8f"))
        assertTrue(pip.contains("WorkspacePrefs.setMiniWidthDp(ctx, clamped)"))
        assertTrue(pip.contains("WorkspacePrefs.miniWidthDp(ctx)"))
        // The in-app mini card's corner handle follows the diagonal drag too (v0.0.89: the one shared PipFullCard).
        assertTrue(main("overlay/PipCard.kt").contains("drag.x.toDp().value + drag.y.toDp().value * aspect"))
        assertTrue(main("ui/split/WorkViewer.kt").contains("PipFullCard("))
    }

    @Test fun theFloatingBubbleHasTheScreenRow() {
        // v0.0.85 steering: "데이지 플로팅 버튼에 추가햇어?" — [화면] (system-overlay PIP toggle) one tap from any app.
        val logic = main("overlay/BubbleMenuLogic.kt")
        assertTrue(logic.contains("SCREEN"))
        assertTrue(logic.contains("add(Row.SCREEN)"))
        val view = main("overlay/BubbleMenuView.kt")
        assertTrue(view.contains("BubbleMenuLogic.Row.SCREEN ->"))
        assertTrue(view.contains("PuIcons.Screen"))
        assertTrue(view.contains("화면 끄기"))
        val bubble = main("overlay/FloatingBubble.kt")
        assertTrue(bubble.contains("toggleScreen()"))
        assertTrue(bubble.contains("SystemPip.turnOn(ctx)"))
        assertTrue(bubble.contains("SystemPip.turnOff(ctx)"))
        assertTrue(bubble.contains("SystemPip.isVisibleNow()"))
        assertTrue(bubble.contains("screenOn = screenOn"))
        // v0.0.85 fix: the top-bar [화면] toggle and the floating [화면] row share one state (wanted / dismissed).
        assertTrue(main("overlay/SystemPip.kt").contains("val dismissed: StateFlow<Boolean>"))
        assertTrue(main("ui/MainActivity.kt").contains("SystemPip.dismissed.collectAsState()"))
        assertTrue(main("ui/split/WorkViewer.kt").contains("SystemPip.dismissed.collectAsState()"))
        assertTrue(main("ui/split/WorkViewer.kt").contains("SystemPip.setWanted(context, false)"))
        val rows = com.phoneuse.overlay.BubbleMenuLogic.rows(running = false)
        assertTrue(rows.contains(com.phoneuse.overlay.BubbleMenuLogic.Row.SCREEN))
        assertTrue(rows.contains(com.phoneuse.overlay.BubbleMenuLogic.Row.CALL))
        assertTrue(rows.contains(com.phoneuse.overlay.BubbleMenuLogic.Row.ORDER))
    }

    @Test fun autoUpdateChecksAtOnceOnEveryAppOpen() {
        assertEquals(0L, com.phoneuse.update.AutoUpdater.RECHECK_MS)
        assertEquals(0L, com.phoneuse.update.AutoUpdater.OFFER_COOLDOWN_MS)
        assertTrue(main("ui/MainActivity.kt").contains("AutoUpdater.start(this, AppGraph.http)"))
        assertTrue(main("PhoneUseApp.kt").contains("AutoUpdater.startPeriodic(appScope, this, AppGraph.http)"))
    }
}
