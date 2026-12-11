package com.phoneuse.overlay

import android.content.Context
import com.phoneuse.assist.VoiceBridge
import com.phoneuse.voice.VoiceError
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceRecognizer
import com.phoneuse.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How long an inline voice error stays up before the dock goes back to its normal card. */
private const val ERROR_SHOW_MS = 2_600L

/**
 * One dictation the dock's 🎤 panel drives: [com.phoneuse.voice.VoiceRecognizer] in the app, a fake in tests.
 * Callbacks go to the handler functions passed to the factory that makes it.
 */
interface DockDictation {
    val state: StateFlow<VoiceState>
    fun start(languageTag: String)
    fun stop()
    fun clearSpoken()
    fun cancel()
}

/**
 * The dock's own dictation. The 🎤 on the instruction field listens inside the dock's window, so the listening
 * panel and the working card are drawn together: keyboard, then the panel, then the card above it.
 *
 * It used to hand the microphone to `AssistVoiceActivity`, an app window that is drawn under every
 * accessibility overlay and is not resized above the keyboard: the dock had to make itself invisible before
 * starting it, and when the activity did not reach the front the user was left with no window at all.
 *
 * The agent still waits out a dictation: every take is registered with [VoiceBridge], whose session the device
 * controller waits on before reading the screen or acting, and whose count tells it its element indices are
 * stale. Words heard are handed to [onSpeech] once, when the take ends — never twice.
 */
class DockVoice(
    private val scope: CoroutineScope,
    /** Where the finished words go: the dock's instruction field. */
    private val onSpeech: (String) -> Unit,
    /** A long take's tidied sentence, to replace the words the dock's field already holds. */
    private val onRefinedSpeech: (spoken: String, polished: String) -> Unit = { _, _ -> },
    /** False when the app may not record: only the app's own screens can ask for the microphone. */
    private val hasMic: () -> Boolean = { true },
    /** The dictation language, read when the mic opens (the same choice the chat's 🎤 uses). */
    private val language: suspend () -> String,
    private val makeDictation: (
        onText: (String) -> Unit,
        onPartial: (String) -> Unit,
        onInterrupted: (String) -> Unit,
        onAudioActivity: () -> Unit,
        onRefined: (spoken: String, polished: String) -> Unit,
    ) -> DockDictation,
) {
    private val _state = MutableStateFlow(VoiceState())

    /** What the dock's panel draws: idle when no panel belongs on screen. */
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private var dictation: DockDictation? = null

    /** The [VoiceBridge] session this take holds, so the agent waits instead of acting mid-sentence. */
    private var session: Int? = null
    private var mirror: Job? = null
    private var autoClose: Job? = null

    /** The dock's 🎤, or the panel's ■: start listening, finish when already listening, try again after an error. */
    fun toggle() {
        when (_state.value.phase) {
            VoicePhase.IDLE, VoicePhase.ERROR -> start()
            VoicePhase.STARTING, VoicePhase.LISTENING -> dictation?.stop()
            VoicePhase.PROCESSING -> Unit
        }
    }

    /** Opens the panel and starts listening. A take still up is replaced; words it already handed over stay. */
    fun start() {
        release()
        if (!hasMic()) {
            // No dialog can be raised from an overlay window, so say what is missing and stay up.
            _state.value = VoiceState(phase = VoicePhase.ERROR, error = VoiceError.PERMISSION)
            return
        }
        val id = VoiceBridge.request { text -> end(text) }
        session = id
        val d = makeDictation(
            { text -> VoiceBridge.deliver(id, text) },
            { text -> VoiceBridge.update(id, text) },
            { heard -> VoiceBridge.deliver(id, heard) },
            { VoiceBridge.heardAudio(id) },
            { spoken, polished -> onRefinedSpeech(spoken, polished) },
        )
        dictation = d
        _state.value = VoiceState(phase = VoicePhase.STARTING)
        mirror = scope.launch {
            d.state.collect { s ->
                // The recognizer going idle is this class's own doing (see end); it must not close a new take.
                if (dictation !== d || s.phase == VoicePhase.IDLE) return@collect
                _state.value = s
                if (s.phase == VoicePhase.ERROR) scheduleClose()
            }
        }
        scope.launch {
            val tag = language()
            if (dictation === d) d.start(tag)
        }
    }

    /** Wipes every word heard so far and keeps listening (a misheard take). */
    fun clear() {
        dictation?.clearSpoken()
    }

    /** ×: drop what was heard and close the panel. */
    fun cancel() {
        release()
    }

    /** The dock is going (or the run ended): keep what was heard by handing it to the field. */
    fun interrupt() {
        val id = session
        session = null
        if (id != null) VoiceBridge.interrupt(id)
        // A panel that never reached the bridge (a permission message, a session already taken) still closes.
        if (dictation != null || _state.value.active) release()
    }

    /** On a normal return to chat let the current phrase finish, bounded, before the dock goes. */
    suspend fun finishForRun(runJob: Job) {
        val id = session ?: return
        // Ask for the phrase's last words now; the bridge hands over whatever was finalised, then the rest.
        dictation?.stop()
        VoiceBridge.finishForRun(id, runJob)
    }

    /** A take ended (final words, an interrupted recognizer, or a cancel with null): hand the words over once. */
    private fun end(text: String?) {
        val words = text?.trim().orEmpty()
        release()
        if (words.isNotEmpty()) onSpeech(words)
    }

    private fun scheduleClose() {
        autoClose?.cancel()
        autoClose = scope.launch {
            delay(ERROR_SHOW_MS)
            if (_state.value.phase == VoicePhase.ERROR) release()
        }
    }

    /** Drops the take and its bridge session without handing any words over. Call on the main thread. */
    private fun release() {
        mirror?.cancel()
        mirror = null
        autoClose?.cancel()
        autoClose = null
        val d = dictation
        dictation = null
        val id = session
        session = null
        _state.value = VoiceState()
        d?.cancel()
        // Telling the bridge afterwards ends its wait; its onResult finds this take already gone.
        if (id != null) VoiceBridge.deliver(id, null)
    }
}

/** [VoiceRecognizer] as the dock's panel drives it: one take, released (and its microphone closed) at the end. */
fun voiceDictation(
    context: Context,
    onText: (String) -> Unit,
    onPartial: (String) -> Unit,
    onInterrupted: (String) -> Unit,
    onAudioActivity: () -> Unit,
    onRefined: (spoken: String, polished: String) -> Unit = { _, _ -> },
): DockDictation = object : DockDictation {
    private val inner = VoiceRecognizer(context, onText, onPartial, onInterrupted, onAudioActivity, onRefined = onRefined)
    override val state: StateFlow<VoiceState> get() = inner.state
    override fun start(languageTag: String) = inner.start(languageTag)
    override fun stop() = inner.stop()
    override fun clearSpoken() = inner.clearSpoken()
    // Dropping the take also releases the recognizer, so the microphone is never left open behind a closed panel.
    override fun cancel() {
        inner.cancel()
        inner.destroy()
    }
}
