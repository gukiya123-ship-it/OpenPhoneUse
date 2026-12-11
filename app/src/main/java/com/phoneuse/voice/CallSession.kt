package com.phoneuse.voice

import android.content.Context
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val error: String? = null,
) {
    val active: Boolean get() = phase != CallPhase.IDLE && phase != CallPhase.ERROR
}

/**
 * The real-time call: Daisy listens continuously, sends each finished sentence to the same agent the chat uses, and
 * reads the reply aloud with Supertonic 3 — while listening, so the user can talk over it and be heard at once.
 *
 * A call is one process-wide session ([state]), started by [begin] (the [CallService] keeps the microphone and the
 * process while the app is not in front, so the assistant can work in another app mid-call) and ended by [stop].
 *
 * Speech recognition goes straight to the server model with no [VoicePolish] pass: in a call a second of cleanup is
 * a second of silence, and the sentence is only an instruction, not text the user will keep.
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

    /** True while the wake word service was put down for this call, so it is picked up again when the call ends. */
    @Volatile
    private var wakeWordPaused = false

    /** The application context, for putting the wake word back from [release] on any thread. */
    @Volatile
    private var appContext: Context? = null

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
        if (muted) voice?.stop()
        _state.update { it.copy(muted = muted) }
    }

    /** Ends the call now: the microphone closes, the sound stops, nothing else is sent. */
    fun stop() {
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
                // The user talks over the reply: the sound stops in the same frame, and this sentence is heard.
                callVoice.stop()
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
                val outcome = client.transcribe(stt, language, wav)
                // The same label cleanup dictation does: a recognizer that returns "Speaker 1: ..." must not put
                // that label into the instruction the agent reads.
                val said = VoicePolish.stripSpeakerLabels(
                    (outcome as? SttOutcome.Text)?.text?.trim().orEmpty(),
                )
                if (said.isBlank()) continue
                _state.update { it.copy(heard = said, reply = "", phase = CallPhase.THINKING) }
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
                if (!AppGraph.runner.sendOrSteer(conversation, said, Source.APP)) {
                    say(callVoice, tr("I could not take that. Say it again.", "잘 못 들었어요. 다시 말해 주세요."), language)
                    continue
                }
                // A new conversation gets its id a moment after the run starts; wait for it rather than skip the reply.
                var started = AppGraph.runner.activeConversation.value
                var waited = 0L
                while (started == null && waited < CONVERSATION_WAIT_MS && currentCoroutineContext().isActive) {
                    delay(100)
                    waited += 100
                    started = AppGraph.runner.activeConversation.value
                }
                if (started != null) awaitReply(started, callVoice, if (started == conversation) after else 0L, language)
            }
        } finally {
            utterances.close()
            mic.stop()
            if (ear === mic) ear = null
        }
    }

    /** The conversation a spoken instruction belongs to: the run's own, else the chat the user is looking at. */
    private fun conversationNow(): Long? =
        AppGraph.runner.activeConversation.value ?: AppGraph.shownConversation

    /** The newest assistant message of [conversation] when the sentence is sent, so the reply can be told apart. */
    private suspend fun lastReplyId(conversation: Long?): Long {
        if (conversation == null) return 0L
        return runCatching {
            AppGraph.chats.messages(conversation).first().lastOrNull { it.role == MessageRole.ASSISTANT }?.id
        }.getOrNull() ?: 0L
    }

    /**
     * Waits for the run to say something, and speaks it. A question card is read as soon as it appears (the run is
     * then waiting for the answer, which the next sentence gives — see [answer]); a run that ends without a reply
     * (a stop, a failure) says so instead of leaving the call silent.
     */
    private suspend fun awaitReply(
        conversation: Long,
        callVoice: CallVoice,
        afterId: Long = 0L,
        language: String? = null,
    ) {
        var spokenCard = 0L
        while (currentCoroutineContext().isActive) {
            val card = AppGraph.runner.chatGate.card.value
            if (card != null && card.belongsTo(conversation) && card.id != spokenCard) {
                spokenCard = card.id
                say(callVoice, cardSpeech(card), language)
                return
            }
            val answer = runCatching {
                AppGraph.chats.messages(conversation).first().lastOrNull { it.role == MessageRole.ASSISTANT && it.id > afterId }
            }.getOrNull()
            if (answer != null && answer.text.isNotBlank()) {
                say(callVoice, answer.text, language)
                return
            }
            if (!AppGraph.runner.running.value && AppGraph.runner.chatGate.card.value == null) {
                // The run is over and nothing was stored (stopped, or it failed): say nothing rather than guess.
                return
            }
            delay(POLL_MS)
        }
    }

    /** Reads [markdown] aloud, keeping the state in step with the sound so the screen and barge-in agree. */
    private suspend fun say(callVoice: CallVoice, markdown: String, language: String? = null) {
        val plain = spoken(ReadAloud.plain(markdown))
        if (plain.isBlank()) return
        ear?.playing = true
        _state.update { it.copy(phase = CallPhase.SPEAKING, reply = plain) }
        val label = try {
            runCatching { callVoice.speak(plain, language ?: "ko") }.getOrNull()
        } finally {
            ear?.playing = false
        }
        _state.update {
            it.copy(
                phase = if (active) CallPhase.LISTENING else it.phase,
                tts = label ?: it.tts,
            )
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

    private const val POLL_MS = 250L

    /** How long a spoken instruction waits for a brand-new conversation's id before giving up on its reply. */
    private const val CONVERSATION_WAIT_MS = 2_500L

    /** A reply longer than this is read to its first sentence end; a call is not an audiobook. */
    private const val SPOKEN_MAX = 700

    private val NUMBER_WORDS = listOf("1", "2", "3", "4", "5")

    private val YES = listOf("응", "네", "예", "좋아", "허용", "진행", "해줘", "해 줘", "오케이", "ok", "yes", "그래")
    private val NO = listOf("아니", "아뇨", "거부", "안 돼", "안돼", "하지 마", "하지마", "취소", "no", "nope")
}
