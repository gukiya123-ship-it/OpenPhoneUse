package com.phoneuse.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.phoneuse.app.AppGraph
import com.phoneuse.app.Source
import com.phoneuse.i18n.tr
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * A call over the Gemini Live API: one WebSocket carries the microphone up and the model's own voice down, so the
 * answer starts while the user is still finishing their sentence — the half-second turn the native voice cannot do.
 *
 * The key is the user's own from Google AI Studio (Settings › 화면과 음성 › Gemini Live API 키). Without one the call
 * runs on the app's own voice and recognizer exactly as before ([CallSession]), so this class is only ever built when
 * a key is there.
 *
 * What it keeps apart: [onHeard] the user's recognised words (to show in the status bar and to decide whether the
 * sentence is an instruction for the phone), [onSpoken] the model's own words, [onPhase] what the bar says. A sentence
 * that asks the phone to do something is handed to the same agent the chat uses ([onInstruction]); the call itself
 * stays open, so the user hears "하고 있어요" while the app does it.
 */
class GeminiLiveCall(
    private val context: Context,
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL,
    /** The model voice chosen in Settings › 화면과 음성 ([LiveVoices]); Aoede when nothing was chosen. */
    private val voice: String = DEFAULT_VOICE,
    /** The user's own standing instructions (Settings › 데이지에게 할 말), carried into the call's system line. */
    private val customRules: String = "",
    private val onPhase: (CallPhase) -> Unit,
    private val onHeard: (String) -> Unit,
    private val onSpoken: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onError: (String) -> Unit,
    /**
     * Runs a task the model asked the phone to do (`run_phone_task`) and returns the one line the model hears back:
     * what happened, so it can say so in its own voice. Set by [CallSession] to its own agent run.
     */
    private val onToolTask: (suspend (String) -> String)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val closed = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var mic: AudioRecord? = null
    private var out: AudioTrack? = null
    private var micJob: Job? = null

    @Volatile
    private var ready = false

    @Volatile
    private var muted = false

    @Volatile
    private var speaking = false

    /** Consecutive microphone frames above the speech level while a reply plays (see [BargeIn]). */
    @Volatile
    private var loud = 0

    private val input = StringBuilder()
    private val output = StringBuilder()

    /** Connects and opens the microphone. The call is live when [CallPhase.LISTENING] arrives. */
    fun start() {
        val request = Request.Builder()
            // A key copied with a line break would make an invalid URL (v0.0.56, see com.phoneuse.app.KeyText).
            .url("$ENDPOINT?key=" + com.phoneuse.app.KeyText.key(apiKey))
            .build()
        socket = AppGraph.http.newBuilder()
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
            .newWebSocket(request, listener)
        scope.launch { openMicrophone() }
    }

    fun setMuted(value: Boolean) {
        muted = value
    }

    /**
     * Hands the model something it did not ask for — the end of a phone task it was told was still running — as a
     * user turn, so it says the result in its own voice (v0.0.58). A socket that is not up drops it: the call is on
     * the app's own voice then, and that voice reads the reply itself.
     */
    fun tell(text: String) {
        val said = text.trim()
        if (said.isEmpty() || closed.get() || !ready) return
        val frame = GeminiLiveProtocol.clientContent(said)
        runCatching { socket?.send(frame.toString()) }
    }

    /** Cuts the reply being spoken; the next turn is heard from the first word. */
    fun stopSpeaking() {
        speaking = false
        runCatching { out?.pause(); out?.flush() }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        ready = false
        micJob?.cancel()
        runCatching { mic?.stop() }
        runCatching { mic?.release() }
        mic = null
        runCatching { out?.stop() }
        runCatching { out?.release() }
        out = null
        runCatching { socket?.close(1000, "call ended") }
        socket = null
        scope.cancel()
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(setup().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (closed.get()) return
            Log.w(TAG, "live call failed", t)
            onError(
                if (response?.code == 401 || response?.code == 403) {
                    tr("The Gemini Live key was refused. Check it in Settings.", "Gemini Live 키가 거절됐어요. 설정에서 확인해 주세요.")
                } else {
                    tr("The live call dropped. Say it again, or use the app's own voice.", "실시간 통화가 끊겼어요. 다시 말하거나 앱 음성으로 통화해 주세요.")
                },
            )
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            ready = false
        }
    }

    /** True once the model chose `run_phone_task` for this turn: the transcription router must not run it twice. */
    @Volatile
    private var toolChoseTurn = false

    private fun setup(): JsonObject = GeminiLiveSetup.json(model, voice, customRules)

    private fun handle(raw: String) {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        if (root.containsKey("setupComplete")) {
            ready = true
            onPhase(CallPhase.LISTENING)
            return
        }
        if (root.containsKey("error")) {
            val message = root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            if (message != null) onError(message)
            return
        }
        // The model asking the phone to act. The answer goes back as a functionResponse on the same socket, so it
        // says in its own voice what happened while the app works.
        if (root.containsKey("toolCall")) {
            val calls = GeminiLiveProtocol.parseToolCalls(raw)
            if (calls.isNotEmpty()) {
                toolChoseTurn = true
                val run = onToolTask
                scope.launch {
                    val results = calls.map { call ->
                        when {
                            run == null -> tr("The phone cannot take tasks in this call.", "이 통화에서는 폰 작업을 실행할 수 없어요.")
                            call.instruction.isBlank() -> tr("I did not catch what to do.", "무엇을 할지 못 들었어요.")
                            else -> runCatching { run(call.instruction) }
                                .getOrElse { tr("The task could not run.", "작업을 실행하지 못했어요.") }
                        }
                    }
                    val frame = GeminiLiveProtocol.toolResponse(calls, results)
                    runCatching { socket?.send(frame.toString()) }
                }
            }
            return
        }
        val content = root["serverContent"]?.jsonObject ?: return
        content["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { text ->
            input.append(text)
            onHeard(input.toString().trim())
        }
        content["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { text ->
            output.append(text)
            onSpoken(output.toString().trim())
        }
        if (content["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
            speaking = false
            runCatching { out?.pause(); out?.flush() }
        }
        content["modelTurn"]?.jsonObject?.get("parts")?.jsonArray?.forEach { part ->
            val inline = part.jsonObject["inlineData"]?.jsonObject ?: return@forEach
            val data = inline["data"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val pcm = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull() ?: return@forEach
            speak(pcm)
        }
        if (content["turnComplete"] != null) {
            onPhase(CallPhase.LISTENING)
            val said = input.toString().trim()
            input.clear()
            // The model's own tool call already ran the task: the transcription router would run it a second time.
            val usedTool = toolChoseTurn
            toolChoseTurn = false
            if (said.isNotEmpty() && !usedTool) route(said)
        }
    }

    /** A finished sentence: an instruction goes to the agent; a question was already answered by the live voice. */
    private fun route(said: String) {
        val way = CallRoute.way(
            said,
            busy = AppGraph.runner.running.value,
            waitingOnCard = AppGraph.runner.chatGate.card.value != null,
        )
        if (way != CallRoute.Way.AGENT) return
        val conversation = AppGraph.runner.activeConversation.value ?: AppGraph.shownConversation
        runCatching { AppGraph.runner.sendOrSteer(conversation, said, Source.APP) }
    }

    private fun speak(pcm: ByteArray) {
        if (closed.get()) return
        val track = out ?: createTrack().also { out = it }
        speaking = true
        onPhase(CallPhase.SPEAKING)
        runCatching { track.play() }
        runCatching { track.write(pcm, 0, pcm.size) }
    }

    private fun createTrack(): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(OUT_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        .setBufferSizeInBytes(AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    private suspend fun openMicrophone() = withContext(Dispatchers.Default) {
        // A call cannot start without the microphone: say so once instead of letting AudioRecord throw.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError(tr("Allow the microphone to take a call", "통화하려면 마이크를 허용해 주세요"))
            return@withContext
        }
        val min = AudioRecord.getMinBufferSize(IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(IN_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(min, CHUNK * 4))
                .build()
        }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            onError(tr("The microphone is held by another app.", "다른 앱이 마이크를 쓰고 있어요."))
            return@withContext
        }
        mic = record
        runCatching { record.startRecording() }
        val buffer = ByteArray(CHUNK)
        micJob = scope.launch {
            while (isActive && !closed.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val level = levelOf(buffer, read)
                onLevel(level)
                // Barge-in, heard here rather than waited for: the reply stops at the first real words over it, so the
                // user's next sentence is not talked through while the server's own `interrupted` is on its way.
                loud = if (BargeIn.speaks(level)) loud + 1 else 0
                if (BargeIn.cuts(level, speaking, loud)) cutIn()
                if (muted || !ready) continue
                // Every frame goes up, the quiet ones included (v0.0.58). The server's own voice detection ends a
                // sentence on the silence it hears; a stream that stopped on a quiet stretch never told it the
                // sentence was over (the gate's silence was not an `audioStreamEnd`, and that frame only means
                // anything with automatic detection off), so the call sat there hearing nothing to answer. The price
                // is the quiet audio the old gate saved: an answer that arrives is worth more than a thinner bill.
                val frame = buffer.copyOf(read)
                val payload = buildJsonObject {
                    put(
                        "realtimeInput",
                        buildJsonObject {
                            put(
                                "audio",
                                buildJsonObject {
                                    put("data", Base64.encodeToString(frame, Base64.NO_WRAP))
                                    put("mimeType", "audio/pcm;rate=$IN_RATE")
                                },
                            )
                        },
                    )
                }
                socket?.send(payload.toString())
            }
        }
    }

    /**
     * The user started talking while Daisy was speaking: drop what is still queued for the speaker and go back to
     * listening at once. The model's own `interrupted` event, when it comes, then finds nothing left to stop.
     */
    private fun cutIn() {
        speaking = false
        loud = 0
        runCatching {
            out?.pause()
            out?.flush()
            out?.play()
        }
        onPhase(CallPhase.LISTENING)
    }

    /** The microphone's loudness, 0..1, for the bar's wave. */
    private fun levelOf(bytes: ByteArray, length: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < length) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xff)).toShort().toInt()
            sum += sample.toDouble() * sample
            i += 2
        }
        val rms = sqrt(sum / (length / 2).coerceAtLeast(1))
        return (rms / 6000.0).toFloat().coerceIn(0f, 1f)
    }

    /** The `setup` frame of the Live API, kept apart so a unit test can read the exact JSON it sends. */
    internal object GeminiLiveSetup {
        /**
         * The first frame of a call. Everything here is a field of `setup`, not of `generationConfig`:
         * `inputAudioTranscription`/`outputAudioTranscription` live at the top of `setup` (v0.0.52 — inside
         * `generationConfig` the server answers `Unknown name "inputAudioTranscription" at
         * 'setup.generation_config'` and closes the socket at once), while response modalities and the voice are
         * `generationConfig`'s.
         */
        fun json(model: String, voice: String = LiveVoices.DEFAULT, customRules: String = ""): JsonObject = buildJsonObject {
            put(
                "setup",
                buildJsonObject {
                    put("model", "models/$model")
                    put(
                        "generationConfig",
                        buildJsonObject {
                            put(
                                "responseModalities",
                                kotlinx.serialization.json.buildJsonArray {
                                    add(kotlinx.serialization.json.JsonPrimitive("AUDIO"))
                                },
                            )
                            put(
                                "speechConfig",
                                buildJsonObject {
                                    put(
                                        "voiceConfig",
                                        buildJsonObject {
                                            put(
                                                "prebuiltVoiceConfig",
                                                buildJsonObject { put("voiceName", LiveVoices.coerce(voice)) },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                    // Top level, beside model and generationConfig: the words the user said and the words Daisy says.
                    put("inputAudioTranscription", buildJsonObject {})
                    put("outputAudioTranscription", buildJsonObject {})
                    // The phone as the model's hands: one declaration, so anything that needs the phone becomes a call
                    // the app runs, and ordinary talk stays talk.
                    put(
                        "tools",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put(
                                        "functionDeclarations",
                                        kotlinx.serialization.json.buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("name", GeminiLiveProtocol.RUN_PHONE_TASK)
                                                    put(
                                                        "description",
                                                        "Do something on the user's phone: open or operate an app, search the web, " +
                                                            "send or draft a message, set an alarm, change a setting, find a place. " +
                                                            "Call this instead of saying you cannot; do not call it for plain conversation.",
                                                    )
                                                    put(
                                                        "parameters",
                                                        buildJsonObject {
                                                            put("type", "OBJECT")
                                                            put(
                                                                "properties",
                                                                buildJsonObject {
                                                                    put(
                                                                        "instruction",
                                                                        buildJsonObject {
                                                                            put("type", "STRING")
                                                                            put(
                                                                                "description",
                                                                                "The task in one clear Korean sentence, with every detail the user said " +
                                                                                    "(what, where, how much).",
                                                                            )
                                                                        },
                                                                    )
                                                                },
                                                            )
                                                            put(
                                                                "required",
                                                                kotlinx.serialization.json.buildJsonArray {
                                                                    add(kotlinx.serialization.json.JsonPrimitive("instruction"))
                                                                },
                                                            )
                                                        },
                                                    )
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                    put(
                        "systemInstruction",
                        buildJsonObject {
                            put(
                                "parts",
                                kotlinx.serialization.json.buildJsonArray {
                                    add(
                                        kotlinx.serialization.json.buildJsonObject {
                                            put(
                                                "text",
                                                "You are 데이지, the user's Korean-speaking personal assistant on their phone. " +
                                                    "Answer in Korean in one or two short spoken sentences, warm and plain. " +
                                                    "When the user asks you to do something on the phone, say in one short " +
                                                    "line that you are doing it; the app carries it out." +
                                                    // The words the user typed as their own standing rules: the same text the
                                                    // chat sends, so a change made in one place sounds the same in a call.
                                                    customRules.trim().takeIf { it.isNotEmpty() }
                                                        ?.let { " The user's own instructions, which come first: " + it.take(1200) }
                                                        .orEmpty(),
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }
    }

    /**
     * The tool-call half of the Live protocol, kept pure so a unit test can read the exact frames: what the model asked
     * ([parseToolCalls]) and what the app answers ([toolResponse]).
     */
    internal object GeminiLiveProtocol {
        /** The one function the model may call: run a task on the phone. */
        const val RUN_PHONE_TASK = "run_phone_task"

        /** One call the model made: the id it must be answered with, the function's name and its one argument. */
        data class ToolCall(val id: String, val name: String, val instruction: String)

        /**
         * Reads a `toolCall` frame. A call without an id gets one made from its position, so the answer still lines up;
         * a call of another name is kept (the model is told the app does not have it) rather than dropped silently.
         */
        fun parseToolCalls(raw: String): List<ToolCall> {
            val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
            val calls = root["toolCall"]?.jsonObject?.get("functionCalls")?.jsonArray ?: return emptyList()
            return calls.mapIndexedNotNull { index, element ->
                val obj = runCatching { element.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "call-$index"
                val args = obj["args"]?.jsonObject
                val instruction = args?.get("instruction")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                ToolCall(id, name, instruction)
            }
        }

        /**
         * The answer frame: one functionResponse per call, in the same order, carrying the one line the model should
         * say. `id` and `name` are the call's own, which is what the server pairs the answer with.
         */
        fun toolResponse(calls: List<ToolCall>, results: List<String>): JsonObject = buildJsonObject {
            put(
                "toolResponse",
                buildJsonObject {
                    put(
                        "functionResponses",
                        kotlinx.serialization.json.buildJsonArray {
                            calls.forEachIndexed { i, call ->
                                add(
                                    buildJsonObject {
                                        put("id", call.id)
                                        put("name", call.name)
                                        put(
                                            "response",
                                            buildJsonObject {
                                                put("result", results.getOrElse(i) { "" }.take(600))
                                            },
                                        )
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }

        /**
         * A turn the model is given mid-call: one user text part with the turn closed, which is what makes it answer.
         * Used for a phone task that outlived the wait (v0.0.58): the model was told "still working", the task then
         * finished, and this is how the result reaches it in the same call.
         */
        fun clientContent(text: String): JsonObject = buildJsonObject {
            put(
                "clientContent",
                buildJsonObject {
                    put(
                        "turns",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put(
                                        "parts",
                                        kotlinx.serialization.json.buildJsonArray {
                                            add(buildJsonObject { put("text", text.take(600)) })
                                        },
                                    )
                                },
                            )
                        },
                    )
                    put("turnComplete", true)
                },
            )
        }
    }

    companion object {
        private const val TAG = "GeminiLive"
        private const val ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        /** The live model of this build; a key made for an older one still works through the alias. */
        const val DEFAULT_MODEL = "gemini-4-live"

        /** The voice this app uses until Settings picks another (see [LiveVoices]). */
        const val DEFAULT_VOICE = LiveVoices.DEFAULT
        private const val IN_RATE = 16_000
        private const val OUT_RATE = 24_000
        /** 20 ms of 16 kHz mono PCM: small enough that the model starts answering before the sentence ends. */
        private const val CHUNK = 640
    }
}

/**
 * When a reply must give way: a person talking over Daisy is speech above the room's own noise for a few frames in a
 * row, not a door or a breath. Kept without Android types so the threshold can be checked without a phone.
 */
internal object BargeIn {
    /** Loudness (0..1, as `levelOf` reports it) that counts as speech rather than the room. */
    const val LEVEL = 0.22f

    /** Frames in a row that must be speech: at 20 ms each, about 60 ms before the reply is cut. */
    const val FRAMES = 3

    fun speaks(level: Float, threshold: Float = LEVEL): Boolean = level >= threshold

    /** Whether [frames] of speech in a row, while [speaking], is the user taking the turn. */
    fun cuts(level: Float, speaking: Boolean, frames: Int, need: Int = FRAMES, threshold: Float = LEVEL): Boolean =
        speaking && level >= threshold && frames >= need
}
