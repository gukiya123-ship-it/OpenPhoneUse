package com.phoneuse.ui

import com.phoneuse.understand.UnderstandScheduler
import com.phoneuse.understand.UnderstandText
import com.phoneuse.i18n.tr
import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import android.provider.Settings

import com.phoneuse.app.AppGraph
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.SettingsStore
import com.phoneuse.app.ThemeMode
import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallService
import com.phoneuse.voice.CallSession
import com.phoneuse.voice.HotwordService
import com.phoneuse.voice.SupertonicVoices
import com.phoneuse.ui.voice.CallScreen
import com.phoneuse.ui.settings.AutoUpdateBanner
import com.phoneuse.update.AutoUpdater
import com.phoneuse.ui.chat.ChatPaneLayout
import com.phoneuse.ui.accessibility.AccessibilityDisclosureHost
import com.phoneuse.ui.chat.ChatPaneState
import com.phoneuse.ui.cards.CardStateStore
import com.phoneuse.ui.cards.CardUiState
import com.phoneuse.ui.cards.LocalCardStates
import androidx.compose.runtime.CompositionLocalProvider
import com.phoneuse.ui.chat.ChatScreen
import com.phoneuse.ui.chat.ChatViewModel
import com.phoneuse.ui.chat.ConversationDrafts
import com.phoneuse.ui.chat.appendSpeech
import com.phoneuse.ui.chat.refineSpeech
import com.phoneuse.ui.chat.rememberAttachActions
import com.phoneuse.ui.chat.rememberConversationDraft
import com.phoneuse.ui.chat.DrawerContent
import com.phoneuse.ui.chat.ModelChoices
import com.phoneuse.ui.chat.EffortSheet
import com.phoneuse.ui.chat.ModelSheet
import com.phoneuse.ui.chat.recommendedEffortFor
import com.phoneuse.ui.chat.asChatRunner
import com.phoneuse.ui.settings.AccountInfo
import com.phoneuse.ui.settings.SettingsScreen
import com.phoneuse.ui.settings.VaultScreen
import com.phoneuse.ui.connectors.ConnectorsScreen
import com.phoneuse.ui.settings.MemorySettings
import com.phoneuse.ui.memory.MemoryScreen
import com.phoneuse.memory.Confidence
import com.phoneuse.memory.Memory
import com.phoneuse.memory.MemoryKind
import com.phoneuse.notify.AppScreen
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.phoneuse.agent.Personalization
import com.phoneuse.ui.digest.DigestScreen
import com.phoneuse.ui.usage.UsageScreen
import com.phoneuse.ui.cards.rememberCardActionRunner
import com.phoneuse.ui.fold.FlexScreen
import com.phoneuse.ui.fold.FoldLayoutPolicy
import com.phoneuse.ui.fold.FoldMode
import com.phoneuse.ui.fold.Posture
import com.phoneuse.ui.fold.ResultPane
import com.phoneuse.ui.fold.rememberMultiWindow
import com.phoneuse.ui.fold.rememberPosture
import com.phoneuse.ui.split.ExpandSplitPill
import com.phoneuse.ui.split.PhoneMiniViewer
import com.phoneuse.ui.split.SplitDivider
import com.phoneuse.ui.split.SplitLayoutPolicy
import com.phoneuse.ui.split.WorkViewerPane
import com.phoneuse.ui.routines.RoutinesScreen
import com.phoneuse.ui.schedule.SchedulesScreen
import com.phoneuse.proactive.ProactiveSystem
import com.phoneuse.ui.home.runNudgeAction
import com.phoneuse.ui.settings.NudgeSettingsScreen
import com.phoneuse.ui.explore.ExploreCatalog
import com.phoneuse.ui.explore.ExploreScreen
import com.phoneuse.ui.mine.DaisyCheckKey
import com.phoneuse.ui.mine.DaisyCounts
import com.phoneuse.ui.mine.DaisyMineScreen
import com.phoneuse.ui.mine.DaisyStatus
import com.phoneuse.ui.settings.PermissionKey
import com.phoneuse.ui.settings.Permissions
import com.phoneuse.ui.theme.DaisyBrand
import com.phoneuse.ui.theme.PhoneUseTheme
import com.phoneuse.ui.theme.isDark
import com.phoneuse.ui.theme.pu
import com.phoneuse.share.ShareIntents
import com.phoneuse.share.ShareSheet
import com.phoneuse.share.SharedContent
import com.phoneuse.widget.WidgetLinks
import com.phoneuse.widget.WidgetPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The screens themselves live in DaisyTabs.kt, each knowing which bottom tab it belongs to.

/** Width from which the conversation list stays on screen (unfolded Fold, tablets). */
private val WIDE = FoldLayoutPolicy.WIDE_DP.dp

/** The conversation list as a rail (two-pane, and very wide screens beside the result pane). */
private val LIST_RAIL = 300.dp

class MainActivity : ComponentActivity() {
    /** Bumped on every resume so screens re-read state changed in system settings. */
    private var resumeTick by mutableIntStateOf(0)

    /** elapsedRealtime of the last onPause: a display going off pauses this screen a moment before the lock. */
    private var pausedAt = 0L

    /** The user went somewhere else themselves (Home, the recents, another app): that is not the display going off. */
    private var leftByUser = false

    /** This screen was the one up when the display last went off: the display comes back to it (v0.0.63). */
    private var frontAtScreenOff = false

    /**
     * v0.0.63 (the owner: "패치했는데도 왜 잠금화면 걸려? 화면 껐다 켜면 그렇게 걸려"): the display going off stops this
     * activity and the keyguard comes up first when the display does, so the window asks for itself again at that
     * moment — and, when this screen was the one up (or a call is going), this screen is the one that comes back,
     * drawn over the keyguard, instead of leaving the lock screen there. Who it was is decided by [LockScreenFront],
     * which needs no phone to read.
     */
    private val displayScreens = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> frontAtScreenOff = LockScreenFront.wasUpWhenDisplayWentOff(
                    hadFocus = hasWindowFocus(),
                    leftByUser = leftByUser,
                    finishing = isFinishing,
                    sincePauseMs = SystemClock.elapsedRealtime() - pausedAt,
                )
                Intent.ACTION_SCREEN_ON -> onDisplayComesBack()
            }
        }
    }

    /** A conversation to show, from [open]'s intent; cleared once the chat has switched to it. */
    private var openRequest by mutableStateOf<OpenRequest?>(null)

    /** A screen a notification opens (usage, today, …); cleared once shown. */
    private var screenRequest by mutableStateOf<AppScreen?>(null)

    /** A nudge notification tapped: its id and button index (ProactiveSystem.OPEN_HOME for the body). */
    private var nudgeRequest by mutableStateOf<Pair<String, Int>?>(null)

    /** A home-screen widget's prompt (ask bar, quick action), verified; cleared once the chat started it. */
    private var promptRequest by mutableStateOf<WidgetPrompt?>(null)

    /** What another app just shared into Daisy, waiting for the one tap that says what to do with it. */
    private var shareRequest by mutableStateOf<SharedContent?>(null)

    /** v0.0.85: the one-tap widget / Quick Settings tile asked for a voice session right away. */
    private var sessionStartRequest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // v0.0.62 (the owner's request): a conversation carries on over the lock screen. The window is allowed above the
        // keyguard, so the chat, the words being typed, the cards and the call screen are all there before the phone is
        // unlocked, and a phone that locks in the middle of a conversation comes straight back to it instead of the lock
        // screen. Only this app's own screen is shown: a step that operates another app still asks for the unlock
        // (AgentRunner · ScreenGate), and nothing here reads or types the lock PIN.
        // v0.0.63: asked again by [keepOverKeyguard] in the manifest too, on every resume, and every time the display
        // comes back (see [displayScreens]) — one request in onCreate did not survive the screen going off.
        keepOverKeyguard()
        ContextCompat.registerReceiver(
            this,
            displayScreens,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        turnScreenOnForWakeWord()
        if (savedInstanceState == null) openRequest = conversationOf(intent)
        if (savedInstanceState == null) nudgeRequest = nudgeOf(intent)
        if (savedInstanceState == null) screenRequest = screenOf(intent)
        if (savedInstanceState == null) promptRequest = WidgetLinks.promptOf(this, intent)
        // Share into Daisy: the sheet asks what to do with what came in (never guesses), then starts a typed request.
        if (savedInstanceState == null) shareRequest = ShareIntents.read(intent)
        if (savedInstanceState == null && WidgetLinks.sessionStartOf(this, intent)) sessionStartRequest = true
        // v0.0.85 ("앱 열기만 해도 자동업뎃"): opening the app checks the update channel at once (zero cooldown);
        // onResume runs the same check again.
        runCatching { AutoUpdater.start(this, AppGraph.http) }
        // The theme is read off the main thread (AppGraph); hold the first frame until it is known, so the
        // screen never flashes the other theme. The window background (values/values-night) shows meanwhile.
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (AppGraph.themeMode.value == null || AppGraph.fontSize.value == null) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
        setContent {
            // Settings "백그라운드 실행": while it is on, this screen never lets the display sleep (and the
            // toggle takes effect at once, without a restart).
            val keepAwake by AppGraph.settings.backgroundKeepAlive.collectAsState(false)
            LaunchedEffect(keepAwake) {
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            val loaded by AppGraph.themeMode.collectAsState()
            val theme = loaded ?: return@setContent
            val dark = isDark(theme)
            val fontSizeLoaded by AppGraph.fontSize.collectAsState()
            val fontSize = fontSizeLoaded ?: com.phoneuse.app.FontSize.DEFAULT
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            PhoneUseTheme(dark, fontSize.scale) {
                // The call: its state drives the screen below, and the microphone is asked for before it starts.
                val call by CallSession.state.collectAsState()
                val callModel by SupertonicVoices.model.collectAsState()
                val micForCall = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    if (!granted) {
                        Toast.makeText(this@MainActivity, tr("Allow the microphone to take a call", "통화하려면 마이크를 허용해 주세요"), Toast.LENGTH_SHORT).show()
                    } else if (!CallService.launch(this@MainActivity)) {
                        Toast.makeText(this@MainActivity, tr("The call could not start", "통화를 시작하지 못했어요"), Toast.LENGTH_SHORT).show()
                    }
                }
                // The call screen folds away on Back or its ⌄ and the call keeps going; the chat's 📞 brings it back.
                var callOpen by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(call.active) { if (call.active) callOpen = true }
                val startCall = {
                    if (!call.active) {
                        val granted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            callOpen = true
                            if (!CallService.launch(this@MainActivity)) {
                                Toast.makeText(this@MainActivity, tr("The call could not start", "통화를 시작하지 못했어요"), Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            micForCall.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                }
                // v0.0.85: the one-tap widget / Quick Settings tile's signed session start.
                LaunchedEffect(sessionStartRequest) {
                    if (sessionStartRequest) {
                        sessionStartRequest = false
                        startCall()
                    }
                }
                Box(Modifier.fillMaxSize()) {
                    // Card state by card, above every layout: a card keeps its selection when it moves between
                    // the chat, the unfolded result pane and flex mode.
                    AppRoot(
                        theme, resumeTick, openRequest, nudgeRequest, { nudgeRequest = null }, screenRequest, { screenRequest = null },
                        promptRequest, { promptRequest = null }, { openRequest = null },
                        onCall = { if (call.active) callOpen = true else startCall() },
                        callActive = call.active,
                    )
                    // The update's one line at the top edge; it draws nothing when there is nothing to say.
                    AutoUpdateBanner(
                        Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.statusBars),
                    )
                    // What another app shared: one tap picks the task (요약 · 최저가 비교 · 일정 · 답장 초안), and it
                    // starts exactly like a typed message, so the run's own rules still apply.
                    shareRequest?.let { shared ->
                        ShareSheet(
                            content = shared,
                            onPick = { action ->
                                shareRequest = null
                                promptRequest = WidgetPrompt(ShareIntents.prompt(action, shared), typed = true)
                            },
                            onDismiss = { shareRequest = null },
                        )
                    }
                    // A call covers the app: the orb, the words, the voice and the two buttons. Back closes it.
                    if (call.phase != CallPhase.IDLE && callOpen) {
                        // Back folds the screen, it does not hang up: an accidental Back must not end a conversation.
                        androidx.activity.compose.BackHandler(enabled = true) { callOpen = false }
                        CallScreen(
                            state = call,
                            model = callModel,
                            onMute = { CallSession.toggleMute() },
                            onEnd = { CallSession.stop() },
                            onSpeaker = { CallSession.toggleSpeaker() },
                            // v0.0.91: the three engine chips and the typed sentence on the call screen.
                            onSwitchEngine = { engine -> CallSession.switchEngine(engine) },
                            onSendText = { text -> CallSession.sendText(text) },
                            modifier = Modifier.fillMaxSize(),
                            onMinimize = { callOpen = false },
                            // A failed voice download says why; tapping it fetches again without ending the call.
                            onRetryModel = { SupertonicVoices.retry(this@MainActivity, AppGraph.http) },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        keepOverKeyguard()
        turnScreenOnForWakeWord()
        conversationOf(intent)?.let { openRequest = it }
        nudgeOf(intent)?.let { nudgeRequest = it }
        screenOf(intent)?.let { screenRequest = it }
        WidgetLinks.promptOf(this, intent)?.let { promptRequest = it }
        if (WidgetLinks.sessionStartOf(this, intent)) sessionStartRequest = true
        ShareIntents.read(intent)?.let { shareRequest = it }
    }

    override fun onStart() {
        super.onStart()
        AppGraph.uiVisible.value = true
        AppGraph.screenStarted()
        // The wake word cannot start itself from the background on Android 14+ (a reboot, an update): it comes
        // back here, the first time the app is in front after the setting says it should be listening.
        HotwordService.arm(this)
    }

    override fun onResume() {
        super.onResume()
        lastResumedAt = SystemClock.elapsedRealtime()
        resumeTick++
        // A fresh screen: the next pause is the only thing that says who left it.
        leftByUser = false
        // Back over the lock screen too (v0.0.63): a resume after the display came back is exactly when the keyguard
        // is in front of this window.
        keepOverKeyguard()
        // Back from the system's "install unknown apps" screen: the downloaded update goes on by itself.
        AutoUpdater.onResume(this)
        // Settings "자동 업데이트": ask GitHub on every return to the front as well as at launch, so an update
        // published while the app was in the background is found without killing it. The check itself keeps the
        // cooldown (AutoUpdater.RECHECK_MS) and the one-build-once rule.
        AutoUpdater.start(this, AppGraph.http)
    }

    override fun onPause() {
        pausedAt = SystemClock.elapsedRealtime()
        super.onPause()
    }

    /** The user left this screen themselves; a display going off is not that, and comes with no such hint. */
    override fun onUserLeaveHint() {
        leftByUser = true
        super.onUserLeaveHint()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(displayScreens) }
        super.onDestroy()
    }

    override fun onStop() {
        AppGraph.uiVisible.value = false
        AppGraph.screenStopped()
        super.onStop()
    }

    /**
     * The display came back. When this screen was the one up (or a call is going) and the keyguard is in front of it,
     * the window takes the flag again and — if the system did not already bring this screen back — the screen asks for
     * itself, so the user sees Daisy rather than the lock screen. An unlocked phone, or one where another app was in
     * front (the agent operating something, the user in another app), is never pulled forward.
     */
    private fun onDisplayComesBack() {
        // v0.0.72: a task in progress keeps the screen it is working on; the chat is not pulled back over it when the
        // display comes back (the owner: "자꾸 작업중에 돌아오는데").
        if (AppGraph.runner.running.value) return
        val comesBack = LockScreenFront.comesBackToDaisy(frontAtScreenOff, CallSession.state.value.active)
        if (!LockScreenFront.reclaimsScreen(comesBack, keyguardLocked())) return
        keepOverKeyguard()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        // A background start Android refuses is harmless here: the flag above already keeps this screen visible if the
        // system brings it back by itself.
        runCatching { startActivity(bringForwardIntent()) }
    }

    /** This screen again, in front, on the conversation (or the call) it was showing. */
    private fun bringForwardIntent(): Intent =
        Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )

    /**
     * The window is allowed above the lock screen (v0.0.62) — asked again here (v0.0.63), through the activity's own
     * call and the raw window flag: the platform reads the flag off the window, and on a Galaxy the request made once
     * when the screen was created is not kept across the display going off.
     */
    @Suppress("DEPRECATION") // FLAG_SHOW_WHEN_LOCKED is what setShowWhenLocked sets; set directly for Samsung One UI.
    private fun keepOverKeyguard() {
        setShowWhenLocked(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }

    /** Whether the phone is on its lock screen right now. */
    private fun keyguardLocked(): Boolean =
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    // MainActivity is exported (the launcher); extras count only with our own signature (LaunchToken).
    /**
     * The wake word can be heard with the screen off: that launch lights the screen up. It goes over the lock screen
     * too ([setShowWhenLocked] in onCreate), so the phrase works on a phone in a pocket without an unlock first.
     */
    private fun turnScreenOnForWakeWord() {
        if (AppGraph.takeHotwordWake()) setTurnScreenOn(true)
    }

    private fun conversationOf(intent: Intent?): OpenRequest? {
        val id = intent?.getLongExtra(EXTRA_CONVERSATION, -1L)?.takeIf { it >= 0 } ?: return null
        if (!LaunchToken.of(this).verify(LaunchToken.conversation(id), intent.getStringExtra(LaunchToken.EXTRA))) return null
        return OpenRequest(id, intent.getBooleanExtra(EXTRA_REVEAL, false))
    }

    private fun screenOf(intent: Intent?): AppScreen? {
        val name = intent?.getStringExtra(EXTRA_SCREEN) ?: return null
        if (!LaunchToken.of(this).verify(LaunchToken.screen(name), intent.getStringExtra(LaunchToken.EXTRA))) return null
        return AppScreen.entries.firstOrNull { it.name == name }
    }

    private fun nudgeOf(intent: Intent?): Pair<String, Int>? {
        val id = intent?.getStringExtra(ProactiveSystem.EXTRA_NUDGE) ?: return null
        val action = intent.getIntExtra(ProactiveSystem.EXTRA_NUDGE_ACTION, ProactiveSystem.OPEN_HOME)
        if (!LaunchToken.of(this).verify(LaunchToken.nudge(id, action), intent.getStringExtra(LaunchToken.EXTRA))) return null
        return id to action
    }

    companion object {
        const val EXTRA_CONVERSATION = "com.phoneuse.extra.CONVERSATION"
        private const val EXTRA_REVEAL = "com.phoneuse.extra.REVEAL"
        private const val EXTRA_SCREEN = "com.phoneuse.extra.SCREEN"

        /** elapsedRealtime of the last onResume; the return-to-chat fallback checks it. */
        @Volatile
        var lastResumedAt: Long = 0L
            private set

        /**
         * Brings the chat to the front showing [conversationId] (after a run that operated another app).
         * Callable from the accessibility service or the application context.
         *
         * v0.0.72: never while a run is still going. The owner asked for the chat not to come back until the task is
         * really over ("작업 다 끝나기 전까지 못 돌아오게 해줘"); a run that has already written its report passes
         * [force] so the end of the task still hands the summary back.
         */
        fun open(context: Context, conversationId: Long, force: Boolean = false) {
            if (!force && AppGraph.runner.running.value) return
            context.startActivity(openIntent(context, conversationId))
        }

        /**
         * The intent [open] starts; also used by the result notification's tap. Its data URI is the
         * conversation's own, so two notifications' PendingIntents never merge; the token signs the id.
         * [reveal]: scroll to the start of the newest answer (a result notification), not to its end.
         */
        fun openIntent(context: Context, conversationId: Long, reveal: Boolean = false): Intent =
            Intent(context, MainActivity::class.java)
                .setData(Uri.parse(LaunchTargets.uri(LaunchTargets.Kind.CONVERSATION, conversationId.toString())))
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(EXTRA_CONVERSATION, conversationId)
                .putExtra(EXTRA_REVEAL, reveal)
                .putExtra(LaunchToken.EXTRA, LaunchToken.of(context).sign(LaunchToken.conversation(conversationId)))

        /** Opens the app on [screen] (a notification's tap); signed like a conversation, since the activity is exported. */
        fun screenIntent(context: Context, screen: AppScreen): Intent =
            Intent(context, MainActivity::class.java)
                .setData(Uri.parse(LaunchTargets.uri(LaunchTargets.Kind.SCREEN, screen.name.lowercase())))
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .putExtra(EXTRA_SCREEN, screen.name)
                .putExtra(LaunchToken.EXTRA, LaunchToken.of(context).sign(LaunchToken.screen(screen.name)))
    }
}

/** A conversation to open; [reveal] shows the start of its newest answer. */
private data class OpenRequest(val id: Long, val reveal: Boolean)

internal suspend fun loadAccount(settings: SettingsStore): AccountInfo {
    val plan = com.phoneuse.auth.SettingsPlanStore(settings).load()
    val mode = settings.authMode.first()
    return AccountInfo(
        mode = mode,
        chatGptSignedIn = plan != null,
        email = plan?.email,
        hasApiKey = settings.agentKey(mode).isNotBlank(),
        planEnabled = plan?.canUsePlan == true,
        compatibleBaseUrl = settings.compatibleBaseUrl.first(),
        hasModel = settings.model.first().isNotBlank(),
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppRoot(
    theme: ThemeMode,
    resumeTick: Int,
    openRequest: OpenRequest?,
    nudgeRequest: Pair<String, Int>?,
    onNudgeHandled: () -> Unit,
    screenRequest: AppScreen?,
    onScreenHandled: () -> Unit,
    promptRequest: WidgetPrompt?,
    onPromptHandled: () -> Unit,
    onOpenHandled: () -> Unit,
    onCall: () -> Unit = {},
    callActive: Boolean = false,
) {
    val c = pu
    val settings = AppGraph.settings
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Memory actions from the UI: a failure (disk full, locked DB) shows a toast instead of crashing the app.
    fun memoryAction(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.phoneuse.memory.SecretInMemoryException) {
                // A password, card or ID number: say why it was not kept.
                Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, tr("Couldn't change the memory", "기억을 바꾸지 못했어요"), Toast.LENGTH_SHORT).show()
            }
        }
    }
    val vm = remember {
        // What the user types to start a conversation is the only source of the repeated-ask nudge.
        ChatViewModel(
            AppGraph.chats, AppGraph.runner.asChatRunner(), scope,
            onTypedAsk = { text, id -> ProactiveSystem.get(context).typed(text, id) },
            onDraftMoved = ConversationDrafts::move,
            onDeleted = {
                ConversationDrafts.forget(it)
                ProactiveSystem.get(context).conversationsGone(it)
            },
            parallel = AppGraph.parallelWeb,
        )
    }

    // Keep the open conversation across activity recreation.
    // Also a new chat being followed (sent, not yet created), so its run stays stoppable from here.
    var savedCurrent by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedFollowing by rememberSaveable { mutableStateOf(false) }
    var savedStale by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedMoveDraft by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(vm) {
        val restore = savedCurrent
        if (restore != null) vm.select(restore) else if (savedFollowing) vm.resumeFollowing(savedStale, savedMoveDraft)
        launch {
            vm.followingNew.collect {
                savedFollowing = it
                savedStale = vm.followStale
                savedMoveDraft = vm.moveDraftOnFollow
            }
        }
        vm.current.collect {
            savedCurrent = it
            AppGraph.shownConversation = it
        }
    }

    var screen by rememberSaveable { mutableStateOf(Screen.CHAT) }
    // Every screen the user walked through, so back goes one step at a time (나의 데이지 → 설정 → 금고 → 설정 → …)
    // instead of dropping to the chat from wherever it is pressed.
    val history = rememberSaveable(
        saver = listSaver<SnapshotStateList<Screen>, String>(
            save = { list -> list.map { it.name } },
            restore = { names -> mutableStateListOf<Screen>().apply { addAll(names.map { Screen.valueOf(it) }) } },
        ),
    ) { mutableStateListOf<Screen>() }
    // The bottom bar's open tab; a pushed screen (settings, vault, …) keeps the tab it was opened from.
    var tab by rememberSaveable { mutableStateOf(MainTab.CHAT) }
    /** Opens [next] over the current screen, keeping the current one for back. */
    fun go(next: Screen) {
        if (next == screen) return
        // A screen already in the stack moves to the top instead of appearing twice, so back never loops.
        history.remove(next)
        history.add(screen)
        screen = next
    }
    /** Back one step; false when there is nothing behind (a screen opened directly, or the chat itself). */
    fun goBack(): Boolean {
        val previous = history.removeLastOrNull() ?: return false
        screen = previous
        return true
    }
    /** The app's home: the chat, with nothing behind it. */
    fun goHome() {
        history.clear()
        screen = Screen.CHAT
    }
    /** A back that always lands somewhere: one step back, or the chat when the screen was opened from outside. */
    fun backTo() {
        if (!goBack()) goHome()
    }
    fun openTab(next: MainTab) {
        tab = next
        history.clear()
        screen = DaisyTabs.root(next)
    }
    // A screen that is a tab's root (a notification's, the drawer's) moves the bar with it.
    LaunchedEffect(screen) { screen.tab?.let { tab = it } }
    // Coming back after a run that operated another app: show that conversation.
    // The chat pane's scroll state; a result notification asks it to show the answer's start.
    val chatPaneState = remember(vm) { ChatPaneState() }
    LaunchedEffect(openRequest) {
        val request = openRequest ?: return@LaunchedEffect
        vm.select(request.id)
        if (request.reveal) chatPaneState.reveal = request.id
        goHome()
        onOpenHandled()
    }
    // A notification's own screen: usage alerts open Usage, the daily summary Today (the home screen), and so on.
    LaunchedEffect(screenRequest) {
        val target = screenRequest ?: return@LaunchedEffect
        onScreenHandled()
        when (target) {
            AppScreen.HOME -> {
                vm.newChat()
                goHome()
            }
            AppScreen.DIGEST -> go(Screen.DIGEST)
            AppScreen.ROUTINES -> go(Screen.ROUTINES)
            AppScreen.SCHEDULES -> go(Screen.SCHEDULES)
        }
    }
    // A nudge notification: its body shows the home screen (where its card is), a button does what the card's would.
    LaunchedEffect(nudgeRequest) {
        val (id, index) = nudgeRequest ?: return@LaunchedEffect
        onNudgeHandled()
        goHome()
        val action = ProactiveSystem.get(context).log.get(id)?.nudge?.actions?.getOrNull(index)
        if (action == null) {
            // The body was tapped: the user looked, which counts as opened (not toward the back-off).
            ProactiveSystem.get(context).opened(id)
            vm.newChat()
        } else {
            runNudgeAction(context, id, action) { vm.startCardPrompt(it) }
        }
    }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    // v0.1.02: every way into the model sheet (chat pill, Settings' 모델 선택, 마이 탭의 모델 카드) keeps the reasoning
    // segmented row at the top — the level is changeable from anywhere, not only from Settings.
    var sheetShowEffort by rememberSaveable { mutableStateOf(true) }
    var effortOpen by rememberSaveable { mutableStateOf(false) }
    var accountVersion by remember { mutableIntStateOf(0) }
    // Settings' 커넥터 line: what is connected.
    val connectorServers by AppGraph.connectors.store.servers.collectAsState()
    // Settings' 예약 작업 line: how many run by themselves (a StateFlow read inside composition would never update).
    val schedules by AppGraph.schedules.store.schedules.collectAsState()
    val connectorGoogle by AppGraph.connectors.store.google.collectAsState()
    LaunchedEffect(Unit) {
        try {
            AppGraph.connectors.store.load()
        } catch (e: Exception) {
            android.util.Log.w("PhoneUse", "loading connectors failed", e)
        }
    }
    val connectorsSummary = (listOfNotNull("Google".takeIf { connectorGoogle?.connected == true }) + connectorServers.filter { it.enabled }.map { it.name })
        .takeIf { it.isNotEmpty() }?.joinToString(" · ", postfix = tr(" connected", " 연결됨")).orEmpty()

    val model by settings.model.collectAsState(SettingsStore.DEFAULT_MODEL)
    val modelAuto by settings.modelAuto.collectAsState(true)
    val fast by settings.fastMode.collectAsState(SettingsStore.DEFAULT_FAST_MODE)
    val effort by settings.reasoningEffort.collectAsState(ReasoningEffort.DEFAULT)
    val authMode by settings.authMode.collectAsState(null)
    // The chosen provider's presets and, with its key, the models its own endpoint lists.
    val modelChoices by produceState(ModelChoices(), authMode, accountVersion) {
        val mode = authMode ?: return@produceState
        // An OpenAI-compatible server's model chips depend on which server it is (CheaperInference offers two).
        val compatibleBase = if (mode == com.phoneuse.app.AuthMode.COMPATIBLE) settings.compatibleBaseUrl.first() else ""
        val base = ModelChoices(
            presets = ModelProviders.presets(mode, compatibleBase), defaultModel = ModelProviders.defaultModel(mode),
            fastSupported = ModelProviders.supportsFast(mode),
            autoSupported = mode != com.phoneuse.app.AuthMode.COMPATIBLE,
        )
        value = base
        // The plan sign-in lists the account's own models.
        val key = if (mode == com.phoneuse.app.AuthMode.CHATGPT) {
            val plan = com.phoneuse.auth.SettingsPlanStore(settings).load() ?: return@produceState
            value = value.copy(planUsage = plan.canUsePlan)
            try {
                com.phoneuse.auth.PlanAuth(com.phoneuse.auth.SettingsPlanStore(settings), com.phoneuse.auth.PlanTokenClient(AppGraph.http))
                    .headers().getValue("Authorization").removePrefix("Bearer ")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                plan.accessToken
            }
        } else {
            settings.agentKey(mode)
        }
        // A compatible server is reached by its address; a local one may take no key.
        val baseUrl = if (mode == com.phoneuse.app.AuthMode.COMPATIBLE) settings.compatibleBaseUrl.first() else ""
        if (if (mode == com.phoneuse.app.AuthMode.COMPATIBLE) baseUrl.isBlank() else key.isBlank()) return@produceState
        val shown = value
        value = try {
            val listed = ModelProviders.listModels(mode, key, AppGraph.http, baseUrl)
            // Refresh the automatic choice from the account's current catalog.
            settings.rememberListedModels(mode, listed)
            shown.copy(listed = listed, defaultModel = ModelProviders.upgrades(mode, listed).first ?: shown.defaultModel)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            shown.copy(listError = tr("Couldn't load the model list: ", "모델 목록을 불러오지 못했어요: ") + (e.message ?: e.javaClass.simpleName).take(120))
        }
    }
    val webSearch by settings.webSearch.collectAsState(true)
    val memoryOn by settings.memoryEnabled.collectAsState(true)
    val autoRemember by settings.autoRemember.collectAsState(true)
    val personalization by settings.personalization.collectAsState(Personalization())
    // Null until the first read, so "기억했어요" lines do not flash as undone.
    val memories by remember { AppGraph.memories.observe() }.collectAsState(null)
    val memoryIds = remember(memories) { memories?.mapTo(HashSet()) { it.id } }
    val memoryTexts = remember(memories) { memories?.mapTo(HashSet()) { it.text } }
    // Settings "펼친 화면에서: 대화만" keeps the result pane (and flex mode's card) away.
    val unfoldedLayout by settings.unfoldedLayout.collectAsState(com.phoneuse.app.UnfoldedLayout.SIDE_BY_SIDE)
    val account by produceState(AccountInfo(), accountVersion, resumeTick, authMode) {
        // Off the main thread: reading the sign-in decrypts with the Keystore.
        value = runCatching { withContext(Dispatchers.Default) { loadAccount(settings) } }.getOrDefault(value)
    }
    val conversations by vm.conversations.collectAsState()
    val current by vm.current.collectAsState()
    // Inputs of the fold layouts (FoldLayoutPolicy).
    val messages by vm.messages.collectAsState()
    val runningHere by vm.runningHere.collectAsState()
    val asking by vm.cardHere.collectAsState()
    val liveSteps by vm.liveSteps.collectAsState()
    val resultCard = remember(messages) { FoldLayoutPolicy.resultCard(messages) }
    val streaming by vm.streamingText.collectAsState()
    // Card states belong to the conversation on screen (a new store per conversation, remembered, so a discarded
    // composition changes nothing); every layout below shares it, so a card keeps its state across them.
    val cardStates = remember(current) { CardStateStore { CardUiState() } }
    CompositionLocalProvider(LocalCardStates provides cardStates) {
    // Google Play's prominent disclosure, drawn once here: any tap that would send the user to the accessibility
    // settings (the permissions list, the hub's fix row, the floating button's guide) is answered by this notice
    // first, and only its agree button opens the settings.
    AccessibilityDisclosureHost()
    // Scroll position and attach sheet of the chat (chatPaneState above), kept while flex mode shows no chat.
    val posture = rememberPosture()
    val multiWindow = rememberMultiWindow()
    val onResultAction = rememberCardActionRunner { text ->
        if (!vm.sendCardPrompt(text)) Toast.makeText(context, tr("You can do that when the current task finishes", "지금 작업이 끝나면 할 수 있어요"), Toast.LENGTH_SHORT).show()
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !settings.notificationsAsked.first()) {
            settings.markNotificationsAsked()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Notification analysis is on by default; the first time notification access is on, say what it sends.
    var understandNotice by remember { mutableStateOf(false) }
    LaunchedEffect(resumeTick) {
        understandNotice = UnderstandText.showNotice(com.phoneuse.phone.PhoneUseNotificationListener.enabled(context), settings.understandNoticeShown.first())
    }
    if (understandNotice) {
        val done = { off: Boolean ->
            understandNotice = false
            scope.launch {
                settings.markUnderstandNoticeShown()
                if (off) UnderstandScheduler.setEnabled(context, false)
            }
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { done(false) },
            containerColor = pu.surface,
            title = { androidx.compose.material3.Text(UnderstandText.NOTICE_TITLE, color = pu.text) },
            text = { androidx.compose.material3.Text(UnderstandText.subtitle(authMode ?: com.phoneuse.app.AuthMode.CHATGPT), color = pu.text2) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { done(false) }) { androidx.compose.material3.Text(UnderstandText.KEEP, color = pu.text) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { done(true) }) { androidx.compose.material3.Text(UnderstandText.TURN_OFF, color = pu.textSub) } },
        )
    }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // The menu comes out over the composer: the composer gives up the caret and the soft keyboard goes down with
    // it, whether the menu was tapped open or swiped in, so the keyboard never floats over the list.
    val drawerFocus = LocalFocusManager.current
    val drawerKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(drawerState.targetValue) {
        if (!DrawerKeyboard.hides(drawerState.targetValue)) return@LaunchedEffect
        drawerFocus.clearFocus()
        drawerKeyboard?.hide()
    }
    // Back is one step, always: the screen behind the one on screen (설정 → 나의 데이지 → 채팅), a tab's root to the
    // chat, and the chat itself to the app's back (no handler). Every pushed screen and sheet has its own path here,
    // so back never jumps past the screen the user came from.
    BackHandler(enabled = history.isNotEmpty() || (screen.tab != null && screen != Screen.CHAT)) { backTo() }
    val routineList by remember { com.phoneuse.routine.RoutineSystem.get(context).store.routines }.collectAsState()
    // The routes saved for one tap, read again whenever one is saved, run or deleted.
    val macroTick by com.phoneuse.macro.MacroStore.current().changes.collectAsState()
    val macros = remember(macroTick) { com.phoneuse.macro.MacroStore.current().all() }

    // The ideas the user put away from 둘러보기; the cards stop appearing until the id is removed.
    val hiddenIdeas by settings.hiddenIdeas.collectAsState(emptySet())

    // v0.0.84: the large-screen split workspace (chat beside the live task screen) and the background display.
    val runnerRunning by AppGraph.runner.running.collectAsState()
    val runnerPaused by AppGraph.runner.paused.collectAsState()
    val runStartedAt by AppGraph.runner.runStartedAt.collectAsState()
    val bgActive by com.phoneuse.virtual.BackgroundDisplay.active.collectAsState()
    val bgPrefer by com.phoneuse.virtual.BackgroundDisplay.preferBackgroundFlow.collectAsState()
    var bgBusy by remember { mutableStateOf(false) }
    var splitCollapsed by rememberSaveable { mutableStateOf(false) }
    // The divider's ratio is remembered across launches (SharedPreferences, v0.0.84).
    var splitFraction by remember { mutableFloatStateOf(com.phoneuse.ui.split.WorkspacePrefs.splitFraction(context)) }
    val shizukuReady by produceState(false, resumeTick) {
        value = runCatching { com.phoneuse.virtual.ShizukuLink.isReady() }.getOrDefault(false)
    }
    val toggleBackground: () -> Unit = {
        if (!bgBusy) {
            bgBusy = true
            scope.launch {
                if (com.phoneuse.virtual.BackgroundDisplay.active.value) {
                    com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, false)
                    val r = com.phoneuse.virtual.BackgroundDisplay.disable(context)
                    r.exceptionOrNull()?.let { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                } else {
                    val r = com.phoneuse.virtual.BackgroundDisplay.enable(context)
                    if (r.isSuccess) {
                        com.phoneuse.virtual.BackgroundDisplay.setPreferBackground(context, true)
                    } else {
                        Toast.makeText(
                            context,
                            r.exceptionOrNull()?.message ?: tr("Couldn't turn on the background screen", "백그라운드 화면을 켜지 못했어요"),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                bgBusy = false
            }
        }
    }

    // v0.0.85: the top bar [화면] toggle. Phone: the background screen preview as a system overlay PIP while another
    // app is in front (and the in-app mini card inside Daisy). Large screen: the right split pane. With no app on the
    // background screen yet it still opens and says "백그라운드 화면 대기 중".
    val pipWanted by com.phoneuse.overlay.SystemPip.wanted.collectAsState()
    // v0.0.85 fix ("데이지 앱에서는 백그라운드 화면 못끄는데?"): a manual close (dismissed) hides it inside and outside.
    val pipDismissed by com.phoneuse.overlay.SystemPip.dismissed.collectAsState()
    val bgUsed by com.phoneuse.virtual.BackgroundDisplay.usedByRun.collectAsState()
    val bgCaptureFailed by com.phoneuse.virtual.BackgroundDisplay.captureFailed.collectAsState()
    val bgApp by com.phoneuse.virtual.BackgroundDisplay.runningApp.collectAsState()
    val bgFrame by com.phoneuse.service.WorkFrameStore.background.collectAsState()
    val mainFrameNow by com.phoneuse.service.WorkFrameStore.main.collectAsState()
    val deviceActiveNow by AppGraph.runner.deviceActive.collectAsState()
    val pcFrame by com.phoneuse.service.WorkFrameStore.pc.collectAsState()
    val pcFreshNow = pcFrame != null && com.phoneuse.service.WorkFrameStore.pcFresh()
    val bgShowsNow = bgActive && !bgCaptureFailed && ((runnerRunning && bgUsed) || bgApp != null)
    // v0.0.87 steering: a phone-operation task (any tap/get_screen/background_* tool) opens the task screen viewer by
    // itself — the background virtual display when it is used, else the live main-screen frame from TaskScreenStream.
    val taskShowsNow = runnerRunning && deviceActiveNow && mainFrameNow != null
    val pipVisible = com.phoneuse.overlay.SystemPipPolicy.inAppVisible(pipWanted, bgShowsNow, pcFreshNow, pipDismissed, taskShowsNow)
    LaunchedEffect(Unit) { com.phoneuse.overlay.SystemPip.start(context) }
    // Configuration-aware read (lint LocalContextConfigurationRead): LocalConfiguration, not context.resources.
    val wideNow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= com.phoneuse.ui.split.SplitLayoutPolicy.EXPANDED_WIDTH_DP
    val togglePip: () -> Unit = {
        // v0.0.86: the live visibility is read at tap time (SystemPip.isVisibleNow() is the same rule as pipVisible,
        // read off the flows themselves) so a tap can never act on a stale value.
        val visibleNow = pipVisible || com.phoneuse.overlay.SystemPip.isVisibleNow()
        if (wideNow) {
            // Tablet / large window: the right split pane is the screen viewer.
            if (!visibleNow) {
                splitCollapsed = false
                com.phoneuse.overlay.SystemPip.setWanted(context, true)
                if (!bgActive && !bgBusy && shizukuReady) scope.launch { com.phoneuse.virtual.BackgroundDisplay.ensureViewerDefault(context) }
            } else {
                splitCollapsed = true
                com.phoneuse.overlay.SystemPip.setWanted(context, false)
            }
        } else if (visibleNow) {
            com.phoneuse.overlay.SystemPip.setWanted(context, false)
        } else {
            if (!com.phoneuse.overlay.SystemPip.canDraw(context)) {
                Toast.makeText(context, tr("Allow \"Display over other apps\" to keep the screen preview above other apps", "다른 앱 위에 화면을 계속 보이려면 '다른 앱 위에 표시'를 허용해 주세요"), Toast.LENGTH_LONG).show()
                com.phoneuse.ui.settings.Permissions.openOverlay(context)
            } else {
                com.phoneuse.overlay.SystemPip.setWanted(context, true)
                if (!bgActive && !bgBusy && shizukuReady) scope.launch { com.phoneuse.virtual.BackgroundDisplay.ensureViewerDefault(context) }
            }
        }
    }

    // v0.0.85: the top bar [음성호출] toggle — the "데이지야" wake word, on by default since this version.
    val hotwordOn by settings.hotword.collectAsState(SettingsStore.DEFAULT_HOTWORD)
    val directVoice by settings.voiceCommands.collectAsState(true)
    val hotwordMicPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch {
                settings.setHotword(true)
                HotwordService.start(context)
            }
        } else {
            Toast.makeText(context, tr("The wake word needs the microphone", "호출어를 쓰려면 마이크 권한을 허용해 주세요"), Toast.LENGTH_LONG).show()
        }
    }
    val toggleHotword: () -> Unit = {
        when {
            hotwordOn -> {
                scope.launch { settings.setHotword(false) }
                HotwordService.stop(context)
            }
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                hotwordMicPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            else -> {
                scope.launch {
                    settings.setHotword(true)
                    HotwordService.start(context)
                }
                if (!directVoice && !HotwordService.overlayAllowed(context)) {
                    Toast.makeText(context, tr("Allow \"Display over other apps\" so the wake word sheet can open by itself", "호출어 창이 스스로 열리도록 '다른 앱 위에 표시'를 허용해 주세요"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    // v0.0.86: everything the movable chat pane's top bar shows, bundled as a fresh value on every composition so the
    // remembered movable content reads the live state instead of the snapshot it was created with.
    val chatPaneChrome = ChatPaneChrome(
        model = model,
        fast = fast && authMode?.let { ModelProviders.supportsFast(it) } == true,
        effort = effort,
        memoryIds = memoryIds,
        memoryTexts = memoryTexts,
        callActive = callActive,
        pipOn = pipVisible,
        hotwordOn = hotwordOn,
        onCall = onCall,
        onTogglePip = togglePip,
        onToggleHotword = toggleHotword,
    )
    // The board's "보관함" is the same list the archive tab reads.

    // The read is a single join, off the main thread; a repository that does not index attachments opens empty.
    val archiveItems by produceState(emptyList<com.phoneuse.chat.ArchivedAttachment>(), conversations) {
        value = runCatching { withContext(Dispatchers.IO) { AppGraph.chats.archive() } }.getOrDefault(emptyList())
    }
    // 통화 기록: the last call's line in the menu, re-read whenever a call ends (or while one is going).
    val callTick by produceState(0, callActive, resumeTick) {
        // A call that just ended is written in stop(); the small delay lets that write land before the line is read.
        kotlinx.coroutines.delay(if (callActive) 0 else 120)
        value = resumeTick
    }
    val callLine = remember(callTick, resumeTick, callActive) {
        if (callActive) {
            tr("On a call now", "지금 통화 중")
        } else {
            com.phoneuse.voice.CallLog.line(
                com.phoneuse.voice.CallLog.read(context), System.currentTimeMillis(), java.time.ZoneId.systemDefault(),
                com.phoneuse.i18n.Lang.korean,
            )
        }
    }

    val draftState = rememberConversationDraft(current)
    // A home-screen widget's prompt: started like text from the composer (typed) or a card button (chips, tiles),
    // so every confirmation still applies. While a run is going it waits in the composer instead.
    LaunchedEffect(promptRequest) {
        val p = promptRequest ?: return@LaunchedEffect
        onPromptHandled()
        goHome()
        val started = when {
            !p.typed -> vm.startCardPrompt(p.text)
            p.conversationId != null -> {
                vm.select(p.conversationId)
                vm.send(p.text)
            }
            else -> vm.startTyped(p.text)
        }
        if (!started) {
            if (p.typed) ConversationDrafts.state(vm.current.value).value = TextFieldValue(p.text)
            Toast.makeText(context, tr("You can do that when the current task finishes", "지금 작업이 끝나면 할 수 있어요"), Toast.LENGTH_SHORT).show()
        }
    }
    // The picker and import scope survive even when a fold layout temporarily has no chat pane.
    val attach = rememberAttachActions(vm, chatPaneState)
    val chatPane = remember(vm, attach) {
        movableContentOf { showMenu: Boolean, modifier: Modifier, layout: ChatPaneLayout, call: ChatPaneCall ->
            // v0.0.86: ONLY the parameters (showMenu, modifier, layout, call) may be read here — a value read from the
            // enclosing composition would be the one captured when this remembered lambda was created (the v0.0.85
            // top-bar toggle bug). All live values arrive through `call.chrome`.
            val (owner, ownerDraft, reserveNavBar, chrome) = call
            ChatScreen(
                vm = vm,
                current = owner,
                attach = attach,
                model = chrome.model,
                fast = chrome.fast,
                effort = chrome.effort,
                showMenuButton = showMenu,
                onMenu = { scope.launch { drawerState.open() } },
                // v0.0.77: one tap on the top "데이지" pill opens the model sheet with the reasoning level at the top.
                onModelChip = { sheetShowEffort = true; sheetOpen = true },
                input = ownerDraft.value,
                onInput = { ownerDraft.value = it },
                onAppendSpeech = { ownerDraft.value = ownerDraft.value.appendSpeech(it) },
                onRefineSpeech = { spoken, polished -> ownerDraft.value = ownerDraft.value.refineSpeech(spoken, polished) },
                modifier = modifier,
                memoryIds = chrome.memoryIds,
                onForgetMemory = { memoryId -> memoryAction { AppGraph.memories.delete(memoryId) } },
                memoryTexts = chrome.memoryTexts,
                onRestoreMemory = { forgotten ->
                    memoryAction {
                        AppGraph.memories.restore(
                            Memory(
                                id = forgotten.id,
                                text = forgotten.text,
                                kind = runCatching { MemoryKind.valueOf(forgotten.kind) }.getOrDefault(MemoryKind.ME),
                                confidence = runCatching { Confidence.valueOf(forgotten.confidence) }.getOrDefault(Confidence.SURE),
                                conversationId = forgotten.conversationId,
                                origin = forgotten.origin,
                                date = forgotten.date,
                                due = forgotten.due,
                                createdAt = 0L,
                                updatedAt = 0L,
                            ),
                        )
                    }
                },
                onOpenMemory = { go(Screen.MEMORY) },
                layout = layout,
                paneState = chatPaneState,
                onOpenDigest = { go(Screen.DIGEST) },
                reserveNavBar = reserveNavBar,
                onCall = chrome.onCall,
                callActive = chrome.callActive,
                pipOn = chrome.pipOn,
                onTogglePip = chrome.onTogglePip,
                hotwordOn = chrome.hotwordOn,
                onToggleHotword = chrome.onToggleHotword,
            )
        }
    }

    // The phone's own answers for the hub's status card; read again when the app comes back from system settings, and
    // right after the hub's 한 번에 켜기 has switched something on.
    var permissionTick by remember { mutableIntStateOf(0) }
    val checks = remember(resumeTick, permissionTick) {
        val byKey = Permissions.check(context).associateBy { it.key }
        DaisyStatus.checks(
            accessibility = byKey[PermissionKey.ACCESSIBILITY]?.granted == true,
            overlay = Settings.canDrawOverlays(context),
            notifications = byKey[PermissionKey.NOTIFICATIONS]?.granted == true,
        )
    }
    val assistantHeld = remember(resumeTick, permissionTick) { Permissions.status(context, PermissionKey.ASSISTANT).granted }
    // What the hub counts; the stores are read on their own flows, not on every recomposition.
    val counts = remember(resumeTick, routineList, memories) {
        DaisyCounts(
            memories = memories?.size ?: 0,
            routines = routineList.size,
            routinesOn = routineList.count { it.enabled },
        )
    }

    val topInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

    // While the keyboard is up the bottom bar steps aside: the composer needs the room more than the tabs do.
    val imeVisible = WindowInsets.isImeVisible

    BoxWithConstraints(Modifier.fillMaxSize().background(c.bg)) {
        val wide = maxWidth >= WIDE
        val chatScreen = screen == Screen.CHAT
        val expandedWidth = SplitLayoutPolicy.isExpandedWidth(maxWidth.value.toInt())
        val split = SplitLayoutPolicy.shouldUseSplitLayout(maxWidth.value.toInt(), posture, splitCollapsed, chatScreen)
        LaunchedEffect(split) {
            if (split) {
                // First time the large screen shows the viewer: with Shizuku ready and the user not having chosen,
                // the background display turns on by itself (v0.0.84).
                com.phoneuse.virtual.BackgroundDisplay.initState(context)
                com.phoneuse.virtual.BackgroundDisplay.ensureViewerDefault(context)
            }
        }
        val chatColumn = FoldLayoutPolicy.chatColumnDp(maxWidth.value.toInt()).dp
        val fold = FoldLayoutPolicy.decide(
            widthDp = maxWidth.value.toInt(),
            posture = posture,
            multiWindow = multiWindow,
            hasCard = resultCard != null && unfoldedLayout == com.phoneuse.app.UnfoldedLayout.SIDE_BY_SIDE,
            runningHere = runningHere,
            asking = asking != null,
        )
        // The list is in the drawer on the phone layout, the progress layout and the result pane without a rail.
        val hasDrawer = when (fold.mode) {
            FoldMode.PHONE, FoldMode.SPLIT_PROGRESS -> true
            FoldMode.RESULT_PANE -> !fold.listRail
            FoldMode.TWO_PANE, FoldMode.FLEX -> false
        }
        // Back closes the drawer only where the drawer exists; unfolding with it open just closes it.
        BackHandler(enabled = screen == Screen.CHAT && hasDrawer && drawerState.isOpen) { scope.launch { drawerState.close() } }
        LaunchedEffect(hasDrawer) {
            if (!hasDrawer && drawerState.isOpen) drawerState.snapTo(DrawerValue.Closed)
        }

        @Composable
        fun drawer(modifier: Modifier) = DrawerContent(
            conversations = conversations,
            current = current,
            accountLine = account.summary,
            onNewChat = {
                vm.newChat()
                scope.launch { drawerState.close() }
            },
            onSelect = {
                vm.select(it)
                scope.launch { drawerState.close() }
            },
            onDelete = { vm.delete(it) },
            onSettings = {
                go(Screen.SETTINGS)
                scope.launch { drawerState.close() }
            },
            modifier = modifier,
            onRoutines = {
                go(Screen.ROUTINES)
                scope.launch { drawerState.close() }
            },
            routinesOn = routineList.count { it.enabled },
            onTab = { tab ->
                openTab(tab)
                scope.launch { drawerState.close() }
            },
            currentTab = screen.tab ?: MainTab.CHAT,
            onCall = {
                onCall()
                scope.launch { drawerState.close() }
            },
            callLine = callLine,
        )

        @Composable
        fun settingsPane(modifier: Modifier) = SettingsScreen(
            settings = settings,
            http = AppGraph.http,
            account = account,
            model = model,
            fast = fast,
            effort = effort,
            theme = theme,
            resumeTick = resumeTick,
            webSearch = webSearch,
            memory = MemorySettings(memoryOn, autoRemember, memories?.size ?: 0, personalization),
            onAccountChanged = { accountVersion++ },
            onOpenModelSheet = { sheetShowEffort = true; sheetOpen = true },
            onOpenEffortSheet = { effortOpen = true },
            onOpenUsage = { go(Screen.USAGE) },
            onOpenMemory = { go(Screen.MEMORY) },
            onOpenSchedules = { go(Screen.SCHEDULES) },
            schedulesCount = schedules.count { it.enabled },
            onOpenVault = { go(Screen.VAULT) },
            vaultCount = AppGraph.vault.count(),
            onOpenTokens = { go(Screen.TOKENS) },
            onDeleteAll = {
                // The chat leaves the deleted conversation and any run stops; FullWipe deletes everything else
                // (and the conversations again, in case the screen's own delete raced a new one).
                // The run is stopped and waited for first, and the wipe runs in the process scope (AppGraph.wipeAll).
                vm.newChat()
                com.phoneuse.app.FullWipe.resultText(AppGraph.wipeAll(context))
            },
            onBack = { backTo() },
            modifier = modifier,
            onOpenConnectors = { go(Screen.CONNECTORS) },
            connectorsSummary = connectorsSummary,
            onOpenDigest = { go(Screen.DIGEST) },
            onOpenNudges = { go(Screen.NUDGES) },
            onExport = { com.phoneuse.chat.ChatExport.saveToDownloads(context, AppGraph.chats) },
            countExpired = { days -> AppGraph.expiredConversations(days) },
        )

        // Every tab's menu is this same drawer: the four places the app is entered from, and the conversations.
        @Composable
        fun withDrawer(content: @Composable () -> Unit) = ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = drawerState.isOpen,
            scrimColor = c.scrim,
            drawerContent = {
                ModalDrawerSheet(
                    drawerState = drawerState,
                    modifier = Modifier.width(318.dp),
                    drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                    drawerContainerColor = c.surface,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                ) {
                    drawer(Modifier.fillMaxWidth())
                }
            },
            content = content,
        )

        // Tabs and pushed screens cross over in about a sixth of a second: a short slide in the direction the user
        // moved, with the fade over it, so the switch reads as one motion and never as a blank frame.
        androidx.compose.animation.AnimatedContent(
            targetState = screen,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val forward = (targetState.ordinal - initialState.ordinal) >= 0
                val width = 28
                (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(170)) +
                    androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(180)) { w -> if (forward) w / width else -w / width }) togetherWith
                    (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) +
                        androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(180)) { w -> if (forward) -w / width else w / width })
            },
            label = "screen",
        ) { shown ->
        when (shown) {
            Screen.SCHEDULES -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                SchedulesScreen(
                    onBack = { backTo() },
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Screen.ROUTINES -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                RoutinesScreen(
                    onBack = { backTo() },
                    // The sentence goes to a new chat, where make_routine shows the preview card to save.
                    onMakeFromSentence = { text ->
                        val started = vm.startTyped(tr("Make a routine: $text", "루틴 만들어줘: $text"))
                        if (started) {
                            goHome()
                        } else {
                            Toast.makeText(context, tr("You can do that when the current task finishes", "지금 작업이 끝나면 할 수 있어요"), Toast.LENGTH_SHORT).show()
                        }
                        started
                    },
                    onOpenConversation = { id ->
                        vm.select(id)
                        goHome()
                    },
                    resumeTick = resumeTick,
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Screen.NUDGES -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                NudgeSettingsScreen(onBack = { backTo() }, modifier = Modifier.widthIn(max = 640.dp))
            }
            Screen.CONNECTORS -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                ConnectorsScreen(
                    connectors = AppGraph.connectors,
                    resumeTick = resumeTick,
                    onBack = { backTo() },
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Screen.SETTINGS -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                settingsPane(Modifier.widthIn(max = 640.dp))
            }
            Screen.DIGEST -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                DigestScreen(
                    onBack = { backTo() },
                    // 답장 쓰기 and the rest start a new conversation, shown in the chat.
                    onPrompt = { text -> vm.startCardPrompt(text).also { started -> if (started) goHome() } },
                    resumeTick = resumeTick,
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            // Board UnfoldedSettings: wide screens keep the settings list beside the memory pane.
            Screen.MEMORY -> if (wide) {
                Row(Modifier.fillMaxSize().windowInsetsPadding(topInsets)) {
                    Box(Modifier.width(360.dp).fillMaxHeight()) { settingsPane(Modifier.fillMaxWidth()) }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                    MemoryScreen(
                        store = AppGraph.memories,
                        appTips = AppGraph.memories,
                        memoryOn = memoryOn,
                        onMemoryOn = { v -> scope.launch { settings.setMemoryEnabled(v) } },
                        onBack = null,
                        threads = AppGraph.threads,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        wide = true,
                    )
                }
            } else {
                Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                    MemoryScreen(
                        store = AppGraph.memories,
                        appTips = AppGraph.memories,
                        memoryOn = memoryOn,
                        onMemoryOn = { v -> scope.launch { settings.setMemoryEnabled(v) } },
                        onBack = { backTo() },
                        threads = AppGraph.threads,
                        modifier = Modifier.widthIn(max = 640.dp),
                    )
                }
            }
            Screen.VAULT -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                VaultScreen(vault = AppGraph.vault, onBack = { backTo() }, modifier = Modifier.widthIn(max = 640.dp))
            }
            Screen.TOKENS -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                com.phoneuse.ui.usage.TokenStatsScreen(
                    tokens = AppGraph.tokens,
                    onBack = { backTo() },
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Screen.USAGE -> Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                UsageScreen(
                    settings = settings,
                    usage = AppGraph.usage,
                    onBack = { backTo() },
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Screen.EXPLORE -> withDrawer {
                Column(Modifier.fillMaxSize().background(c.bg)) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(topInsets),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    ExploreScreen(
                        conversations = conversations,
                        // A tap on a card runs it: the card is a whole order, so the chat opens with it already
                        // working instead of holding the sentence until the user presses send. Only a template with
                        // a blank the user must fill stops in the composer (the caret at its end). A question card
                        // waiting for an answer keeps the words in the composer too, so nothing is lost.
                        onCard = { card ->
                            val text = ExploreCatalog.sentenceFor(card)
                            openTab(MainTab.CHAT)
                            if (ExploreCatalog.tapAction(card) == ExploreCatalog.Tap.COMPOSE || !vm.sendPrompt(text)) {
                                draftState.value = TextFieldValue(text, TextRange(text.length))
                            }
                        },
                        onRecent = { id ->
                            vm.select(id)
                            openTab(MainTab.CHAT)
                        },
                        onOpenRoutines = { go(Screen.ROUTINES) },
                        onOpenSettings = { go(Screen.SETTINGS) },
                        onMenu = { scope.launch { drawerState.open() } },
                        modifier = Modifier.widthIn(max = 640.dp),
                        macros = macros,
                        onMacro = { macro -> openTab(MainTab.CHAT); runMacro(macro, vm, draftState) },
                        hidden = hiddenIdeas,
                        onHide = { id ->
                            scope.launch { settings.setHiddenIdeas(hiddenIdeas + id) }
                            Toast.makeText(context, tr("Removed from the list", "목록에서 지웠어요"), Toast.LENGTH_SHORT).show()
                        },
                    )
                }
                    DaisyBottomBar(selected = MainTab.EXPLORE, onSelect = { openTab(it) })
                }
            }
            Screen.ARCHIVE -> withDrawer {
                Column(Modifier.fillMaxSize().background(c.bg)) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(topInsets),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        com.phoneuse.ui.archive.ArchiveScreen(
                            items = archiveItems,
                            attachmentsDir = java.io.File(context.filesDir, com.phoneuse.chat.AttachmentFiles.DIR),
                            onOpenConversation = { id ->
                                vm.select(id)
                                openTab(MainTab.CHAT)
                            },
                            onNewTask = {
                                vm.newChat()
                                openTab(MainTab.CHAT)
                            },
                            onCompose = { text ->
                                vm.newChat()
                                openTab(MainTab.CHAT)
                                draftState.value = TextFieldValue(text, TextRange(text.length))
                            },
                            onMenu = { scope.launch { drawerState.open() } },
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }
                    DaisyBottomBar(selected = MainTab.ARCHIVE, onSelect = { openTab(it) })
                }
            }
            Screen.MINE -> withDrawer {
                Column(Modifier.fillMaxSize().background(c.bg)) {
                Box(
                    Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(topInsets),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    DaisyMineScreen(
                        model = model,
                        fast = fast,
                        checks = checks,
                        counts = counts,
                        versionName = com.phoneuse.BuildConfig.VERSION_NAME,
                        assistantHeld = assistantHeld,
                        vaultCount = AppGraph.vault.count(),
                        connectorsSummary = connectorsSummary,
                        tokens = AppGraph.tokens,
                        onGrantAll = {
                            scope.launch {
                                val left = Permissions.releaseAll(context)
                                permissionTick++
                                if (left != null) Permissions.open(context, left)
                            }
                        },
                        onOpenAssistant = { Permissions.open(context, PermissionKey.ASSISTANT) },
                        onOpenVault = { go(Screen.VAULT) },
                        onOpenConnectors = { go(Screen.CONNECTORS) },
                        onOpenTokens = { go(Screen.TOKENS) },
                        onFix = { key ->
                            when (key) {
                                DaisyCheckKey.ACCESSIBILITY -> Permissions.open(context, PermissionKey.ACCESSIBILITY)
                                DaisyCheckKey.OVERLAY -> Permissions.openOverlay(context)
                                DaisyCheckKey.NOTIFICATIONS -> Permissions.open(context, PermissionKey.NOTIFICATIONS)
                            }
                        },
                        onOpenModel = { sheetShowEffort = true; sheetOpen = true },
                        onOpenRoutines = { go(Screen.ROUTINES) },
                        onOpenMemory = { go(Screen.MEMORY) },
                        onOpenSettings = { go(Screen.SETTINGS) },
                        onOpenUpdate = { go(Screen.SETTINGS) },
                        onMenu = { scope.launch { drawerState.open() } },
                        modifier = Modifier.widthIn(max = 640.dp),
                        macros = macros,
                        onMacro = { macro -> openTab(MainTab.CHAT); runMacro(macro, vm, draftState) },
                        onOpenNudges = { go(Screen.NUDGES) },
                        onOpenArchive = { openTab(MainTab.ARCHIVE) },
                    )
                }
                    DaisyBottomBar(selected = MainTab.MINE, onSelect = { openTab(it) })
                }
            }
            Screen.CHAT -> {
                val card = resultCard
                when {
                    // v0.0.84: large screens (>= 840dp): chat on the left, the live task screen on the right.
                    split -> {
                        val left = SplitLayoutPolicy.clampFraction(splitFraction)
                        val totalWidthPx = constraints.maxWidth
                        withDrawer {
                            Row(Modifier.fillMaxSize().background(c.bg)) {
                                Column(Modifier.weight(left).fillMaxHeight()) {
                                    Box(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(topInsets)) {
                                        chatPane(true, Modifier.fillMaxSize(), ChatPaneLayout.NORMAL, ChatPaneCall(current, draftState, !imeVisible, chatPaneChrome))
                                    }
                                    if (!imeVisible) DaisyBottomBar(selected = MainTab.CHAT, onSelect = { openTab(it) })
                                }
                                SplitDivider(
                                    onDrag = { dragPx ->
                                        if (totalWidthPx > 0) {
                                            splitFraction = SplitLayoutPolicy.clampFraction(left + dragPx / totalWidthPx)
                                        }
                                    },
                                    onDragEnd = { com.phoneuse.ui.split.WorkspacePrefs.setSplitFraction(context, splitFraction) },
                                )
                                WorkViewerPane(
                                    running = runnerRunning,
                                    paused = runnerPaused,
                                    startedAt = runStartedAt,
                                    steps = liveSteps,
                                    backgroundActive = bgActive,
                                    backgroundPrefer = bgPrefer,
                                    backgroundBusy = bgBusy,
                                    shizukuReady = shizukuReady,
                                    onToggleBackground = toggleBackground,
                                    onPause = { AppGraph.runner.pause() },
                                    onResume = { AppGraph.runner.resume() },
                                    onStop = { AppGraph.runner.stop() },
                                    onCollapse = { splitCollapsed = true },
                                    modifier = Modifier.weight(1f - left).fillMaxHeight().windowInsetsPadding(topInsets),
                                )
                            }
                        }
                    }
                    fold.mode == FoldMode.TWO_PANE -> Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(LIST_RAIL).fillMaxHeight().background(c.surface)) {
                            drawer(Modifier.fillMaxWidth())
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                        Box(Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(topInsets), contentAlignment = Alignment.TopCenter) {
                            chatPane(false, Modifier.widthIn(max = 560.dp), ChatPaneLayout.NORMAL, ChatPaneCall(current, draftState, true, chatPaneChrome))
                        }
                    }
                    // Board UnfoldedFlex: the whole screen; opening the device flat again returns to the chat.
                    fold.mode == FoldMode.FLEX && card != null -> FlexScreen(
                        pane = card,
                        // While the agent answers here, its live text; otherwise the newest reply.
                        reply = FoldLayoutPolicy.flexReply(messages, runningHere, streaming),
                        outdated = FoldLayoutPolicy.cardIsOutdated(messages, card),
                        onAction = onResultAction,
                        runningHere = runningHere,
                        liveSteps = liveSteps,
                        onVoice = { spoken ->
                            if (!vm.send(spoken)) Toast.makeText(context, tr("You can speak when the task in the other chat finishes", "다른 대화의 작업이 끝나면 말할 수 있어요"), Toast.LENGTH_SHORT).show()
                        },
                        onStop = { vm.stop() },
                        modifier = Modifier.fillMaxSize().windowInsetsPadding(topInsets),
                    )
                    // Board Unfolded / UnfoldedPhotos: the chat, then the conversation's last card large.
                    fold.mode == FoldMode.RESULT_PANE && card != null -> {
                        @Composable
                        fun panes() = Row(Modifier.fillMaxSize()) {
                            if (fold.listRail) {
                                Box(Modifier.width(LIST_RAIL).fillMaxHeight().background(c.surface)) {
                                    drawer(Modifier.fillMaxWidth())
                                }
                                Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                            }
                            Box(Modifier.width(chatColumn).fillMaxHeight().windowInsetsPadding(topInsets)) {
                                chatPane(!fold.listRail, Modifier.fillMaxSize(), ChatPaneLayout.BESIDE_RESULT, ChatPaneCall(current, draftState, true, chatPaneChrome))
                                // v0.0.86: the same in-app screen card the phone layout draws, so [화면] opens something
                                // on this layout too (it was missing from the result-pane branch).
                                PhoneMiniViewer(
                                    running = runnerRunning,
                                    paused = runnerPaused,
                                    onPause = { AppGraph.runner.pause() },
                                    onResume = { AppGraph.runner.resume() },
                                    onStop = { AppGraph.runner.stop() },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
                            ResultPane(card, onResultAction, Modifier.weight(1f).fillMaxHeight().windowInsetsPadding(topInsets))
                        }
                        if (fold.listRail) panes() else withDrawer { panes() }
                    }
                    else -> withDrawer {
                        // Board UnfoldedSplit: a small window beside the app being operated shows the progress only.
                        val layout = if (fold.mode == FoldMode.SPLIT_PROGRESS) ChatPaneLayout.PROGRESS else ChatPaneLayout.NORMAL
                        // The bar sits under the conversation, and steps aside while the keyboard is up so the
                        // composer keeps the room; the small progress window has no bar at all.
                        val barShown = layout == ChatPaneLayout.NORMAL && !imeVisible
                        Column(Modifier.fillMaxSize().background(c.bg)) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                Box(Modifier.fillMaxSize().windowInsetsPadding(topInsets)) {
                                    chatPane(true, Modifier.fillMaxSize(), layout, ChatPaneCall(current, draftState, !barShown, chatPaneChrome))
                                }
                                // v0.0.84: on a phone, a task working on the background display shows a small picture
                                // of that screen in the chat's corner (tap to enlarge, with pause and stop).
                                if (layout == ChatPaneLayout.NORMAL) {
                                    PhoneMiniViewer(
                                        running = runnerRunning,
                                        paused = runnerPaused,
                                        onPause = { AppGraph.runner.pause() },
                                        onResume = { AppGraph.runner.resume() },
                                        onStop = { AppGraph.runner.stop() },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }                            }
                            if (barShown) {
                                DaisyBottomBar(
                                    selected = MainTab.CHAT,
                                    onSelect = { openTab(it) },
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        // The split view was folded away: a small pill brings the task screen back.
        if (chatScreen && !split && expandedWidth && posture != Posture.TABLETOP) {
            ExpandSplitPill(
                onClick = { splitCollapsed = false },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 112.dp),
            )
        }
    }

    if (sheetOpen) {
        ModelSheet(
            model = model,
            fast = fast,
            effort = effort,
            onModel = { id ->
                scope.launch {
                    settings.setModel(id)
                    // v0.0.94: gpt-6-luna 추천 추론 강도(낮음) — 끄기에서만 올린다(사용자가 고른 다른 단계는 그대로).
                    recommendedEffortFor(id)?.let { rec -> if (effort == ReasoningEffort.NONE) settings.setReasoningEffort(rec) }
                }
            },
            auto = modelAuto,
            onAuto = if (modelChoices.autoSupported) ({ scope.launch { settings.setModelAuto() } }) else null,
            onFast = { scope.launch { settings.setFastMode(it) } },
            onEffort = { scope.launch { settings.setReasoningEffort(it) } },
            onDismiss = { sheetOpen = false },
            choices = modelChoices,
            showEffort = sheetShowEffort,
        )
    }
    if (effortOpen) {
        EffortSheet(
            effort = effort,
            onEffort = { scope.launch { settings.setReasoningEffort(it) } },
            onDismiss = { effortOpen = false },
        )
    }
    }
}

/**
 * One tap on a saved route: the request goes to the chat as an ordinary sentence, with the macro marked as waiting for
 * it, so the runner replays the route on the phone instead of asking a model (see MacroLaunch). If a task is running,
 * the sentence waits in the composer like any other.
 */
private fun runMacro(
    macro: com.phoneuse.macro.Macro,
    vm: com.phoneuse.ui.chat.ChatViewModel,
    draft: com.phoneuse.ui.chat.ConversationDraft,
) {
    com.phoneuse.macro.MacroLaunch.request(macro.id, macro.title)
    if (!vm.sendPrompt(macro.title)) {
        draft.value = androidx.compose.ui.text.input.TextFieldValue(
            macro.title,
            androidx.compose.ui.text.TextRange(macro.title.length),
        )
    }
}
