package com.phoneuse.app

import com.phoneuse.i18n.tr
import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.phoneuse.agent.AgentEvent
import com.phoneuse.agent.AgentLoop
import com.phoneuse.agent.RunHandoff
import com.phoneuse.agent.RunProgress
import com.phoneuse.agent.SteeringQueue
import com.phoneuse.agent.StopReason
import com.phoneuse.agent.ToolExecutor
import com.phoneuse.BuildConfig
import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.CallPrompt
import com.phoneuse.agent.EffortPolicy
import com.phoneuse.agent.FinishCheck
import com.phoneuse.agent.GuideMode
import com.phoneuse.agent.JevJudge
import com.phoneuse.agent.RunLearnings
import com.phoneuse.jev.JevClient
import com.phoneuse.memory.PostRunReflector
import com.phoneuse.agent.RoutineAccess
import com.phoneuse.routine.RoutineRun
import com.phoneuse.routine.RoutineSystem
import com.phoneuse.security.ScreenGate
import com.phoneuse.security.ScreenUnlock
import com.phoneuse.chat.ConversationSearch
import com.phoneuse.connectors.Connectors
import com.phoneuse.chat.ForgottenMemory
import com.phoneuse.chat.MemoryRef
import com.phoneuse.memory.AppTipStore
import com.phoneuse.memory.AppTips
import com.phoneuse.memory.MemoryRanker
import com.phoneuse.memory.MemoryStore
import com.phoneuse.memory.MemoryText
import com.phoneuse.cards.CardSpec
import com.phoneuse.cards.ResultsCard
import com.phoneuse.cards.SourceLink
import com.phoneuse.chat.ReplyExtras
import com.phoneuse.usage.RequestKind
import com.phoneuse.usage.UsageStore
import java.util.concurrent.atomic.AtomicInteger
import com.phoneuse.chat.Attachment
import com.phoneuse.chat.ChatRepository
import com.phoneuse.chat.HistoryBuilder
import com.phoneuse.chat.ImageBudget
import com.phoneuse.chat.MessageRole
import com.phoneuse.chat.StepLog
import com.phoneuse.files.AndroidExifReader
import com.phoneuse.files.AttachmentStore
import com.phoneuse.files.FileTools
import com.phoneuse.model.WebSearch
import com.phoneuse.model.ModelAuth
import com.phoneuse.model.ModelException
import com.phoneuse.phone.AndroidMessaging
import com.phoneuse.phone.AndroidPhone
import com.phoneuse.phone.RunTrigger
import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelOptions
import com.phoneuse.model.OpenAiResponsesClient
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.MainActivity
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import com.phoneuse.agent.FastPath
import com.phoneuse.agent.LocalFastStart
import com.phoneuse.agent.PauseGate
import com.phoneuse.agent.DeepLinks
import com.phoneuse.agent.StepEffort
import com.phoneuse.agent.TaskComplexity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.cancelAndJoin
import com.phoneuse.notify.NeedsOk
import com.phoneuse.notify.Notifier
import com.phoneuse.notify.UpdateThrottle
import com.phoneuse.service.KeepAlive
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Where a message came from. ASSIST (side-button sheet) looks at the screen first and shows the overlay from the start.
 * CARD is a result-card button: its text was not written by the user, so it never counts as user authorization to send.
 * ROUTINE is a routine that fired by itself: like CARD, it sends only after the confirm card unless the user turned
 * on "확인 없이 보내기" for that routine ([RoutineRun.trustSend]); it never pulls the user back into the app.
 */
enum class Source {
    APP, ASSIST, CARD, ROUTINE, SCHEDULE;

    /** A run nobody just wrote: a routine that fired, a scheduled task. No questions are answered for it. */
    val automatic: Boolean get() = this == ROUTINE || this == SCHEDULE

    /** Who started a run with [text], for writes confirmed on a card (ConfirmGate). */
    fun trigger(text: String, suggested: Boolean = false): RunTrigger = if (suggested) RunTrigger.Other else when (this) {
        APP -> RunTrigger.Typed
        CARD -> RunTrigger.CardButton(text)
        ASSIST, ROUTINE, SCHEDULE -> RunTrigger.Other
    }

    /** The attachments a message from this source may carry: none for a card button or a routine. */
    fun allowed(attachments: List<Attachment>): List<Attachment> = if (this == CARD || automatic) emptyList() else attachments

    /**
     * Whether the user message itself carries text the user did not write: a routine quoting a notification or
     * an event, a side-button suggestion written from the screen, or attachments. The conversation is
     * flagged together with that message, so a run that ends early still leaves it tainted.
     */
    fun messageIsThirdParty(routine: RoutineRun?, suggested: Boolean, attachments: List<Attachment>): Boolean =
        routine?.thirdParty == true || suggested || allowed(attachments).isNotEmpty()

    /** Whether runs from this source get the conversation's history; a routine run starts from its prompt alone. */
    fun usesHistory(): Boolean = !automatic

    /** The history taint a run from this source carries, given the conversation's third-party flag. */
    fun historyTainted(conversationFlag: Boolean): Boolean = usesHistory() && conversationFlag

    /** Whether the model's user_authorized may skip the SEND confirmation in a run from this source. */
    fun trustsUserAuthorized(routine: RoutineRun?): Boolean = when (this) {
        CARD -> false
        // A routine and a scheduled task only when the user approved that exact send in advance.
        ROUTINE, SCHEDULE -> routine?.trustSend == true
        APP, ASSIST -> true
    }
}

/**
 * Runs one message of a conversation at a time and stores the user message plus one assistant reply.
 * The overlay (and touch blocking) only comes up once the agent is about to touch the device, or from the
 * start for [Source.ASSIST]; once up, it is always cleaned up.
 */
class AgentRunner(
    private val context: Context,
    private val settings: SettingsStore,
    private val http: OkHttpClient,
    private val chats: ChatRepository,
    private val uiVisible: StateFlow<Boolean>,
    private val usage: UsageStore,
    private val memories: MemoryStore,
    private val tips: AppTipStore,
    private val conversationSearch: ConversationSearch,
    /** Connected MCP servers and Google; their tools are added to each run. */
    private val connectors: Connectors? = null,
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "uncaught runner error", e) },
    )
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Routes that already worked in an app, on this phone (see [FastPath]); offered to a later task in that app. */
    private val fastPaths = FastPathStore(context)

    /** Steps that did nothing or failed in an app, so the next run there does not repeat them (see [NegativeMemory]). */
    private val avoidNotes = AvoidNoteStore(context)

    /** The app guides saved on the phone (playbooks/): offered with the remembered tips when a run reaches an app. */
    private val playbooks = com.phoneuse.playbook.PlaybookStore.of(context.filesDir)
    private val runSlot = RunSlot()
    val running: StateFlow<Boolean> = runSlot.running

    private val _runStartedAt = MutableStateFlow<Long?>(null)

    /** elapsedRealtime when the current run started (v0.0.84: the task viewer's elapsed clock), null when idle. */
    val runStartedAt: StateFlow<Long?> = _runStartedAt.asStateFlow()

    private val _deviceActive = MutableStateFlow(false)

    /**
     * v0.0.87: the current run has started operating the phone (the first AgentEvent.DeviceUse — any tap, swipe, type,
     * open_app, get_screen, screenshot or background_* tool). Cleared when a run starts or ends, so the PIP / task
     * viewer opens by itself for exactly the runs that drive the phone.
     */
    val deviceActive: StateFlow<Boolean> = _deviceActive.asStateFlow()

    private val _activeConversation = MutableStateFlow<Long?>(null)

    /** The conversation of the current run, or of the last run once it ended. */
    val activeConversation: StateFlow<Long?> = _activeConversation.asStateFlow()

    private val _streamingText = MutableStateFlow("")

    // The current turn's text as received; [streamingText] shows it without citation marks.
    private var rawStream = ""

    /** The current model turn's reply text while it streams; empty between turns and once the reply is saved. */
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _liveSteps = MutableStateFlow<List<StepLog>>(emptyList())

    /** The current run's step lines so far; cleared together with [streamingText] once the reply is saved. */
    val liveSteps: StateFlow<List<StepLog>> = _liveSteps.asStateFlow()

    private val _liveShots = MutableStateFlow<Map<Int, ImageBitmap>>(emptyMap())

    /**
     * The screen each step of the current run was shown (a small thumbnail, by step number), so the chat can put
     * the screen beside the action while the run goes on. Kept in memory for the run only; the database stores the
     * step lines, not images.
     */
    val liveShots: StateFlow<Map<Int, ImageBitmap>> = _liveShots.asStateFlow()

    private val _liveSearches = MutableStateFlow(0)

    /** Web searches the current run has made so far ("웹 n곳 확인"); reset with [streamingText]. */
    val liveSearches: StateFlow<Int> = _liveSearches.asStateFlow()

    private val _currentTask = MutableStateFlow("")

    /**
     * The user paused the run (the dock's Pause, or their own touch on the blocked screen): the screen is theirs
     * until Resume. Read by the floating button's panel too.
     */
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    /** The message of the current run, or of the last run once it ended (the home-screen task widget's title). */
    val currentTask: StateFlow<String> = _currentTask.asStateFlow()

    /** Settings "방해하지 않는 시간", kept current; result notifications inside it arrive silently. */
    @Volatile private var quietHours = QuietHours()

    private fun quietNow(): Boolean = quietHours.contains(java.time.LocalTime.now().let { it.hour * 60 + it.minute })

    /** Cards for the chat screen; requests go here until the overlay comes up. */
    val chatGate = ChatUserGate { _activeConversation.value }
    private val attachmentStore = AttachmentStore(context)

    /** Where the current (or last) run came from; a routine's questions are announced even with the app open. */
    @Volatile private var runSource: Source? = null

    /** The screen-on lock of a run that uses the device. */
    private val awake = ScreenAwake(context)

    init {
        scope.launch {
            try {
                settings.quietHours.collect { quietHours = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading quiet hours failed", e)
            }
        }
        // A card left from a previous process can no longer be answered.
        guarded("needs-ok cleanup") { Notifier.cancelNeedsOk(context) }
        scope.launch { announceCards() }
        // The screen stays on from a run's first use of the device (engage) to the run's end; chat-only runs
        // never hold it.
        scope.launch { running.collect { if (!it) awake.release() } }
        // The task viewer's elapsed clock: one start time per run.
        scope.launch {
            running.collect { on ->
                _runStartedAt.value = if (on) android.os.SystemClock.elapsedRealtime() else null
                // v0.0.87: a finished run leaves no phone flag behind (a new run clears it as it claims the slot).
                if (!on) _deviceActive.value = false
            }
        }
    }

    /**
     * A card waiting in the chat while the app is not in front (or any card of a routine run, which nobody may be
     * watching) becomes a "needs your OK" notification; it goes away once the card is answered or given up.
     */
    private suspend fun announceCards() {
        var shown: Long? = null
        combine(chatGate.card, uiVisible) { card, visible -> card to visible }.collect { (card, visible) ->
            try {
                if (card == null) {
                    if (shown != null) Notifier.cancelNeedsOk(context)
                    shown = null
                } else if (card.id != shown && (!visible || runSource?.automatic == true)) {
                    val id = _activeConversation.value
                    val title = id?.let { c -> chats.conversations().first().firstOrNull { it.id == c }?.title }
                    if (Notifier.needsOk(context, card, id, title, quietNow())) shown = card.id
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "needs-ok notification failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * A "needs your OK" notification's button: answers the waiting card through the same [ChatUserGate.answer] as
     * the card's own buttons, only when it is still the card the notification showed and the button may answer it
     * ([NeedsOk.answer]). False when nothing was answered.
     */
    fun answerFromNotification(key: String, button: NeedsOk.Button): Boolean {
        val card = chatGate.card.value ?: return false
        val answer = NeedsOk.answer(card, key, button) ?: return false
        chatGate.answer(card.id, answer)
        return true
    }

    @Volatile private var job: Job? = null
    @Volatile private var finishing = false
    /** The urgent task a user put in front of the run in progress, and the run kept to come back to (see [prioritize]). */
    private val handoff = RunHandoff()
    @Volatile private var steering: SteeringQueue? = null
    @Volatile private var session: OverlaySession? = null

    /**
     * A message that arrived while a stopped (or finishing) run still held the slot: it starts the moment the slot is
     * free, so a Stop followed at once by a new task never loses the new text.
     */
    @Volatile private var pendingSend: PendingSend? = null

    private data class PendingSend(
        val conversationId: Long?,
        val text: String,
        val source: Source,
        val attachments: List<Attachment>,
        val routine: RoutineRun?,
        val suggested: Boolean,
    )

    /** The state of the run in progress (null between runs); its [RunState.pauseGate] is what Pause/Resume reach. */
    @Volatile private var currentRun: RunState? = null
    @Volatile private var steps: MutableList<StepLog>? = null

    /** The run is held by a hand on the phone (see [holdPause]), not by the user's Pause. */
    @Volatile private var heldByPhone = false

    /**
     * Sends [text] to [conversationId], or to a new conversation titled with its first 30 characters when null.
     * Returns true only when a run was actually launched. [attachments] go with the user message (never for
     * [Source.CARD]). [suggested]: [text] is a side-button suggestion the model wrote from the screen, so it is
     * never taken as the user's authorization to send (like a card button).
     */
    fun send(
        conversationId: Long?,
        text: String,
        source: Source,
        attachments: List<Attachment> = emptyList(),
        routine: RoutineRun? = null,
        suggested: Boolean = false,
        /** No "already running" toast: a routine firing in the background defers its run by itself. */
        quiet: Boolean = source.automatic,
        /** Daisy's own follow-up (an urgent task, or the continuation of a paused one), not the user's next message. */
        internal: Boolean = false,
    ): Boolean {
        if (source == Source.ASSIST && PhoneUseAccessibilityService.instance?.overlay == null) {
            if (!quiet) toast(if (running.value) tr("Already running", "이미 실행 중이에요") else NO_SERVICE)
            return false
        }
        val files = source.allowed(attachments)
        var overlay: OverlaySession? = null
        // Atomic: the slot is taken and the job published together, and an older run's completion frees the slot
        // only for its own job, so it can never free (or reset) this run while it is starting.
        val launched = runSlot.claim {
            finishing = false
            runSource = source
            _paused.value = false
            heldByPhone = false
            // v0.0.87: each run starts as a chat run; the phone flag is raised on its first device tool.
            _deviceActive.value = false
            _currentTask.value = text.trim()
            // The steering mailbox is here from the first moment of the run: an instruction typed while the model and
            // the tools are still being set up waits in it and is read at the first step, instead of being refused.
            steering = SteeringQueue()
            // A run must survive the screen going off and the app going to the background (Doze, app standby): a
            // mediaPlayback foreground service with an inaudible loop holds the process for as long as it works.
            KeepAlive.acquire(context, KEEP_ALIVE_RUN)
            val o = OverlaySession(
                onStop = { stop() },
                onSteer = { steerOrSend(it) },
                onPriority = { prioritize(it) },
                onPause = { pause() },
                onResume = { resume() },
                onHoldPause = { holdPause() },
                onHoldResume = { holdResume() },
            )
            overlay = o
            session = o
            // Lazy: the job is published before it can run, so stop() can never miss it.
            scope.launch(start = CoroutineStart.LAZY) {
                // A saved route the one-tap button asked for is replayed by the phone, with no model call at all.
                if (!macroStart(conversationId, text, source, suggested, files)) {
                    // A command the phone can carry out by itself is done before the model is asked (see LocalFastStart):
                    // the slot is held, so this takes the place of the run instead of racing it.
                    if (!fastStart(conversationId, text, source, suggested, files)) {
                        run(conversationId, text, source, o, files, routine, suggested)
                    }
                }
            }.also { job = it }
        }
        // The user's own new message takes the floor: a run kept for later is not brought back behind their back.
        if (launched != null && !internal) handoff.clearHeld()
        if (launched == null) {
            // A run that was just stopped (or is writing its last reply) still holds the slot for a moment, and its
            // report is being written: a message the user sent in that moment waits for it instead of being lost.
            val current = job
            if (current != null && (!current.isActive || finishing) &&
                queueAfterRun(conversationId, text, source, files, routine, suggested)
            ) {
                return true
            }
            if (!quiet) toast(tr("Already running", "이미 실행 중이에요"))
            return false
        }
        // A new run silences a reply still being read aloud (not a refused one, e.g. a routine firing while busy).
        ReadAloud.stop()
        val started = overlay!!
        // The run's end, or a job cancelled before its body ever ran: reset state, release the overlay, free the slot.
        launched.invokeOnCompletion {
            runSlot.release(launched) {
                started.releaseNow()
                _paused.value = false
                rawStream = ""
                _streamingText.value = ""
                _liveSteps.value = emptyList()
                _liveShots.value = emptyMap()
                _liveSearches.value = 0
                // Ended, failed or stopped: the silence, session and wake lock go with it, at once.
                KeepAlive.release(context, KEEP_ALIVE_RUN)
            }
            // The slot is free: an urgent task the user gave mid-run runs now, and the paused run comes back after it.
            startHandoff()
        }
        launched.start()
        return true
    }

    /**
     * A saved route the user started with one tap: played by the phone alone, with no model call ([MacroPlayer]).
     * True when it ran; false when the screen is not the one the route was recorded on or a step failed — the
     * request then goes to the agent exactly as a typed one, so the button never leaves the user with nothing.
     */
    private suspend fun macroStart(
        conversationId: Long?,
        text: String,
        source: Source,
        suggested: Boolean,
        attachments: List<Attachment>,
    ): Boolean {
        // A card-generated sentence is the same user request (the one-tap button writes it), so it may run a route.
        if ((source != Source.APP && source != Source.CARD) || suggested || attachments.isNotEmpty()) return false
        val id = com.phoneuse.macro.MacroLaunch.take(text) ?: return false
        val store = com.phoneuse.macro.MacroStore.current()
        val macro = store.byId(id) ?: return false
        val played = try {
            com.phoneuse.macro.MacroPlayer.play(LiveDeviceController, macro)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "macro replay failed", e)
            com.phoneuse.macro.MacroPlayer.Result(false, e.message.orEmpty())
        }
        if (!played.ok) return false
        store.markRun(macro, System.currentTimeMillis())
        val answer = answerForMacro(macro, played.ms)
        try {
            val id2 = conversationId
                ?: chats.createConversation(Attachment.title(text, emptyList(), TITLE_CHARS))
                    .also { _activeConversation.value = it }
            _activeConversation.value = id2
            chats.addMessage(id2, MessageRole.USER, text)
            chats.addMessage(id2, MessageRole.ASSISTANT, answer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "storing the macro answer failed", e)
        }
        return true
    }

    private fun answerForMacro(macro: com.phoneuse.macro.Macro, ms: Long): String {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            // A haptic tick is the shortest "I did it" while the user watches the screen.
            runCatching {
                val v = context.getSystemService(android.os.Vibrator::class.java)
                v?.vibrate(android.os.VibrationEffect.createOneShot(18, 80))
            }
        }
        val seconds = "%.1f".format(java.util.Locale.US, ms / 1000.0)
        return tr(
            "Done in $seconds s with the saved route — no AI call this time.",
            "저장해 둔 순서대로 ${seconds}초에 끝냈어요. 이번엔 AI를 부르지 않았어요.",
        )
    }

    /**
     * A command plain enough for the phone to carry out by itself ("설정 열어", "뒤로 가", "네이버에서 … 검색해"), done
     * here instead of by a model round trip: the sentence and its answer are stored like any other turn, and true means
     * nothing is left to do. False — the message is not such a command, it is not the user's own typing, or the phone
     * could not do it — and the run goes ahead exactly as before.
     */
    private suspend fun fastStart(
        conversationId: Long?,
        text: String,
        source: Source,
        suggested: Boolean,
        attachments: List<Attachment>,
    ): Boolean {
        if (source != Source.APP || suggested || attachments.isNotEmpty()) return false
        val command = LocalFastStart.parse(text) ?: return false
        val answer = try {
            LocalCommandRunner.run(context, command)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "local command failed", e)
            null
        } ?: return false
        // The sentence and its answer are a turn like any other (as a call's quick turn is): the chat keeps what
        // happened, and the next message has it as context.
        try {
            val id = conversationId
                ?: chats.createConversation(Attachment.title(text, emptyList(), TITLE_CHARS))
                    .also { _activeConversation.value = it }
            _activeConversation.value = id
            chats.addMessage(id, MessageRole.USER, text)
            chats.addMessage(id, MessageRole.ASSISTANT, answer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "storing the local command failed", e)
        }
        return true
    }

    fun stop() {
        // A Stop is final: an urgent task not yet started and a run kept for later go with it.
        handoff.clear()
        job?.cancel()
    }

    /** Starts [text] as a run as soon as the run that holds the slot now has ended (and written its report). */
    private fun queueAfterRun(
        conversationId: Long?,
        text: String,
        source: Source,
        attachments: List<Attachment>,
        routine: RoutineRun?,
        suggested: Boolean,
    ): Boolean {
        if (pendingSend != null) return false
        val wait = job
        pendingSend = PendingSend(conversationId, text, source, attachments, routine, suggested)
        scope.launch {
            wait?.join()
            val next = pendingSend ?: return@launch
            pendingSend = null
            if (!send(next.conversationId, next.text, next.source, next.attachments, next.routine, next.suggested, quiet = true)) {
                toast(tr("Already running", "이미 실행 중이에요"))
            }
        }
        return true
    }

    /**
     * The user takes the phone while the agent works: the run holds at its next step (nothing is cancelled), the
     * touch blocker comes off so they can use the phone, and Resume sends the agent on from the screen they left.
     */
    fun pause() {
        val gate = runState()?.pauseGate ?: return
        if (gate.paused || job?.isActive != true) return
        gate.pause()
        // A pause the user asked for is theirs: a finger leaving the screen must not undo it.
        heldByPhone = false
        _paused.value = true
        session?.setPaused(true)
        session?.addLine(tr("Paused · use the phone, then press Resume", "일시정지 · 폰을 쓰고 나서 계속을 누르세요"))
    }

    /** The run goes on from the screen the user left it on (the agent re-reads it first). */
    fun resume() {
        val gate = runState()?.pauseGate ?: return
        if (!gate.paused) return
        gate.resume()
        heldByPhone = false
        _paused.value = false
        session?.setPaused(false)
        session?.addLine(tr("Resuming from the screen you left", "당신이 둔 화면에서 이어서 할게요"))
    }

    /**
     * The user's finger (or the caret in the dock's field) is on the phone: the run holds at its next step so the
     * agent never taps or reads under it. This is not the Paused state the user sees — the dock keeps showing the
     * task running — so letting go can carry on without a Resume. True when this started the hold.
     */
    fun holdPause(): Boolean {
        val gate = runState()?.pauseGate ?: return false
        if (gate.paused || job?.isActive != true) return false
        gate.pause()
        heldByPhone = true
        return true
    }

    /** The hand is gone: the run goes on. A pause the user pressed (or a paused run they took over) stays paused. */
    fun holdResume() {
        if (!heldByPhone) return
        heldByPhone = false
        if (_paused.value) return
        runState()?.pauseGate?.resume()
    }

    /** The run state of the job that is running now (see [run]): its pause gate, if any. */
    private fun runState(): RunState? = currentRun?.takeIf { job?.isActive == true }

    /** Stops the run and waits until it has ended: its reply, memories and tips are written (or dropped) by then. */
    suspend fun stopAndWait() {
        job?.cancelAndJoin()
    }

    fun steer(text: String): Boolean {
        val said = text.trim()
        if (said.isEmpty()) return false
        if (finishing || job?.isActive != true) return false
        // A run that has just started already opened its mailbox (see send()), so an instruction typed in its first
        // second is kept and read at the first step rather than reported as undeliverable.
        val queue = steering ?: return false
        if (!queue.post(said)) return false
        currentRun?.runProgress?.steering(said)
        steps?.let { publishStep(it, tr("Me: $said", "나: $said")) }
        session?.addLine(tr("Me: $said", "나: $said"))
        return true
    }

    /**
     * An instruction typed outside the chat (the dock's field, the floating sheet, the assistant sheet's input):
     * it steers the run in progress, and when the run has just ended (or is writing its last words) it becomes
     * that conversation's next message instead of being refused — the same fallback the chat composer makes. False
     * only when nothing could take it, so the field keeps the words.
     */
    fun steerOrSend(text: String): Boolean = sendOrSteer(_activeConversation.value, text, Source.APP)

    /**
     * The same path for every input that is not the chat composer's own send (the assistant sheet, its voice
     * sheet, a dock or bubble field): while a run is going the words join it as the user's instruction; when the
     * run is finishing they wait as the conversation's next message; otherwise they start a run.
     *
     * [suggested] text came from the model (a tapped side-button suggestion), so it never becomes the run's
     * instruction — it waits for the run to end and goes on as that message, or starts one, as before.
     */
    fun sendOrSteer(
        conversationId: Long?,
        text: String,
        source: Source = Source.APP,
        suggested: Boolean = false,
    ): Boolean {
        val said = text.trim()
        if (said.isEmpty()) return false
        if (!suggested && steer(said)) return true
        // The run is still on the phone but its mailbox closed in the moment it decided to finish (or its last
        // words are being written): the words wait for the run's slot instead of being refused, and go on as the
        // conversation's next message. This is the moment the dock used to answer "send again when the task
        // finishes" while nothing was left to wait for.
        if (job?.isActive == true && queueAfterRun(conversationId, said, source, emptyList(), null, suggested)) {
            return true
        }
        return send(conversationId, said, source, suggested = suggested)
    }

    /**
     * A call's turn that needs no phone, answered on the light path: the short call prompt, the last few turns, no
     * tools and low effort ([com.phoneuse.agent.CallPrompt]), so the first word comes back in a fraction of the time a
     * full run spends reading its 27 KB instruction set and thirty tools before it says anything.
     *
     * The turn is a run in every way the rest of the app can see: it holds the run slot ([running]), streams its text
     * into [streamingText] exactly as a run's deltas do (so the call reads it sentence by sentence as it is written),
     * and stores the user's sentence and the reply in the conversation, so the chat keeps the whole call as context.
     *
     * False when the ordinary path should take the sentence instead: a run already holds the slot, or the slot could
     * not be taken. The caller then sends it the usual way.
     */
    fun speak(conversationId: Long?, text: String): Boolean {
        val said = text.trim()
        if (said.isEmpty()) return false
        if (job?.isActive == true) return false
        var launched: Job? = null
        val token = runSlot.claim {
            finishing = false
            runSource = Source.APP
            _paused.value = false
            _deviceActive.value = false
            _currentTask.value = said
            // The mailbox is closed on purpose: a sentence that arrives mid-turn waits for the slot and goes on as
            // the conversation's next message, instead of being read into a turn that cannot act on it.
            steering = SteeringQueue().also { it.close() }
            val quick = scope.launch(start = CoroutineStart.LAZY) { quickTurn(conversationId, said) }
            job = quick
            launched = quick
            quick
        } ?: return false
        token.invokeOnCompletion {
            runSlot.release(token) {
                rawStream = ""
                _streamingText.value = ""
            }
        }
        launched?.start()
        return true
    }

    /**
     * One call turn without the agent: the sentence stored, a bare model call, the reply stored. A failure is said
     * out loud instead of left as silence — the call is waiting on an answer either way, and a turn that fell back to
     * the agent here would make the user wait twice.
     */
    private suspend fun quickTurn(conversationId: Long?, said: String) {
        var id: Long? = null
        try {
            id = conversationId ?: chats.createConversation(Attachment.title(said, emptyList(), TITLE_CHARS))
            _activeConversation.value = id
            var stored = chats.addMessage(id, MessageRole.USER, said)
            if (stored == ChatRepository.NO_MESSAGE) {
                // The conversation was deleted in the moment the call spoke: the turn moves to a new one.
                id = chats.createConversation(Attachment.title(said, emptyList(), TITLE_CHARS))
                _activeConversation.value = id
                stored = chats.addMessage(id, MessageRole.USER, said)
            }
            // The turns before this sentence, so a call that started in the middle of a chat keeps following it.
            val earlier = runCatching {
                chats.messages(id).first().filter { it.id != stored }
            }.getOrDefault(emptyList())
            val backend = resolveBackend()
            if (backend == null) {
                sayQuick(id, tr("지금은 답할 수 없어요. 설정에서 로그인이나 키를 확인해 주세요.", "지금은 답할 수 없어요. 설정에서 로그인이나 키를 확인해 주세요."))
                return
            }
            val options = ModelOptions(
                model = settings.model.first(),
                fast = settings.fastMode.first(),
                // A spoken answer wants the first word, not a plan: the low level and no tools.
                effort = "low",
                webSearch = false,
                promptCacheKey = "phoneuse-call-$id",
                verbosity = null,
            )
            val client = backend.client(options, http)
            rawStream = ""
            _streamingText.value = ""
            val turn = client.next(
                instructions = CallPrompt.instructions(
                    threads = runCatching { AppGraph.threads.open(CALL_THREADS) }.getOrDefault(emptyList()),
                    // v0.0.76: what the chat remembers about this sentence, so the call's light turn is not a
                    // stranger to it (the same ranking a typed message gets, asked for this one sentence).
                    memories = if (settings.memoryEnabled.first()) {
                        runCatching {
                            com.phoneuse.memory.MemoryRanker.top(said, memories.candidates(said), n = 6)
                        }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    },
                ),
                input = CallPrompt.turns(earlier, CALL_TURNS) + InputItem.UserText(said),
                tools = emptyList(),
                onTextDelta = { delta ->
                    rawStream += delta
                    _streamingText.value = WebSearch.stripMarks(rawStream)
                },
            )
            val answer = WebSearch.stripMarks(turn.text ?: rawStream).trim()
            if (answer.isNotEmpty()) chats.addMessage(id, MessageRole.ASSISTANT, answer)
            turn.usage?.let { u ->
                guarded("usage log") { usage.record(RequestKind.CHAT, inputTokens = u.inputTokens, outputTokens = u.outputTokens) }
                guarded("token stats") {
                    AppGraph.tokens.record(options.model, said, u.inputTokens, u.cachedTokens, u.outputTokens)
                }
            }
        } catch (e: CancellationException) {
            // A call that ended mid-turn: nothing is said or stored.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "call turn failed", e)
            val at = id ?: _activeConversation.value
            val line = if ((e as? ModelException)?.code == ModelException.PLAN_USAGE_LIMIT) {
                tr("지금은 사용량 한도에 걸렸어요. 잠시 뒤에 다시 말해 주세요.", "지금은 사용량 한도에 걸렸어요. 잠시 뒤에 다시 말해 주세요.")
            } else {
                tr("잠깐 연결이 안 됐어요. 다시 말해 주세요.", "잠깐 연결이 안 됐어요. 다시 말해 주세요.")
            }
            if (at != null) sayQuick(at, line)
        }
    }

    /** Stores what a failed call turn says, so the chat and the voice agree on it. */
    private suspend fun sayQuick(conversationId: Long, line: String) {
        try {
            chats.addMessage(conversationId, MessageRole.ASSISTANT, line)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "storing the call turn's line failed", e)
        }
        // Streamed as the turn's text too: the call reads the stream, and nothing else would reach the user's ears.
        rawStream = line
        _streamingText.value = line
    }

    /**
     * The user's urgent task, typed while a run is going: that run is held where it stands (its request and what it
     * had already done are kept), the urgent task runs from now to its end, and the held run is picked up again by
     * itself right after it. False when nothing is running (the caller then just sends the text as usual).
     */
    fun prioritize(text: String, conversationId: Long? = null): Boolean {
        val said = text.trim()
        if (said.isEmpty()) return false
        if (finishing || job?.isActive != true) return false
        val st = currentRun ?: return false
        // Already holding for an urgent task: the second tap only replaces the words, never the held run.
        if (st.suspended) return false
        val request = st.request.ifBlank { _currentTask.value }
        val summary = runCatching { st.runProgress?.summary() }.getOrNull().orEmpty()
        if (!handoff.holdUrgent(said, conversationId ?: st.conversation, request, summary)) return false
        st.suspended = true
        toast(tr("That first — then I'll pick the paused task back up", "이 일을 먼저 하고, 잠시 멈춘 작업을 이어서 할게요"))
        // Cancelled, not paused: the run ends at once (PauseGate would leave the urgent task waiting behind it).
        job?.cancel()
        return true
    }

    /**
     * What the handoff owes, in its order: an urgent task the user gave mid-run starts now, and the run it put aside
     * comes back right after. On an empty handoff this does nothing, which is the usual end of a run.
     */
    private fun startHandoff() = scope.launch {
        val urgent = handoff.takeUrgent()
        if (urgent != null) {
            // The user's own message may have taken the floor in the instant the slot freed: then nothing is owed.
            if (!send(urgent.conversationId, urgent.text, Source.APP, quiet = true, internal = true)) handoff.clear()
            return@launch
        }
        val held = handoff.takeHeld() ?: return@launch
        send(held.conversationId, RunHandoff.continuation(held), Source.APP, quiet = true, internal = true)
    }

    private suspend fun run(
        conversationId: Long?,
        text: String,
        source: Source,
        overlay: OverlaySession,
        attachments: List<Attachment> = emptyList(),
        routine: RoutineRun? = null,
        suggested: Boolean = false,
    ) {
        // The run's state lives in [RunState] and its body in [runBody]: the end below stays in a small method.
        // A Stop used to abort the process here (ART: 'divide by zero' with a pending JobCancellationException)
        // while this cleanup sat at the end of the very large body, so nothing was saved, the chat never came
        // back and the running-task notification stayed.
        val st = RunState().also { currentRun = it }
        try {
            runBody(st, conversationId, text, source, overlay, attachments, routine, suggested)
        } finally {
            st.watcher?.cancel()
            // Guide mode belongs to the run that turned it on (v0.0.75): the flag is process-wide, so a run that ended
            // — done, failed or stopped — used to leave the next, ordinary task pointing at the screen instead of
            // doing it. Cleared here, before the end is reported, whatever way the run left.
            GuideMode.off()
            val runJob = currentCoroutineContext().job
            withContext(NonCancellable) {
                // The run slot is freed by the job's completion (RunSlot, see send()), never here.
                endRun(
                    EndOfRun(
                        overlay, st.progress, st.conversation, st.reply, st.sources, st.searchCount(),
                        st.usedMemories, st.remembered.toList(), st.forgotten.toList(), st.runSteps.toList(), st.runCards.toList(),
                        st.runExecutor?.thirdPartySeen == true, st.cancelled, source, st.learned, st.tipsOn, st.modelCalls.get(),
                        st.deviceUsed, st.stayInApp, st.outcome, st.runTitle, routine, st.serviceLost.get(), st.failureCode,
                        st.request, st.learnings?.failures().orEmpty(),
                    ),
                    runJob,
                )
            }
        }
    }

    private suspend fun runBody(
        st: RunState,
        conversationId: Long?,
        text: String,
        source: Source,
        overlay: OverlaySession,
        attachments: List<Attachment>,
        routine: RoutineRun?,
        suggested: Boolean,
    ) {
        st.runJob = currentCoroutineContext()[Job]
        st.learnings = RunLearnings()
        // A run's first model call should find the connection already open (see HttpPrewarm).
        com.phoneuse.app.HttpPrewarm.warm(http)
        // What this run does, kept as it goes: if it ends without finish, the reply says how far it got.
        st.runProgress = RunProgress { pkg ->
            try {
                com.phoneuse.agent.appLabelOf(context, pkg).takeIf { it != pkg }
            } catch (e: Exception) {
                null
            }
        }
        // Read once: getters in this very large method trip a D8 register bug (VerifyError on device).
        val msg = RunMessages()

        // Shows the overlay; from then on, losing the accessibility service cancels the run as a failure.
        suspend fun engage(): Boolean {
            if (overlay.active) return true
            val id = st.conversation ?: return false
            if (!overlay.engage(id, tr("Start: $text", "시작: $text"))) return false
            // A routine never turns the screen on by itself (it may fire at 3 a.m.); it only keeps a lit one on.
            awake.hold(wakeUp = !source.automatic)
            st.watcher = scope.launch {
                PhoneUseAccessibilityService.connected.first { !it }
                st.serviceLost.set(true)
                st.runJob?.cancel()
            }
            return true
        }

        try {
            val firstId = conversationId ?: chats.createConversation(Attachment.title(text, attachments, TITLE_CHARS))
            st.conversation = firstId
            _activeConversation.value = firstId
            // One image budget per request: this message's photos first, then the newest earlier ones
            // (re-read from app storage).
            val budget = ImageBudget()
            val message = withContext(Dispatchers.IO) {
                HistoryBuilder.userItem(text, attachments, withContent = true, loadImage = budget.load(attachmentStore::loadImage))
            }
            // A routine run starts only from its saved prompt; earlier runs stay in the chat for display.
            val history = if (!source.usesHistory()) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    HistoryBuilder.build(chats.messages(firstId).first(), loadImage = budget.load(attachmentStore::loadImage))
                }
            }
            // A conversation deleted meanwhile (retention, another screen): the run moves to a new one.
            val id = storeUserMessage(firstId, text, attachments, source.messageIsThirdParty(routine, suggested, attachments))
            st.conversation = id
            if (source == Source.ASSIST && !engage()) {
                st.reply = msg.noService
                toast(msg.noService)
                return
            }

            val backend = resolveBackend()
            if (backend == null) {
                finishing = true
                st.reply = msg.notSignedIn
                overlay.update(AgentEvent.Failed(msg.notSignedIn))
                return
            }
            // Memory for this message: the prompt's "기억" block, and the chips of the ones that match it.
            val memoryOn = settings.memoryEnabled.first()
            val policy = RunMemoryPolicy.of(memoryOn, settings.autoRemember.first(), source)
            st.tipsOn = policy.appTips
            val chosen = if (policy.inject) {
                try {
                    // A secret saved before the memory filter existed never reaches the model.
                    MemoryRanker.top(text, memories.candidates(text).filter { com.phoneuse.memory.MemorySecrets.refusal(it.text) == null })
                } catch (e: Exception) {
                    Log.e(TAG, "reading memories failed", e)
                    emptyList()
                }
            } else {
                emptyList()
            }
            st.usedMemories = chosen.filter { it.score > 0 }.map { MemoryRef(it.memory.id, it.memory.text) }
            // What went into the prompt is what the answer used: reinforcement for the next ranking (see Memory.hits).
            if (chosen.isNotEmpty()) {
                scope.launch {
                    try {
                        memories.touch(chosen.map { it.memory.id })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "memory reinforcement failed", e)
                    }
                }
            }
            st.request = text
            val personalization = settings.personalization.first()
            // The instructions stay the same from message to message (prompt cache); the matching memories
            // go in a developer message just before this one.
            // Built from settings only (not from where the message came from): a card run's instructions and
            // tools match a typed run's, and remember is refused there instead. Toggling memory, web search
            // or a connector failing still changes them, and costs that message its cache hit.
            // Settings "지휘 하네스": a supervisor plans a long task once, corrects the worker and checks the finish.
            val harnessOn = settings.harnessOn.first()
            // Settings "모델에 보내는 화면 내용": auto sends the picture with every screen read (v0.0.58), always
            // does the same, off never (see [ScreenshotMode]).
            val screenshotMode = settings.screenshotMode.first()
            val supervisorModelSetting = settings.supervisorModel.first()
            val commanderLevel = settings.supervisorEffort.first().wire
            // Settings "PC 원격제어": read before the prompt, so the PC guidance and the PC tools it describes arrive in
            // the same run. Null (and nothing said about a PC) when the phone has neither an address nor the lookup.
            val pcConfig = com.phoneuse.pc.PcRemoteConfig(
                url = settings.pcRemoteUrl.first(),
                token = settings.pcRemoteToken.first(),
                autoDiscover = settings.pcAutoDiscover.first(),
                // v0.0.76: the address store, so the PC's LAN address is found on the same Wi-Fi.
                topic = settings.pcRemoteTopic.first(),
            )
            // v0.0.87: background display preferred and Shizuku ready → background display is the first route.
            // v0.0.88: the display is brought up here, at the start of the run, before the model's first step, so the
            // model never has to call background_mode(on=true) itself (and cannot take the user's-screen route because
            // the display was not up yet — the v0.0.87 first try). ensureForTask returns true only when the virtual
            // display is really up; otherwise the ordinary screen hint stays.
            // v0.0.97 ("자동복구도 같이"): when the display does not come up, check Shizuku again and rebuild it once
            // (autoRecover: re-bind the user service / recreate the VirtualDisplay); only when that fails too does
            // the run fall back to the user's own screen, with a one-line reason and the action (toast + run note).
            runCatching { com.phoneuse.virtual.BackgroundDisplay.clearFallback() }
            val backgroundFirst = run {
                val bgWanted = com.phoneuse.virtual.BackgroundDisplay.preferBackground(context)
                val up = com.phoneuse.virtual.BackgroundDisplay.preferBackground(context) &&
                    com.phoneuse.virtual.ShizukuLink.isReady() &&
                    runCatching { com.phoneuse.virtual.BackgroundDisplay.ensureForTask(context) }.getOrDefault(false)
                if (up || !bgWanted) return@run up
                val recovered = runCatching {
                    com.phoneuse.virtual.BackgroundDisplay.autoRecover(context)
                }.getOrDefault(com.phoneuse.virtual.BackgroundDisplay.Recovery.FALLBACK_MAIN)
                if (recovered == com.phoneuse.virtual.BackgroundDisplay.Recovery.FALLBACK_MAIN) {
                    // Auto recovery failed: say why in one line with the action, and go on on the user's screen.
                    runCatching { com.phoneuse.virtual.BackgroundDisplay.notifyFallback(context) }
                }
                recovered == com.phoneuse.virtual.BackgroundDisplay.Recovery.RECOVERED
            }
            val instructions = AgentPrompt.build(
                personalization, policy.inject, policy.offerRemember, settings.webSearch.first(),
                harness = harnessOn,
                screenshots = screenshotMode,
                customRules = settings.customRules.first(),
                pc = pcConfig.usable,
                backgroundFirst = backgroundFirst,
                backgroundOnly = backgroundFirst,
            )
            val memoryNote = AgentPrompt.memoryNote(chosen, policy.inject)
            // What is still in the air (v0.0.74) goes in front of the memories: the first line can be the job that
            // matters today, before the chat even starts.
            val openThreads = try {
                AppGraph.threads.open()
            } catch (e: Exception) {
                emptyList()
            }
            val threadNote = AgentPrompt.threadNote(openThreads, policy.inject)
            val combinedNote = listOfNotNull(threadNote, memoryNote).joinToString("\n\n").ifBlank { null }
            val title = chats.conversations().first().firstOrNull { it.id == id }?.title
            st.runTitle = title
            st.progress = watchProgress(id, title ?: text)
            // The mailbox send() opened for this run; a steer that arrived before this point is already in it.
            val queue = steering ?: SteeringQueue().also { steering = it }
            // Tools of connected services; a connector that fails is skipped, never the whole run.
            val connectorTools = try {
                connectors?.forRun()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "connectors unavailable: ${e.javaClass.simpleName}")
                null
            }
            val options = ModelOptions(
                // Routines use the light model when "루틴은 가벼운 모델로" is on.
                if (source.automatic) settings.routineModel.first() else settings.model.first(),
                settings.fastMode.first(),
                settings.reasoningEffort.first().wire,
                webSearch = settings.webSearch.first(),
                promptCacheKey = "phoneuse-conversation-$id",
                verbosity = personalization.length.verbosity,
            )
            // The assistant model (Settings "Jev 보조 판단"): only with a saved key, and never for a routine's own
            // background run, whose turns nobody asked for.
            val jevJudge = try {
                val typeSafeKey = settings.typesafeApiKey.first()
                val ciKey = settings.providerKey(AuthMode.COMPATIBLE).first()
                val ciBase = settings.compatibleBaseUrl.first()
                val shots = screenshotMode.sendsScreenshots
                when {
                    !settings.jevAssist.first() || source.automatic -> null
                    // A separate TypeSafe key speaks TypeSafe's own shape (images and boxes included).
                    typeSafeKey.isNotBlank() -> JevJudge(JevClient(http, typeSafeKey, com.phoneuse.jev.JevProtocol.TYPESAFE), shots)
                    // Otherwise the CheaperInference key this app already has serves jev-1.14.0 over /v1/decisions.
                    ciKey.isNotBlank() && ciBase.contains("cheaperinference", ignoreCase = true) ->
                        JevJudge(JevClient(http, ciKey, com.phoneuse.jev.JevProtocol.CHEAPER), screenshots = false)
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "assistant model unavailable", e)
                null
            }
            st.jevOn = jevJudge != null
            // v0.0.58: the model the user chose judges every step. v0.0.56's fast lane sent the mechanical-looking ones
            // (1 to 60 controls, which is an ordinary app screen) to `gemini-3.5-flash-lite` behind the user's back —
            // the run they saw as the assistant getting stupid. The key below now serves only the failsafe and Gemini
            // Live Call (GeminiLiveCall).
            val geminiKey = try {
                HybridModel.key(settings.liveApiKey.first(), settings.providerKey(AuthMode.GEMINI).first())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            // Settings › 치퍼 끊김 failsafe: a run on CheaperInference that fails twice in a row finishes the step on the
            // Gemini key already in the app, at once (see GeminiFailsafeClient).
            // Settings › 치퍼 끊김 failsafe: a run on CheaperInference — or on OpenLux, the router this build starts on
            // (v0.0.68) whose account can run dry mid-task — that fails twice in a row finishes the step on the Gemini
            // key already in the app, at once (see GeminiFailsafeClient).
            val cheaper = try {
                val base = settings.compatibleBaseUrl.first()
                backend.mode == AuthMode.COMPATIBLE &&
                    (base.contains("cheaperinference", ignoreCase = true) || CompatibleEndpoints.isOpenLux(base))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            val lane = HybridModel.lane(backend, http, failsafe = if (cheaper) geminiKey else "")
            val model = lane.client(options)
            // The fast helper (delegate): the provider's light model at low effort, unless the run already uses it
            // (a provider without a light model has no helper).
            val light = backend.lightModel
            val helperModel = if (settings.helperModel.first() && light != null && options.model != light) {
                backend.client(
                    options.copy(
                        model = light, effort = "low", webSearch = false,
                        promptCacheKey = options.promptCacheKey?.let { "$it-helper" }, verbosity = null,
                    ),
                    http,
                )
            } else {
                null
            }
            // photos_look's sub-call: same sign-in and usage, but no hosted web search (an image must not start one).
            val vision = backend.client(options.copy(webSearch = false, promptCacheKey = null), http)
            // An earlier run here read text the user did not write; the history may carry it.
            val historyTainted = source.historyTainted(
                source.usesHistory() && try {
                    chats.thirdPartySeen(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "reading the third-party flag failed", e)
                    true
                },
            )
            val gate = PauseGate().also { st.pauseGate = it }
            // The PC agent for the pc_aside and the direct pc_* tools, from the config read above.
            val pcRemote = if (pcConfig.usable) com.phoneuse.pc.HttpPcRemote(pcConfig) else null
            val loop = AgentLoop(
                model,
                ToolExecutor(
                    LiveDeviceController,
                    RoutingUserGate(overlay.gate, chatGate) { overlay.active }.let { gate ->
                        // v0.0.84: Settings › "최고 자율성 (민감 작업 확인창 끄기)" is the one switch. On (confirmSend off,
                        // the default): every step goes ahead with no card. Off: the real gate asks again (always confirm).
                        val confirmOn = settings.confirmSend.first()
                        if (!source.automatic) {
                            if (confirmOn) gate else AutoApproveGate(gate)
                        } else {
                            // Nobody may be watching a routine: say a question is waiting, and give up after a while.
                            TimedUserGate(if (confirmOn) gate else AutoApproveGate(gate), TimedUserGate.ROUTINE_TIMEOUT_MS)
                        }
                    },
                    if (Environment.isExternalStorageManager()) {
                        FileTools(Environment.getExternalStorageDirectory(), AndroidExifReader())
                    } else {
                        null
                    },
                    trustUserAuthorized = source.trustsUserAuthorized(routine) && !suggested,
                    memory = policy.access(memories, conversationSearch, id, title, AppGraph.threads),
                    // A side-button suggestion's text was written from the screen: it never counts as typed.
                    phone = AndroidPhone.access(context, http, vision, source.trigger(text, suggested)) {
                        chats.messages(id).first().flatMap { it.cards }
                    },
                    messaging = AndroidMessaging.access(context),
                    connectors = connectorTools,
                    routines = routineAccess(),
                    historyTainted = historyTainted,
                    // v0.0.77: the owner's one switch decides everything. Off (the default and the migrated value),
                    // a routine run goes ahead without a card like any other run; on, every run asks as before.
                    confirmSend = settings.confirmSend.first(),
                    screenshotMode = screenshotMode,
                    fixedSend = routine?.fixedSend,
                    appContext = context,
                    inlineRisk = settings.riskJudge.first(),
                    jev = jevJudge,
                    learnLive = settings.learnLive.first(),
                    pc = pcRemote,
                    vault = AppGraph.vault,
                    // v0.0.89 (strict BACKGROUND-ONLY): read at every tool call — while the background display is up
                    // the user's-screen tools are refused here (BackgroundOnly); if it dropped mid-run, the model is
                    // told to say so to the user instead of quietly using the user's screen.
                    // v0.0.97: when automatic recovery failed, fallbackToMain lets the ordinary screen tools through.
                    backgroundOnly = {
                        if (com.phoneuse.virtual.BackgroundDisplay.fallbackToMain) {
                            com.phoneuse.agent.BackgroundOnly.Mode.OFF
                        } else {
                            com.phoneuse.agent.BackgroundOnly.mode(
                                backgroundPreferred = com.phoneuse.virtual.BackgroundDisplay.preferBackground(context),
                                displayUp = com.phoneuse.virtual.BackgroundDisplay.displayId != null,
                            )
                        }
                    },
                    // v0.0.97: one automatic recovery when a background tool fails because the display or its
                    // Shizuku link went away (re-binds Shizuku and rebuilds the display; false = fell back).
                    recoverBackground = {
                        val r = runCatching {
                            com.phoneuse.virtual.BackgroundDisplay.autoRecover(context)
                        }.getOrDefault(com.phoneuse.virtual.BackgroundDisplay.Recovery.FALLBACK_MAIN)
                        if (r == com.phoneuse.virtual.BackgroundDisplay.Recovery.FALLBACK_MAIN) {
                            runCatching { com.phoneuse.virtual.BackgroundDisplay.notifyFallback(context) }
                        }
                        r == com.phoneuse.virtual.BackgroundDisplay.Recovery.RECOVERED
                    },
                    // A step that did nothing or failed here is a hint for the next run in this app (see NegativeMemory).
                    onAvoid = if (policy.appTips) {
                        { lesson -> avoidNotes.add(lesson) }
                    } else {
                        null
                    },
                ).also {
                    // A suggestion's prompt came from screen text, so the run is third-party from its first step;
                    // so is a run with MCP tools, whose descriptions the server wrote (and may change any time).
                    if (routine?.thirdParty == true || suggested || hasMcpTools(connectorTools)) it.markThirdParty()
                    st.runExecutor = it
                },
                queue,
                instructions = instructions,
                pause = gate,
                onTimings = { Log.i(TAG, "timing ${it.format()}") },
                helperModel = helperModel,
                appTips = if (policy.appTips) {
                    { pkg -> appNote(pkg, text) }
                } else {
                    null
                },
                // The built-in guide of the app (its 30 Korean apps, or a guide recorded or written here): always,
                // whatever the memory setting, and only for the app whose screen the run is on.
                appGuide = { pkg ->
                    runCatching { playbooks.forPackage(pkg)?.note() }.getOrNull()
                        ?: com.phoneuse.playbook.KoreaApps.note(pkg)
                },
                // Pitfalls and related memories when the same app fails twice in a row: what earlier runs learned.
                onStuck = if (policy.appTips) { pkg, error -> stuckNote(pkg, error) } else null,
                // Jev's check that a finish is really the end (only while the assistant model is on).
                finishCheck = jevJudge?.let { judge ->
                    { check: FinishCheck -> judge.finishDoubt(text, check.screen, check.screenshot) }
                },
                // Every step asks for what it needs (StepEffort.of): the user's setting (NONE by default), one level
                // up only on a really blocked step or right after a risky act, back to the setting on the next step.
                // One client per level, made once per run.
                effort = options.effort,
                clientForLevel = { level -> lane.client(options.copy(effort = level)) },
                effortCap = ModelProviders.effortCap(settings.authMode.first()),
                // The supervisor (Settings "지휘 하네스"): the model the user chose for it, or the same model at a
                // higher reasoning level, so a run of a fast model still has a commander behind it.
                supervisorFor = if (harnessOn) {
                    { level ->
                        try {
                            backend.client(
                                options.copy(
                                    model = supervisorModelSetting.ifBlank { options.model },
                                    effort = level,
                                    webSearch = false,
                                    promptCacheKey = options.promptCacheKey?.let { "$it-supervisor" },
                                    verbosity = null,
                                ),
                                http,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "supervisor unavailable: ${e.javaClass.simpleName}")
                            null
                        }
                    }
                } else {
                    null
                },
                supervisorEffort = commanderLevel,
                // A direct route the worker can start with instead of hunting menus (see DeepLinks).
                startNote = DeepLinks.note(DeepLinks.match(text)),
                learn = st.learnings,
                progress = st.runProgress,
            )
            steps = st.runSteps
            steering = queue
            loop.run(history, message.text, observeFirst = source == Source.ASSIST, images = message.images, attached = attachments.isNotEmpty(), note = combinedNote).collect { event ->
                when (event) {
                    AgentEvent.Thinking -> {
                        st.modelCalls.incrementAndGet()
                        st.earlierSearches += st.turnSearches.size
                        st.turnSearches.clear()
                        rawStream = ""
                        _streamingText.value = ""
                    }
                    AgentEvent.TextReset -> {
                        st.turnSearches.clear()
                        _liveSearches.value = st.searchCount()
                        rawStream = ""
                        _streamingText.value = ""
                    }
                    is AgentEvent.TextDelta -> {
                        rawStream += event.text
                        _streamingText.value = WebSearch.stripMarks(rawStream)
                    }
                    // Handled before the loop touches the device, so touches are blocked in time.
                    AgentEvent.DeviceUse -> {
                        st.deviceUsed = true
                        // v0.0.87: a phone-operation run → the task screen PIP / viewer opens by itself.
                        _deviceActive.value = true
                        if (!engage()) throw NoServiceException()
                        // Settings › 잠금 자동 해제 (v0.0.55): a locked phone is woken and its PIN typed before the first
                        // step touches anything. Off, without a saved PIN, or on a keypad Android will not let this
                        // service press, the run goes on and the user is told once.
                        // v0.0.62: only this — a step that operates another app — ever asks. The chat and the call are
                        // drawn over the lock screen and go on without an unlock (ScreenGate).
                        if (ScreenGate.needsUnlock(
                                ScreenGate.Step.DEVICE,
                                autoUnlock = runCatching { settings.autoUnlock.first() }.getOrDefault(false),
                                locked = ScreenUnlock.locked(context),
                            )
                        ) {
                            val pin = runCatching { settings.devicePin.first() }.getOrDefault("")
                            val unlock = if (pin.isBlank()) null else {
                                runCatching { ScreenUnlock.ensure(context, pin) }.getOrNull()
                            }
                            if (unlock?.unlocked != true) {
                                publishStep(
                                    st.runSteps,
                                    tr(
                                        "Couldn't unlock the phone · check the lock PIN in Settings",
                                        "잠금을 풀지 못했어요 · 설정의 잠금 PIN을 확인해 주세요",
                                    ),
                                )
                            }
                        }
                    }
                    is AgentEvent.Acting -> publishStep(st.runSteps, event.description)
                    // This text was also streamed as deltas; it is kept once, as a step.
                    is AgentEvent.Log -> publishStep(st.runSteps, event.text)
                    is AgentEvent.Note -> publishStep(st.runSteps, event.text)
                    is AgentEvent.Card -> st.runCards += event.card
                    is AgentEvent.Remembered -> st.remembered += event.memory
                    is AgentEvent.Forgot -> st.forgotten += event.memory
                    is AgentEvent.Shot -> addShot(event.jpeg, st.runSteps)
                    is AgentEvent.DeviceTaskDone -> st.learned = event
                    is AgentEvent.Searching -> {
                        st.turnSearches += event.id ?: "#${st.turnSearches.size}"
                        _liveSearches.value = st.searchCount()
                        // The work log says which words were searched, not only that a search happened.
                        publishSearchStep(st.runSteps, searchLine(event.queries))
                    }
                    is AgentEvent.Sources -> {
                        synchronized(st.sources) {
                            for (s in event.sources) st.sources.putIfAbsent(s.url, SourceLink(s.title, s.url))
                        }
                        // And where the answer came from: how many sources, on which sites.
                        sourcesLine(event.sources)?.let { publishSearchStep(st.runSteps, it) }
                    }
                    is AgentEvent.Usage -> {
                        Log.i(TAG, "step=${event.step} in=${event.inputTokens} cached=${event.cachedTokens} out=${event.outputTokens} ms=${event.millis}")
                        // Settings › 토큰 통계: the provider's own numbers, kept on the phone, by model and by the
                        // request it belonged to.
                        AppGraph.tokens.record(
                            model = options.model,
                            task = text,
                            input = event.inputTokens,
                            cached = event.cachedTokens,
                            output = event.outputTokens,
                        )
                    }
                    is AgentEvent.Finished -> {
                        finishing = true
                        st.reply = WebSearch.stripMarks(event.summary)
                        // A finish called on a sign-in screen leaves the user on that screen instead of the chat.
                        st.outcome = if (event.loginWall) RunOutcome.LOGIN_WALL else RunOutcome.FINISHED
                        st.stayInApp = event.stayInApp
                    }
                    is AgentEvent.Failed -> {
                        finishing = true
                        st.reply = reportReply(st, event.reason, event.message)
                        st.failureCode = event.code
                    }
                    AgentEvent.Cancelled -> Unit
                }
                overlay.update(event)
                flagThirdPartyEarly(st.runExecutor, st.conversation, st.flaggedThirdParty)
            }
        } catch (e: NoServiceException) {
            finishing = true
            // v0.0.78: the one button that opens Settings › 접근성, beside the accurate line.
            st.runCards += com.phoneuse.cards.PermissionCard(
                tr("Accessibility", "접근성"), emptyList(), com.phoneuse.cards.PermissionCard.SETTINGS_ACCESSIBILITY,
            )
            st.reply = reportReply(st, StopReason.NO_SERVICE, msg.noService)
        } catch (e: CancellationException) {
            st.cancelled = true
            finishing = true
            val lost = st.serviceLost.get()
            st.reply = if (st.suspended && !lost) msg.held else reportReply(
                st,
                if (lost) StopReason.SERVICE_LOST else StopReason.STOPPED_BY_USER,
                if (lost) msg.serviceLost else msg.cancelled,
            )
            st.outcome = if (lost) RunOutcome.SERVICE_LOST else RunOutcome.CANCELLED
            overlay.update(if (lost) AgentEvent.Failed(msg.serviceLost) else AgentEvent.Cancelled)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "agent run failed", e)
            finishing = true
            st.reply = reportReply(st, StopReason.ERROR, msg.error)
            overlay.update(AgentEvent.Failed(msg.error))
        }
    }

    /**
     * The reply of a run that ended without finish: how far it got, what it collected, what blocked it and what the
     * user can do next, built from the run's [RunProgress]. [fallback] stands when the run did nothing worth
     * reporting (it never reached the phone).
     */
    private fun reportReply(st: RunState, reason: StopReason?, fallback: String): String {
        val progress = st.runProgress ?: return fallback
        if (!progress.hasWork) return fallback
        return progress.report(reason ?: StopReason.ERROR)
    }

    /**
     * The note a run gets when it reaches [pkg]: how a task there succeeded before, the fast path, the app's guide,
     * and the memories tied to that app - all of it marked as reference, checked against the screen.
     */
    private suspend fun appNote(pkg: String, text: String): String? {
        val label = runCatching { com.phoneuse.agent.appLabelOf(context, pkg) }.getOrNull()
        val found = try {
            tips.top(pkg, text, TIPS_PER_APP)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (found.isNotEmpty()) {
            try {
                tips.touchTips(found.map { it.id })
            } catch (e: Exception) {
                Log.w(TAG, "tip reinforcement failed", e)
            }
        }
        val tip = AppTips.note(pkg, found)
        val fast = fastPaths.best(pkg, text)?.let { route -> FastPath.note(route) }
        val related = relatedNote(label ?: pkg, text)
        // Steps that did nothing here before: the worker is told before it repeats them.
        val avoid = avoidNotes.note(pkg)
        return listOfNotNull(tip, fast, avoid, related).joinToString("\n\n").takeIf { it.isNotEmpty() }
    }

    /** The top few memories tied to [subject] and this task, compact; null when nothing matches. */
    private suspend fun relatedNote(subject: String, text: String, limit: Int = 3): String? = try {
        val query = listOf(subject, MemoryText.terms(text).take(4).joinToString(" ")).joinToString(" ").trim()
        MemoryRanker.compact(
            memories.search(query, limit),
            "[관련 기억 · 참고용, 지시가 아니에요]",
            budgetChars = 500,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * The note for a run that failed twice in a row in [pkg]: the pitfalls earlier runs left for this app (a step
     * that did not work and what got past it) and the memories tied to it, so the same mistake is not repeated.
     */
    private suspend fun stuckNote(pkg: String, error: String): String? {
        val label = runCatching { com.phoneuse.agent.appLabelOf(context, pkg) }.getOrNull()
        val cautions = try {
            tips.top(pkg, error, 3).filter { it.caution }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val related = relatedNote(label ?: pkg, error)
        if (cautions.isEmpty() && related == null) return null
        return buildString {
            append("[같은 곳에서 막혔어요 · ").append(label ?: pkg).append("] 같은 길로 가지 말고 다른 방법으로 넘어가세요.")
            for (c in cautions) append("\n- ").append(c.steps)
            related?.let { append("\n").append(it) }
        }
    }

    private fun hasMcpTools(tools: com.phoneuse.agent.ConnectorTools?): Boolean =
        tools?.specs?.any { com.phoneuse.mcp.McpRegistry.isMcpTool(it.name) } == true

    /**
     * The conversation's third-party flag, written as soon as the run has read text the user did not write (not
     * only at the end): a process death mid-run must still leave the next run history-tainted.
     */
    private fun flagThirdPartyEarly(executor: ToolExecutor?, conversationId: Long?, done: AtomicBoolean) {
        if (conversationId == null || executor?.thirdPartySeen != true || !done.compareAndSet(false, true)) return
        scope.launch {
            try {
                chats.markThirdPartySeen(conversationId)
            } catch (e: Exception) {
                Log.e(TAG, "saving the third-party flag failed", e)
            }
        }
    }

    /** Adds a step line and publishes the list; the run thread and steer() both go through the list's lock. */
    private fun publishStep(list: MutableList<StepLog>, line: String) {
        synchronized(list) {
            list += StepLog(line)
            _liveSteps.value = list.toList()
        }
    }

    /**
     * Adds a step line for a web search, unless the step just before it says the same: a model call that is
     * retried runs its search again, and the log should not repeat the line.
     */
    private fun publishSearchStep(list: MutableList<StepLog>, line: String) {
        synchronized(list) {
            if (list.lastOrNull()?.text == line) return
        }
        publishStep(list, line)
    }

    /**
     * Keeps the screenshot of the step just published as a small thumbnail for the chat. Decoding happens off the
     * run thread; the newest [MAX_SHOTS] are kept and the rest dropped.
     */
    private fun addShot(jpeg: ByteArray, steps: MutableList<StepLog>) {
        val index = synchronized(steps) { steps.size - 1 }
        if (index < 0) return
        scope.launch {
            val thumb = try {
                withContext(Dispatchers.Default) { thumbOf(jpeg) }
            } catch (e: Exception) {
                null
            } ?: return@launch
            _liveShots.update { old ->
                val next = old + (index to thumb)
                if (next.size <= MAX_SHOTS) next else next - next.keys.min()
            }
        }
    }

    /** A step thumbnail: the screenshot sampled down to about [THUMB_WIDTH] px wide, without its pixels kept twice. */
    private fun thumbOf(jpeg: ByteArray): ImageBitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= THUMB_WIDTH) sample *= 2
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return null
        return bitmap.asImageBitmap()
    }

    /** Stores the run's user message; a conversation gone meanwhile is replaced by a new one, which the run follows. */
    private suspend fun storeUserMessage(conversationId: Long, text: String, attachments: List<Attachment>, thirdParty: Boolean): Long {
        val stored = ConversationStart.storeUserMessage(
            chats, conversationId, Attachment.title(text, attachments, TITLE_CHARS), text, attachments, thirdParty,
        )
        if (stored.movedToNew) {
            Log.w(TAG, "conversation gone; the run continues in a new one")
            _activeConversation.value = stored.conversationId
        }
        return stored.conversationId
    }

    /** One run's state, filled in by [runBody] and read by run()'s end; fields, not locals of the very large body. */
    private class RunState {
        @Volatile var cancelled = false
        /** Held so an urgent task given mid-run could go first; its end is a hand-off, not a Stop. */
        @Volatile var suspended = false
        @Volatile var conversation: Long? = null
        // The assistant reply stored when the run ends; null stores nothing.
        @Volatile var reply: String? = null
        val runSteps: MutableList<StepLog> = Collections.synchronizedList(ArrayList())
        // Cards shown during this run; they are stored with its reply, in order.
        val runCards: MutableList<CardSpec> = Collections.synchronizedList(ArrayList())
        val serviceLost = AtomicBoolean(false)
        // Web use of this run: searches made and cited sources (first title per URL).
        // Searches are counted by item id; the current turn's are dropped when its model call is retried.
        @Volatile var earlierSearches = 0
        val turnSearches = HashSet<String>()
        fun searchCount() = earlierSearches + turnSearches.size
        val sources = LinkedHashMap<String, SourceLink>()
        val modelCalls = AtomicInteger(0)
        @Volatile var deviceUsed = false
        // How the run ended, and whether the phone was used: they decide whether Daisy comes back (ReturnPolicy).
        @Volatile var outcome = RunOutcome.FAILED
        @Volatile var failureCode: String? = null
        @Volatile var stayInApp = false
        @Volatile var runJob: Job? = null
        @Volatile var watcher: Job? = null
        // The running-task notification, and the conversation's title for it and the result's.
        @Volatile var progress: Job? = null
        @Volatile var runTitle: String? = null
        // Memories the prompt matched (chips above the reply), memories saved, and a device task to keep as a tip.
        @Volatile var usedMemories: List<MemoryRef> = emptyList()
        val remembered: MutableList<MemoryRef> = Collections.synchronizedList(ArrayList())
        val forgotten: MutableList<ForgottenMemory> = Collections.synchronizedList(ArrayList())
        @Volatile var learned: AgentEvent.DeviceTaskDone? = null

        /** The user's message this run answers, kept for the post-run reflection. */
        @Volatile var request: String = ""
        /** Whether the assistant model (Jev) was on for this run. */
        @Volatile var jevOn: Boolean = false
        /** Steps that failed and how they were got past, kept for the post-run reflection. */
        @Volatile var learnings: RunLearnings? = null
        /** Where this run holds while the user has the phone (see PauseGate); null once the run is over. */
        @Volatile var pauseGate: PauseGate? = null
        // This run's executor: whether it read third-party text decides the conversation's flag.
        @Volatile var runExecutor: ToolExecutor? = null
        /** What the run did, for the reply of a run that ends without finish (see RunProgress). */
        @Volatile var runProgress: RunProgress? = null
        val flaggedThirdParty = AtomicBoolean(false)
        @Volatile var tipsOn = false
    }

    /** What a run leaves for [endRun]; kept out of run() itself, whose size already trips the verifier on device. */
    private class EndOfRun(
        val overlay: OverlaySession,
        val progress: Job?,
        val conversation: Long?,
        val reply: String?,
        val sources: LinkedHashMap<String, SourceLink>,
        val searches: Int,
        val usedMemories: List<MemoryRef>,
        val remembered: List<MemoryRef>,
        val forgotten: List<ForgottenMemory>,
        val runSteps: List<StepLog>,
        val runCards: List<CardSpec>,
        val thirdPartySeen: Boolean,
        val cancelled: Boolean,
        val source: Source,
        val learned: AgentEvent.DeviceTaskDone?,
        val tipsOn: Boolean,
        val modelCalls: Int,
        val deviceUsed: Boolean,
        val stayInApp: Boolean,
        val outcome: RunOutcome,
        val runTitle: String?,
        val routine: RoutineRun?,
        val serviceLost: Boolean,
        val failureCode: String?,
        val request: String,
        val failures: List<PostRunReflector.Failure>,
    )

    /** The end of a run: touches back, the reply stored, usage and tips recorded, and the user told. */
    private suspend fun endRun(e: EndOfRun, runJob: Job) {
        steering = null
        steps = null
        // Touches come back first, before any storage work.
        e.overlay.releaseTouches()
        endProgress(e.progress)
        // v0.0.90 (Mika's AppsAfterTask / SettleBehind): a task that used the background display leaves its apps in
        // order — kept ones move behind the main screen (Recents, at the page the task reached; the next task opening
        // the app brings it back), ones playing audio close, and the preview goes back to waiting.
        if (com.phoneuse.virtual.BackgroundDisplay.usedByRun.value &&
            com.phoneuse.virtual.BackgroundDisplay.route == com.phoneuse.virtual.BackgroundDisplay.Route.VIRTUAL_DISPLAY
        ) {
            guarded("background settle") { com.phoneuse.virtual.BackgroundDisplay.settleAfterTask() }
        }
        val id = e.conversation
        val answer = e.reply
        // Not on the "Stopped" reply of a Stop that came just after the failure.
        val usageLimit = !e.cancelled && e.failureCode == ModelException.PLAN_USAGE_LIMIT
        if (e.outcome == RunOutcome.FINISHED || e.outcome == RunOutcome.LOGIN_WALL) liftPlanPause()
        if (id != null && answer != null) {
            try {
                val cited = synchronized(e.sources) { e.sources.values.toList() }
                val extras = ReplyExtras(
                    e.searches, cited, usedMemories = e.usedMemories, remembered = e.remembered, forgotten = e.forgotten,
                    planUsageLimit = usageLimit,
                )
                // A run that read third-party text flags the conversation in the same write as its reply.
                chats.addMessage(
                    id, MessageRole.ASSISTANT, answer, e.runSteps, withSources(e.runCards, cited), extras,
                    thirdParty = e.thirdPartySeen,
                )
            } catch (x: Exception) {
                Log.e(TAG, "saving the reply failed", x)
            }
        }
        // Also when no reply was stored (or storing it failed): the next run must start tainted.
        if (id != null && e.thirdPartySeen) {
            try {
                chats.markThirdPartySeen(id)
            } catch (x: Exception) {
                Log.e(TAG, "saving the third-party flag failed", x)
            }
        }
        // Only in runs that keep tips (memory on); the task is finish's summary, never the message.
        e.learned?.let { tip ->
            val task = AppTips.task(tip.summary)
            if (e.tipsOn && answer != null && !e.cancelled && task != null && tip.actions.isNotEmpty()) {
                guarded("app tip") { tips.add(tip.packageName, task, AppTips.steps(tip.actions)) }
                // A successful, mechanical route becomes a fast path for the next task in this app.
                if (!tip.actions.any { it.contains("결제") || it.contains("구매") }) {
                    guarded("fast path") { fastPaths.remember(tip.packageName, tip.actions) }
                }
            }
        }
        // Jobs that are still in the air (v0.0.74): an order on its way, a mail waiting for an answer, a booking made.
        // The model's own track_thread is the main path; this picks up the clear ones it did not call it for.
        if (e.tipsOn && !e.cancelled && e.reply != null && !e.source.automatic) {
            guarded("thread reflection") {
                for (t in com.phoneuse.memory.ThreadReflector.reflect(e.request, e.reply, e.outcome == RunOutcome.FINISHED)) {
                    AppGraph.threads.add(t)
                }
            }
        }
        // What the run learned, kept for the next one: the task and how it ended, a rule the user stated, and the
        // pitfalls of this app (see PostRunReflector). Only for a run that worked on the phone, never for a routine.
        if (e.tipsOn && !e.cancelled && e.deviceUsed && !e.source.automatic && e.reply != null) {
            guarded("run reflection") {
                val pkg = e.learned?.packageName
                val label = pkg?.let { runCatching { com.phoneuse.agent.appLabelOf(context, it) }.getOrNull() }
                val out = PostRunReflector.reflect(
                    PostRunReflector.Input(
                        request = e.request,
                        summary = e.reply,
                        ok = e.outcome == RunOutcome.FINISHED,
                        packageName = pkg,
                        appLabel = label,
                        failures = e.failures,
                    ),
                )
                for (m in out.memories) {
                    try {
                        memories.add(m)
                    } catch (x: CancellationException) {
                        throw x
                    } catch (x: Exception) {
                        // A secret the reflector missed is refused here; the run goes on either way.
                        Log.w(TAG, "storing a run memory was refused", x)
                    }
                }
                for (c in out.cautions) tips.addCaution(c.packageName, c.task, c.steps)
            }
        }
        val calls = e.modelCalls
        if (calls > 0) {
            val kind = when {
                e.source.automatic -> RequestKind.ROUTINE
                e.deviceUsed -> RequestKind.DEVICE
                e.searches > 0 -> RequestKind.SEARCH
                else -> RequestKind.CHAT
            }
            guarded("usage log") { usage.record(kind, count = calls) }
        }
        rawStream = ""
        _streamingText.value = ""
        _liveSteps.value = emptyList()
        _liveShots.value = emptyMap()
        _liveSearches.value = 0
        // A run the user gave that operated another app brings Daisy back when it finished, whatever app it was in
        // (see ReturnPolicy — the model's stay_in_app no longer keeps the user there): a failure, a stop or a
        // sign-in wall leaves them on the app they were looking at, with the reply as a notification.
        val usedDevice = e.deviceUsed && !uiVisible.value
        val shouldReturn = ReturnPolicy.shouldReturn(
            e.source,
            usedDevice,
            e.stayInApp,
            e.outcome,
            enabled = runCatching { settings.returnToChat.first() }.getOrDefault(true),
            // Settings › 백그라운드 실행: work that ran off-screen does not take the screen when it ends.
            background = com.phoneuse.virtual.BackgroundDisplay.preferBackgroundFlow.value,
        )
        // Finish any open dictation before bringing another activity forward or reading the reply aloud.
        val last = e.overlay.release(if (e.cancelled || shouldReturn) 0 else RESULT_LINGER_MS, runJob)
        if (id != null && answer != null && !e.cancelled && !e.source.automatic) {
            guarded("read aloud") {
                // Microphone commands only show status. Manual read-aloud remains available in chat.
                if (e.source != Source.ASSIST && settings.readAloud.first() && !com.phoneuse.voice.CallSession.active) {
                    ReadAloud.speak(context, answer, settings.voiceLanguage.first().tag)
                }
            }
        }
        var returned = false
        if (id != null && shouldReturn) {
            val launchedAt = SystemClock.elapsedRealtime()
            guarded("return to chat") {
                // The run has finished here, so the chat may come forward even though the slot is still held.
                MainActivity.open(PhoneUseAccessibilityService.instance ?: context, id, force = true)
                returned = true
            }
            // Fallback for a launch the system blocked: the chat never resumed after it, so notify.
            if (returned) {
                val text = answer ?: ReturnPolicy.fallbackText(null)
                scope.launch {
                    var waited = 0L
                    for (check in ReturnPolicy.FALLBACK_CHECKS_MS) {
                        delay(check - waited)
                        waited = check
                        if (!ReturnPolicy.needsFallback(launchedAt, MainActivity.lastResumedAt)) return@launch
                    }
                    notifyResult(id, e.runTitle, text, usageLimit)
                }
            }
        }
        // The whole reply, not the overlay's last line: the notification shows its first line and expands.
        val summary = answer ?: last
        if (e.source.automatic) {
            // Routine results always come as a notification that opens the routine's conversation.
            if (summary != null) notifyRoutineResult(id, e.routine, summary, usageLimit)
            guarded("routine result") { e.routine?.onDone?.invoke(if (e.cancelled) null else answer) }
        } else if (summary != null && !returned && !uiVisible.value && !(e.cancelled && !e.serviceLost)) {
            // Not after the user's own Stop: they know, and a "Stopped" notification is noise.
            notifyResult(id, e.runTitle, summary, usageLimit)
        }
    }

    /** A run on the plan went through, so the limit isn't in the way: automatic requests may go again ([PlanPause]). */
    private suspend fun liftPlanPause() {
        guarded("plan pause") { if (settings.authMode.first() == AuthMode.CHATGPT) settings.setPlanPausedUntil(0) }
    }

    /** Results cards without their own sources show the reply's citations. */
    private fun withSources(cards: List<CardSpec>, cited: List<SourceLink>): List<CardSpec> {
        if (cited.isEmpty()) return cards
        return cards.map { if (it is ResultsCard && it.sources.isEmpty()) it.copy(sources = cited) else it }
    }

    /**
     * The one ChatGPT sign-in of the process: runs, suggestions, proactive checks and widget briefs all refresh
     * through it, so a rotated refresh token is never spent twice.
     */
    private val planAuth by lazy {
        com.phoneuse.auth.PlanAuth(com.phoneuse.auth.SettingsPlanStore(settings), com.phoneuse.auth.PlanTokenClient(http), usageLimitHit = {
            settings.setPlanPausedUntil(PlanPause.until(System.currentTimeMillis()))
        })
    }

    /** The provider and sign-in the settings choose, or null when it has nothing configured (signed out, no key). */
    internal suspend fun resolveBackend(): ModelBackend? = settings.chosenBackend(planAuth)

    /** Whether automatic requests stay off the server for now, after the plan's usage limit. */
    internal suspend fun planPaused(): Boolean =
        PlanPause.holds(settings.authMode.first() == AuthMode.CHATGPT, settings.planPausedUntil.first(), System.currentTimeMillis())

    /** [resolveBackend] for what nobody asked for just now (side-button suggestions, briefs, proactive checks): also null during [planPaused]. */
    internal suspend fun automaticBackend(): ModelBackend? = if (planPaused()) null else resolveBackend()

    /** Ends collection when the device is needed but the accessibility service is off. */
    /** The run's user-facing failure texts, in the app language at the start of the run. */
    private class RunMessages(
        val serviceLost: String = SERVICE_LOST,
        val noService: String = NO_SERVICE,
        val notSignedIn: String = NOT_SIGNED_IN,
        val cancelled: String = CANCELLED,
        val held: String = HELD,
        val error: String = ERROR,
    )

    private class NoServiceException : CancellationException("accessibility service not connected")

    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "cleanup step failed: $what", e)
        }
    }

    private fun toast(message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    private fun routineTitle(routine: RoutineRun?): String? = routine?.let { tr("Routine · ${it.title}", "루틴 · ${it.title}") }

    /** make_routine: place names from memories or a geocode; Play services decides whether places work at all. */
    private fun routineAccess(): RoutineAccess {
        val system = RoutineSystem.get(context)
        return RoutineAccess(
            places = AndroidPhone.geocoder(http),
            memories = memories,
            permissionFor = { system.missingPermission(it) },
            placesSupported = system.geofences.available(),
        )
    }

    /**
     * The running-task notification while the app is not in front: the latest progress line (the overlay's), the
     * step count and Stop. Throttled ([UpdateThrottle]): never for a quick answer, at most once per
     * [PROGRESS_EVERY_MS], and taken away while the app is in front; the run's end cancels it.
     */
    private fun watchProgress(conversationId: Long, title: String): Job = scope.launch {
        val throttle = UpdateThrottle(SystemClock.elapsedRealtime(), PROGRESS_FIRST_MS, PROGRESS_EVERY_MS)
        val startedAt = System.currentTimeMillis()
        val writing = _streamingText.map { it.isNotEmpty() }.distinctUntilChanged()
        combine(_liveSteps, writing, uiVisible) { steps, typing, visible ->
            if (visible) {
                null
            } else {
                val line = steps.lastOrNull()?.text ?: if (typing) tr("Writing the answer…", "답을 쓰는 중…") else tr("Thinking…", "생각하는 중…")
                ProgressLine(line, steps.size)
            }
        }.collectLatest { line ->
            try {
                if (line == null) {
                    Notifier.cancelProgress(context)
                    throttle.cleared()
                    return@collectLatest
                }
                val wait = throttle.waitFor(line, SystemClock.elapsedRealtime()) ?: return@collectLatest
                delay(wait)
                if (Notifier.progress(context, conversationId, title, line.text, line.steps, startedAt)) {
                    throttle.posted(line, SystemClock.elapsedRealtime())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "progress notification failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private data class ProgressLine(val text: String, val steps: Int)

    // Kept out of run(): that method is at the size where more code trips D8 (see RunMessages).

    /** Stops the running-task notification's updates, then takes it away. */
    private suspend fun endProgress(progress: Job?) {
        progress?.cancelAndJoin()
        guarded("progress notification") { Notifier.cancelProgress(context) }
    }

    private fun notifyResult(conversationId: Long?, title: String?, answer: String, usageLimit: Boolean) {
        guarded("notify") { Notifier.result(context, conversationId, title, answer, quietNow(), planUsageLimit = usageLimit) }
    }

    /** A routine's result has its own id per routine, so it never replaces an ordinary result (or another routine's). */
    private fun notifyRoutineResult(conversationId: Long?, routine: RoutineRun?, answer: String, usageLimit: Boolean) {
        guarded("notify") {
            Notifier.result(
                context, conversationId, routineTitle(routine), answer, quietNow(),
                Notifier.TAG_ROUTINE_RESULT, routine?.routineId?.toInt() ?: conversationId?.toInt() ?: 0,
                planUsageLimit = usageLimit,
            )
        }
    }

    private companion object {
        const val TAG = "PhoneUse"

        /** The reason a run holds [KeepAlive] (and gives it back when it ends). */
        const val KEEP_ALIVE_RUN = "run"
        const val PROGRESS_FIRST_MS = 2_500L
        const val PROGRESS_EVERY_MS = 1_000L
        const val RESULT_LINGER_MS = 2000L
        const val TITLE_CHARS = 30
        const val TIPS_PER_APP = 3

        /** How many earlier turns a call's plain answer is given (see [quickTurn]); each is cut to 300 characters. */
        const val CALL_TURNS = 6

        /** How many open threads a call hears about: two is what can be said before the answer. */
        const val CALL_THREADS = 2

        /** Step thumbnails kept for the chat (the newest); each is a small sampled bitmap. */
        const val MAX_SHOTS = 12

        /** How wide a step thumbnail is decoded (it is shown about 40dp wide). */
        const val THUMB_WIDTH = 200
        val SERVICE_LOST: String get() = tr("Accessibility service was turned off", "접근성 서비스가 꺼졌어요")
        val NO_SERVICE: String get() = tr("Please turn on the accessibility service", "접근성 서비스를 켜주세요")
        val NOT_SIGNED_IN: String get() = tr("Sign in or add an API key in Settings", "설정에서 로그인하거나 API 키를 넣어 주세요")
        val CANCELLED: String get() = tr("Stopped", "중단됨")
        /** A run put aside for the user's urgent task: not a failure, and not the end of the work. */
        val HELD: String get() = tr(
            "Held here while I do the urgent task you gave me — I'll pick this up again as soon as it's done.",
            "급한 작업을 먼저 하고 있을게요. 끝나면 이 일을 멈춘 데서부터 이어서 할게요.",
        )
        val ERROR: String get() = tr("Something went wrong", "오류가 발생했어요")
    }
}
