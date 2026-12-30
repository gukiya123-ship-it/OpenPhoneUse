package com.phoneuse.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.86 wiring pins (source-level, like V085IntegrityTest) for the two bugs the v0.0.85 device check found:
 *
 * 1. The top-bar [화면] / [음성호출] toggles were frozen at the first composition: the chat pane is a remembered
 *    `movableContentOf` and read `pipVisible` / `hotwordOn` / `togglePip` from the enclosing composition, so tap 1
 *    turned the preview ON, tap 2 could not turn it OFF, and the icon / label never changed.
 * 2. The wake word notification sat at "켜는 중…" (STARTING) while the service had already moved on — the state
 *    change was pushed only with `NotificationManager.notify()`, which left the foreground-service notification
 *    untouched on the phone.
 */
class V086IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun theMovableChatPaneReadsTheLiveChromeInsteadOfCapturingTheFirstComposition() {
        val main = main("ui/MainActivity.kt")
        val pane = main.substringAfter("val chatPane = remember(vm, attach) {").substringBefore("// The phone's own answers")
        // The live values travel as the 4th parameter (ChatPaneCall.chrome), not as captured locals.
        assertTrue(pane.contains("movableContentOf { showMenu: Boolean, modifier: Modifier, layout: ChatPaneLayout, call: ChatPaneCall ->"))
        assertTrue(pane.contains("val (owner, ownerDraft, reserveNavBar, chrome) = call"))
        assertTrue(pane.contains("pipOn = chrome.pipOn"))
        assertTrue(pane.contains("onTogglePip = chrome.onTogglePip"))
        assertTrue(pane.contains("hotwordOn = chrome.hotwordOn"))
        assertTrue(pane.contains("onToggleHotword = chrome.onToggleHotword"))
        assertTrue(pane.contains("model = chrome.model"))
        assertTrue(pane.contains("callActive = chrome.callActive"))
        assertTrue(pane.contains("onCall = chrome.onCall"))
        // None of the frozen captures may come back.
        for (frozen in listOf(
            "pipOn = pipVisible",
            "onTogglePip = togglePip",
            "hotwordOn = hotwordOn",
            "onToggleHotword = toggleHotword",
            "model = model",
            "callActive = callActive",
        )) {
            assertFalse("the movable chat pane must not capture '$frozen'", pane.contains(frozen))
        }
        // A fresh chrome is built from the collected state on every composition, and every call site passes it.
        assertTrue(main.contains("val chatPaneChrome = ChatPaneChrome("))
        assertTrue(main.contains("onTogglePip = togglePip"))
        assertTrue(main.contains("onToggleHotword = toggleHotword"))
        assertTrue(main.contains("pipOn = pipVisible"))
        assertTrue(main.contains("hotwordOn = hotwordOn"))
        assertEquals(4, Regex("ChatPaneCall\\(current, draftState").findAll(main).count())
        // The [화면] toggle reads the live visibility at tap time (the same rule as the button state).
        val toggle = main.substringAfter("val togglePip: () -> Unit = {").substringBefore("// v0.0.85: the top bar [음성호출] toggle")
        assertTrue(toggle.contains("SystemPip.isVisibleNow()"))
        assertTrue(toggle.contains("SystemPip.setWanted(context, false)"))
        assertTrue(toggle.contains("SystemPip.setWanted(context, true)"))
        // The data classes live on their own and expose the fields the pane reads.
        val chrome = main("ui/ChatPaneChrome.kt")
        for (field in listOf(
            "val pipOn: Boolean",
            "val hotwordOn: Boolean",
            "val onTogglePip: () -> Unit",
            "val onToggleHotword: () -> Unit",
            "val model: String",
        )) {
            assertTrue("ChatPaneChrome.$field", chrome.contains(field))
        }
        assertTrue(chrome.contains("data class ChatPaneCall("))
    }

    @Test fun theScreenCardIsDrawnInTheResultPaneLayoutToo() {
        val main = main("ui/MainActivity.kt")
        val resultPane = main.substringAfter("fold.mode == FoldMode.RESULT_PANE && card != null ->").substringBefore("else -> withDrawer")
        assertTrue(resultPane.contains("PhoneMiniViewer("))
        assertTrue(main.contains("ChatPaneLayout.BESIDE_RESULT, ChatPaneCall(current, draftState, true, chatPaneChrome)"))
    }

    @Test fun theWakeWordNotificationFollowsTheStatus() {
        val hot = main("voice/HotwordService.kt")
        // Every state change re-posts the notification. v0.0.87 moved the live line to its own ordinary notification
        // (the FGS one keeps one fixed line) — see V087IntegrityTest for the details.
        val report = hot.substringAfter("private fun report(kind: HotwordStatus.Kind").substringBefore("private fun engineError")
        assertTrue(report.contains("pushNotification()"))
        assertFalse(report.contains("notifications?.notify(NOTIFICATION_ID, build())"))
        val push = hot.substringAfter("private fun pushNotification()").substringBefore("private fun engineError")
        assertTrue(push.contains("nm.notify(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID, n)"))
        // The service looks at the switch right away and never stays at STARTING.
        val onCreate = hot.substringAfter("override fun onCreate()").substringBefore("override fun onStartCommand")
        assertTrue(onCreate.contains("combine(AppGraph.settings.hotword, AppGraph.settings.voiceCommands)"))
        assertTrue(onCreate.contains("startingGuard"))
        assertTrue(hot.contains("private val startingGuard = Runnable"))
        // No state is decided before the saved switch has been read once.
        assertTrue(hot.contains("if (!switchKnown) return"))
        // Listening is reported as soon as a session starts and confirmed on onReadyForSpeech; a session that never
        // becomes ready becomes an engine error and is retried.
        val listen = hot.substringAfter("private fun listen()").substringBefore("private fun restart(")
        assertTrue(listen.contains("report(HotwordStatusRule.listening())"))
        assertTrue(listen.contains("main.postDelayed(readyTimeout, READY_TIMEOUT_MS)"))
        val ready = hot.substringAfter("override fun onReadyForSpeech").substringBefore("override fun onBeginningOfSpeech")
        assertTrue(ready.contains("sessionReady = true"))
        assertTrue(ready.contains("report(HotwordStatusRule.listening())"))
        assertTrue(hot.contains("HotwordStatusRule.neverBecameReady("))
        assertTrue(hot.contains("report(HotwordStatus.Kind.ENGINE_ERROR, READY_TIMEOUT_DETAIL)"))
        assertTrue(hot.contains("restart(HotwordPolicy.SILENCE_MS, recreate = true)"))
        assertTrue(hot.contains("report(HotwordStatusRule.idle(settingOn, hasMic(), appInFront))"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        // Historical pin: the 0.0.86 changelog entry stays, the current version pin lives in V087IntegrityTest.
        assertTrue(build.contains("versionCode = 101"))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.86] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.85] - 2026-12-25"))
    }
}
