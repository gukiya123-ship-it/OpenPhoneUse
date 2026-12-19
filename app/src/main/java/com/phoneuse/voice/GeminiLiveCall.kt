package com.phoneuse.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.phoneuse.app.AppGraph
import com.phoneuse.app.LiveDeviceController
import com.phoneuse.app.Source
import com.phoneuse.i18n.tr
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
    /**
     * The call's whole system instruction: the chat's own instruction set, its memories and open threads, and how a
     * spoken answer sounds ([CallBrain]). Composed by the caller, because only it has the settings and the memories.
     */
    private val instructions: String = "",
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
    /**
     * A turn that was spoken and answered in the call itself (no task was started): the words heard and the words
     * said, so the conversation in the chat keeps the call (v0.0.76).
     */
    private val onTurn: ((heard: String, spoken: String) -> Unit)? = null,
) : LiveVoiceCall {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val closed = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var mic: AudioRecord? = null

    /** The speaker pipeline (v0.0.71): one writer thread, large buffer, never blocks the socket's reader. */
    private var audioOut: LiveAudioOut? = null

    /** Platform echo canceller on the call's recording session, where the phone offers one (v0.0.71). */
    private var echoCancel: AcousticEchoCanceler? = null
    private var micJob: Job? = null

    // ---- The live screen (v0.0.68): a light picture of the phone goes up the same socket, so the model is looking
    // at what the user is looking at and can press what it sees. ----

    /** The loop that sends those pictures; one per call, started when the socket says setup complete. */
    private var screenPump: LiveScreenPump? = null

    /** The size of the picture the model is looking at, so a point given in its pixels can be read as one. */
    @Volatile
    private var frameWidth: Int? = null

    @Volatile
    private var frameHeight: Int? = null

    /** The server refused picture frames (a live model that takes voice only): the call goes on with voice alone. */
    @Volatile
    private var screenOff = false

    /**
     * The picture goes as `realtimeInput.video`, the live protocol's current image lane (v0.0.68). A live model that
     * answers an unknown-field error for it gets `realtimeInput.mediaChunks` instead, the older name for the same
     * blob, once — and after that the pictures stop rather than the call.
     */
    @Volatile
    private var legacyFrames = false

    /** A gesture just ran: the next picture goes up without waiting out the gap, so the model sees what it did. */
    @Volatile
    private var frameSoon = false

    @Volatile
    private var ready = false

    @Volatile
    private var muted = false

    @Volatile
    private var speaking = false

    /** Consecutive microphone frames above the speech level while a reply plays (see [BargeIn]). */
    @Volatile
    private var loud = 0

    /** The live model refused the tool `behavior` field: one retry of setup without it (v0.0.71). */
    @Volatile
    private var setupPlain = false

    /** The live model refused `FunctionResponse.scheduling`: plain tool responses from then on (v0.0.71). */
    @Volatile
    private var schedulingOff = false

    private val input = StringBuilder()
    private val output = StringBuilder()

    /**
     * The latest turns of this call (seeded chat history plus what was said during the call), kept so a reconnect
     * hands the model the context it lost (v0.0.77). At most [RECENT_KEEP] turns.
     */
    private val recentTurns = ArrayDeque<Pair<Boolean, String>>()

    /** The WebSocket client of the live line, kept for reconnects. */
    @Volatile
    private var wsClient: OkHttpClient? = null

    /** Reconnect state: the guard serialises attempts, [reconnectAttempt] resets once a socket comes up. */
    private val reconnectGuard = Any()
    private var reconnectAttempt = 0
    private var reconnectScheduled = false

    /** Audio focus and the call audio route (v0.0.77): the call keeps its sound while another app is opened. */
    private var audioManager: AudioManager? = null
    private var previousMode = AudioManager.MODE_NORMAL
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    private var hasFocus = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        hasFocus = change == AudioManager.AUDIOFOCUS_GAIN
    }

    /** Connects and opens the microphone. The call is live when [CallPhase.LISTENING] arrives. */
    override fun start() {
        audioOut = LiveAudioOut(
            onIdle = { if (!closed.get() && audioOut?.playing != true) speaking = false },
        ).also { it.start() }
        takeAudioRoute()
        connectSocket()
        scope.launch { openMicrophone() }
    }

    /**
     * Opens the live WebSocket (v0.0.77).
     *
     * The shared HTTP client carries a 180-second call timeout, and OkHttp applies a call timeout to the whole
     * lifetime of a WebSocket: a call that ran while a phone task worked was cut off three minutes in. Here the call
     * timeout is off, and a ping every [PING_MS] keeps the NAT mapping alive and notices a dead network at once.
     */
    private fun connectSocket() {
        if (closed.get()) return
        val client = wsClient ?: AppGraph.http.newBuilder()
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .pingInterval(PING_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
            .also { wsClient = it }
        val request = Request.Builder()
            // A key copied with a line break would make an invalid URL (v0.0.56, see com.phoneuse.app.KeyText).
            .url("$ENDPOINT?key=" + com.phoneuse.app.KeyText.key(apiKey))
            .build()
        socket = client.newWebSocket(request, listener)
    }

    /** The call's own audio route and focus: a call keeps its sound when the user opens another app mid-call. */
    private fun takeAudioRoute() {
        val am = runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull() ?: return
        if (audioManager == null) {
            audioManager = am
            previousMode = am.mode
            runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        }
        requestFocus()
    }

    private fun requestFocus() {
        val am = audioManager ?: return
        runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = (focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build()).also { focusRequest = it }
            hasFocus = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    override fun setMuted(value: Boolean) {
        muted = value
    }

    /**
     * Hands the model something it did not ask for — the end of a phone task it was told was still running — as a
     * user turn, so it says the result in its own voice (v0.0.58). A socket that is not up drops it: the call is on
     * the app's own voice then, and that voice reads the reply itself.
     */
    override fun tell(text: String) {
        val said = text.trim()
        if (said.isEmpty() || closed.get() || !ready) return
        val frame = GeminiLiveProtocol.clientContent(said)
        runCatching { socket?.send(frame.toString()) }
    }

    /** Cuts the reply being spoken; the next turn is heard from the first word. */
    override fun stopSpeaking() {
        speaking = false
        loud = 0
        audioOut?.clear()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ready = false
        audioManager?.let { am ->
            runCatching { focusRequest?.let { am.abandonAudioFocusRequest(it) } }
            runCatching { am.mode = previousMode }
        }
        audioManager = null
        hasFocus = false
        screenPump?.cancel()
        screenPump = null
        micJob?.cancel()
        runCatching { mic?.stop() }
        runCatching { mic?.release() }
        mic = null
        runCatching { echoCancel?.enabled = false }
        runCatching { echoCancel?.release() }
        echoCancel = null
        audioOut?.close()
        audioOut = null
        runCatching { socket?.close(1000, "call ended") }
        socket = null
        scope.cancel()
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (webSocket !== socket) return
            webSocket.send(setup().toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket) return
            handle(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (webSocket !== socket) return
            handle(bytes.utf8())
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (closed.get() || webSocket !== socket) return
            Log.w(TAG, "live call failed", t)
            // A refused key is not a dropped line: the call ends and says so.
            if (response?.code == 401 || response?.code == 403) {
                onError(tr("The Gemini Live key was refused. Check it in Settings.", "Gemini Live 키가 거절됐어요. 설정에서 확인해 주세요."))
                return
            }
            scheduleReconnect("failure: ${t.message ?: t.javaClass.simpleName}")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== socket) return
            ready = false
            if (!closed.get()) scheduleReconnect("closed $code")
        }
    }

    /**
     * Reconnects the live line after a drop (v0.0.77): a call working a phone task used to end on the first socket
     * error. The new socket sends the same setup, then replays the latest turns so the model carries on with the
     * conversation it was in. Attempts back off ([RECONNECT_DELAYS]); only the last one gives up and calls [onError].
     */
    private fun scheduleReconnect(reason: String) {
        if (closed.get()) return
        val attempt: Int
        synchronized(reconnectGuard) {
            if (reconnectScheduled) return
            reconnectAttempt++
            attempt = reconnectAttempt
            if (attempt > RECONNECT_DELAYS.size) {
                reconnectAttempt = 0
                onError(tr("The live call dropped. Say it again, or use the app's own voice.", "실시간 통화가 끊겼어요. 다시 말하거나 앱 음성으로 통화해 주세요."))
                return
            }
            reconnectScheduled = true
        }
        ready = false
        Log.w(TAG, "live call reconnecting after $reason (attempt $attempt)")
        onPhase(CallPhase.STARTING)
        scope.launch {
            delay(RECONNECT_DELAYS[attempt - 1])
            if (closed.get()) return@launch
            synchronized(reconnectGuard) { reconnectScheduled = false }
            runCatching { connectSocket() }
        }
    }

    /** Keeps one turn for the reconnect context. */
    private fun rememberTurn(user: Boolean, text: String) {
        val said = text.trim()
        if (said.isEmpty()) return
        synchronized(recentTurns) {
            recentTurns.addLast(user to said.take(GeminiLiveProtocol.HISTORY_TURN_MAX))
            while (recentTurns.size > RECENT_KEEP) recentTurns.removeFirst()
        }
    }

    /** True once the model chose `run_phone_task` for this turn: the transcription router must not run it twice. */
    @Volatile
    private var toolChoseTurn = false

    private fun setup(): JsonObject = GeminiLiveSetup.json(model, voice, instructions, behavior = !setupPlain)

    /**
     * The conversation the call is in, as the turns before it began (v0.0.76): the chat's own last messages go up the
     * socket before the first sentence, so "그거 어떻게 됐어" on a call knows what "그거" is. A turn with text but no
     * model turn is sent as a user turn; the model's own answers are sent as its turns.
     */
    override fun seed(turns: List<Pair<Boolean, String>>) {
        if (turns.isEmpty() || closed.get()) return
        val kept = turns.takeLast(RECENT_KEEP)
        synchronized(recentTurns) {
            recentTurns.clear()
            for ((user, text) in kept) if (text.isNotBlank()) recentTurns.addLast(user to text.trim().take(GeminiLiveProtocol.HISTORY_TURN_MAX))
        }
        val frame = GeminiLiveProtocol.historyFrame(kept)
        runCatching { socket?.send(frame.toString()) }
    }

    private fun handle(raw: String) {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        if (root.containsKey("goAway")) {
            // The server is about to end this session: move to a new one now, before it closes (v0.0.77).
            scheduleReconnect("goAway")
            return
        }
        if (root.containsKey("setupComplete")) {
            ready = true
            synchronized(reconnectGuard) { reconnectAttempt = 0 }
            onPhase(CallPhase.LISTENING)
            startScreen()
            // After a reconnect the latest turns are replayed as open context, so the model carries on with the
            // conversation it was in (on the first connection nothing has been said yet: empty, nothing sent).
            val turns = synchronized(recentTurns) { recentTurns.toList() }
            if (turns.isNotEmpty()) runCatching { socket?.send(GeminiLiveProtocol.historyFrame(turns).toString()) }
            input.clear()
            output.clear()
            return
        }
        if (root.containsKey("error")) {
            val message = root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            // A live model that will not take pictures answers an image frame with an error naming its field or mime
            // type. The call is worth more than the pictures: the older field is tried once, then they stop
            // altogether and the voice goes on (v0.0.68).
            if (message != null && LiveReject.imageRefused(message)) {
                if (!legacyFrames) {
                    legacyFrames = true
                    Log.w(TAG, "the live model refused the video field; trying mediaChunks: $message")
                } else {
                    screenOff = true
                    Log.w(TAG, "the live model refused picture frames: $message")
                }
                return
            }
            if (message != null && !setupPlain && GeminiLiveProtocol.behaviorRefused(message)) {
                setupPlain = true
                Log.w(TAG, "the live model refused the behavior field; resending setup without it: $message")
                runCatching { socket?.send(setup().toString()) }
                return
            }
            if (message != null && !schedulingOff && GeminiLiveProtocol.schedulingRefused(message)) {
                schedulingOff = true
                Log.w(TAG, "the live model refused response scheduling; plain tool responses from now on: $message")
                return
            }
            if (message != null) onError(message)
            return
        }
        // The model asking the phone to act (v0.0.71): each call runs in its own coroutine and is answered when it
        // finishes. Tools are declared NON_BLOCKING, so the model keeps talking and listening meanwhile; a slow
        // phone task never holds back a fast tap or the audio channel, and the result comes back WHEN_IDLE so it
        // does not cut off the user mid-sentence.
        if (root.containsKey("toolCall")) {
            val calls = GeminiLiveProtocol.parseToolCalls(raw)
            if (calls.isNotEmpty()) {
                toolChoseTurn = true
                val run = onToolTask
                calls.forEach { call ->
                    scope.launch {
                        val result = answer(call, run)
                        val scheduling = if (schedulingOff) null else GeminiLiveProtocol.SCHEDULING_WHEN_IDLE
                        val frame = GeminiLiveProtocol.toolResponse(listOf(call), listOf(result), scheduling)
                        runCatching { socket?.send(frame.toString()) }
                        // The screen may have moved under the model's own hands: it sees the result at once.
                        frameSoon = true
                    }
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
            loud = 0
            audioOut?.clear()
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
            val reply = output.toString().trim()
            input.clear()
            output.clear()
            if (said.isNotEmpty()) rememberTurn(true, said)
            if (reply.isNotEmpty()) rememberTurn(false, reply)
            // The model's own tool call already ran the task: the transcription router would run it a second time.
            val usedTool = toolChoseTurn
            toolChoseTurn = false
            val routed = said.isNotEmpty() && !usedTool && route(said)
            // v0.0.76: a turn the live voice answered by itself is still a turn of this conversation. It is written
            // into the chat (and so into the memory the next run reads) instead of living only in the speaker.
            if (said.isNotEmpty() && !usedTool && !routed) {
                runCatching { onTurn?.invoke(said, reply) }
            }
        }
    }

    /**
     * A finished sentence: an instruction goes to the agent, a question was already answered by the live voice.
     * True when the agent took it — it stores the words and its reply in the conversation itself (v0.0.76), so the
     * call does not store that turn twice; false means the live voice answered alone and the turn is still only in
     * the air, which is what [onTurn] is for.
     */
    private fun route(said: String): Boolean {
        val way = CallRoute.way(
            said,
            busy = AppGraph.runner.running.value,
            waitingOnCard = AppGraph.runner.chatGate.card.value != null,
        )
        if (way != CallRoute.Way.AGENT) return false
        val conversation = AppGraph.runner.activeConversation.value ?: AppGraph.shownConversation
        return runCatching { AppGraph.runner.sendOrSteer(conversation, said, Source.APP) }.getOrDefault(false)
    }

    /**
     * Sends a light picture of the screen up the call, so the model is looking at the phone while the user talks
     * (v0.0.68). One frame a second at most, a still screen refreshed every few seconds, nothing at all on a screen
     * that is not ours to send (see [LiveScreenGuard]) — and nothing on a call whose user asked Settings › 모델에 보내는
     * 화면 내용 for text only.
     *
     * The element tree is read before the picture, not after: our own app is a screen the picture never leaves the
     * phone for. v0.0.69 sends a password, PIN or card screen too — the call may work on it like on any other.
     */
    private fun startScreen() {
        if (screenPump != null || screenOff) return
        val pump = LiveScreenPump(
            scope = scope,
            active = { ready && !screenOff && !closed.get() },
            busy = { AppGraph.runner.running.value },
            flickerFree = { runCatching { LiveDeviceController.windowCaptureReady() }.getOrDefault(false) },
            consumeSoon = {
                val s = frameSoon
                frameSoon = false
                s
            },
            maySend = {
                // The package in front is read from the active window (cheap); a null falls back to a snapshot.
                val pkg = runCatching { LiveDeviceController.activePackageName() }.getOrNull()
                val own = if (pkg != null) {
                    pkg == context.packageName
                } else {
                    runCatching { LiveDeviceController.snapshot() }.getOrNull()?.ownAppInFront ?: false
                }
                // v0.0.69 sends a password, PIN or card screen too; v0.0.68 never sends our own app (it shows the keys).
                LiveScreenGuard.sends(own)
            },
            onSize = { w0, h0 ->
                val w = minOf(w0, LiveFrame.MAX_WIDTH).coerceAtLeast(1)
                frameWidth = w
                frameHeight = (h0.toLong() * w / w0.coerceAtLeast(1)).toInt().coerceAtLeast(1)
            },
            capture = { runCatching { LiveDeviceController.liveFrame(LiveFrame.MAX_WIDTH, LiveFrame.QUALITY) }.getOrNull() },
            send = { jpeg ->
                val frame = GeminiLiveProtocol.imageFrame(jpeg, legacy = legacyFrames)
                runCatching { socket?.send(frame.toString()) }
                frameSoon = false
            },
        )
        screenPump = pump
        pump.start()
    }

    /** What one function call of the model's turn came to, as the one line it hears back. */
    private suspend fun answer(call: GeminiLiveProtocol.ToolCall, run: (suspend (String) -> String)?): String =
        when {
            call.name == GeminiLiveProtocol.RUN_PHONE_TASK -> when {
                run == null -> tr("The phone cannot take tasks in this call.", "이 통화에서는 폰 작업을 실행할 수 없어요.")
                call.instruction.isBlank() -> tr("I did not catch what to do.", "무엇을 할지 못 들었어요.")
                else -> runCatching { run(call.instruction) }
                    .getOrElse { tr("The task could not run.", "작업을 실행하지 못했어요.") }
            }
            call.name in LiveTools.DIRECT -> direct(call)
            else -> tr("This call cannot do that.", "이 통화에서는 그건 못 해요.")
        }

    /**
     * A fast action, done here through the same accessibility engine a step uses: about a second from the model's tool
     * call to the touch on the screen, with the same pointer drawn on it ([com.phoneuse.overlay.TouchMarks] through the
     * controller), instead of a whole agent loop being planned around it.
     */
    private suspend fun direct(call: GeminiLiveProtocol.ToolCall): String {
        val command = LiveTools.command(call.name, call.args, frameWidth, frameHeight)
            ?: return tr(
                "I did not catch that point or those words. Give a point on the 0-1000 screen scale.",
                "좌표나 문장을 못 알아들었어요. 0~1000 기준 좌표로 다시 말해 주세요.",
            )
        return when (command) {
            is LiveCommand.Tap -> tapAt(command.x, command.y)
            is LiveCommand.Swipe -> swipeTo(command)
            is LiveCommand.Scroll -> if (act { LiveDeviceController.scroll(null, command.direction) }) {
                tr("Moved ${command.direction}. Done.", "${directionWord(command.direction)} 했어요.")
            } else {
                tr("The screen did not move.", "화면이 움직이지 않았어요.")
            }
            is LiveCommand.Type -> typeText(command)
            LiveCommand.Back -> if (act { LiveDeviceController.globalAction(com.phoneuse.agent.GlobalAction.BACK) }) {
                tr("Went back.", "뒤로 갔어요.")
            } else {
                tr("The back press did not go through.", "뒤로 가기가 안 먹었어요.")
            }
            is LiveCommand.Steer -> steerTask(command.instruction)
            LiveCommand.StopTask -> {
                runCatching { AppGraph.runner.stop() }
                tr("Stopped the task.", "작업을 멈췄어요.")
            }
            is LiveCommand.Point -> pointAt(command)
            is LiveCommand.Draw -> drawMarks(command)
            LiveCommand.ClearMarks -> {
                LiveDeviceController.clearGuide()
                tr("Cleared the marks on the screen.", "화면 표시를 지웠어요.")
            }
        }
    }

    /**
     * Click-through ink the live model asked for (v0.0.80): the same marks guide_screen draws, placed from the 0-1000
     * coordinates of the screen it sees. The layer takes no touch, so the user's finger — and the model's own taps —
     * still reach the app underneath.
     */
    private suspend fun drawMarks(command: LiveCommand.Draw): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val items = try {
            com.phoneuse.agent.GuidePlan.live(
                size.first,
                size.second,
                buildJsonObject { put("marks", command.marks) },
                command.seconds,
            )
        } catch (e: IllegalArgumentException) {
            return tr("I did not catch that drawing (${e.message}).", "그리기를 못 알아들었어요 (${e.message}).")
        }
        return if (act { LiveDeviceController.guide(items, replace = true) }) {
            val what = com.phoneuse.agent.GuidePlan.describe(items)
            tr("Drew $what on the screen.", "화면에 $what 표시했어요.")
        } else {
            tr("I could not draw on the screen.", "화면에 그리지 못했어요.")
        }
    }

    /**
     * An arrow and a ring at a point of the screen, and nothing pressed (v0.0.73): the click-through guide layer draws
     * it over whatever app the user is in, so "거기 눌러" becomes "여기" without her finger getting in the way.
     */
    private suspend fun pointAt(command: LiveCommand.Point): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(command.x, size.first)
        val py = LivePoint.px(command.y, size.second)
        val marks = listOf(
            com.phoneuse.overlay.GuideItem.point(px, py, command.label),
            com.phoneuse.overlay.GuideItem.ripple(px, py),
        )
        return if (act { LiveDeviceController.guide(marks) }) {
            tr("Pointed at it ($px, $py).", "화면에 짚어 줬어요 ($px, $py).")
        } else {
            tr("I could not point at the screen.", "화면에 짚지 못했어요.")
        }
    }

    private suspend fun tapAt(x: Int, y: Int): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(x, size.first)
        val py = LivePoint.px(y, size.second)
        return if (act { LiveDeviceController.tap(px, py) }) {
            // The pixels are said back so a point read off the picture in the wrong scale is visible in the log.
            tr("Tapped ($px, $py).", "눌렀어요 (${px}, ${py}).")
        } else {
            tr("The tap did not go through.", "누르기가 안 먹었어요.")
        }
    }

    private suspend fun swipeTo(command: LiveCommand.Swipe): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val x1 = LivePoint.px(command.x1, size.first)
        val y1 = LivePoint.px(command.y1, size.second)
        val x2 = LivePoint.px(command.x2, size.first)
        val y2 = LivePoint.px(command.y2, size.second)
        return if (act { LiveDeviceController.swipe(x1, y1, x2, y2, command.durationMs.toLong()) }) {
            tr("Swiped ($x1, $y1) to ($x2, $y2).", "밀었어요 ($x1, $y1) → ($x2, $y2).")
        } else {
            tr("The swipe did not go through.", "미는 게 안 먹었어요.")
        }
    }

    /**
     * Words into the field with the caret. A screen with no field is said so plainly rather than typed into nothing:
     * the model taps the field it can see first, then says the words.
     */
    private suspend fun typeText(command: LiveCommand.Type): String {
        val snap = runCatching { LiveDeviceController.snapshot() }.getOrNull()
            ?: return tr("I cannot read the screen yet.", "아직 화면을 못 읽어요.")
        val field = LiveField.target(snap.roots)
            ?: return tr(
                "There is no field to type into. Tap the field first, then say the words.",
                "입력칸이 없어요. 먼저 입력칸을 누르고 다시 말해 주세요.",
            )
        if (!act { LiveDeviceController.setText(field, command.text) }) {
            return tr("Typing did not go through.", "입력이 안 됐어요.")
        }
        if (command.enter) act { LiveDeviceController.imeEnter(field) }
        return if (command.enter) tr("Typed it and pressed enter.", "입력하고 엔터 눌렀어요.") else tr("Typed it.", "입력했어요.")
    }

    /**
     * A new instruction for the task that is already running; with nothing running it becomes the task itself, so
     * "아니 그거 말고" mid-call never lands on nothing.
     */
    private suspend fun steerTask(instruction: String): String {
        if (runCatching { AppGraph.runner.steer(instruction) }.getOrDefault(false)) {
            return tr("Told the running task.", "진행 중인 작업에 새 지시를 넣었어요.")
        }
        val started = runCatching { AppGraph.runner.steerOrSend(instruction) }.getOrDefault(false)
        return if (started) tr("Started that.", "그걸 새로 시작했어요.")
        else tr("The phone could not take it.", "폰이 지금 그걸 못 받아요.")
    }

    /** One engine action, its failure a line instead of an exception in the middle of a call. */
    private suspend fun act(block: suspend () -> Boolean): Boolean =
        runCatching { block() }.getOrDefault(false)

    /** "down" for the model's line and "밑으로" for the user's. */
    private fun directionWord(direction: String): String = when (direction) {
        "up" -> tr("Scrolled up", "위로")
        "left" -> tr("Scrolled left", "왼쪽으로")
        "right" -> tr("Scrolled right", "오른쪽으로")
        else -> tr("Scrolled down", "밑으로")
    }

    /** Queues a chunk for the dedicated playback thread: the socket reader never waits on the audio device. */
    private fun speak(pcm: ByteArray) {
        if (closed.get()) return
        if (!hasFocus) requestFocus()
        speaking = true
        onPhase(CallPhase.SPEAKING)
        audioOut?.enqueue(pcm)
    }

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
        // v0.0.71: the platform's echo canceller on this recording session where the phone offers one, so
        // Daisy's own speaker sound comes back far quieter and does not cut her off mid-sentence.
        echoCancel = runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            } else {
                null
            }
        }.getOrNull()
        val buffer = ByteArray(CHUNK)
        // v0.0.73: the echo guard. While a reply plays, and for its tail after the last frame, the microphone's audio is
        // not sent at all — silence of the same length goes up instead, so the stream stays continuous (v0.0.58) while
        // Daisy never hears her own voice through the speaker and cuts her own sentence off. The microphone is still
        // heard for a real barge-in, and what it held back is sent when the user takes the turn.
        val echo = EchoGuard()
        val silence = ByteArray(buffer.size)
        val held = ArrayDeque<ByteArray>()
        var lastPlayedAt = 0L
        micJob = scope.launch {
            // The room's own level while Daisy is silent; a loud room lifts the barge-in bar a little.
            var ambient = 0f
            while (isActive && !closed.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val level = levelOf(buffer, read)
                onLevel(level)
                val now = android.os.SystemClock.elapsedRealtime()
                val playing = speaking || audioOut?.playing == true
                // A microphone the call is not listening through (muted, or a socket that is not open yet) is not a
                // turn (v0.0.75): none of its frames go up, so none of them may count as a barge-in either. Read
                // after the guard, the room's noise was routed, held and — after six frames over the bar — cut Daisy
                // off mid-sentence, and the frames held for a cut-in that never reached her ears fired up the socket
                // in a spike. The guard starts over for when the microphone is heard again, and what it held is the
                // echo of a reply nobody was listening to.
                if (muted || !ready) {
                    if (playing) lastPlayedAt = now
                    echo.reset()
                    held.clear()
                    continue
                }
                if (playing) lastPlayedAt = now
                if (!playing && level <= BargeIn.AMBIENT_CEIL) {
                    ambient += (level - ambient) * BargeIn.AMBIENT_ALPHA
                }
                // Barge-in (v0.0.71), heard here rather than waited for: the reply stops only on a steady, loud
                // voice over it — a higher bar and six frames in a row, above the silent room's floor, so speaker
                // echo or a small noise no longer cuts Daisy off mid-word. The server's own `interrupted` still
                // arrives as before. While nobody is speaking the streak stays at zero, so it cannot be pre-loaded.
                val frame = buffer.copyOf(read)
                val route = echo.route(
                    playing = playing,
                    sinceSpeechMs = if (lastPlayedAt == 0L) Long.MAX_VALUE else now - lastPlayedAt,
                    level = level,
                    bar = BargeIn.threshold(ambient),
                )
                if (route == EchoGuard.Route.INTERRUPT) {
                    // The user is talking over the reply: stop it, and send the frames the guard held back so the
                    // first syllable is not lost (v0.0.73).
                    cutIn()
                    lastPlayedAt = 0L
                    while (held.isNotEmpty()) sendAudio(held.removeFirst())
                }
                val out = when (route) {
                    EchoGuard.Route.SEND -> frame
                    EchoGuard.Route.MUTE -> {
                        echo.keep(held, frame)
                        // The whole frame's worth of silence, always: a partial read is padded rather than allocated
                        // again on every frame of a reply (fifty a second is fifty objects the call does not need).
                        silence
                    }
                    EchoGuard.Route.INTERRUPT -> frame
                }
                sendAudio(out)
            }
        }
    }

    /**
     * One microphone frame up the call's socket, as `realtimeInput.audio`. Every frame goes up, the quiet ones
     * included (v0.0.58): the server's own voice detection ends a sentence on the silence it hears, and a stream that
     * stopped on a quiet stretch never told it the sentence was over. v0.0.73 sends silence rather than nothing while
     * a reply plays, so the stream is just as continuous and the echo is not in it.
     */
    private fun sendAudio(frame: ByteArray) {
        if (closed.get() || frame.isEmpty()) return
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

    /**
     * The user started talking while Daisy was speaking: drop what is still queued for the speaker and go back to
     * listening at once. The model's own `interrupted` event, when it comes, then finds nothing left to stop.
     */
    private fun cutIn() {
        speaking = false
        loud = 0
        audioOut?.clear()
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
         *
         * [behavior] marks every tool `NON_BLOCKING` (v0.0.71): the model keeps listening and talking while a
         * tool runs, instead of pausing the call until its response arrives.
         */
        fun json(
            model: String,
            voice: String = LiveVoices.DEFAULT,
            instructions: String = "",
            behavior: Boolean = true,
        ): JsonObject = buildJsonObject {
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
                    // The phone as the model's hands (v0.0.68): the fast tools it aims itself at what it sees on the
                    // screen, and one task call for work that takes many steps.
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
                                                    if (behavior) put("behavior", "NON_BLOCKING")
                                                    put(
                                                        "description",
                                                        "Do something that takes several steps, on this phone or on the user's PC: open " +
                                                            "an app and go through it, search the web, send or draft a message, set an " +
                                                            "alarm, change a setting, find a place, fill a form, read or write a calendar, " +
                                                            "or work on the PC (its screen, click, typing, keys, windows, files, shell, " +
                                                            "Aside). It runs on the same assistant as the chat, with every tool the chat " +
                                                            "has, in the conversation this call is in. Use tap_screen, swipe_screen, " +
                                                            "type_text and press_back instead for one press or one scroll you can already " +
                                                            "see. Call a tool instead of saying you cannot; do not call one for plain " +
                                                            "conversation.",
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
                                            // A point on the screen the model is looking at, on the 0..1000 scale of the
                                            // picture it just saw (the same scale Gemini uses for boxes).
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.TAP_SCREEN,
                                                    description = "Tap one point on the screen you can see: a close or X button, a chip, " +
                                                        "an item, a field. x and y are on a 0-1000 scale of the screen (0,0 is the top-left " +
                                                        "corner, 1000,1000 the bottom-right), not pixels of the picture. Use this for a " +
                                                        "single press the user asked for; it lands in about a second.",
                                                    properties = mapOf(
                                                        "x" to integer("Left to right, 0-1000."),
                                                        "y" to integer("Top to bottom, 0-1000."),
                                                    ),
                                                    required = listOf("x", "y"),
                                                ),
                                            )
                                            // A list moved, or a drag across the screen.
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.SWIPE_SCREEN,
                                                    description = "Move the screen. Give direction to scroll the page you see (down shows " +
                                                        "what is below), or a start and an end point on the same 0-1000 scale to drag.",
                                                    properties = mapOf(
                                                        "direction" to string("up, down, left or right."),
                                                        "x" to integer("Start, left to right 0-1000."),
                                                        "y" to integer("Start, top to bottom 0-1000."),
                                                        "to_x" to integer("End, left to right 0-1000."),
                                                        "to_y" to integer("End, top to bottom 0-1000."),
                                                        "duration_ms" to integer("How long the drag takes; about 260 is a natural flick."),
                                                    ),
                                                    required = emptyList(),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.TYPE_TEXT,
                                                    description = "Type into the field that has the caret, or the only field on the screen. " +
                                                        "The words are typed as written, in Korean too. Set enter true to also press the " +
                                                        "keyboard's enter (a search box, a message).",
                                                    properties = mapOf(
                                                        "text" to string("The exact words to type."),
                                                        "enter" to bool("Also press enter afterwards."),
                                                    ),
                                                    required = listOf("text"),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.PRESS_BACK,
                                                    description = "Press the system back (leave a screen, a keyboard or a dialog).",
                                                    properties = emptyMap(),
                                                    required = emptyList(),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.POINT_SCREEN,
                                                    description = "Point at something on the screen instead of pressing it: the " +
                                                        "user sees an arrow, a ring and your label over the app, and presses it himself. x " +
                                                        "and y are on the 0-1000 scale of the screen (0,0 is the top-left). Use it when " +
                                                        "he asked where something is or asked to be shown how.",
                                                    properties = mapOf(
                                                        "x" to integer("Left to right, 0-1000."),
                                                        "y" to integer("Top to bottom, 0-1000."),
                                                        "label" to string("Two or three Korean words to show with the arrow, e.g. \"여기를 누르세요\"."),
                                                    ),
                                                    required = listOf("x", "y"),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.DRAW_SCREEN,
                                                    description = "Draw click-through ink on the user's screen while you talk, pressing " +
                                                        "nothing: a box, a highlighted circle, an arrow, a pointer, a floating text " +
                                                        "bubble, a freehand line or a tap ripple. x/y and to_x/to_y are on the 0-1000 " +
                                                        "scale of the screen you see. Give one or more marks; they fade after " +
                                                        "seconds (default 8). The user's own finger still reaches the app underneath.",
                                                    properties = mapOf(
                                                        "marks" to liveMarksArray(),
                                                        "seconds" to integer("How long the marks stay, 1-60 (default 8)."),
                                                    ),
                                                    required = listOf("marks"),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.CLEAR_SCREEN,
                                                    description = "Take every ink mark off the user's screen right now.",
                                                    properties = emptyMap(),
                                                    required = emptyList(),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.STEER_TASK,
                                                    description = "Change what the phone task that is already running should do, in the " +
                                                        "middle of it: \"no, the other one\", \"stop scrolling, tap the first one\". The task " +
                                                        "keeps going with this instead of starting over.",
                                                    properties = mapOf(
                                                        "instruction" to string("The new instruction, one Korean sentence."),
                                                    ),
                                                    required = listOf("instruction"),
                                                ),
                                            )
                                            add(
                                                liveTool(
                                                    behavior = behavior,
                                                    name = LiveTools.STOP_TASK,
                                                    description = "Stop the phone task that is running now. Nothing is undone.",
                                                    properties = emptyMap(),
                                                    required = emptyList(),
                                                ),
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
                                            put("text", instructions.ifBlank { CallBrain.instructions() })
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }

        /**
         * One declaration of the fast tools (v0.0.68): the name, what it is for, and its arguments. All of them are
         * answered on the same socket as `run_phone_task`, so the model has one place to look.
         */
        /** The marks array of draw_screen: the same shapes as guide_screen, on the live 0-1000 screen scale. */
        private fun liveMarksArray(): JsonObject = buildJsonObject {
            put("type", "ARRAY")
            put("description", "1 to ${com.phoneuse.agent.GuidePlan.MAX_MARKS} marks.")
            put(
                "items",
                buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put("kind", string("box (default), circle, arrow, point, underline, text, line or ripple."))
                            put("x", integer("Left to right, 0-1000."))
                            put("y", integer("Top to bottom, 0-1000."))
                            put("to_x", integer("End x (box/circle edge, arrow tip), 0-1000."))
                            put("to_y", integer("End y (box/circle edge, arrow tip), 0-1000."))
                            put("radius", integer("Radius for a circle given with x and y, 0-1000."))
                            put("text", string("Words for a text mark."))
                            put("label", string("Short words shown with the mark."))
                            put(
                                "points",
                                buildJsonObject {
                                    put("type", "ARRAY")
                                    put("description", "For a line: [x, y] pairs on the 0-1000 scale.")
                                    put(
                                        "items",
                                        buildJsonObject {
                                            put("type", "ARRAY")
                                            put("items", buildJsonObject { put("type", "INTEGER") })
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }

        private fun liveTool(
            behavior: Boolean,
            name: String,
            description: String,
            properties: Map<String, JsonObject>,
            required: List<String>,
        ): JsonObject = buildJsonObject {
            put("name", name)
            if (behavior) put("behavior", "NON_BLOCKING")
            put("description", description)
            put(
                "parameters",
                buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            properties.forEach { (key, schema) -> put(key, schema) }
                        },
                    )
                    if (required.isNotEmpty()) {
                        put(
                            "required",
                            kotlinx.serialization.json.buildJsonArray {
                                required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                            },
                        )
                    }
                },
            )
        }

        private fun integer(description: String): JsonObject = buildJsonObject {
            put("type", "INTEGER")
            put("description", description)
        }

        private fun string(description: String): JsonObject = buildJsonObject {
            put("type", "STRING")
            put("description", description)
        }

        private fun bool(description: String): JsonObject = buildJsonObject {
            put("type", "BOOLEAN")
            put("description", description)
        }
    }

    /**
     * The tool-call half of the Live protocol, kept pure so a unit test can read the exact frames: what the model asked
     * ([parseToolCalls]), the picture that goes up ([imageFrame]) and what the app answers ([toolResponse]).
     */
    internal object GeminiLiveProtocol {
        /** The one function the model may call: run a task on the phone. */
        const val RUN_PHONE_TASK = "run_phone_task"

        /** A finished tool's answer is delivered in a natural pause, not over the user's sentence (v0.0.71). */
        const val SCHEDULING_WHEN_IDLE = "WHEN_IDLE"

        /** True when a server error says the `behavior` field on a declaration is not known (v0.0.71 retry). */
        fun behaviorRefused(message: String): Boolean = refusedField(message, "behavior")

        /** True when a server error says `FunctionResponse.scheduling` is not supported (v0.0.71 fallback). */
        fun schedulingRefused(message: String): Boolean = refusedField(message, "scheduling")

        private fun refusedField(message: String, field: String): Boolean {
            if (!message.contains(field, ignoreCase = true)) return false
            return listOf("unknown", "invalid", "unexpected", "not recognized", "not supported", "cannot find", "no such")
                .any { message.contains(it, ignoreCase = true) }
        }

        /** One call the model made: the id it must be answered with, the function's name, its one argument and the rest. */
        data class ToolCall(
            val id: String,
            val name: String,
            val instruction: String,
            /** Every argument as the model sent it, for the fast tools that take a point or a direction. */
            val args: JsonObject = JsonObject(emptyMap()),
        )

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
                ToolCall(id, name, instruction, args ?: JsonObject(emptyMap()))
            }
        }

        /**
         * A picture of the screen, up the same socket as the microphone (v0.0.68). `realtimeInput.video` is the live
         * protocol's image lane (a sampled frame at ~1 fps, mime type `image/jpeg`); [legacy] sends the same blob as
         * `realtimeInput.mediaChunks`, which older live models took before `video` existed.
         */
        fun imageFrame(jpeg: ByteArray, mimeType: String = "image/jpeg", legacy: Boolean = false): JsonObject =
            buildJsonObject {
                put(
                    "realtimeInput",
                    buildJsonObject {
                        val blob = buildJsonObject {
                            put("mimeType", mimeType)
                            put("data", java.util.Base64.getEncoder().encodeToString(jpeg))
                        }
                        if (legacy) {
                            put("mediaChunks", kotlinx.serialization.json.buildJsonArray { add(blob) })
                        } else {
                            put("video", blob)
                        }
                    },
                )
            }

        /**
         * The answer frame: one functionResponse per call, in the same order, carrying the one line the model should
         * say. `id` and `name` are the call's own, which is what the server pairs the answer with. [scheduling] is
         * `WHEN_IDLE` for a non-blocking tool result (v0.0.71), or null when the model refused the field.
         */
        fun toolResponse(calls: List<ToolCall>, results: List<String>, scheduling: String? = SCHEDULING_WHEN_IDLE): JsonObject =
            buildJsonObject {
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
                                            if (scheduling != null) put("scheduling", scheduling)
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
         * The turns the conversation already had, sent once when the call opens (v0.0.76): the same conversation the
         * chat holds, so a call that starts with "그거 어떻게 됐어" knows what "그거" is. Each pair is the turn's role
         * (true = the user) and its words; the turn stays open (`turnComplete` false) so the model takes this as
         * context to continue, not as something to answer.
         */
        fun historyFrame(turns: List<Pair<Boolean, String>>): JsonObject = buildJsonObject {
            put(
                "clientContent",
                buildJsonObject {
                    put(
                        "turns",
                        kotlinx.serialization.json.buildJsonArray {
                            turns.forEach { (user, text) ->
                                val said = text.trim()
                                if (said.isEmpty()) return@forEach
                                add(
                                    buildJsonObject {
                                        put("role", if (user) "user" else "model")
                                        put(
                                            "parts",
                                            kotlinx.serialization.json.buildJsonArray {
                                                add(buildJsonObject { put("text", said.take(HISTORY_TURN_MAX)) })
                                            },
                                        )
                                    },
                                )
                            }
                        },
                    )
                    put("turnComplete", false)
                },
            )
        }

        /** How much of one earlier turn goes up with a call: enough for "그거" to have a referent. */
        const val HISTORY_TURN_MAX = 300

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
        /** 20 ms of 16 kHz mono PCM: small enough that the model starts answering before the sentence ends. */
        private const val CHUNK = 640

        /** How often the screen loop looks at the phone: fine enough to notice a change, coarse enough to cost nothing. */
        private const val SCREEN_TICK_MS = 250L

        /** WebSocket keepalive ping: keeps NAT open and notices a dead line long before a user gives up. */
        private const val PING_MS = 10_000L

        /** Reconnect waits after a dropped socket: first try at once, then backing off; the last gives up. */
        private val RECONNECT_DELAYS = longArrayOf(0L, 300L, 800L, 1_500L, 2_500L)

        /** How many recent turns are replayed as context after a reconnect. */
        private const val RECENT_KEEP = 10
    }
}

/**
 * When a reply must give way: a person talking over Daisy is speech above the room's own noise and above her own
 * speaker echo for several frames in a row, not a door, a breath or a word from the speaker (v0.0.71). Kept without
 * Android types so the threshold can be checked without a phone.
 */
internal object BargeIn {
    /**
     * Loudness (0..1, as `levelOf` reports it) that counts as the user speaking over Daisy. Raised from 0.22 to 0.42
     * in v0.0.71: the old bar sat below a loud speaker echo, so Daisy cut herself off mid-sentence.
     */
    const val LEVEL = 0.42f

    /** Frames in a row that must be speech: six 20 ms frames = 120 ms of a steady voice before the reply is cut. */
    const val FRAMES = 6

    /** How far the threshold sits above the silent room's own floor, so steady echo never reaches it. */
    const val ECHO_MARGIN = 0.08f

    /** How fast the silent-room floor follows the microphone (20 ms frames, about a second). */
    const val AMBIENT_ALPHA = 0.05f

    /** Levels above this are not learned as room tone: that is a voice. */
    const val AMBIENT_CEIL = 0.50f

    /** No room makes the user shout louder than this. */
    const val MAX_LEVEL = 0.78f

    fun speaks(level: Float, threshold: Float = LEVEL): Boolean = level >= threshold

    /** The cut bar for a room whose silent floor is [ambient]: [LEVEL], lifted above the floor and capped. */
    fun threshold(ambient: Float = 0f, base: Float = LEVEL): Float =
        minOf(MAX_LEVEL, maxOf(base, ambient.coerceAtLeast(0f) + ECHO_MARGIN))

    /** Whether [frames] of speech in a row, while [speaking], is the user taking the turn. */
    fun cuts(level: Float, speaking: Boolean, frames: Int, need: Int = FRAMES, threshold: Float = LEVEL): Boolean =
        speaking && level >= threshold && frames >= need
}
