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

    /** The Live API call, when a Gemini Live key is saved; null in the app's own voice mode. */
    @Volatile
    private var liveCall: GeminiLiveCall? = null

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

    /** Starts a call: the microphone opens, the model downloads in the background, and the loop begins. */
    fun begin(context: Context) {
        if (active) return
        val app = context.applicationContext
        appContext = app
        // The wake word runs its own recognizer on the microphone. Left running beside the call's, the two fight
        // for the device and one of them hears nothing, so it is put down for the call and picked up at its end.
        wakeWordPaused = HotwordService.instance != null
        if (wakeWordPaused) HotwordService.stop(app)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        active = true
        muted = false
        startedAt = System.currentTimeMillis()
        _state.value = CallState(phase = CallPhase.STARTING)
        SupertonicVoices.sync(app)
        job = s.launch {
            try {
                run(app, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName)
            } finally {
                release()
            }
        }
    }

    /** Mutes or unmutes the microphone; muting also cuts a reply that is being read. */
    fun toggleMute() {
        if (!active) return
        muted = !muted
        if (muted) {
            voice?.stop()
            ear?.playing = false
            liveCall?.stopSpeaking()
        }
        liveCall?.setMuted(muted)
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
        voice?.stop()
        ear?.playing = false
        liveCall?.stopSpeaking()
        if (active) _state.update { it.copy(phase = CallPhase.LISTENING, reply = "") }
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
        job?.cancel()
        job = null
        scope?.cancel()
        this.scope = null
        release()
        _state.value = CallState(phase = CallPhase.IDLE)
    }

    private fun release() {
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
        // A saved Gemini Live key takes the call over the Live API: the model's own voice over one WebSocket, with a
        // half-second turn instead of a recognise-then-synthesise round. No key: the app's own voice, exactly as before.
        val liveKey = runCatching { com.phoneuse.app.AppGraph.settings.liveApiKey.first() }.getOrDefault("")
        if (liveKey.isNotBlank()) {
            if (!hasMic(context)) {
                fail(tr("Allow the microphone to take a call", "통화하려면 마이크를 허용해 주세요"))
                return
            }
            if (runLive(liveKey)) return
            // The Live socket never came up on any key. The call carries on in the app's own voice — a call that dies
            // because the real-time route failed is worse than one that says so — but the switch is no longer silent:
            // the bar shows why (v0.0.58). Until now the user heard the slow turn-based voice and took it for the
            // real-time call not working at all.
            _state.update { it.copy(live = false, phase = CallPhase.STARTING, note = liveFallbackNote()) }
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
        val callVoice = CallVoice(context).also { voice = it }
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
        _state.value = CallState(phase = CallPhase.STARTING, live = true)
        // Set by the first LISTENING (the server's setupComplete) or by an error before it.
        val up = CompletableDeferred<Boolean>()
        // Set when the Live call ends after it was working (a dropped socket): the loop below has to stop so the
        // microphone and the audio track are released, even though `fail` already put the error on screen.
        val ended = CompletableDeferred<Unit>()
        // The server's own words for the failure, so a quota error can be told from a refused key.
        val lastError = java.util.concurrent.atomic.AtomicReference<String?>(null)
        // v0.0.76: the call is the chat's own brain. Its instruction set is the one a typed message is sent with
        // ([AgentPrompt.build]) plus this conversation's memories and open jobs, so the same owner, the same rules,
        // the same tools and the same memory answer either way ([CallBrain]).
        val instructions = callInstructions()
        val call = GeminiLiveCall(
            context = context,
            apiKey = key,
            voice = runCatching { AppGraph.settings.liveVoice.first() }.getOrDefault(LiveVoices.DEFAULT),
            instructions = instructions,
            onPhase = { phase ->
                _state.update { it.copy(phase = phase) }
                if (phase == CallPhase.LISTENING) up.complete(true)
            },
            onHeard = { words -> _state.update { it.copy(heard = words) } },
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
        liveCall = call
        call.start()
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

    /**
     * What the live call is told for the whole call (v0.0.76): the chat's own instruction set, from the same settings
     * a typed message is built from, with this conversation's matching memories and open jobs in front of it — the
     * same blocks a chat message carries — and how a spoken answer sounds ([CallBrain]).
     *
     * Nothing here is a second copy of the assistant's rules: a change made to the chat prompt reaches the call as
     * it is, and a fact the chat remembers is a fact the call knows.
     */
    private suspend fun callInstructions(): String {
        val settings = AppGraph.settings
        return try {
            val personalization = settings.personalization.first()
            val memoryOn = settings.memoryEnabled.first()
            val autoRemember = settings.autoRemember.first()
            val customRules = settings.customRules.first()
            // Settings › PC 원격제어: the PC guidance and the PC tools it describes are part of the same instruction
            // set, so a call can drive that PC exactly as a chat can.
            val pc = runCatching {
                com.phoneuse.pc.PcRemoteConfig(
                    url = settings.pcRemoteUrl.first(),
                    token = settings.pcRemoteToken.first(),
                    autoDiscover = settings.pcAutoDiscover.first(),
                    topic = settings.pcRemoteTopic.first(),
                ).usable
            }.getOrDefault(false)
            val chat = com.phoneuse.agent.AgentPrompt.build(
                personalization,
                memoryOn,
                autoRemember,
                settings.webSearch.first(),
                harness = settings.harnessOn.first(),
                screenshots = settings.screenshotMode.first(),
                customRules = customRules,
                pc = pc,
            )
            // The memories that match the last thing said in this conversation, and the jobs still open: exactly what
            // the next chat message would be given.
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
            CallBrain.instructions(chat, note, customRules)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A call must still open when a setting or the memory store cannot be read: the chat's plain rules.
            Log.w(TAG, "call instructions fell back to the plain set", e)
            CallBrain.instructions("")
        }
    }

    /** The turns this conversation already had, sent up the call's socket once it is open. */
    private suspend fun seedHistory(call: GeminiLiveCall) {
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
     * A task the live model asked the phone to do (`run_phone_task`): it goes to the same agent the chat uses, in the
     * conversation the call is in, and the model hears back one line about what happened. The call stays open, so the
     * model can say it is doing it and then say how it went.
     *
     * Long tasks do not hold the socket: the wait for the run is capped, and a run still going after that answers
     * "still working" so the voice keeps talking instead of going silent for a minute.
     */
    private suspend fun runPhoneTask(instruction: String): String {
        val text = instruction.trim()
        if (text.isEmpty()) return tr("There was nothing to do.", "할 일이 비어 있었어요.")
        val conversation = conversationNow()
        _state.update { it.copy(heard = text) }
        val sent = runCatching { AppGraph.runner.sendOrSteer(conversation, text, Source.APP) }.getOrDefault(false)
        if (!sent) return tr("The phone is busy with another task.", "폰이 다른 작업 중이라 지금은 할 수 없어요.")
        val deadline = System.currentTimeMillis() + TOOL_WAIT_MS
        while (System.currentTimeMillis() < deadline && currentCoroutineContext().isActive) {
            if (!AppGraph.runner.running.value) break
            delay(CONVERSATION_POLL_MS)
        }
        if (AppGraph.runner.running.value) {
            // The model hears "still working" now so it can keep talking, and the real answer when the run lands: a
            // task that finished minutes into the call used to finish into nothing (the tool answer was already
            // sent), so the last word the user had was "아직 하고 있어요" (v0.0.58).
            reportLateResult(conversation)
            return tr("It is still working on that.", "아직 하고 있어요.")
        }
        // The reply is stored a moment after the run ends; read the newest one for the model to summarise.
        delay(250)
        val id = conversation ?: AppGraph.runner.activeConversation.value
        val answer = id?.let { cid ->
            runCatching {
                AppGraph.chats.messages(cid).first().lastOrNull { it.role == MessageRole.ASSISTANT }?.text
            }.getOrNull()
        }.orEmpty().trim()
        return answer.take(400).ifEmpty { tr("Done.", "했어요.") }
    }

    /**
     * The phone task the live model asked for outlived [TOOL_WAIT_MS]: this waits for the run to land and hands its
     * reply back into the same call as a user turn, so the model can say in its own voice how it went (v0.0.58).
     * Watches for at most [LATE_RESULT_WAIT_MS]; a call that ended, or a run with nothing to say, drops it.
     */
    private fun reportLateResult(conversation: Long?) {
        val s = scope ?: return
        s.launch {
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
                when (consent(said)) {
                    true -> gate.answer(card.id, ChatUserGate.CONFIRM_YES)
                    false -> gate.answer(card.id, ChatUserGate.CONFIRM_NO)
                    null -> {
                        // Neither yes nor no: ask once more, and leave the card waiting.
                        say(callVoice, tr("Say allow or deny.", "허용 또는 거부라고 말해 주세요."))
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
        is ChatCard.Confirm -> tr("${card.summary}. Say allow to go ahead, or deny.", "${card.summary}. 진행하려면 허용, 아니면 거부라고 말해 주세요.")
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

    /** True / false for an answer to a confirmation, null when it was neither. */
    private fun consent(said: String): Boolean? {
        val text = said.trim()
        return when {
            YES.any { text.contains(it) } -> true
            NO.any { text.contains(it) } -> false
            else -> null
        }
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

    /** How long the live model's phone task may run before the answer back is "still working". */
    private const val TOOL_WAIT_MS = 20_000L

    /** How long a task that outlived [TOOL_WAIT_MS] is still followed, so its result reaches the call (v0.0.58). */
    private const val LATE_RESULT_WAIT_MS = 5 * 60_000L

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

    private val YES = listOf("응", "네", "예", "좋아", "허용", "진행", "해줘", "해 줘", "오케이", "ok", "yes", "그래")
    private val NO = listOf("아니", "아뇨", "거부", "안 돼", "안돼", "하지 마", "하지마", "취소", "no", "nope")
}
