package com.phoneuse.voice
import com.phoneuse.overlay.JoyOverlay

import android.content.Context
import android.util.Log
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ChatCard
import com.phoneuse.app.ChatUserGate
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
import kotlinx.coroutines.channels.Channel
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

/** A process-wide microphone session. Commands use the normal agent gates and feedback stays visual. */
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
            ear?.stop()
            ear = null
            return
        }
        active = false
        liveCall?.close()
        liveCall = null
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
                val clock = TurnClock(sttMs)
                try {
                    _state.update { it.copy(heard = said, reply = "", phase = CallPhase.THINKING) }
                    clock.askedAt = System.nanoTime()
                    val card = AppGraph.runner.chatGate.card.value
                    if (card != null) {
                        // The reply before this answer, so what follows the card is a new message and not the old reply.
                        val awaiting = AppGraph.runner.activeConversation.value
                        answer(card, said)
                        if (awaiting != null) awaitReply(awaiting)
                        continue
                    }
                    val conversation = conversationNow()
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
                        if (quick != null) awaitReply(quick)
                        continue
                    }
                    if (!AppGraph.runner.sendOrSteer(conversation, said, Source.APP)) {
                        JoyOverlay.announce(tr("I could not take that. Say it again.", "잘 못 들었어요. 다시 말해 주세요."))
                        continue
                    }
                    // A new conversation gets its id a moment after the run starts; wait for it rather than skip the reply.
                    val started: Long? = conversation ?: startedConversation()
                    if (started != null) awaitReply(started)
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
            onLevel = { level -> _state.update { it.copy(level = level) } },
            onError = { message ->
                JoyOverlay.announce(message)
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
            onLevel = { level -> _state.update { it.copy(level = level) } },
            onError = { message ->
                JoyOverlay.announce(message)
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
     * Hybrid commands use the background agent. Only final recognition can resolve a confirmation.
     *
     * True when the engine carried the call (it runs until the call ends or the engine is switched). False when this
     * device has no recognizer to listen with, so the caller falls through to the next engine / the server-STT call.
     */
    private suspend fun runCompatCall(context: Context, scope: CoroutineScope): Boolean {
        val language = speechLanguageTag(AppGraph.voiceLanguageNow(), Locale.getDefault())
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
                note = tr(
                    "Listening · background control",
                    "듣는 중 · 백그라운드 화면 조작",
                ),
            )
        }
        val partial = PartialPreparation(scope) { candidate ->
            if (!muted && !AppGraph.runner.running.value && AppGraph.runner.chatGate.card.value == null) {
                preparedRoute = candidate to CallRoute.way(candidate)
                com.phoneuse.app.HttpPrewarm.warm(AppGraph.http)
            }
        }
        preparedRoute = null
        val handled = scope.launch {
            for (said in utterances) {
                runCatching { handleHybridUtterance(said) }
                    .onFailure { if (it !is CancellationException) Log.w(TAG, "hybrid turn failed", it) }
            }
        }
        val ears = scope.launch {
            var previous = ""
            vr.state.collect { vs ->
                partial.update(vs.partial)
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
                    if (active) _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
                }
                if (vs.committed != previous) {
                    val fresh = DeviceVoice.newSegment(previous, vs.committed).trim()
                    partial.update("")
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
                partial.update("")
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
    @Volatile private var preparedRoute: Pair<String, CallRoute.Way>? = null
    private suspend fun handleHybridUtterance(said: String) {
        val text = said.trim()
        if (text.isEmpty() || !active || muted) return
        if (DeviceVoice.isStop(text) && AppGraph.runner.chatGate.card.value == null && !AppGraph.runner.running.value) {
            stop()
            return
        }
        if (HybridVoice.looksLikeEcho(text, _state.value.reply)) return
        _state.update { it.copy(heard = text, reply = "", phase = CallPhase.THINKING) }
        interrupted = false
        val clock = TurnClock(0L)
        clock.askedAt = System.nanoTime()
        try {
            val card = AppGraph.runner.chatGate.card.value
            if (card != null) {
                // Hands-free approval: "응 / 진행해" approves the confirmation, "취소 / 멈춰" refuses or stops it.
                val awaiting = AppGraph.runner.activeConversation.value
                if (card is ChatCard.Confirm && VoiceConfirm.resolve(text) != ApprovalReply.UNKNOWN) {
                    JoyOverlay.announce(VoiceApproval.outcomeLine(VoiceApproval.parse(text)))
                } else {
                    answer(card, text)
                }
                if (awaiting != null && AppGraph.runner.running.value) awaitReply(awaiting)
                return
            }
            val conversation = conversationNow()
            val busy = AppGraph.runner.running.value
            val route = preparedRoute?.takeIf { !busy && it.first == text }?.second
                ?: CallRoute.way(text, busy = busy, waitingOnCard = false)
            preparedRoute = null
            if (route == CallRoute.Way.TALK && AppGraph.runner.speak(conversation, text)) {
                // A sentence that belongs to a conversation already: the reply is read without waiting for an id.
                val quick: Long? = conversation ?: startedConversation()
                if (quick != null) awaitReply(quick)
                return
            }
            if (!AppGraph.runner.sendOrSteer(conversation, text, Source.APP)) {
                JoyOverlay.announce(tr("I could not take that. Say it again.", "잘 못 들었어요. 다시 말해 주세요."))
                return
            }
            // The task runs on the background virtual display (AgentRunner, BACKGROUND-ONLY) — the user's screen is
            // not touched — and the reply is read sentence by sentence as it is written.
            val started: Long? = conversation ?: startedConversation()
            if (started != null) awaitReply(started)
        } finally {
            clock.log()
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
        // Each engine resolves the final turn once in route().
    }

    /**
     * v0.0.91: while a live WebSocket call is up, a confirmation card a background run asks for is read to the user
     * through the live voice (the hybrid engine announces its own cards in [awaitReply]).
     */
    private fun watchCards(scope: CoroutineScope) {
        scope.launch {
            AppGraph.runner.chatGate.card.collect { card ->
                if (card is ChatCard.Confirm) JoyOverlay.announce(VoiceApproval.question(card.summary))
            }
        }
    }

    private fun watchProgress(scope: CoroutineScope) {
        scope.launch {
            AppGraph.runner.liveSteps.collect { steps ->
                steps.lastOrNull()?.text?.let { CallProgress.brief(it) }?.let { JoyOverlay.caption(it) }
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
            val rules = CallBrain.instructions(personalization, note, customRules, backgroundFirst = backgroundFirstNow()) + "\nDo not greet or speak. Use tools immediately for commands. Keep confirmations on screen."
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
        return tr("Task started.", "작업 시작")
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

    private suspend fun startedConversation(): Long? {
        return kotlinx.coroutines.withTimeoutOrNull(CONVERSATION_WAIT_MS) {
            AppGraph.runner.activeConversation.first { it != null }
        }
    }

    private suspend fun awaitReply(conversation: Long) {
        // Keep the command queue serialized. Safety cards stay in the existing chat gate.
        kotlinx.coroutines.flow.combine(AppGraph.runner.running, AppGraph.runner.chatGate.card) { running, card ->
            if (card != null && card.belongsTo(conversation)) {
                JoyOverlay.announce(cardSpeech(card))
                true
            } else !running
        }.first { it }
    }


    /** A spoken instruction that answers the card the run is waiting on. */
    private suspend fun answer(card: ChatCard, said: String) {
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
                        JoyOverlay.announce(VoiceApproval.outcomeLine(reply))
                    }
                    ChatUserGate.CONFIRM_NO -> {
                        gate.answer(card.id, ChatUserGate.CONFIRM_NO)
                        if (reply == ApprovalReply.STOP) runCatching { AppGraph.runner.stop() }
                        JoyOverlay.announce(VoiceApproval.outcomeLine(reply))
                    }
                    else -> {
                        // Neither yes nor no: ask once more, and leave the card waiting.
                        JoyOverlay.announce(VoiceApproval.question(card.summary))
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
        JoyOverlay.announce(message)
        _state.update { it.copy(phase = CallPhase.ERROR, error = message) }
        active = false
    }

    private const val TAG = "CallSession"

    /** How long the Live socket has to come up (a refused key or model fails at once; a slow network gets this long). */
    private const val LIVE_READY_MS = 15_000L

    /** How long a spoken instruction waits for a brand-new conversation's id before giving up on its reply. */
    private const val CONVERSATION_WAIT_MS = 2_500L

    /** How many turns of the conversation a call is given at its start, and how much of each (v0.0.76). */
    private const val CALL_HISTORY_TURNS = 8

    /** The conversation a call made for itself, when the chat was showing none: every turn of the call stays in it. */
    @Volatile
    private var callConversation: Long? = null

    private val NUMBER_WORDS = listOf("1", "2", "3", "4", "5")

    private class TurnClock(val sttMs: Long) {
        var askedAt = 0L
        fun log() {
            val elapsed = (System.nanoTime() - askedAt) / 1_000_000
            Log.i("CallPerf", "stt=${sttMs}ms command=${elapsed}ms")
        }
    }
}
