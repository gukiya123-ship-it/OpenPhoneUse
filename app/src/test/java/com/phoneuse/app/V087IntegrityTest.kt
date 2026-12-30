package com.phoneuse.app

import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.Personalization
import com.phoneuse.overlay.SystemPipPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.87 wiring pins and prompt rules:
 *
 * 1. Background display first: with background mode preferred and Shizuku ready, the prompt names the background
 *    virtual display as the first route for any ordinary app task, with only the three fallback cases.
 * 2. Every phone-operation task is watchable: a run that calls any phone tool raises AgentRunner.deviceActive and the
 *    PIP / mini card / viewer opens by itself (unless the user closed it), drawing WorkFrameStore.background for a
 *    VirtualDisplay task and WorkFrameStore.main (TaskScreenStream) for the accessibility fallback.
 * 3. The wake word's live state line is a separate ordinary notification on a silent IMPORTANCE_LOW channel, while the
 *    foreground notification keeps one fixed line.
 */
class V087IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun backgroundFirstPromptBranchIsChosenOnlyWhenPreferOnAndShizukuReady() {
        val first = AgentPrompt.build(Personalization(), memoryOn = false, autoRemember = false, backgroundFirst = true)
        assertTrue(first.contains(AgentPrompt.BACKGROUND_HINT_FIRST))
        assertTrue(first.contains("Background display FIRST"))
        assertTrue(first.contains("background_mode(on=true)"))
        assertTrue(first.contains("background_open_app"))
        assertTrue(first.contains("finish(stay_in_app=true)"))
        // The three fallback cases are named.
        assertTrue(first.contains("내 화면에서") && first.contains("현재 화면에서") && first.contains("직접 열어"))
        assertTrue(first.contains("지금 화면 봐줘"))
        assertTrue(first.contains("failed") || first.contains("does not work on it"))
        assertFalse(first.contains(AgentPrompt.BACKGROUND_HINT + "\n"))
        // Off / Shizuku not ready: the ordinary hint stays exactly as before.
        val off = AgentPrompt.build(Personalization(), memoryOn = false, autoRemember = false)
        assertTrue(off.contains(AgentPrompt.BACKGROUND_HINT))
        assertFalse(off.contains("Background display FIRST"))
        assertFalse(off.contains(AgentPrompt.BACKGROUND_HINT_FIRST))
        // The prompt stays fixed for a mode, so the prompt cache still hits.
        assertEquals(first, AgentPrompt.build(Personalization(), memoryOn = false, autoRemember = false, backgroundFirst = true))

        // v0.0.88: the first-route check moved just above the prompt build (it now brings the display up first).
        val runner = main("app/AgentRunner.kt")
        val bg = runner.substringAfter("val backgroundFirst = ").substringBefore("val instructions = AgentPrompt.build(")
        assertTrue(bg.contains("com.phoneuse.virtual.BackgroundDisplay.preferBackground(context) &&"))
        assertTrue(bg.contains("com.phoneuse.virtual.ShizukuLink.isReady()"))
        val build = runner.substringAfter("val instructions = AgentPrompt.build(").substringBefore("val memoryNote")
        assertTrue(build.contains("backgroundFirst = backgroundFirst"))
        // Only one prompt builder, so every run sees the branch.
        assertEquals(1, Regex("AgentPrompt\\.build\\(").findAll(runner).count())
    }

    @Test fun everyPhoneOperationTaskOpensTheTaskPipByItself() {
        // Any phone tool (not only background_*) raises the flag on AgentEvent.DeviceUse; a new run clears it.
        val runner = main("app/AgentRunner.kt")
        assertTrue(runner.contains("val deviceActive: StateFlow<Boolean> = _deviceActive.asStateFlow()"))
        val deviceUse = runner.substringAfter("AgentEvent.DeviceUse -> {").substringBefore("if (!engage())")
        assertTrue(deviceUse.contains("_deviceActive.value = true"))
        assertTrue(runner.contains("_deviceActive.value = false"))

        // Policy: a live task frame shows it by itself, unless the user closed it.
        assertTrue(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = true, wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertTrue(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = false, taskShows = true))
        assertFalse(SystemPipPolicy.inAppVisible(wanted = false, backgroundShows = false, pcFresh = false, dismissed = true, taskShows = true))
        assertFalse(SystemPipPolicy.shouldShow(appInFront = false, wanted = false, backgroundShows = false, pcFresh = false, dismissed = true, taskShows = true))

        // SystemPip watches the main stream + deviceActive, picks the right frame source, and draws it.
        val pip = main("overlay/SystemPip.kt")
        assertTrue(pip.contains("val deviceActive: Boolean = false"))
        assertTrue(pip.contains("val mainFrame: Boolean = false"))
        assertTrue(pip.contains("private fun taskShows(i: Inputs): Boolean = i.bgRunning && i.deviceActive && i.mainFrame"))
        assertTrue(pip.contains("WorkFrameStore.main.collect { frame -> update { it.copy(mainFrame = frame != null) } }"))
        assertTrue(pip.contains("AppGraph.runner.deviceActive.collect { on -> update { it.copy(deviceActive = on) } }"))
        assertTrue(pip.contains("taskShows(i)"))
        val content = pip.substringAfter("private fun SystemPipContent(")
        assertTrue(content.contains("val mainFrame by WorkFrameStore.main.collectAsState()"))
        assertTrue(content.contains("val deviceActive by AppGraph.runner.deviceActive.collectAsState()"))
        assertTrue(content.contains("val taskLive = runningForFeed && deviceActive && mainFrame != null"))
        val framePick = content.substringAfter("val frame = when {").substringBefore("val bmp = rememberFrameBitmap(frame)")
        assertTrue(framePick.contains("pcActive -> pcFrame"))
        assertTrue(framePick.contains("bgLive -> bgFrame"))
        assertTrue(framePick.contains("taskLive -> mainFrame"))
        // While the agent taps the main screen the PIP lets touches pass through, so it never eats the agent's tap.
        assertTrue(pip.contains("private var passiveShowing = false"))
        assertTrue(pip.contains("private fun applyPassive()"))
        assertTrue(pip.contains("WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE"))
        assertTrue(pip.contains("val passive = taskShows(inputs) && !backgroundShows(inputs) && !inputs.pcFresh"))

        // The in-app mini card on the phone and the chat's [화면] visible state follow the same rule.
        val viewer = main("ui/split/WorkViewer.kt")
        val mini = viewer.substringAfter("fun PhoneMiniViewer(")
        assertTrue(mini.contains("val mainFrame by WorkFrameStore.main.collectAsState()"))
        assertTrue(mini.contains("val deviceActive by com.phoneuse.app.AppGraph.runner.deviceActive.collectAsState()"))
        assertTrue(mini.contains("val showMain = running && deviceActive && mainFrame != null"))
        assertTrue(mini.contains("SystemPipPolicy.inAppVisible(pipWanted, showBg, pcActive, pipDismissed, showMain)"))
        assertTrue(mini.contains("showMain -> mainFrame"))
        val activity = main("ui/MainActivity.kt")
        assertTrue(activity.contains("val mainFrameNow by com.phoneuse.service.WorkFrameStore.main.collectAsState()"))
        assertTrue(activity.contains("val deviceActiveNow by AppGraph.runner.deviceActive.collectAsState()"))
        assertTrue(activity.contains("val taskShowsNow = runnerRunning && deviceActiveNow && mainFrameNow != null"))
        assertTrue(activity.contains("SystemPipPolicy.inAppVisible(pipWanted, bgShowsNow, pcFreshNow, pipDismissed, taskShowsNow)"))
        // TaskScreenStream keeps publishing the fallback task screen into WorkFrameStore.main (the frame source).
        assertTrue(main("service/TaskScreenStream.kt").contains("WorkFrameStore.publishMain(jpeg, size.first, size.second)"))
    }

    @Test fun theWakeWordStatusLineIsItsOwnSilentLowNotification() {
        val notifier = main("notify/Notifier.kt")
        assertTrue(notifier.contains("LISTENING_STATUS("))
        assertTrue(notifier.contains("phoneuse_listening_status"))
        assertTrue(notifier.contains("importance = NotificationManager.IMPORTANCE_LOW"))
        assertTrue(notifier.contains("val importance: Int = NotificationManager.IMPORTANCE_MIN"))

        val hot = main("voice/HotwordService.kt")
        // FGS notification: one fixed line, posted once.
        assertTrue(hot.contains("private fun buildForeground(): Notification"))
        assertTrue(hot.contains("호출어 \\\"\${Hotword.SPOKEN}\\\" 대기"))
        assertTrue(hot.contains("startForeground(NOTIFICATION_ID, buildForeground(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)"))
        // Live status: separate ordinary notification id + tag on the LOW channel, cancel then notify.
        assertTrue(hot.contains("private const val STATUS_NOTIFICATION_ID = 4020"))
        assertTrue(hot.contains("Notifier.Channel.LISTENING_STATUS"))
        val push = hot.substringAfter("private fun pushNotification()").substringBefore("private fun statusPosted")
        assertTrue(push.contains("buildStatus()"))
        assertTrue(push.contains("nm.cancel(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID)"))
        assertTrue(push.contains("nm.notify(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID, n)"))
        assertFalse(push.contains("startForeground("))
        // A swiped-away state card comes back on the next look.
        assertTrue(hot.contains("private fun statusPosted(): Boolean"))
        assertTrue(hot.contains("if (!statusPosted()) pushNotification()"))
        assertTrue(hot.contains("notifications?.cancel(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID)"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 102"))
        assertTrue(build.contains("versionName = \"0.1.02\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.87] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.86] - 2026-12-25"))
    }
}
