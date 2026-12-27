package com.phoneuse.app

import android.content.Context
import com.phoneuse.chat.ChatRepository
import com.phoneuse.chat.Retention
import com.phoneuse.service.SettleSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import com.phoneuse.chat.SqliteChatRepository
import com.phoneuse.chat.SqliteConversationSearch
import com.phoneuse.connectors.ConnectorStore
import com.phoneuse.connectors.Connectors
import com.phoneuse.files.AttachmentStore
import com.phoneuse.memory.SqliteMemoryStore
import com.phoneuse.usage.UsageStore
import com.phoneuse.usage.TokenStore
import com.phoneuse.ui.chat.ConversationDrafts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Process-wide singletons, initialised once from PhoneUseApp.onCreate. */
object AppGraph {
    /** The application context, for code outside a screen that still needs one (v0.0.80). */
    lateinit var appContext: Context
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var chats: ChatRepository
        private set
    lateinit var runner: AgentRunner
        private set

    /** v0.0.85: the parallel web tasks — several web research sessions side by side (기본 5 · 최대 8 · 열린 세션 12). */
    lateinit var parallelWeb: com.phoneuse.parallel.ParallelWeb
        private set
    lateinit var usage: UsageStore
        private set

    /** Settings › 토큰 통계: tokens per model, day and task (tokens.db). */
    lateinit var tokens: TokenStore
        private set

    /** Settings › 금고: sign-ins, cards and named secrets, sealed with the Keystore key. */
    lateinit var vault: com.phoneuse.vault.VaultStore
        private set

    /** MCP servers and the Google connector; settings sealed in SettingsStore's encrypted secrets. */
    lateinit var connectors: Connectors
        private set

    /** User memories and app tips, in chat.db. */
    lateinit var memories: SqliteMemoryStore
        private set

    /** Jobs with an end still to come ("진행 중"), in threads.json (v0.0.74). */
    lateinit var threads: com.phoneuse.memory.ThreadStore
        private set

    /** The user's scheduled tasks and the alarm that runs them (v0.0.74). */
    lateinit var schedules: com.phoneuse.schedule.ScheduleSystem
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The chosen theme, read off the main thread at process start; null until the first read finishes.
     * The activity holds its first frame until it is known, and the overlay draws with it from the start.
     */
    lateinit var themeMode: StateFlow<ThemeMode?>
        private set

    /** The chosen text size, read like [themeMode]: null until known, so the first frame never jumps size. */
    lateinit var fontSize: StateFlow<FontSize?>
        private set

    /** True while MainActivity is started; the runner only posts its result notification when false. */
    val uiVisible = MutableStateFlow(false)

    /**
     * How many of the app's own screens are in front — the chat, the assistant sheet, the floating button's order
     * sheet. The wake word stays quiet while one is: there is nothing to wake, and its own mic gets the microphone.
     */
    private val frontScreens = java.util.concurrent.atomic.AtomicInteger(0)

    private val _appInFront = MutableStateFlow(false)

    /** True while any screen of the app is in front (see [screenStarted]). */
    val appInFront: StateFlow<Boolean> = _appInFront.asStateFlow()

    /**
     * Bumped when something outside the chat should put the cursor in the composer with the keyboard up (the wake
     * word opening the app). [takeComposerFocus] hands a bump to exactly one chat.
     */
    val composerFocus = MutableStateFlow(0)

    @Volatile
    private var composerFocusTaken = 0

    fun focusComposer() {
        composerFocus.value += 1
    }

    /** True once per bump: the chat that takes it puts the cursor in the composer (not every chat opened after). */
    fun takeComposerFocus(): Boolean {
        val wanted = composerFocus.value
        if (wanted == composerFocusTaken) return false
        composerFocusTaken = wanted
        return true
    }

    /**
     * Set just before the wake word starts the app: the app may be opening with the screen off, and only the
     * activity that knows it is that launch turns the screen on for it.
     */
    @Volatile
    private var hotwordWake = false

    fun markHotwordWake() {
        hotwordWake = true
    }

    /** True once for the activity the wake word started. */
    fun takeHotwordWake(): Boolean {
        val wake = hotwordWake
        hotwordWake = false
        return wake
    }

    /** An app screen came to the front (called from its onStart). */
    fun screenStarted() {
        if (frontScreens.incrementAndGet() == 1) {
            _appInFront.value = true
            // v0.0.77: the connection is opened again as the app comes to the front (idle ones lapse after 5 minutes).
            runCatching { HttpPrewarm.warmAgain(http) }
        }
    }

    /** An app screen left the front (called from its onStop); paired with [screenStarted]. */
    fun screenStopped() {
        if (frontScreens.decrementAndGet() <= 0) {
            frontScreens.set(0)
            _appInFront.value = false
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        settings = SettingsStore(app)
        // A run that loses its connection waits for the phone rather than failing the step (see NetworkGate).
        NetworkGate.setSource {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return@setSource true
            val net = cm.activeNetwork ?: return@setSource false
            cm.getNetworkCapabilities(net)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        // Runs at every start and does nothing once they are gone; a failure just tries again next start.
        scope.launch { runCatching { settings.dropRetiredSecrets() } }
        scope.launch { runCatching { settings.dropRetiredPrefs() } }
        // A personal build's keys can also arrive as assets/personal.properties (see [PersonalSeed]): read once here,
        // before the seeding below asks for them.
        runCatching { PersonalSeed.load(app) }
        // A personal build carries the owner's APIMaster key (v0.0.85, "api 마스터로 싹다 바꿔놔"): the first start
        // puts the app on APIMaster's gpt-6.2-sol (helper gpt-6-luna) once — including a phone that was on OpenLux or
        // the old CheaperInference default. A server, model or key the user later chooses is never touched again
        // (see ApiMasterSeed). A public build has no key here and nothing moves. The old CheaperInference/OpenLux
        // seeding is gone from the defaults; those servers stay as manual presets.
        scope.launch {
            try {
                val apimaster = PersonalSeed.get("apimaster.apiKey").ifBlank {
                    com.phoneuse.BuildConfig.APIMASTER_KEY
                }
                val unorouter = PersonalSeed.get("unorouter.apiKey").ifBlank {
                    com.phoneuse.BuildConfig.UNOROUTER_KEY
                }
                val cheaper = PersonalSeed.get("cheaperinference.apiKey").ifBlank {
                    com.phoneuse.BuildConfig.CHEAPERINFERENCE_KEY
                }
                val openlux = PersonalSeed.get("openlux.apiKey").ifBlank {
                    com.phoneuse.BuildConfig.OPENLUX_KEY
                }
                // v0.0.97 ("데이지 기본 API도 UnoRouter로 전환해 줘"): UnoRouter first — a personal build moves to
                // https://api.unorouter.com/v1 (gpt-6.2-sol · high, helper gpt-6-luna) once, including phones that
                // were on APIMaster, OpenLux or CheaperInference. A server/model/key the user chose afterwards stands.
                val unorouterPlan = UnoRouterSeed.plan(
                    seeded = settings.unorouterSeeded.first(),
                    baseUrl = settings.compatibleBaseUrl.first(),
                    storedKey = settings.providerKey(AuthMode.COMPATIBLE).first(),
                    buildKeys = listOf(cheaper, openlux, apimaster, unorouter).filter { it.isNotBlank() }.toSet(),
                    unorouterKey = unorouter,
                )
                if (unorouterPlan != null) settings.applyUnoRouter(unorouterPlan, unorouter)
                // APIMaster stays as the older seed / a preset the user can pick again; after the UnoRouter move a
                // phone is no longer on APIMaster, so this plan is null.
                val plan = ApiMasterSeed.plan(
                    seeded = settings.apimasterSeeded.first(),
                    baseUrl = settings.compatibleBaseUrl.first(),
                    storedKey = settings.providerKey(AuthMode.COMPATIBLE).first(),
                    buildKeys = listOf(cheaper, openlux, apimaster).filter { it.isNotBlank() }.toSet(),
                    apimasterKey = apimaster,
                )
                if (plan != null) settings.applyApiMaster(plan, apimaster)
            } catch (e: Exception) {
                android.util.Log.w("AppGraph", "seeding the UnoRouter/APIMaster key failed", e)
            }
        }
        // A personal build carries the owner's Gemini keys the same way: a key the field does not have yet is added,
        // and one it already has is left where the user put it. So an update that ships a second and third key starts
        // rotating them on the next call without touching a field the user edited. A public build carries none.
        scope.launch {
            try {
                val seeded = PersonalSeed.get("gemini.apiKey").ifBlank {
                    com.phoneuse.BuildConfig.GEMINI_LIVE_KEY
                }
                if (seeded.isNotBlank()) {
                    val existing = settings.liveApiKey.first()
                    val merged = com.phoneuse.voice.LiveKeys.merge(existing, seeded)
                    if (merged != com.phoneuse.voice.LiveKeys.parse(existing).joinToString("\n")) {
                        settings.setLiveApiKey(merged)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("AppGraph", "seeding the Gemini key failed", e)
            }
        }
        // A failed read falls back to the system theme, and so does a read that takes too long: the activity holds
        // its first frame until this is known, so it must never stay null.
        val theme = MutableStateFlow<ThemeMode?>(null)
        themeMode = theme
        scope.launch {
            settings.themeMode
                .catch { e ->
                    android.util.Log.w("AppGraph", "reading the theme failed", e)
                    emit(ThemeMode.SYSTEM)
                }
                .collect { theme.value = it }
        }
        val size = MutableStateFlow<FontSize?>(null)
        fontSize = size
        scope.launch {
            settings.fontSize.catch { emit(FontSize.DEFAULT) }.collect { size.value = it }
        }
        scope.launch {
            delay(THEME_WAIT_MS)
            theme.compareAndSet(null, ThemeMode.SYSTEM)
            size.compareAndSet(null, FontSize.DEFAULT)
        }
        voiceLanguage = settings.voiceLanguage.catch { emit(SettingsStore.DEFAULT_VOICE_LANGUAGE) }
            .stateIn(scope, SharingStarted.Eagerly, null)
        // Settings "조작 속도": every settle of the agent reads it.
        scope.launch {
            settings.controlSpeed.catch { emit(ControlSpeed.DEFAULT) }.collect { SettleSpeed.scale = it.waitScale }
        }
        // Settings "빠른 스크롤": the controller prefers ACTION_SCROLL_FORWARD for a list that takes it.
        scope.launch {
            settings.fastScroll.catch { emit(true) }.collect { FastScroll.on = it }
        }
        // v0.0.78: a dead server must not hold a request for 1-3 minutes (120 s read / 180 s call were the wall a
        // stalled model call sat on). Connect 10 s, idle read 45 s; the 180 s total stays for the APK download.
        // Streaming model calls use their own copy with no total timeout and a first-token watchdog (ModelTimeouts).
        http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            // v0.0.77: a wider, longer-lived pool so the warmed connections to the model server and the live call
            // endpoint are still there between turns of a task.
            .connectionPool(okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .build()
        val sqliteChats = SqliteChatRepository(app)
        chats = sqliteChats
        // Attachment images no message refers to (lost drafts, failed starts) are removed once a day old.
        scope.launch {
            try {
                AttachmentStore(app).sweep(sqliteChats.attachmentFiles())
            } catch (e: Exception) {
                android.util.Log.w("AppGraph", "attachment sweep failed", e)
            }
        }
        // Notification history past its 7 days goes even when no notification arrives (access revoked).
        scope.launch {
            try {
                com.phoneuse.phone.NotificationStore.get(app).prune()
            } catch (e: Exception) {
                android.util.Log.w("AppGraph", "notification prune failed", e)
            }
        }
        usage = UsageStore(app)
        tokens = TokenStore(app)
        vault = com.phoneuse.vault.VaultStore(app)
        memories = SqliteMemoryStore(app)
        // v0.0.77: the old-thread prune writes the file — done off the main thread at startup, not in onCreate.
        threads = com.phoneuse.memory.ThreadStore(java.io.File(app.filesDir, com.phoneuse.memory.ThreadStore.FILE_NAME)).also { store ->
            scope.launch { runCatching { store.prune() } }
        }
        connectors = Connectors(
            http,
            ConnectorStore(read = { settings.readSecret(it) }, write = { k, v -> settings.writeSecret(k, v) }),
            log = { android.util.Log.w("Connectors", it) },
            context = app,
        )
        runner = AgentRunner(app, settings, http, chats, uiVisible, usage, memories, memories, SqliteConversationSearch(app), connectors)
        // v0.0.85: parallel web tasks (parallel/ParallelWeb.kt) — the mini-aside session structure on Daisy's own web
        // agent (web_search / web_read), using the same model provider the chat runner resolves.
        parallelWeb = com.phoneuse.parallel.ParallelWeb(app, settings, http, chats) { runner.resolveBackend() }
        // A run the previous process died in left its question unanswered: say so in that conversation.
        val startedAt = System.currentTimeMillis()
        scope.launch {
            try {
                ConversationStart.markInterrupted(
                    sqliteChats, startedAt,
                    com.phoneuse.i18n.tr(
                        "This request was interrupted (the app stopped) and may not have finished.",
                        "앱이 멈춰서 이 요청이 중간에 끊겼어요. 끝나지 않았을 수 있어요.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AppGraph", "marking interrupted runs failed", e)
            }
        }
        // Routines: alarms, geofences and deferred runs; needs the runner.
        com.phoneuse.routine.RoutineSystem.get(app)
        // Scheduled tasks: the store, the one exact alarm, and a run that started while the phone was off.
        schedules = com.phoneuse.schedule.ScheduleSystem.get(app)
        // Home-screen widgets follow the runner, routines, tiles and memories from here.
        com.phoneuse.widget.WidgetSync.start(app)
        // "알아서 챙기기": the 15-minute check starts here (and again after a reboot, which starts the process).
        com.phoneuse.proactive.ProactiveSystem.get(app)
        // Settings "대화 기록 보관": prune now and then once a day while the process lives, and again on a change.
        scope.launch {
            settings.retentionDays.catch { emit(0) }.distinctUntilChanged().collectLatest { days ->
                while (true) {
                    pruneConversations(app, days)
                    delay(DAY_MS)
                }
            }
        }
        // Settings "오늘 요약 받기": (re)set the daily alarm at every start and on every change.
        scope.launch {
            settings.summaryMinute.catch { emit(-1) }.distinctUntilChanged().collect { minute ->
                try {
                    DailySummary.schedule(app, minute)
                } catch (e: Exception) {
                    android.util.Log.w("AppGraph", "scheduling the daily summary failed", e)
                }
            }
        }
    }

    /** Settings "음성으로 말하기", read at once by the voice input buttons; null until the settings first load. */
    lateinit var voiceLanguage: StateFlow<VoiceLanguage?>
        private set

    private const val THEME_WAIT_MS = 1_500L
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** The conversation the chat screen shows (null: none); retention never deletes it from under the user. */
    @Volatile var shownConversation: Long? = null

    private fun keptConversations(): Set<Long> =
        setOfNotNull(runner.activeConversation.value.takeIf { runner.running.value }, shownConversation)

    /**
     * Settings "모든 데이터 지우기": stops any run and waits for it to end (so it cannot write memories, routines or
     * usage after the wipe), then wipes. Runs in this process scope, so leaving the screen never cuts it short.
     */
    suspend fun wipeAll(context: Context): List<String> {
        val app = context.applicationContext
        return scope.async {
            runner.stopAndWait()
            withContext(Dispatchers.Main.immediate) { ConversationDrafts.clear() }
            FullWipe.run(app)
        }.await()
    }

    /** How many conversations a retention of [days] would delete now (Settings confirms a shorter period). */
    suspend fun expiredConversations(days: Int): Int =
        Retention.expired(chats, days, System.currentTimeMillis(), keptConversations()).size

    /** Deletes conversations past the retention, never the one a run is using. */
    private suspend fun pruneConversations(app: Context, days: Int) {
        try {
            val pruned = Retention.prune(chats, days, System.currentTimeMillis(), keptConversations())
            if (pruned.isNotEmpty()) {
                withContext(Dispatchers.Main.immediate) { ConversationDrafts.forget(pruned) }
                com.phoneuse.proactive.ProactiveSystem.get(app).conversationsGone(pruned)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AppGraph", "pruning conversations failed", e)
        }
    }
}

/** The dictation language right now: the loaded choice, else the saved one read, else the device language. */
suspend fun AppGraph.voiceLanguageNow(): VoiceLanguage =
    com.phoneuse.voice.voiceLanguageNow(voiceLanguage.value, read = { settings.voiceLanguage.first() })

/**
 * Settings › AI 음성 인식 as the mic needs it (see [com.phoneuse.voice.VoiceRecognizer]): the toggle, the model and
 * the key of the model server the app already talks to. A blank key means Android's own recognizer runs.
 */
suspend fun AppGraph.sttConfigNow(): com.phoneuse.voice.SttConfig = run {
    val base = settings.compatibleBaseUrl.first()
    // A server without a transcription model (OpenLux, v0.0.68) would refuse every take: the phone's own recognizer
    // answers from the first word instead of after a failed round trip.
    val transcribes = !CompatibleEndpoints.hasNoTranscription(base)
    com.phoneuse.voice.SttConfig(
        enabled = settings.sttEnabled.first() && transcribes,
        model = com.phoneuse.voice.SttModels.of(settings.sttModel.first()),
        baseUrl = base,
        key = settings.providerKey(AuthMode.COMPATIBLE).first(),
    )
}

/**
 * Settings › 음성 후처리 보정 as the mic needs it (see [com.phoneuse.voice.VoicePolish]): the toggle, the model server's
 * key, and the fast model — CheaperInference's free muse-ember-1.1, or whatever model the chosen server answers with.
 * A blank key, or the setting off, keeps the recognised words as they are.
 */
suspend fun AppGraph.polishConfigNow(): com.phoneuse.voice.PolishConfig {
    val base = settings.compatibleBaseUrl.first()
    val faster = if (base.contains("cheaperinference", ignoreCase = true)) {
        com.phoneuse.voice.VoicePolish.MODEL
    } else {
        settings.model.first()
    }
    return com.phoneuse.voice.PolishConfig(
        enabled = settings.voicePolish.first(),
        baseUrl = base,
        model = faster,
        key = settings.providerKey(AuthMode.COMPATIBLE).first(),
    )
}
