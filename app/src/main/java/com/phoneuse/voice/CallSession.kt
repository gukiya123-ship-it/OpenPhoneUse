package com.phoneuse.voice

import android.content.Context
import android.util.Log
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ChatCard
import com.phoneuse.app.ChatUserGate
import com.phoneuse.app.ReadAloud
import com.phoneuse.app.Source
import com.phoneuse.app.sttConfigNow
import com.phoneuse.app.voiceLanguageNow
import com.phoneuse.chat.MessageRole
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** What a call is doing right now, for the call screen and the floating button. */
enum class CallPhase {
    /** No call; nothing is listening or speaking. */
    IDLE,

    /** Opening the microphone and the voice. */
    STARTING,

    /** Hearing the room; a sentence ends by itself and goes to be recognised. */
    LISTENING,

    /** The words are with the assistant, waiting for its reply. */
    THINKING,

    /** The reply is being read aloud (the user can talk over it). */
    SPEAKING,

    /** The call could not start or had to end; [CallState.error] says why. */
    ERROR,
}

data class CallState(
    val phase: CallPhase = CallPhase.IDLE,
    /** The last thing the user said, as recognised. */
    val heard: String = "",
    /** The sentence being read aloud (plain text). */
    val reply: String = "",
    /** The microphone's level, 0..1, for the orb. */
    val level: Float = 0f,
    /** True while the user has the microphone off (the call keeps hearing the assistant's replies). */
    val muted: Boolean = false,
    /** "Supertonic 3" or the phone's own voice, once something has been said. */
    val tts: String = "",
    /** True while the answer comes out of the speaker rather than the earpiece (the default for a call). */
    val speaker: Boolean = true,
    /** True while this call runs over the Gemini Live API (the model's own voice, a half-second turn). */
    val live: Boolean = false,
    /**
     * Something about how the call is running that the user should see: today, that the real-time line could not be
     * opened and the app's own voice took over (v0.0.58). Null on an ordinary call.
     */
    val note: String? = null,
    val error: String? = null,
    /** v0.0.91: the real-time engine this call runs on (COMPAT = APIMaster hybrid, OPENAI, GEMINI); null before it is picked. */
    val engine: LiveEngine? = null,
    /** v0.0.91: the engine's name for the call screen ("APIMaster 하이브리드", "OpenAI Realtime · gpt-realtime-2.1-mini" …). */
    val engineLabel: String = "",
) {
    val active: Boolean get() = phase != CallPhase.IDLE && phase != CallPhase.ERROR
}

/**
 * The real-time call: Daisy listens continuously, sends each finished sentence to the same agent the chat uses, and
 * reads the reply aloud with Supertonic 3 — while listening, so the user can talk over it and be heard at once.
 *
 * The reply is read sentence by sentence as it is written (see [CallStream]): the first sentence starts playing a
 * second or so after the user stops talking, and the next ones follow in order while the rest is still being made, so
 * the call never sits in silence behind a "thinking" line. A barge-in stops the queue in the same frame, and what was
 * already read is not read again when the run finishes.
 *
 * A call is one process-wide session ([state]), started by [begin] (the [CallService] keeps the microphone and the
 * process while the app is not in front, so the assistant can work in another app mid-call) and ended by [stop].
 *
 * Speech recognition goes straight to the server model with no [VoicePolish] pass: in a call a second of cleanup is
 * a second of silence, and the sentence is only an instruction, not text the user will keep.
 *
 * A sentence that only wants an answer — small talk, a question about what was said, the time — does not go near the
 * agent's instruction set: [CallRoute] tells it from an instruction that works the phone, and a plain turn takes the
 * light path ([AgentRunner.speak]: a kilobyte of prompt, a few turns, no tools, low effort) so the first word is heard
 * about a second after the user stops. Anything that opens an app, changes a setting, sends something or needs facts
 * read now goes to the agent exactly as before.
 */
object CallSession {
    private val _state = MutableStateFlow(CallState())
    val state: StateFlow<CallState> = _state.asStateFlow()

    private var scope: CoroutineScope? = null
    private var job: Job? = null

    /** True from [begin] until the call ends. */
    @Volatile
    var active: Boolean = false
        private set

    /** True while the user has muted the microphone. */
    @Volatile
    private var muted = false

    /** The microphone and the voice of the running call, so [toggleMute] and [stop] reach them from any thread. */
    @Volatile
    private var ear: CallEar? = null

    @Volatile
    private var voice: CallVoice? = null

    /** The live call on whichever real-time engine was chosen (Gemini Live or OpenAI Realtime, v0.0.80). */
    @Volatile
    private var liveCall: LiveVoiceCall? = null

    internal fun owns(call: LiveVoiceCall) = active && liveCall === call

    /** True while the wake word service was put down for this call, so it is picked up again when the call ends. */
    @Volatile
    private var wakeWordPaused = false

    /**
     * Why the last Live attempt failed, as the server said it: shown on screen when every key failed and the call
     * carries on in the app's own voice (v0.0.58, see [run]).
     */
    @Volatile
    private var liveFailure: String? = null

    /** The turn being answered, for the one log line that says where its seconds went (see [TurnClock]). */
    @Volatile
    private var turn = TurnClock(0)

    /** The application context, for putting the wake word back from [release] on any thread. */
    @Volatile
    private var appContext: Context? = null

    /** When the running call started, for the one line of call history the menu shows. */
    @Volatile
    private var startedAt: Long = 0L

    /**
     * True once the user has talked over the reply being read: the sentences still queued are dropped, not spoken
     * after the sentence they interrupted. Set by the microphone's barge-in, reset when a new reply starts.
     */
    @Volatile
    private var interrupted = false

    /** v0.0.91: the APIMaster hybrid engine's ears while a COMPAT call is live (continuous on-device speech recognition). */
    @Volatile
    private var hybridEars: VoiceRecognizer? = null

    /** The language tag the hybrid ears listen in, so unmuting reopens them in the same one. */
    @Volatile
    private var hybridLanguage: String = "ko-KR"

    /** The finished sentences the hybrid ears heard, answered one at a time (the same shape as the server-STT loop). */
    @Volatile
    private var hybridUtterances: Channel<String>? = null

    /** v0.0.91: set while the call is handed from one engine to another, so [release] keeps the call active. */
    @Volatile
    private var switchTarget: LiveBackend? = null

    /** Starts a call: the microphone opens, the model downloads in the background, and the loop begins. */
    fun begin(context: Context) {
        if (active) return
        val app = context.applicationContext
        appContext = app
        switchTarget = null
        // The wake word runs its own recognizer on the microphone. Left running beside the call's, the two fight
        // for the device and one of them hears nothing, so it is put down for the call and picked up at its end.
        wakeWordPaused = HotwordService.instance != null
        if (wakeWordPaused) HotwordService.stop(app)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        active = true
        muted = false
        liveFailure = null
        startedAt = System.currentTimeMillis()
        _state.value = CallState(phase = CallPhase.STARTING)
        SupertonicVoices.sync(app)
        launchRun(app, s)
    }

    /** Runs one call job: [run] with the error and release rules, on the call's own scope. */
    private fun launchRun(app: Context, s: CoroutineScope) {
        job = s.launch {
            try {
                run(app, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName)
            } finally {
                if (scope === s) release()
            }
        }
    }

    /**
     * v0.0.91: hands the live call from one engine to another without ending it (the three engine chips on the call
     * screen). The choice is saved for the next call too; the call stays active (STARTING) while the old engine lets
     * go of its microphone and socket and the new one opens.
     */
    fun switchEngine(engine: LiveEngine) {
        if (JoyrideSession.active && engine == LiveEngine.COMPAT) return
        if (!active) return
        val s = scope ?: return
        val app = appContext ?: return
        val target = CallEngines.backendOf(engine)
        switchTarget = target
        val prev = job
        job = null
        prev?.cancel()
        s.launch {
            runCatching { prev?.join() }
            if (!active) {
                switchTarget = null
                return@launch
            }
            runCatching { AppGraph.settings.setLiveBackend(target) }
            switchTarget = null
            _state.value = CallState(phase = CallPhase.STARTING, engine = engine)
            launchRun(app, s)
        }
    }

    /** Mutes or unmutes the microphone; muting also cuts a reply that is being read. */
    fun toggleMute() {
        if (!active) return
        muted = !muted
        if (muted && !JoyrideSession.active) {
            voice?.stop()
            ear?.playing = false
            liveCall?.stopSpeaking()
        }
        liveCall?.setMuted(muted)
        // v0.0.91: the hybrid engine's ears close on mute and open again on unmute (the voice keeps speaking).
        hybridEars?.let { vr ->
            scope?.launch(Dispatchers.Main.immediate) {
                runCatching { if (muted) vr.cancel() else vr.start(hybridLanguage) }
            }
        }
        _state.update { it.copy(muted = muted) }
    }

    /**
     * Routes the call's sound between the speaker and the earpiece; the reply playing now follows at once.
     */
    fun toggleSpeaker() {
        if (!active) return
        val on = !_state.value.speaker
        ear?.setSpeaker(on)
        _state.update { it.copy(speaker = on) }
    }

    /** Stops the reply being spoken (the bar's 정지 button); the call keeps listening. */
    fun stopSpeaking() {
        interrupted = true
        voice?.stop()
        ear?.playing = false
        liveCall?.stopSpeaking()
        if (active) _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
    }

    /**
     * v0.0.91: a sentence typed on the call screen ("글로 지시하기"), handled exactly as if it had been said: the
     * hybrid engine's next sentence, or the live model's user turn for the two WebSocket engines.
     */
    fun sendText(text: String) {
        val said = text.trim()
        if (said.isEmpty() || !active) return
        _state.update { it.copy(heard = said) }
        val ch = hybridUtterances
        if (ch != null) {
            ch.trySend(said)
            return
        }
        liveCall?.sendTyped(said)
    }

    /** Ends the call now: the microphone closes, the sound stops, nothing else is sent. */
    fun stop() {
        // The history keeps calls that actually ran; a call that never started is not written.
        if (active && startedAt > 0) {
            val seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            val entry = CallEntry(startedAt, seconds.coerceAtLeast(0), _state.value.live)
            appContext?.let { ctx -> runCatching { CallLog.add(ctx, entry) } }
            startedAt = 0L
        }
        val scope = scope
        switchTarget = null
        job?.cancel()
        job = null
        scope?.cancel()
        this.scope = null
        runCatching { com.phoneuse.service.CallProjection.reset() }
        release()
        _state.value = CallState(phase = CallPhase.IDLE)
    }

    private fun release() {
        // v0.0.91: a switch between engines keeps the call up — only the old engine lets go of its pieces.
        if (switchTarget != null) {
            liveCall?.close()
            liveCall = null
            voice?.release()
            voice = null
            ear?.stop()
            ear = null
            return
        }
        active = false
        liveCall?.close()
        liveCall = null
        voice?.release()
        voice = null
        ear?.stop()
        ear = null
        resumeWakeWord()
    }

    /**
     * Puts the wake word back after a call, a moment later so the stopping service has released the microphone
     * first. [HotwordService.arm] reads the setting, so a wake word turned off during the call stays off.
     */
    private fun resumeWakeWord() {
        if (!wakeWordPaused) return
        wakeWordPaused = false
        val app = appContext ?: return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(700)
            HotwordService.arm(app)
        }
    }

    private suspend fun run(context: Context, scope: CoroutineScope) {
        // v0.0.91: the call runs on one of SkyLive's three real-time engines — the APIMaster hybrid first (no extra
        // key: Daisy's own agent answers and the voice speaks sentence by sentence), OpenAI Realtime, then Gemini
        // Live — whichever the user chose when its key is there (CallEngines.resolve). No engine: the app's own voice.
        val liveKey = runCatching { com.phoneuse.app.AppGraph.settings.liveApiKey.first() }.getOrDefault("")
        val backend = runCatching { com.phoneuse.app.AppGraph.settings.liveBackend.first() }.getOrDefault(LiveBackend.AUTO)
        val openAiKey = openAiKeyNow()
        val keys = CallKeys(compat = JoyrideSession.window == null, openAiRealtime = openAiKey.isNotBlank(), gemini = liveKey.isNotBlank())
        val engine = CallEngines.resolve(backend, keys)
        // v0.0.91: a confirmation card raised by a background run is read to the user through whichever live line is
        // up (the hybrid announces its own cards in awaitReply), so "응 / 취소" can decide it hands-free; and a working
        // task's new steps are briefed aloud on the live WebSocket engines.
        watchCards(scope)
        watchProgress(scope)
        if (engine != null) {
            if (!hasMic(context)) {
                fail(tr("Allow the microphone to take a call", "통화하려면 마이크를 허용해 주세요"))
                return
            }
            // The chosen engine first, then the other engines that have a key, in CallEngines.ORDER; only when none
            // of them can carry the call does it fall back to the app's own voice (the bar says why, v0.0.58).
            val order = listOf(engine) + CallEngines.ORDER.filter { it != engine && CallEngines.has(it, keys) }
            for (e in order) {
                if (!currentCoroutineContext().isActive) return
                val ran = when (e) {
                    LiveEngine.COMPAT -> runCompatCall(context, scope)
                    LiveEngine.OPENAI -> {
                        // v0.0.81: a live call brings the screen up by itself — on Android 14+ window capture is
                        // already flicker-free, otherwise the screen-share consent goes up once for the 1 fps mirror.
                        runCatching { com.phoneuse.service.CallProjection.maybeStart(context) }
                        runOpenAiLive(openAiKey)
                    }
                    LiveEngine.GEMINI -> {
                        runCatching { com.phoneuse.service.CallProjection.maybeStart(context) }
                        runLive(liveKey)
                    }
                }
                if (ran) return
                if (switchTarget != null) return
            }
            // No real-time line could open. The call carries on in the app's own voice — a call that dies because the
            // real-time route failed is worse than one that says so — but the switch is not silent: the bar shows why.
            _state.update { it.copy(live = false, phase = CallPhase.STARTING, engine = null, engineLabel = "", note = liveFallbackNote()) }
        }
        if (JoyrideSession.window != null) {
            fail(liveFailure ?: "라이브에는 OpenAI Realtime 또는 Gemini Live 키가 필요해요. 설정에서 확인해 주세요.")
            return
        }
        // v0.0.81, the owner: "화면보고 말하면 음성인식해서 알아서 내 말대로 인식되게". No real-time key (or the
        // socket failed on every key): Android's own SpeechRecognizer is the ears, and every sentence goes straight
        // to the current chat model (CheaperInference / OpenLux / GPT Plus) while the real-time screen stream keeps
        // it looking at the phone. The server-STT call below stays as the fallback when the device has no recognizer.
        if (hasMic(context)) {
            runCatching { com.phoneuse.service.CallProjection.maybeStart(context) }
            if (runDeviceVoice(context, scope)) return
        }
        val stt = runCatching { AppGraph.sttConfigNow() }.getOrNull()
        if (stt == null || !stt.usable) {
            fail(tr("A call needs Settings › AI speech recognition with a key", "통화하려면 설정 › AI 음성 인식에 키가 있어야 해요"))
            return
        }
        if (!hasMic(context)) {
            fail(tr("Allow the microphone to take a call", "통화하려면 마이크를 허용해 주세요"))
            return
        }
        val language = speechLanguageTag(AppGraph.voiceLanguageNow(), Locale.getDefault())
        val client = CheaperSttClient(AppGraph.http)
        // v0.0.95: the natural Gemini TTS voice (Settings › 화면과 음성 › 데이지 목소리) speaks the reply, with
        // the same rotating Gemini keys the live engines use; an empty key list keeps the old Supertonic/phone voice.
        val daisyVoice = runCatching { AppGraph.settings.daisyVoice.first() }.getOrDefault(DaisyVoicePlan.DEFAULT)
        val geminiKeys = runCatching { AppGraph.settings.liveKeys.first() }.getOrDefault(emptyList())
        val callVoice = CallVoice(context, daisyVoice, geminiKeys).also { voice = it }
        // The neural voice is built from the cached files right away; the download (first call only) carries on in
        // the background, and the phone's own voice speaks until the engine is ready.
        if (SupertonicModel.complete(context)) {
            withContext(Dispatchers.Default) { callVoice.prepare() }
        }
        SupertonicVoices.ensure(context, AppGraph.http, scope)
        scope.launch {
            SupertonicVoices.model.collect { model ->
                if (model is VoiceModel.Ready && active && !callVoice.neural) {
                    withContext(Dispatchers.Default) { callVoice.prepare() }
                }
            }
        }
        val utterances = Channel<ByteArray>(Channel.UNLIMITED)
        val mic = CallEar(
            context = context,
            onLevel = { level -> _state.update { it.copy(level = level) } },
            onSpeechStart = {
                if (_state.value.phase != CallPhase.THINKING) {
                    _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
                }
            },
            onBargeIn = {
                // The user talks over the reply: the sound stops in the same frame, the sentences still queued for this
                // reply are dropped, and this sentence is heard.
                interrupted = true
                callVoice.stop()
                // Nothing of the reply is left in the track, so the microphone judges the user's voice at speech level
                // again instead of at the louder bar of talking over the assistant.
                ear?.playing = false
                _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
            },
            onUtterance = { wav -> utterances.trySend(wav) },
        )
        ear = mic
        if (!mic.start()) {
            fail(tr("The microphone is held by another app. Close it and start again.", "다른 앱이 마이크를 쓰고 있어요. 그 앱을 닫고 다시 시작해 주세요."))
            return
        }
        _state.update { it.copy(phase = CallPhase.LISTENING) }
        try {
            while (currentCoroutineContext().isActive) {
                val wav = utterances.receive()
                if (muted) continue
                val heardAt = System.nanoTime()
                val outcome = client.transcribe(stt, language, wav)
                val sttMs = (System.nanoTime() - heardAt) / 1_000_000
                // The same label cleanup dictation does: a recognizer that returns "Speaker 1: ..." must not put
                // that label into the instruction the agent reads.
                val said = VoicePolish.stripSpeakerLabels(
                    (outcome as? SttOutcome.Text)?.text?.trim().orEmpty(),
                )
                if (said.isBlank()) continue
                // One turn's clock, logged when the turn ends: where the seconds between the user's last word and the
                // answer's last word went (see [TurnClock]).
                val clock = TurnClock(sttMs).also { turn = it }
                try {
                    _state.update { it.copy(heard = said, reply = "", phase = CallPhase.THINKING) }
                    clock.askedAt = System.nanoTime()
                    val card = AppGraph.runner.chatGate.card.value
                    if (card != null) {
                        // The reply before this answer, so what follows the card is a new message and not the old reply.
                        val awaiting = AppGraph.runner.activeConversation.value
                        val before = lastReplyId(awaiting)
                        answer(card, said, callVoice)
                        if (awaiting != null) awaitReply(awaiting, callVoice, before)
                        continue
                    }
                    val conversation = conversationNow()
                    val after = lastReplyId(conversation)
                    // A plain question or remark goes the short way (see CallRoute): the call prompt and a few turns,
                    // instead of the agent's instruction set and tools, so the first word arrives in about a second.
                    // Everything that needs the phone, an app or current facts takes the agent as before.
                    val route = CallRoute.way(
                        said,
                        busy = AppGraph.runner.running.value,
                        waitingOnCard = AppGraph.runner.chatGate.card.value != null,
                    )
                    if (route == CallRoute.Way.TALK && AppGraph.runner.speak(conversation, said)) {
                        // A sentence that belongs to a conversation already has its id, so the reply is read without
                        // waiting for one: only a brand-new conversation needs the ids below.
                        val quick: Long? = conversation ?: startedConversation()
                        if (quick != null) awaitReply(quick, callVoice, if (quick == conversation) after else 0L, language)
                        continue
                    }
                    if (!AppGraph.runner.sendOrSteer(conversation, said, Source.APP)) {
                        say(callVoice, tr("I could not take that. Say it again.", "잘 못 들었어요. 다시 말해 주세요."), language)
                        continue
                    }
                    // A new conversation gets its id a moment after the run starts; wait for it rather than skip the reply.
                    val started: Long? = conversation ?: startedConversation()
                    if (started != null) awaitReply(started, callVoice, if (started == conversation) after else 0L, language)
                } finally {
                    clock.log()
                }
            }
        } finally {
            utterances.close()
            mic.stop()
            if (ear === mic) ear = null
        }
    }

    /** The OpenAI API key a live call can use (the chat's own OpenAI API key, empty when none is saved). */
    private suspend fun openAiKeyNow(): String =
        runCatching {
            AppGraph.settings.providerKey(com.phoneuse.app.AuthMode.API_KEY).first()
        }.getOrDefault("").trim()

    /**
     * A call over OpenAI Realtime (v0.0.80): the same call shape as [runLive], with the key list rotated the same way
     * (an account limit moves to the next key; only every key failing falls back to the app's own voice).
     */
    private suspend fun runOpenAiLive(rawKeys: String): Boolean {
        val keys = LiveKeys.parse(rawKeys)
        if (keys.isEmpty()) return false
        liveFailure = null
        for ((index, key) in keys.withIndex()) {
            if (!currentCoroutineContext().isActive) return false
            when (runOpenAiOnce(key)) {
                LiveAttempt.ENDED -> return true
                LiveAttempt.QUOTA -> {
                    if (index == keys.lastIndex) return false
                    _state.update { it.copy(live = true, phase = CallPhase.STARTING, error = null) }
                }
                LiveAttempt.FAILED -> {
                    if (index == keys.lastIndex) return false
                }
            }
            delay(300)
        }
        return false
    }

    /** One OpenAI Realtime key, start to end: whether the socket came up, why it failed, and how the call ended. */
    private suspend fun runOpenAiOnce(key: String): LiveAttempt {
        val context = appContext ?: return LiveAttempt.FAILED
        // v0.0.91 (SkyLive's default): gpt-realtime-2.1-mini unless the user chose the full gpt-realtime-2.1.
        val model = runCatching { AppGraph.settings.liveRealtimeModel.first() }.getOrDefault(OpenAiRealtimeProtocol.DEFAULT_MODEL)
        _state.value = CallState(
            phase = CallPhase.STARTING,
            live = true,
            muted = muted,
            engine = LiveEngine.OPENAI,
            engineLabel = "OpenAI Realtime · $model",
        )
        val up = CompletableDeferred<Boolean>()
        val ended = CompletableDeferred<Unit>()
        val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val instructions = callInstructions()
        com.phoneuse.app.HttpPrewarm.warm(com.phoneuse.app.AppGraph.http, "https://api.openai.com/")
        val call = OpenAiRealtimeCall(
            context = context,
            apiKey = key,
            model = OpenAiRealtimeProtocol.modelOf(model),
            voice = runCatching { AppGraph.settings.liveVoice.first() }.getOrDefault(LiveVoices.DEFAULT),
            instructions = instructions,
            onPhase = { phase ->
                _state.update { it.copy(phase = phase) }
                if (phase == CallPhase.LISTENING) up.complete(true)
            },
            onHeard = { words -> onLiveHeard(words) },
            onSpoken = { words -> _state.update { it.copy(reply = words) } },
            onLevel = { level -> _state.update { it.copy(level = level) } },
            onError = { message ->
                lastError.set(message)
                if (!up.isCompleted) up.complete(false) else { fail(message); ended.complete(Unit) }
            },
            onToolTask = { instruction -> runPhoneTask(instruction) },
            onTurn = { heard, spoken -> rememberTurn(heard, spoken) },
        )
        if (!currentCoroutineContext().isActive) {
            call.close()
            return LiveAttempt.ENDED
        }
        liveCall = call
        call.startWithMic(muted)
        val ready = withTimeoutOrNull(LIVE_READY_MS) { up.await() } ?: false
        if (!ready) {
            liveFailure = lastError.get()
                ?: tr("No answer from the real-time line in ${LIVE_READY_MS / 1000}s", "${LIVE_READY_MS / 1000}초 안에 실시간 연결이 열리지 않았어요")
            call.close()
            if (liveCall === call) liveCall = null
            _state.update { it.copy(live = false, phase = CallPhase.STARTING, error = null) }
            return if (LiveKeys.quota(lastError.get())) LiveAttempt.QUOTA else LiveAttempt.FAILED
        }
        liveFailure = null
        seedHistory(call)
        try {
            ended.await()
        } finally {
            call.close()
            if (liveCall === call) liveCall = null
        }
        return if (lastError.get() != null && LiveKeys.quota(lastError.get())) LiveAttempt.QUOTA else LiveAttempt.ENDED
    }

    /**
     * A call over the Gemini Live API: one WebSocket, the microphone up and the model's own voice down. The bar shows
     * the recognised words straight from the stream; a sentence that asks for something on the phone is handed to the
     * agent and the call stays open, so the user hears Daisy say it is doing it while the app works.
     *
     * [rawKeys] is everything the settings field holds: one key, or several. A key that is out of quota (or cannot open
     * the socket at all) passes the call to the next one, so a free key's limit does not end the real-time voice while
     * another key is left. Only when every key has been tried does the call fall back to the app's own voice.
     *
     * True when the Live call was up and is over (the user ended it, or it dropped after it had been working). False
     * when no key could bring the socket up — and the caller carries on with the app's own voice instead of leaving a
     * dead line (v0.0.52).
     */
    private suspend fun runLive(rawKeys: String): Boolean {
        val keys = LiveKeys.parse(rawKeys)
        if (keys.isEmpty()) return false
        liveFailure = null
        for ((index, key) in keys.withIndex()) {
            if (!currentCoroutineContext().isActive) return false
            when (val attempt = runLiveOnce(key)) {
                LiveAttempt.ENDED -> return true
                LiveAttempt.QUOTA -> {
                    // The next key picks the call up; the error stays off screen, because the call has not failed.
                    if (index == keys.lastIndex) return false
                    _state.update { it.copy(live = true, phase = CallPhase.STARTING, error = null) }
                }
                LiveAttempt.FAILED -> {
                    if (index == keys.lastIndex) return false
                }
            }
            delay(300)
        }
        return false
    }

    /** What one key's Live attempt came to, for [runLive]'s rotation. */
    private enum class LiveAttempt { ENDED, QUOTA, FAILED }

    /** One key's socket, start to end: whether it came up, why it failed, and how the call ended. */
    private suspend fun runLiveOnce(key: String): LiveAttempt {
        val context = appContext ?: return LiveAttempt.FAILED
        val model = GeminiLiveCall.DEFAULT_MODEL
        _state.value = CallState(
            phase = CallPhase.STARTING,
            live = true,
            muted = muted,
            engine = LiveEngine.GEMINI,
            engineLabel = "Gemini Live · $model",
        )
        // Set by the first LISTENING (the server's setupComplete) or by an error before it.
        val up = CompletableDeferred<Boolean>()
        // Set when the Live call ends after it was working (a dropped socket): the loop below has to stop so the
        // microphone and the audio track are released, even though `fail` already put the error on screen.
        val ended = CompletableDeferred<Unit>()
        // The server's own words for the failure, so a quota error can be told from a refused key.
        val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
        // v0.0.77: the live session gets the slim call instruction (owner, core rules, matching memories, own
        // rules — a few KB instead of the chat's 27 KB prompt), so the first spoken token comes back at once. The
        // full tools and detailed rules are the chat's own run behind run_phone_task (AgentRunner), unchanged.
        val instructions = callInstructions()
        com.phoneuse.app.HttpPrewarm.warm(com.phoneuse.app.AppGraph.http, "https://generativelanguage.googleapis.com/")
        val call = GeminiLiveCall(
            context = context,
            apiKey = key,
            model = GeminiLiveCall.DEFAULT_MODEL,
            voice = runCatching { AppGraph.settings.liveVoice.first() }.getOrDefault(LiveVoices.DEFAULT),
            instructions = instructions,
            onPhase = { phase ->
                _state.update { it.copy(phase = phase) }
                if (phase == CallPhase.LISTENING) up.complete(true)
            },
            onHeard = { words -> onLiveHeard(words) },
            onSpoken = { words -> _state.update { it.copy(reply = words) } },
            onLevel = { level -> _state.update { it.copy(level = level) } },
            onError = { message ->
                lastError.set(message)
                if (!up.isCompleted) up.complete(false) else { fail(message); ended.complete(Unit) }
            },
            onToolTask = { instruction -> runPhoneTask(instruction) },
            // A turn the live voice answered alone is still a turn of this conversation: it is written into the chat,
            // so the next run (and the memories it reads) know what was said on the call.
            onTurn = { heard, spoken -> rememberTurn(heard, spoken) },
        )
        if (!currentCoroutineContext().isActive) {
            call.close()
            return LiveAttempt.ENDED
        }
        liveCall = call
        call.startWithMic(muted)
        val ready = withTimeoutOrNull(LIVE_READY_MS) { up.await() } ?: false
        if (!ready) {
            // Kept for the screen: when every key has failed, the call says on the bar why it is on the slow voice.
            liveFailure = lastError.get()
                ?: tr("No answer from the real-time line in ${LIVE_READY_MS / 1000}s", "${LIVE_READY_MS / 1000}초 안에 실시간 연결이 열리지 않았어요")
            call.close()
            if (liveCall === call) liveCall = null
            // Back to the app's own voice: the call is not over, only this way of running it is.
            _state.update { it.copy(live = false, phase = CallPhase.STARTING, error = null) }
            return if (LiveKeys.quota(lastError.get())) LiveAttempt.QUOTA else LiveAttempt.FAILED
        }
        // The line is up: nothing failed, whatever an earlier key said.
        liveFailure = null
        // The chat this call continues goes up the socket before the first sentence, so "그거 어떻게 됐어" on a call
        // knows what "그거" is (v0.0.76).
        seedHistory(call)
        try {
            // Until the user ends the call (the job is cancelled) or the socket drops after it was up.
            ended.await()
        } finally {
            call.close()
            if (liveCall === call) liveCall = null
        }
        // A call that was up and then hit a quota error may continue on the next key; any other ending is the end.
        return if (lastError.get() != null && LiveKeys.quota(lastError.get())) LiveAttempt.QUOTA else LiveAttempt.ENDED
    }

    // ---- v0.0.91: the APIMaster hybrid engine (SkyLive's default) -------------------------------------------

    /**
     * A call on the APIMaster hybrid engine (v0.0.91, SkyLive's default): continuous speech recognition hears the
     * user; every finished sentence goes to Daisy's own agent loop ([AppGraph.runner]) — which works the phone in the
     * background virtual display, BACKGROUND-ONLY — and the reply is read aloud sentence by sentence the moment each
     * sentence is written ([awaitReply] → [CallVoice], Supertonic 3). The user can talk over the reply (barge-in
     * stops the voice at once and the sentence is heard as the next turn); a pending confirmation card is answered by
     * voice ([VoiceConfirm]); while a task works its steps are briefed aloud at most every [CallProgress.MIN_GAP_MS].
     *
     * True when the engine carried the call (it runs until the call ends or the engine is switched). False when this
     * device has no recognizer to listen with, so the caller falls through to the next engine / the server-STT call.
     */
    private suspend fun runCompatCall(context: Context, scope: CoroutineScope): Boolean {
        val language = speechLanguageTag(AppGraph.voiceLanguageNow(), Locale.getDefault())
        // v0.0.95: the natural Gemini TTS voice (Settings › 화면과 음성 › 데이지 목소리) speaks sentence by sentence;
        // the same rotating Gemini keys the live engines use, and Supertonic 3 / the phone voice stay the fallback.
        val daisyVoice = runCatching { AppGraph.settings.daisyVoice.first() }.getOrDefault(DaisyVoicePlan.DEFAULT)
        val geminiKeys = runCatching { AppGraph.settings.liveKeys.first() }.getOrDefault(emptyList())
        val callVoice = CallVoice(context, daisyVoice, geminiKeys).also { voice = it }
        if (SupertonicModel.complete(context)) {
            withContext(Dispatchers.Default) { callVoice.prepare() }
        }
        SupertonicVoices.ensure(context, AppGraph.http, scope)
        scope.launch {
            SupertonicVoices.model.collect { model ->
                if (model is VoiceModel.Ready && active && !callVoice.neural) {
                    withContext(Dispatchers.Default) { callVoice.prepare() }
                }
            }
        }
        val vr = withContext(Dispatchers.Main.immediate) {
            VoiceRecognizer(
                context = context.applicationContext,
                onText = {},
                onPartial = {},
                onInterrupted = {},
                onAudioActivity = {},
            )
        }
        val engine = withContext(Dispatchers.Main.immediate) { vr.engine }
        if (engine == VoiceEngine.Dialog) {
            withContext(Dispatchers.Main.immediate) { runCatching { vr.destroy() } }
            if (voice === callVoice) voice = null
            return false
        }
        hybridLanguage = language
        hybridEars = vr
        val utterances = Channel<String>(Channel.UNLIMITED).also { hybridUtterances = it }
        _state.update {
            it.copy(
                phase = CallPhase.LISTENING,
                live = true,
                engine = LiveEngine.COMPAT,
                engineLabel = tr("APIMaster hybrid", "APIMaster 하이브리드"),
                // The voice line on the call screen names the voice from the first second ("Gemini 자연 음성 · Kore").
                tts = callVoice.label.ifBlank { it.tts },
                note = tr(
                    "Listening → Daisy's agent works the phone in the background → speaks sentence by sentence",
                    "듣는 중 → 데이지가 백그라운드 가상화면에서 처리 → 문장 단위로 바로 말해요",
                ),
            )
        }
        val briefer = StepBriefer()
        val handled = scope.launch {
            for (said in utterances) {
                runCatching { handleHybridUtterance(said, callVoice, language, briefer) }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "hybrid turn failed", it) }
            }
        }
        val ears = scope.launch {
            var previous = ""
            vr.state.collect { vs ->
                val shown = if (vs.partial.isNotBlank()) vs.partial else vs.committed
                if (shown.isNotBlank() && _state.value.phase != CallPhase.THINKING) {
                    _state.update { it.copy(heard = shown) }
                }
                // Barge-in: the user talks over the reply → the voice stops the same moment, and the sentence that
                // follows in `committed` is heard as the next turn.
                if (_state.value.phase == CallPhase.SPEAKING && vs.partial.isNotBlank() &&
                    !HybridVoice.looksLikeEcho(vs.partial, _state.value.reply)
                ) {
                    interrupted = true
                    callVoice.stop()
                    if (active) _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
                }
                if (vs.committed != previous) {
                    val fresh = DeviceVoice.newSegment(previous, vs.committed).trim()
                    previous = vs.committed
                    if (fresh.isNotEmpty() && !muted) utterances.trySend(VoicePolish.stripSpeakerLabels(fresh))
                }
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) { vr.start(language) }
            kotlinx.coroutines.awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                ears.cancel()
                utterances.close()
                handled.cancel()
                if (hybridEars === vr) hybridEars = null
                if (hybridUtterances === utterances) hybridUtterances = null
                runCatching { vr.cancel() }
                runCatching { vr.destroy() }
            }
        }
        return true
    }

    /** One finished sentence heard by the hybrid engine: a card answer, a steer, or a new turn of the agent. */
    private suspend fun handleHybridUtterance(said: String, callVoice: CallVoice, language: String, briefer: StepBriefer) {
        val text = said.trim()
        if (text.isEmpty() || !active || muted) return
        if (DeviceVoice.isStop(text) && AppGraph.runner.chatGate.card.value == null && !AppGraph.runner.running.value) {
            stop()
            return
        }
        if (HybridVoice.looksLikeEcho(text, _state.value.reply)) return
        _state.update { it.copy(heard = text, reply = "", phase = CallPhase.THINKING) }
        interrupted = false
        val clock = TurnClock(0L).also { turn = it }
        clock.askedAt = System.nanoTime()
        try {
            val card = AppGraph.runner.chatGate.card.value
            if (card != null) {
                // Hands-free approval: "응 / 진행해" approves the confirmation, "취소 / 멈춰" refuses or stops it.
                val awaiting = AppGraph.runner.activeConversation.value
                val before = lastReplyId(awaiting)
                if (card is ChatCard.Confirm && VoiceConfirm.resolve(text) != ApprovalReply.UNKNOWN) {
                    say(callVoice, VoiceApproval.outcomeLine(VoiceApproval.parse(text)), language)
                } else {
                    answer(card, text, callVoice)
                }
                if (awaiting != null && AppGraph.runner.running.value) awaitReply(awaiting, callVoice, before, language, briefer)
                return
            }
            val conversation = conversationNow()
            val after = lastReplyId(conversation)
            val route = CallRoute.way(text, busy = AppGraph.runner.running.value, waitingOnCard = false)
            if (route == CallRoute.Way.TALK && AppGraph.runner.speak(conversation, text)) {
                // A sentence that belongs to a conversation already: the reply is read without waiting for an id.
                val quick: Long? = conversation ?: startedConversation()
                if (quick != null) awaitReply(quick, callVoice, if (quick == conversation) after else 0L, language, briefer)
                return
            }
            if (!AppGraph.runner.sendOrSteer(conversation, text, Source.APP)) {
                say(callVoice, tr("I could not take that. Say it again.", "잘 못 들었어요. 다시 말해 주세요."), language)
                return
            }
            // The task runs on the background virtual display (AgentRunner, BACKGROUND-ONLY) — the user's screen is
            // not touched — and the reply is read sentence by sentence as it is written.
            val started: Long? = conversation ?: startedConversation()
            if (started != null) awaitReply(started, callVoice, if (started == conversation) after else 0L, language, briefer)
        } finally {
            clock.log()
        }
    }

    /** Turns the agent's new step lines into short spoken progress phrases at most once every [CallProgress.MIN_GAP_MS]. */
    private class StepBriefer {
        private var seen = 0
        private var lastAt = 0L
        private var spoken = 0

        fun next(): String? {
            val steps = AppGraph.runner.liveSteps.value
            if (steps.size < seen) {
                seen = 0
                lastAt = 0L
                spoken = 0
            }
            if (steps.size == seen) return null
            val latest = steps.last().text
            seen = steps.size
            val now = android.os.SystemClock.uptimeMillis()
            if (!CallProgress.due(now, lastAt, spoken)) return null
            val line = CallProgress.brief(latest) ?: return null
            lastAt = now
            spoken++
            return line
        }
    }

    /**
     * v0.0.91: the words recognised on a live WebSocket call (OpenAI Realtime / Gemini Live). Besides the caption, a
     * pending confirmation card is decided by what was said — "응 / 진행해" approves, "취소 / 멈춰" refuses or stops —
     * the same hands-free approval the hybrid engine has.
     */
    private fun onLiveHeard(words: String) {
        _state.update {
            if (JoyrideSession.active && it.phase == CallPhase.LISTENING) {
                it.copy(heard = words, phase = CallPhase.THINKING)
            } else it.copy(heard = words)
        }
        if (VoiceConfirm.pending() != null) VoiceConfirm.resolve(words)
    }

    /**
     * v0.0.91: while a live WebSocket call is up, a confirmation card a background run asks for is read to the user
     * through the live voice (the hybrid engine announces its own cards in [awaitReply]).
     */
    private fun watchCards(scope: CoroutineScope) {
        scope.launch {
            AppGraph.runner.chatGate.card.collect { card ->
                val live = liveCall ?: return@collect
                if (card !is ChatCard.Confirm) return@collect
                runCatching {
                    live.tell(
                        tr(
                            "[Confirmation needed] A phone task is waiting for the user's approval. Ask the user aloud: ",
                            "[확인 필요] 폰 작업이 사용자 승인을 기다려. 사용자에게 이렇게 물어봐: ",
                        ) + VoiceApproval.question(card.summary),
                    )
                }
            }
        }
    }

    /**
     * v0.0.91: progress briefings for the two WebSocket engines — while a task works, the agent's new step lines are
     * handed to the live model at most once every [CallProgress.MIN_GAP_MS], so it says in its own voice what is
     * happening (the hybrid engine speaks them straight through [awaitReply]).
     */
    private fun watchProgress(scope: CoroutineScope) {
        scope.launch {
            var seen = 0
            var lastAt = 0L
            var spoken = 0
            while (isActive) {
                delay(PROGRESS_POLL_MS)
                val live = liveCall ?: continue
                val steps = AppGraph.runner.liveSteps.value
                if (steps.size < seen) {
                    seen = 0
                    lastAt = 0L
                    spoken = 0
                }
                if (steps.size == seen) continue
                val latest = steps.last().text
                seen = steps.size
                if (muted || _state.value.phase != CallPhase.LISTENING) continue
                val now = android.os.SystemClock.uptimeMillis()
                if (!CallProgress.due(now, lastAt, spoken)) continue
                val line = CallProgress.brief(latest) ?: continue
                lastAt = now
                spoken++
                runCatching {
                    live.tell(
                        tr(
                            "[Progress] The phone task is working now — say this to the user in one short spoken sentence: ",
                            "[진행 상황] 폰 작업이 지금 이걸 하고 있어. 사용자에게 한 문장으로 짧게 말해줘: ",
                        ) + line,
                    )
                }
            }
        }
    }

    /**
     * What the live call is told for the whole call (v0.0.77, slim): the core conversation rules, the owner's
     * profile and style, the clock, and this conversation's matching memories and open jobs ([CallBrain]).
     *
     * A few kilobytes, not the chat's ~27 KB instruction set: the heavy prefix was paid before the first spoken
     * token of every call. Everything that needs the chat's full tools and rules runs behind run_phone_task on the
     * chat's own AgentRunner, which still builds the complete prompt.
     */
    private suspend fun callInstructions(): String {
        val settings = AppGraph.settings
        return try {
            val personalization = settings.personalization.first()
            val memoryOn = settings.memoryEnabled.first()
            val customRules = settings.customRules.first()
            // The memories that match the last thing said in this conversation, and the jobs still open: the same
            // blocks a chat message is given (they are trimmed to fit CallBrain.MAX_BYTES).
            val last = conversationNow()?.let { id ->
                runCatching {
                    AppGraph.chats.messages(id).first().lastOrNull { it.role == MessageRole.USER }?.text
                }.getOrNull()
            }.orEmpty()
            val chosen = if (memoryOn && last.isNotBlank()) {
                runCatching { com.phoneuse.memory.MemoryRanker.top(last, AppGraph.memories.candidates(last, 200)) }
                    .getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val threads = runCatching { AppGraph.threads.open() }.getOrDefault(emptyList())
            val note = listOfNotNull(
                com.phoneuse.agent.AgentPrompt.threadNote(threads, memoryOn),
                com.phoneuse.agent.AgentPrompt.memoryNote(chosen, memoryOn),
            ).joinToString("\n\n").ifBlank { null }
            // v0.0.91: the background virtual display is on (preferBackground && Shizuku ready) → the live model hands
            // every phone instruction to run_phone_task, the VirtualDisplay-only agent loop; the user's screen is
            // never touched. Off: the old single-session fast tools on the screen in front.
            val rules = CallBrain.instructions(personalization, note, customRules, backgroundFirst = backgroundFirstNow())
            if (JoyrideSession.active) {
                rules + "\nLive sharing: use direct screen tools on the visible phone. Do not delegate to background tasks."
            } else rules
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A call must still open when a setting or the memory store cannot be read: the plain slim rules.
            Log.w(TAG, "call instructions fell back to the plain set", e)
            CallBrain.instructions()
        }
    }

    /** v0.0.91: the background virtual display is the phone's working screen (preferBackground && Shizuku ready). */
    private fun backgroundFirstNow(): Boolean {
        if (JoyrideSession.active) return false
        val ctx = appContext ?: return false
        return runCatching {
            com.phoneuse.virtual.BackgroundDisplay.preferBackground(ctx) && com.phoneuse.virtual.ShizukuLink.isReady()
        }.getOrDefault(false)
    }

    /** The turns this conversation already had, sent up the call's socket once it is open. */
    private suspend fun seedHistory(call: LiveVoiceCall) {
        val id = conversationNow() ?: return
        val turns = runCatching {
            AppGraph.chats.messages(id).first()
                .filter { it.text.isNotBlank() }
                .takeLast(CALL_HISTORY_TURNS)
                .map { (it.role == MessageRole.USER) to it.text }
        }.getOrDefault(emptyList())
        if (turns.isNotEmpty()) call.seed(turns)
    }

    /**
     * A turn the call answered by itself, written into the chat (v0.0.76): the user's words as a message and what
     * Daisy said as the reply, in the conversation the call is in — the one the chat shows, or a new one made for
     * this call, which every later turn of the same call keeps using.
     */
    private fun rememberTurn(heard: String, spoken: String) {
        val said = heard.trim()
        if (said.isEmpty()) return
        val s = scope ?: return
        s.launch {
            try {
                val id = conversationNow() ?: callConversation ?: runCatching {
                    AppGraph.chats.createConversation(com.phoneuse.chat.Attachment.title(said, emptyList(), 30))
                }.getOrNull()?.also { callConversation = it } ?: return@launch
                AppGraph.chats.addMessage(id, MessageRole.USER, said)
                spoken.trim().takeIf { it.isNotEmpty() }?.let { reply ->
                    AppGraph.chats.addMessage(id, MessageRole.ASSISTANT, reply)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "storing a call turn failed", e)
            }
        }
    }

    /**
     * The on-device voice line (v0.0.81): Android's SpeechRecognizer listens continuously (forced on-device, never
     * the server STT), and each finished sentence is handed to the current chat model at once
     * ([onDeviceUtterance]) while the real-time screen stream (TaskScreenStream) keeps a fresh frame in hand. The
     * call stays up (HUD shows listening / thinking / the streaming reply) until the user ends it or says stop.
     * Returns false when the device has no in-app recognizer, so the server-STT call can take over.
     */
    private suspend fun runDeviceVoice(context: Context, scope: CoroutineScope): Boolean {
        val language = speechLanguageTag(AppGraph.voiceLanguageNow(), Locale.getDefault())
        val vr = withContext(Dispatchers.Main.immediate) {
            VoiceRecognizer(
                context = context.applicationContext,
                onText = {},
                onPartial = {},
                onInterrupted = {},
                onAudioActivity = {},
                // Always the phone's own recognizer: the words never go to a server transcription endpoint.
                stt = { SttConfig(enabled = false, key = "") },
            )
        }
        val engine = withContext(Dispatchers.Main.immediate) { vr.engine }
        if (engine == VoiceEngine.Dialog) {
            withContext(Dispatchers.Main.immediate) { vr.destroy() }
            return false
        }
        _state.update {
            it.copy(
                live = false,
                phase = CallPhase.LISTENING,
                note = tr(
                    "On-device voice · the chat model watches the screen live",
                    "온디바이스 음성 인식 · 채팅 모델이 화면을 실시간으로 봐요",
                ),
            )
        }
        val watcher = scope.launch {
            withContext(Dispatchers.Main.immediate) {
                launch {
                    var previous = ""
                    vr.state.collect { vs ->
                        if (vs.committed != previous) {
                            val fresh = DeviceVoice.newSegment(previous, vs.committed)
                            previous = vs.committed
                            if (fresh.isNotEmpty()) onDeviceUtterance(fresh)
                        }
                        val shown = if (vs.partial.isNotBlank()) vs.partial else vs.committed
                        if (shown.isNotBlank() && _state.value.phase != CallPhase.THINKING) {
                            _state.update { it.copy(heard = shown) }
                        }
                    }
                }
                launch {
                    AppGraph.runner.streamingText.collect { text ->
                        if (text.isNotBlank()) {
                            _state.update { it.copy(reply = text.takeLast(200), phase = CallPhase.SPEAKING) }
                        }
                    }
                }
                launch {
                    AppGraph.runner.running.collect { running ->
                        if (running) {
                            _state.update { it.copy(phase = CallPhase.THINKING) }
                        } else if (_state.value.phase == CallPhase.THINKING) {
                            _state.update { it.copy(phase = CallPhase.LISTENING) }
                        }
                    }
                }
            }
        }
        try {
            withContext(Dispatchers.Main.immediate) { vr.start(language) }
            kotlinx.coroutines.awaitCancellation()
        } finally {
            watcher.cancel()
            withContext(Dispatchers.Main.immediate) {
                runCatching { vr.cancel() }
                runCatching { vr.destroy() }
            }
        }
        return true
    }

    /** One sentence heard on the on-device voice line: a stop word ends the line, anything else drives the model. */
    private suspend fun onDeviceUtterance(words: String) {
        if (DeviceVoice.isStop(words)) {
            stop()
            return
        }
        _state.update { it.copy(heard = words, reply = "", phase = CallPhase.THINKING) }
        val conversation = conversationNow()
        val sent = runCatching { AppGraph.runner.sendOrSteer(conversation, words, Source.APP) }.getOrDefault(false)
        if (!sent) {
            _state.update { it.copy(phase = CallPhase.LISTENING) }
        }
    }

    /**
     * A task the live model asked the phone to do (`run_phone_task`): it goes to the same agent the chat uses, in the
     * conversation the call is in, and the call's tool call is answered at once (v0.0.77).
     *
     * The live tool is NON_BLOCKING, and its response used to be held back for up to twenty seconds while the task
     * worked — a function response the session sat waiting on, which is where a call that was working a task was cut
     * off. Now the model hears "started in the background" straight away, says one short line to the user, and goes
     * on listening; the real result is handed back into the same call when the run lands ([followTask]).
     */
    private suspend fun runPhoneTask(instruction: String): String {
        val text = instruction.trim()
        if (text.isEmpty()) return tr("There was nothing to do.", "할 일이 비어 있었어요.")
        val conversation = conversationNow()
        _state.update { it.copy(heard = text) }
        val sent = runCatching { AppGraph.runner.sendOrSteer(conversation, text, Source.APP) }.getOrDefault(false)
        if (!sent) return tr("The phone is busy with another task.", "폰이 다른 작업 중이라 지금은 할 수 없어요.")
        followTask(conversation)
        return tr(
            "Started in the background. Tell the user in one short spoken line what you are doing now, then keep " +
                "listening; the result will arrive as the next message.",
            "백그라운드에서 시작했어요. 지금 하겠다고 한 문장으로 짧게 말하고 계속 들어 주세요. 결과는 이어서 알려 줄게요.",
        )
    }

    /**
     * Follows a phone task the live model started, without holding the call: when the run lands, its reply goes back
     * into the same call as one message, so the model says in its own voice how it went (v0.0.58, never-blocking
     * since v0.0.77). Watches for at most [LATE_RESULT_WAIT_MS]; a call that ended, or a run with nothing to say,
     * drops it.
     */
    private fun followTask(conversation: Long?) {
        val s = scope ?: return
        s.launch {
            // The run may not have flipped `running` yet at this instant; give it a moment to appear.
            var waited = 0L
            while (waited < START_GRACE_MS && isActive && !AppGraph.runner.running.value) {
                delay(LATE_RESULT_POLL_MS / 4)
                waited += LATE_RESULT_POLL_MS / 4
            }
            val deadline = System.currentTimeMillis() + LATE_RESULT_WAIT_MS
            while (System.currentTimeMillis() < deadline && isActive) {
                if (!active || liveCall == null) return@launch
                if (!AppGraph.runner.running.value) break
                delay(LATE_RESULT_POLL_MS)
            }
            if (!active || liveCall == null) return@launch
            // The reply is stored a moment after the run ends.
            delay(250)
            val id = conversation ?: AppGraph.runner.activeConversation.value
            val answer = id?.let { cid ->
                runCatching {
                    AppGraph.chats.messages(cid).first().lastOrNull { it.role == MessageRole.ASSISTANT }?.text
                }.getOrNull()
            }.orEmpty().trim()
            if (answer.isBlank()) return@launch
            val line = tr(
                "[Phone task result] The task you started in this call has finished. Tell the user in one or two short " +
                    "spoken sentences how it went: ",
                "[폰 작업 결과] 아까 시킨 폰 작업이 방금 끝났어요. 아래 결과를 사용자에게 한두 문장으로 말해 주세요: ",
            ) + answer.take(400)
            liveCall?.tell(line)
        }
    }

    /**
     * What the bar says when no Live key could open the real-time line and the app's own voice took the call: the
     * reason the server gave, cut short so it fits under the orb (v0.0.58).
     */
    private fun liveFallbackNote(): String {
        val reason = liveFailure?.trim()?.takeIf { it.isNotEmpty() }?.take(80)
        return tr(
            "The real-time line did not open, so this call runs on the app's own voice" + (reason?.let { " ($it)" } ?: "") + ".",
            "실시간 연결이 안 돼서 앱 음성으로 통화하고 있어요" + (reason?.let { " · $it" } ?: "") + ".",
        )
    }

    /** The conversation a spoken instruction belongs to: the run's own, else the chat the user is looking at. */
    private fun conversationNow(): Long? =
        AppGraph.runner.activeConversation.value ?: AppGraph.shownConversation

    /**
     * The id of a conversation that was just started: it is set a moment after the run begins, so this waits for it
     * (a reply is read from it, and skipping it would leave the call silent). Polled at [CONVERSATION_POLL_MS], not at
     * a tenth of a second: the wait is at the front of every new conversation's first reply.
     */
    private suspend fun startedConversation(): Long? {
        var id = AppGraph.runner.activeConversation.value
        var waited = 0L
        while (id == null && waited < CONVERSATION_WAIT_MS && currentCoroutineContext().isActive) {
            delay(CONVERSATION_POLL_MS)
            waited += CONVERSATION_POLL_MS
            id = AppGraph.runner.activeConversation.value
        }
        return id
    }

    /** The newest assistant message of [conversation] when the sentence is sent, so the reply can be told apart. */
    private suspend fun lastReplyId(conversation: Long?): Long {
        if (conversation == null) return 0L
        return runCatching {
            AppGraph.chats.messages(conversation).first().lastOrNull { it.role == MessageRole.ASSISTANT }?.id
        }.getOrNull() ?: 0L
    }

    /**
     * Reads the run's reply as it is written, and returns when there is nothing left to say: a question card (read at
     * once, then the run waits for the answer — see [answer]), the run ending, or the user talking over it.
     *
     * Sentences go through one speaker coroutine, one after another in the order they were written, while this loop
     * keeps reading the stream for the next one. A piece is written straight behind the one before it, so the sound
     * never breaks between sentences; only the last of the reply waits to be heard (see [CallVoice.drain]). A run that
     * ends without having streamed anything (a stop, a failure, a reply made of tool steps) falls back to the stored
     * message; when something was streamed, only the part that never arrived — the tail without its full stop, or the
     * rest after the last sentence heard — is said, so nothing is read twice.
     */
    private suspend fun awaitReply(
        conversation: Long,
        callVoice: CallVoice,
        afterId: Long = 0L,
        language: String? = null,
        /** v0.0.91: the hybrid engine's progress briefer — while the task works, a new step line may be queued as one
         * short spoken phrase (null on the other engines, which brief through their live model instead). */
        progress: StepBriefer? = null,
    ) {
        interrupted = false
        var spokenCard = 0L
        // How much of the streamed text has been handed to the speaker; a shorter text than this means the run started
        // a new model turn, whose text is spoken from its own beginning.
        var consumed = 0
        // The last text this reply actually carried: the run clears its stream as it ends, so the text is remembered
        // here for the final "what was not read yet" comparison.
        var lastText = ""
        coroutineScope {
            val queue = Channel<String>(Channel.UNLIMITED)
            val speaker = launch {
                try {
                    for (piece in queue) {
                        // A barge-in and a muted microphone both end the reply where it stands.
                        if (interrupted || muted) break
                        say(callVoice, piece, language, flushAtEnd = false)
                    }
                } finally {
                    // Whatever was written is still playing: let it be heard before the microphone listens again. A
                    // cancelled speaker (a card took over, the call ended) drops it instead.
                    if (!interrupted && !muted && isActive) finishVoice(callVoice)
                }
            }
            try {
                while (currentCoroutineContext().isActive && !interrupted && !muted) {
                    // v0.0.91: progress briefing — the agent's new step line, at most once every CallProgress.MIN_GAP_MS,
                    // goes through the same speaker queue so it never talks over the reply.
                    if (progress != null) progress.next()?.let { line -> queue.trySend(line) }
                    val card = AppGraph.runner.chatGate.card.value
                    if (card != null && card.belongsTo(conversation) && card.id != spokenCard) {
                        spokenCard = card.id
                        queue.close()
                        speaker.cancelAndJoin()
                        say(callVoice, cardSpeech(card), language)
                        return@coroutineScope
                    }
                    val running = AppGraph.runner.running.value
                    val text = AppGraph.runner.streamingText.value
                    if (text.isNotEmpty()) {
                        lastText = text
                    } else if (running) {
                        // A new model turn (or the same one starting over) writes from the beginning.
                        lastText = ""
                    }
                    if (text.length < consumed) {
                        // A new model turn writes from the start: the position of the old text means nothing here.
                        consumed = 0
                    }
                    if (text.length > consumed) {
                        // The opening piece may leave at a comma or a space as soon as enough has arrived, so the first
                        // words are heard while the first sentence is still being written.
                        val (pieces, next) = CallStream.take(text, consumed, first = consumed == 0)
                        for (piece in pieces) queue.trySend(piece)
                        consumed = next
                    }
                    if (!running && AppGraph.runner.chatGate.card.value == null) {
                        // The run is over. What is left of the stream (a last sentence without its mark, or a piece held
                        // back for being too short) is said now; then only the rest of the saved reply, which the stream
                        // may never have carried (a finish summary written without text, or a run that only used tools).
                        if (!interrupted) {
                            val rest = CallStream.tail(lastText, consumed)
                            if (rest.isNotBlank()) queue.trySend(rest)
                        }
                        queue.close()
                        speaker.join()
                        if (!interrupted) {
                            val answer = runCatching {
                                AppGraph.chats.messages(conversation).first().lastOrNull {
                                    it.role == MessageRole.ASSISTANT && it.id > afterId
                                }
                            }.getOrNull()
                            if (answer != null && answer.text.isNotBlank()) {
                                say(callVoice, unread(answer.text, lastText), language)
                            }
                        }
                        return@coroutineScope
                    }
                    delay(STREAM_POLL_MS)
                }
            } finally {
                queue.close()
                speaker.cancel()
            }
        }
    }

    /**
     * The part of a saved reply that was never spoken: the whole of it when nothing was streamed and the difference
     * when the stream ended early; nothing when the stream already said all of it or said it inside other words.
     */
    private fun unread(answer: String, streamed: String): String {
        val said = streamed.trim()
        if (said.isEmpty()) return answer
        val text = answer.trim()
        if (text == said) return ""
        // The stream is the beginning of the saved reply: only what came after it is owed to the user.
        val at = text.indexOf(said)
        if (at >= 0) return text.substring(at + said.length)
        // The saved reply was already part of what streamed: it was heard.
        if (said.contains(text)) return ""
        // A different text from what streamed (an aside before a finish summary): that reply itself is still unread.
        return text
    }

    /** Reads [markdown] aloud, keeping the state in step with the sound so the screen and barge-in agree. */
    private suspend fun say(
        callVoice: CallVoice,
        markdown: String,
        language: String? = null,
        flushAtEnd: Boolean = true,
    ) {
        val plain = spoken(ReadAloud.plain(markdown))
        if (plain.isBlank()) return
        ear?.playing = true
        _state.update { it.copy(phase = CallPhase.SPEAKING, reply = plain) }
        val clock = turn
        // The first sound of the reply: what the user waited through (see [TurnClock]).
        if (clock.firstSoundAt == 0L) clock.firstSoundAt = System.nanoTime()
        val began = System.nanoTime()
        val label = try {
            runCatching { callVoice.speak(plain, language ?: "ko", flushAtEnd) }.getOrNull()
        } finally {
            clock.ttsMs += (System.nanoTime() - began) / 1_000_000
            // A piece of a streamed reply leaves the microphone in "the assistant is speaking" mode until the last of
            // the reply has been played ([finishVoice]): the echo of a sentence still in the buffer is not the user.
            if (flushAtEnd) ear?.playing = false
        }
        _state.update {
            it.copy(
                phase = if (active) CallPhase.LISTENING else it.phase,
                tts = label ?: it.tts,
            )
        }
    }

    /**
     * The last piece of a reply: the sound already written is played out while the microphone stays off, so the call
     * does not hear its own tail and mistake it for the user.
     */
    private fun finishVoice(callVoice: CallVoice) {
        ear?.playing = true
        try {
            callVoice.drain()
        } finally {
            ear?.playing = false
        }
    }

    /** A spoken instruction that answers the card the run is waiting on. */
    private suspend fun answer(card: ChatCard, said: String, callVoice: CallVoice) {
        val gate = AppGraph.runner.chatGate
        when (card) {
            is ChatCard.Ask -> gate.answer(card.id, pickOption(card.options, said))
            is ChatCard.Confirm -> {
                // v0.0.91: the same hands-free words as SkyLive's voice loop — "응 / 진행해 / 승인" approve and
                // "아니 / 취소 / 멈춰" refuse (멈춰 also stops the task).
                val reply = VoiceApproval.parse(said)
                when (VoiceApproval.gateAnswer(reply)) {
                    ChatUserGate.CONFIRM_YES -> {
                        gate.answer(card.id, ChatUserGate.CONFIRM_YES)
                        say(callVoice, VoiceApproval.outcomeLine(reply))
                    }
                    ChatUserGate.CONFIRM_NO -> {
                        gate.answer(card.id, ChatUserGate.CONFIRM_NO)
                        if (reply == ApprovalReply.STOP) runCatching { AppGraph.runner.stop() }
                        say(callVoice, VoiceApproval.outcomeLine(reply))
                    }
                    else -> {
                        // Neither yes nor no: ask once more, and leave the card waiting.
                        say(callVoice, VoiceApproval.question(card.summary))
                    }
                }
            }
            is ChatCard.HandOff -> gate.answer(card.id, ChatUserGate.HAND_OFF_DONE)
        }
    }

    /** What a question card sounds like: the question, the options, and how to answer. */
    private fun cardSpeech(card: ChatCard): String = when (card) {
        is ChatCard.Ask -> buildString {
            append(card.question)
            if (card.options.isNotEmpty()) {
                append(' ')
                card.options.forEachIndexed { index, option -> append("${index + 1}번 $option. ") }
            }
            append(tr("Answer by voice.", "말로 답해 주세요."))
        }
        is ChatCard.Confirm -> VoiceApproval.question(card.summary)
        is ChatCard.HandOff -> card.reason
    }

    /**
     * The reply as it should sound: Markdown marks gone, and cut at a sentence end when it is longer than a call
     * wants to listen to (the rest stays on the screen).
     */
    private fun spoken(plain: String): String {
        val text = plain.trim()
        if (text.length <= SPOKEN_MAX) return text
        val window = text.substring(0, SPOKEN_MAX)
        val cut = window.lastIndexOfAny(charArrayOf('.', '!', '?', '。', '?', '!', '\n'))
        val head = if (cut > SPOKEN_MAX / 2) window.substring(0, cut + 1) else window
        return head.trimEnd() + " " + tr("The rest is on the screen.", "나머지는 화면에서 볼 수 있어요.")
    }

    private fun pickOption(options: List<String>, said: String): String {
        if (options.isEmpty()) return said
        val trimmed = said.trim()
        // "1", "1번", "첫 번째", "하나" — the number a listener would say for an option.
        val index = NUMBER_WORDS.indexOfFirst { word -> trimmed == word || trimmed.contains("${word}번") }
        if (index in options.indices) return options[index]
        options.firstOrNull { option -> option.isNotBlank() && (trimmed.contains(option) || option.contains(trimmed)) }?.let { return it }
        return said
    }

    private fun hasMic(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun fail(message: String) {
        _state.update { it.copy(phase = CallPhase.ERROR, error = message) }
        active = false
    }

    /** How often the streamed text is read for the next sentence: short, so a sentence is spoken as it completes. */
    private const val TAG = "CallSession"

    private const val STREAM_POLL_MS = 20L

    /** How often a brand-new conversation's id is looked for: at the front of its first reply, so not a tenth second. */
    private const val CONVERSATION_POLL_MS = 20L

    /** How long the Live socket has to come up (a refused key or model fails at once; a slow network gets this long). */
    private const val LIVE_READY_MS = 12_000L

    /** How long a spoken instruction waits for a brand-new conversation's id before giving up on its reply. */
    private const val CONVERSATION_WAIT_MS = 2_500L

    /** A reply longer than this is read to its first sentence end; a call is not an audiobook. */
    private const val SPOKEN_MAX = 700

    /** How long a started phone task is still followed, so its result reaches the call (v0.0.58). */
    private const val LATE_RESULT_WAIT_MS = 5 * 60_000L

    /** How long the run is given to show as running before it is taken to have ended already. */
    private const val START_GRACE_MS = 1_500L

    /** How often that late result looks for the run to land: a fifth of a second is not worth more. */
    private const val LATE_RESULT_POLL_MS = 200L

    /** How many turns of the conversation a call is given at its start, and how much of each (v0.0.76). */
    private const val CALL_HISTORY_TURNS = 8

    /** The conversation a call made for itself, when the chat was showing none: every turn of the call stays in it. */
    @Volatile
    private var callConversation: Long? = null

    private val NUMBER_WORDS = listOf("1", "2", "3", "4", "5")

    /**
     * One turn's timings, for the log line that shows where the seconds between the user's last word and the answer
     * went: [sttMs] the recogniser's own time, ttft the wait from the sentence going to the assistant to the first
     * sound of the reply, and [ttsMs] the time the voice spent making and playing it. Read with `adb logcat -s
     * CallPerf` after a test call: the largest number is the part to work on.
     */
    private class TurnClock(val sttMs: Long) {
        @Volatile var askedAt = 0L
        @Volatile var firstSoundAt = 0L
        @Volatile var ttsMs = 0L

        fun log() {
            val ttft = if (firstSoundAt == 0L || askedAt == 0L) 0L else (firstSoundAt - askedAt) / 1_000_000
            Log.i("CallPerf", "stt=${sttMs}ms ttft=${ttft}ms tts=${ttsMs}ms")
        }
    }

    /** v0.0.91: how often the live WebSocket engines look for a new step line to brief aloud. */
    private const val PROGRESS_POLL_MS = 400L
}
