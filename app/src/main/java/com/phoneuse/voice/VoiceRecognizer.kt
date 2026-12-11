package com.phoneuse.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.phoneuse.app.AppGraph
import com.phoneuse.app.polishConfigNow
import com.phoneuse.app.sttConfigNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs Android's SpeechRecognizer without the system dialog and exposes what the mic UI draws as [state].
 *
 * Dictation is continuous: the recognizer ends a segment whenever the speaker pauses, and every segment is
 * kept ([VoiceState.committed]) while a new one starts at once, so thinking mid-sentence does not end the
 * session. Only the user's own [stop] (the same button that started it) finishes and hands the whole text to
 * [onText] once. Main thread only; call [destroy] when the UI goes.
 */
class VoiceRecognizer(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onInterrupted: (String) -> Unit,
    private val onAudioActivity: () -> Unit,
    /**
     * A long take's tidied sentence, after the words themselves already reached [onText]: the field shows it at once
     * and this replaces it in the background (see [finish]). Never called for a short take, and never after the words
     * were edited away.
     */
    private val onRefined: (spoken: String, polished: String) -> Unit = { _, _ -> },
    /**
     * Settings › AI speech recognition, read each time the mic opens: with a saved key the take goes to
     * [CheaperSttClient] (16 kHz AudioRecord → `/audio/transcriptions`), otherwise Android's recognizer runs.
     */
    private val stt: suspend () -> SttConfig = { AppGraph.sttConfigNow() },
    /**
     * Settings › 음성 후처리 보정, read when a dictation ends: the recognised words are handed to the fast model first
     * and only the cleaned sentence reaches [onText] (see [VoicePolish]).
     */
    private val polish: suspend () -> PolishConfig = { AppGraph.polishConfigNow() },
) {
    private val _state = MutableStateFlow(VoiceState())
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val main = Handler(Looper.getMainLooper())

    /**
     * The server takes' scope: main for the state it publishes, IO inside [SttRecorder] and [CheaperSttClient].
     * A take is cancelled when the mic is closed, so no recording outlives its panel.
     */
    private val sttScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recorder = SttRecorder()
    private val sttClient by lazy { CheaperSttClient(AppGraph.http) }
    private val polishClient by lazy { PolishClient(AppGraph.http) }
    private var sttTakeJob: Job? = null

    /** True while this session's audio goes to the server instead of Android's recognizer. */
    private var sttActive = false

    /** Takes in a row with nothing said, so an open mic in a quiet room ends instead of recording for ever. */
    private var silentTakes = 0
    private var recognizer: SpeechRecognizer? = null
    private var recognizerEngine: VoiceEngine? = null

    /** Bumped by every start, segment restart and cancel, so callbacks from an older segment are ignored. */
    private var session = 0

    /** The request a segment is started with; null before the first start and after a cancel. */
    private var listenIntent: Intent? = null

    /** True while `startListening` is running for the current segment. */
    private var segmentOpen = false

    /** The user tapped stop: the next terminal callback ends the session with everything heard. */
    private var stopping = false

    /** When words were last heard, so a long quiet spell cannot listen to the room forever. */
    private var lastSpeechAt = 0L
    private var busyRetries = 0
    private var networkRetries = 0
    private var audioRetries = 0

    /** Which recognizer this device offers; [VoiceEngine.Dialog] means the caller shows the system dialog. */
    val engine: VoiceEngine by lazy { detectEngine(context) }

    fun start(languageTag: String) {
        main.removeCallbacksAndMessages(null)
        stopping = false
        segmentOpen = false
        busyRetries = 0
        networkRetries = 0
        audioRetries = 0
        silentTakes = 0
        lastSpeechAt = SystemClock.elapsedRealtime()
        emit(VoiceEvent.Start)
        val id = ++session
        // The setting and the key are read once, before the mic opens: a saved key sends the take to the server.
        sttScope.launch {
            val config = runCatching { stt() }.getOrNull()
            if (id != session) return@launch
            if (config != null && config.usable) startServerTake(config, languageTag, id) else startAndroid(languageTag, id)
        }
    }

    /** Android's recognizer for this session: continuous segments, the behavior before server speech recognition. */
    private fun startAndroid(languageTag: String, id: Int) {
        sttActive = false
        val engine = engine
        if (engine == VoiceEngine.Dialog) {
            emit(VoiceEvent.Failed(VoiceError.UNAVAILABLE))
            return
        }
        val r = recognizerFor(engine) ?: run {
            emit(VoiceEvent.Failed(VoiceError.UNAVAILABLE))
            return
        }
        listenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        r.setRecognitionListener(Listener(id))
        startSegment(r, id)
    }

    /**
     * One phrase through [CheaperSttClient]: the microphone records until a pause after speech (or the user's
     * stop), the WAV goes to `/audio/transcriptions` with `language=ko` and the names prompt, and the words come
     * back as a segment while the next take starts. A server that cannot be reached, or refuses the key, hands the
     * rest of the session to Android's recognizer instead of ending it.
     */
    private fun startServerTake(config: SttConfig, languageTag: String, id: Int) {
        sttActive = true
        sttTakeJob?.cancel()
        sttTakeJob = sttScope.launch {
            if (id != session) return@launch
            if (stopping) {
                finish(emptyList())
                return@launch
            }
            recorder.arm()
            emit(VoiceEvent.Ready)
            // Extends the overlay's wait for this take: a long dictation is not an abandoned one.
            onAudioActivity()
            val take = recorder.take { level -> if (id == session) emit(VoiceEvent.Amplitude(level)) }
            if (id != session) return@launch
            if (take is SttRecorder.Take.NoMic) {
                // Another app holds the microphone: Android's recognizer asks again, and may still get it.
                startAndroid(languageTag, id)
                return@launch
            }
            take as SttRecorder.Take.Recorded
            if (!take.heard) {
                // Nothing said in this take: keep the mic open for the next words, unless the user stopped.
                if (stopping) {
                    finish(emptyList())
                } else if (++silentTakes > MAX_SILENT_TAKES || SystemClock.elapsedRealtime() - lastSpeechAt >= SILENCE_LIMIT_MS) {
                    finish(emptyList())
                } else {
                    startServerTake(config, languageTag, id)
                }
                return@launch
            }
            lastSpeechAt = SystemClock.elapsedRealtime()
            if (stopping) emit(VoiceEvent.EndOfSpeech)
            val outcome = runCatching { sttClient.transcribe(config, languageTag, take.wav) }.getOrNull()
            if (id != session) return@launch
            val text = (outcome as? SttOutcome.Text)?.text
            if (text.isNullOrBlank()) {
                val failure = (outcome as? SttOutcome.Failed)?.reason ?: SttFailure.NETWORK
                // Nothing heard yet this session: Android's own recognizer carries on from here.
                if (_state.value.committed.isBlank() && !stopping) {
                    startAndroid(languageTag, id)
                } else {
                    endWith(failure.voiceError())
                }
                return@launch
            }
            silentTakes = 0
            if (stopping) {
                finish(listOf(text))
            } else {
                emit(VoiceEvent.Segment(text))
                startServerTake(config, languageTag, id)
            }
        }
    }

    /** Done: stop listening and keep everything heard across the segments (the final text follows shortly). */
    fun stop() {
        if (!_state.value.listening) return
        stopping = true
        emit(VoiceEvent.EndOfSpeech)
        if (sttActive) {
            // The take in progress ends now; its words are transcribed and the session finishes with them.
            if (recorder.recording) recorder.stop() else if (sttTakeJob?.isActive != true) finish(emptyList())
            return
        }
        // Between segments nothing is being recorded, so every word is already in.
        if (!segmentOpen) {
            finish(emptyList())
            return
        }
        main.removeCallbacksAndMessages(null)
        awaitFinal()
        runCatching { recognizer?.stopListening() }
    }

    /** Some engines never return a final. Recover their last words if they stop responding. */
    private fun awaitFinal() {
        val id = session
        main.postDelayed({
            if (id == session && stopping && _state.value.phase == VoicePhase.PROCESSING) {
                finish(emptyList(), timedOut = true)
            }
        }, FINAL_WAIT_MS)
    }

    /** Cancel: drop what was heard. */
    fun cancel() {
        session++
        stopping = false
        segmentOpen = false
        listenIntent = null
        sttActive = false
        main.removeCallbacksAndMessages(null)
        sttTakeJob?.cancel()
        sttTakeJob = null
        // Closing the recorder releases the microphone even while its read is in progress.
        recorder.stop()
        runCatching { recognizer?.cancel() }
        emit(VoiceEvent.Reset)
    }

    /**
     * Forget every word heard so far but keep listening, so a misrecognised dictation can be spoken again
     * from the start. The engine holds the words of the segment in progress, so that segment is restarted too.
     */
    fun clearSpoken() {
        if (!_state.value.listening) return
        emit(VoiceEvent.ClearSpoken)
        lastSpeechAt = SystemClock.elapsedRealtime()
        busyRetries = 0
        networkRetries = 0
        audioRetries = 0
        restartSegment(rewind = true)
    }

    /** An external UI change ends recording but keeps any words already shown. */
    fun interrupt() {
        val heard = _state.value.spoken
        cancel()
        if (heard.isNotBlank()) onInterrupted(heard)
    }

    /** Shows [error] inline without running the recognizer (permission denied, no dialog either). */
    fun fail(error: VoiceError) {
        emit(VoiceEvent.Start)
        emit(VoiceEvent.Failed(error))
    }

    /** Clears an error message once it has been shown. */
    fun clearError() {
        if (_state.value.phase == VoicePhase.ERROR) emit(VoiceEvent.Reset)
    }

    fun destroy() {
        interrupt()
        releaseRecognizer()
        sttScope.cancel()
    }

    private fun releaseRecognizer() {
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
    }

    /** A new segment on the same recognizer, under a new [session] so leftovers of the last one are dropped. */
    private fun restartSegment(delayMs: Long = RESTART_DELAY_MS, rewind: Boolean = false) {
        val r = recognizer ?: return
        if (listenIntent == null) return
        if (rewind) runCatching { r.cancel() }
        val id = ++session
        segmentOpen = false
        r.setRecognitionListener(Listener(id))
        startSegment(r, id, delayMs)
    }

    private fun startSegment(r: SpeechRecognizer, id: Int, delayMs: Long = 0L) {
        val intent = listenIntent ?: return
        val begin = Runnable {
            if (id != session) return@Runnable
            segmentOpen = true
            try {
                r.startListening(intent)
            } catch (e: RuntimeException) {
                Log.w(TAG, "speech recognition could not start", e)
                endWith(VoiceError.UNAVAILABLE)
            }
        }
        if (delayMs > 0) main.postDelayed(begin, delayMs) else begin.run()
    }

    /** One segment has ended with [text] (blank when nothing was heard in it). Keep listening. */
    private fun segmentEnded(text: String) {
        segmentOpen = false
        if (stopping) {
            // The last segment's own final is the best text for it; keep it with the earlier segments.
            finish(if (text.isBlank()) emptyList() else listOf(text))
            return
        }
        main.removeCallbacksAndMessages(null)
        val words = text.ifBlank { _state.value.partial }.trim()
        if (words.isNotBlank()) {
            lastSpeechAt = SystemClock.elapsedRealtime()
            emit(VoiceEvent.Segment(words))
            busyRetries = 0
            networkRetries = 0
            audioRetries = 0
            restartSegment()
            return
        }
        // Nothing in this segment: keep the mic open for the next thing said, unless it has been quiet long
        // enough that the user has plainly walked away.
        if (SystemClock.elapsedRealtime() - lastSpeechAt >= SILENCE_LIMIT_MS) finish(emptyList()) else restartSegment()
    }

    private fun finish(results: List<String>, timedOut: Boolean = false) {
        val text = finalText(_state.value, results)
        session++
        stopping = false
        segmentOpen = false
        listenIntent = null
        sttActive = false
        recorder.stop()
        main.removeCallbacksAndMessages(null)
        sttTakeJob?.cancel()
        sttTakeJob = null
        // A provider that never sent a terminal callback may still own the mic. Give a retry a new listener and service session.
        if (timedOut) releaseRecognizer()
        if (text == null) {
            emit(VoiceEvent.Failed(VoiceError.NO_MATCH))
            return
        }
        // The words reach the input field at once — the panel stays up until they are in, so they appear where the
        // user is looking rather than after it has closed. A take longer than VoicePolish.SHORT_MAX is tidied
        // afterwards, in the background: the field shows the words as recognised first and swaps them for the cleaned
        // sentence when it comes back (an unanswered or slow server leaves them as they are).
        val words = VoicePolish.stripSpeakerLabels(text)
        val id = session
        emit(VoiceEvent.Final(results))
        onText(words)
        if (!VoicePolish.needsModel(words)) {
            sttTakeJob = null
            return
        }
        sttTakeJob = sttScope.launch {
            val cleaned = runCatching { cleanedOrText(words) }.getOrNull() ?: return@launch
            val polished = VoicePolish.stripSpeakerLabels(cleaned)
            // Cancelled, restarted or a new take while the model read the sentence: the words were replaced already.
            if (id != session || polished == words || polished.isBlank()) return@launch
            onRefined(words, polished)
        }
    }


    /** The cleanup itself: the words as recognised when the setting, the key or the server do not allow it. */
    private suspend fun cleanedOrText(text: String): String {
        if (!VoicePolish.shouldPolish(text)) return text
        val config = runCatching { polish() }.getOrNull() ?: return text
        if (!config.usable) return text
        val raw = runCatching { polishClient.polish(config, text) }.getOrNull()
        return VoicePolish.result(text, raw)
    }

    private fun emit(event: VoiceEvent) {
        _state.value = _state.value.reduce(event)
    }

    private inner class Listener(private val id: Int) : RecognitionListener {
        private var nextAudioReport = 0L

        private fun reportAudioActivity() {
            val now = SystemClock.elapsedRealtime()
            if (now >= nextAudioReport) {
                nextAudioReport = now + AUDIO_REPORT_INTERVAL_MS
                onAudioActivity()
            }
        }

        private fun current(block: () -> Unit) {
            if (id == session) block()
        }

        override fun onReadyForSpeech(params: Bundle?) = current { emit(VoiceEvent.Ready) }
        override fun onBeginningOfSpeech() = current {
            lastSpeechAt = SystemClock.elapsedRealtime()
            emit(VoiceEvent.Ready)
            reportAudioActivity()
        }
        override fun onRmsChanged(rmsdB: Float) = current {
            emit(VoiceEvent.Rms(rmsdB))
            if (_state.value.listening && rmsdB >= 2f) reportAudioActivity()
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = current {
            // The pause only ends this segment; give the engine a moment for its final, then move on.
            if (_state.value.listening && !stopping) main.postDelayed({ current { segmentEnded("") } }, SEGMENT_WAIT_MS)
        }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) = current {
            val previous = _state.value.partial
            texts(partialResults).firstOrNull()?.let { emit(VoiceEvent.Partial(it)) }
            val heard = _state.value.partial
            if (heard != previous && heard.isNotBlank()) {
                lastSpeechAt = SystemClock.elapsedRealtime()
                onPartial(_state.value.spoken)
            }
        }

        override fun onResults(results: Bundle?) = current { segmentEnded(texts(results).firstOrNull { it.isNotBlank() } ?: "") }

        override fun onError(error: Int) = current {
            main.removeCallbacksAndMessages(null)
            segmentOpen = false
            val kind = voiceErrorOf(error)
            // A manual stop that ends in "no match" still has everything heard.
            if (stopping) {
                finish(emptyList())
                return@current
            }
            when (kind) {
                VoiceError.NO_MATCH -> segmentEnded("")
                // A busy or unreachable recognizer is worth another segment after a breath, not an error message.
                VoiceError.BUSY -> {
                    if (++busyRetries > MAX_BUSY_RETRIES) {
                        endWith(kind)
                    } else {
                        emit(VoiceEvent.Ready)
                        restartSegment(BUSY_BACKOFF_MS * busyRetries)
                    }
                }
                VoiceError.NETWORK -> {
                    if (++networkRetries > MAX_NETWORK_RETRIES) endWith(kind) else restartSegment(NETWORK_RETRY_MS)
                }
                // The microphone was still closing (the wake word handing it over, another app's short sound):
                // a moment later it is free.
                VoiceError.AUDIO -> {
                    if (++audioRetries > MAX_AUDIO_RETRIES) endWith(kind) else restartSegment(AUDIO_RETRY_MS * audioRetries)
                }
                else -> endWith(kind)
            }
        }

        private fun texts(bundle: Bundle?): List<String> =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
    }

    /** Ends the session with [error], handing whatever was heard to the caller so no words are lost. */
    private fun endWith(error: VoiceError) {
        val heard = _state.value.spoken
        session++
        stopping = false
        segmentOpen = false
        listenIntent = null
        main.removeCallbacksAndMessages(null)
        emit(VoiceEvent.Failed(error))
        if (heard.isNotBlank()) onInterrupted(heard)
        runCatching { recognizer?.cancel() }
    }

    private fun recognizerFor(engine: VoiceEngine): SpeechRecognizer? {
        recognizer?.let { if (recognizerEngine == engine) return it }
        releaseRecognizer()
        recognizer = try {
            when (engine) {
                is VoiceEngine.Service -> SpeechRecognizer.createSpeechRecognizer(context, ComponentName(engine.packageName, engine.className))
                VoiceEngine.OnDevice -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
                VoiceEngine.Dialog -> null
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "speech recognizer could not be created", e)
            null
        }
        recognizerEngine = engine
        return recognizer
    }

    companion object {
        private const val TAG = "VoiceRecognizer"
        private const val AUDIO_REPORT_INTERVAL_MS = 10_000L

        /** How long to wait after the user's stop for the last segment's final text. */
        const val FINAL_WAIT_MS = 4_000L

        /** How long the engine gets to send a segment's final after speech ended before the last partial is kept. */
        private const val SEGMENT_WAIT_MS = 1_500L

        /** A breath between segments, so the recognizer is not asked to start while it is still settling. */
        private const val RESTART_DELAY_MS = 120L

        /** How long the mic stays open through silence before the dictation ends on its own. */
        private const val SILENCE_LIMIT_MS = 90_000L

        /** Takes in a row with nothing said before an open mic closes (see [startServerTake]). */
        private const val MAX_SILENT_TAKES = 4

        private const val BUSY_BACKOFF_MS = 400L
        private const val MAX_BUSY_RETRIES = 5
        private const val NETWORK_RETRY_MS = 600L
        private const val MAX_NETWORK_RETRIES = 2
        private const val AUDIO_RETRY_MS = 500L
        private const val MAX_AUDIO_RETRIES = 2

        fun detectEngine(context: Context): VoiceEngine {
            val services = runCatching {
                context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                    .mapNotNull { it.serviceInfo?.let { s -> s.packageName to s.name } }
            }.getOrDefault(emptyList())
            val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
            return pickVoiceEngine(services, context.packageName, onDevice)
        }
    }
}
