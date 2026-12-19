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
import com.phoneuse.app.KeyText
import com.phoneuse.app.LiveDeviceController
import com.phoneuse.i18n.tr
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * A call over the OpenAI Realtime API (v0.0.80), the second real-time engine beside [GeminiLiveCall]: one WebSocket
 * (`wss://api.openai.com/v1/realtime?model=gpt-realtime`) carries the microphone up and the model's own voice down,
 * with the same fast screen tools, the same live screen frames, the same click-through ink and the same echo guard.
 *
 * The protocol is kept in [OpenAiRealtimeProtocol] (pure JSON), so every frame it sends and every event it reads is
 * checked on the JVM without a key. What the OpenAI lane cannot copy from Gemini exactly:
 *  - the conversation history is not replayed to the server before the first sentence (the API takes it item by item),
 *    and after a reconnect the recent turns stay only in this app's own memory;
 *  - the screen pictures go as `input_image` user messages; a model or account that refuses image input turns the
 *    pictures off and keeps the voice (see [screenOff]).
 * Nothing here is silent about a failure: the call bar says so and the call falls back to the app's own voice exactly
 * as the Gemini lane does ([CallSession]).
 */
class OpenAiRealtimeCall(
    private val context: Context,
    private val apiKey: String,
    private val model: String = OpenAiRealtimeProtocol.DEFAULT_MODEL,
    /** The Gemini voice name saved in Settings; mapped to the nearest OpenAI Realtime voice. */
    private val voice: String = LiveVoices.DEFAULT,
    private val instructions: String = "",
    private val onPhase: (CallPhase) -> Unit,
    private val onHeard: (String) -> Unit,
    private val onSpoken: (String) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onError: (String) -> Unit,
    private val onToolTask: (suspend (String) -> String)? = null,
    private val onTurn: ((heard: String, spoken: String) -> Unit)? = null,
) : LiveVoiceCall {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val closed = AtomicBoolean(false)
    private var socket: WebSocket? = null
    private var mic: AudioRecord? = null
    private var audioOut: LiveAudioOut? = null
    private var echoCancel: AcousticEchoCanceler? = null
    private var micJob: Job? = null
    private var screenPump: LiveScreenPump? = null

    @Volatile private var frameWidth: Int? = null
    @Volatile private var frameHeight: Int? = null
    @Volatile private var screenOff = false
    @Volatile private var frameSoon = false
    @Volatile private var ready = false
    @Volatile private var muted = false
    @Volatile private var speaking = false
    @Volatile private var legacySession = false
    @Volatile private var transcriptionOff = false
    @Volatile private var toolChoseTurn = false

    private val input = StringBuilder()
    private val output = StringBuilder()
    private val recentTurns = ArrayDeque<Pair<Boolean, String>>()

    @Volatile private var wsClient: OkHttpClient? = null
    private val reconnectGuard = Any()
    private var reconnectAttempt = 0
    private var reconnectScheduled = false

    private var audioManager: AudioManager? = null
    private var previousMode = AudioManager.MODE_NORMAL
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var hasFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        hasFocus = change == AudioManager.AUDIOFOCUS_GAIN
    }

    override fun start() {
        audioOut = LiveAudioOut(
            onIdle = { if (!closed.get() && audioOut?.playing != true) speaking = false },
        ).also { it.start() }
        takeAudioRoute()
        connectSocket()
        scope.launch { openMicrophone() }
    }

    private fun connectSocket() {
        if (closed.get()) return
        val client = wsClient ?: AppGraph.http.newBuilder()
            .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .pingInterval(PING_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
            .also { wsClient = it }
        val request = Request.Builder()
            .url(OpenAiRealtimeProtocol.url(model))
            .header("Authorization", "Bearer " + KeyText.key(apiKey))
            .build()
        socket = client.newWebSocket(request, listener)
    }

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

    override fun tell(text: String) {
        val said = text.trim()
        if (said.isEmpty() || closed.get() || !ready) return
        runCatching {
            socket?.send(OpenAiRealtimeProtocol.textItem(said).toString())
            socket?.send(OpenAiRealtimeProtocol.responseCreate().toString())
        }
    }

    override fun stopSpeaking() {
        speaking = false
        audioOut?.clear()
    }

    override fun seed(turns: List<Pair<Boolean, String>>) {
        if (turns.isEmpty() || closed.get()) return
        synchronized(recentTurns) {
            recentTurns.clear()
            for ((user, text) in turns.takeLast(RECENT_KEEP)) {
                if (text.isNotBlank()) recentTurns.addLast(user to text.trim().take(300))
            }
        }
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
            webSocket.send(sessionFrame().toString())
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
            Log.w(TAG, "realtime call failed", t)
            if (response?.code == 401 || response?.code == 403) {
                onError(tr("The OpenAI key was refused. Check it in Settings.", "OpenAI 키가 거절됐어요. 설정에서 확인해 주세요."))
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

    private fun scheduleReconnect(reason: String) {
        if (closed.get()) return
        val attempt: Int
        synchronized(reconnectGuard) {
            if (reconnectScheduled) return
            reconnectAttempt++
            attempt = reconnectAttempt
            if (attempt > RECONNECT_DELAYS.size) {
                reconnectAttempt = 0
                onError(tr("The real-time call dropped. Say it again, or use the app's own voice.", "실시간 통화가 끊겼어요. 다시 말하거나 앱 음성으로 통화해 주세요."))
                return
            }
            reconnectScheduled = true
        }
        ready = false
        Log.w(TAG, "realtime call reconnecting after $reason (attempt $attempt)")
        onPhase(CallPhase.STARTING)
        scope.launch {
            delay(RECONNECT_DELAYS[attempt - 1])
            if (closed.get()) return@launch
            synchronized(reconnectGuard) { reconnectScheduled = false }
            runCatching { connectSocket() }
        }
    }

    private fun sessionFrame(): JsonObject = OpenAiRealtimeProtocol.sessionUpdate(
        instructions = instructions.ifBlank { CallBrain.instructions() },
        voice = OpenAiRealtimeProtocol.voiceOf(voice),
        tools = OpenAiRealtimeProtocol.tools(),
        legacy = legacySession,
        transcribe = !transcriptionOff,
    )

    private fun handle(raw: String) {
        when (val event = OpenAiRealtimeProtocol.parse(raw)) {
            OpenAiRealtimeProtocol.Event.Ignore -> Unit
            OpenAiRealtimeProtocol.Event.Ready -> {
                if (!ready) {
                    ready = true
                    synchronized(reconnectGuard) { reconnectAttempt = 0 }
                    onPhase(CallPhase.LISTENING)
                    startScreen()
                }
            }
            is OpenAiRealtimeProtocol.Event.Audio -> speak(event.pcm)
            is OpenAiRealtimeProtocol.Event.InputText -> {
                if (event.final) {
                    input.setLength(0)
                    input.append(event.text)
                } else {
                    input.append(event.text)
                }
                if (input.isNotEmpty()) onHeard(input.toString().trim())
            }
            is OpenAiRealtimeProtocol.Event.OutputText -> {
                output.append(event.delta)
                onSpoken(output.toString().trim())
            }
            is OpenAiRealtimeProtocol.Event.OutputDone -> {
                if (output.isEmpty() && event.text.isNotBlank()) onSpoken(event.text.trim())
            }
            OpenAiRealtimeProtocol.Event.SpeechStarted -> {
                if (speaking || audioOut?.playing == true) cutIn()
                output.setLength(0)
            }
            is OpenAiRealtimeProtocol.Event.FunctionCall -> {
                toolChoseTurn = true
                val run = onToolTask
                scope.launch {
                    val result = answer(event, run)
                    runCatching {
                        socket?.send(OpenAiRealtimeProtocol.functionOutput(event.callId, result).toString())
                        socket?.send(OpenAiRealtimeProtocol.responseCreate().toString())
                    }
                    frameSoon = true
                }
            }
            OpenAiRealtimeProtocol.Event.TurnDone -> {
                onPhase(CallPhase.LISTENING)
                val said = input.toString().trim()
                val reply = output.toString().trim()
                input.setLength(0)
                output.setLength(0)
                if (said.isNotEmpty()) rememberTurn(true, said)
                if (reply.isNotEmpty()) rememberTurn(false, reply)
                val usedTool = toolChoseTurn
                toolChoseTurn = false
                val routed = said.isNotEmpty() && !usedTool && route(said)
                if (said.isNotEmpty() && !usedTool && !routed) runCatching { onTurn?.invoke(said, reply) }
            }
            is OpenAiRealtimeProtocol.Event.Failure -> handleFailure(event.message)
        }
    }

    private fun handleFailure(message: String) {
        if (!legacySession && OpenAiRealtimeProtocol.refusedField(message, "output_modalities")) {
            legacySession = true
            Log.w(TAG, "realtime refused output_modalities; resending session.update with modalities: $message")
            runCatching { socket?.send(sessionFrame().toString()) }
            return
        }
        if (!transcriptionOff && OpenAiRealtimeProtocol.refusedField(message, "input_audio_transcription")) {
            transcriptionOff = true
            Log.w(TAG, "realtime refused input_audio_transcription; resending without it: $message")
            runCatching { socket?.send(sessionFrame().toString()) }
            return
        }
        onError(message)
    }

    private fun route(said: String): Boolean {
        val way = CallRoute.way(
            said,
            busy = AppGraph.runner.running.value,
            waitingOnCard = AppGraph.runner.chatGate.card.value != null,
        )
        if (way != CallRoute.Way.AGENT) return false
        val conversation = AppGraph.runner.activeConversation.value ?: AppGraph.shownConversation
        return runCatching { AppGraph.runner.sendOrSteer(conversation, said, com.phoneuse.app.Source.APP) }.getOrDefault(false)
    }

    private fun rememberTurn(user: Boolean, text: String) {
        val said = text.trim()
        if (said.isEmpty()) return
        synchronized(recentTurns) {
            recentTurns.addLast(user to said.take(300))
            while (recentTurns.size > RECENT_KEEP) recentTurns.removeFirst()
        }
    }

    /** The live screen stream: the same pump, frame rules and own-app guard as the Gemini lane. */
    private fun startScreen() {
        if (screenPump != null || screenOff) return
        val pump = LiveScreenPump(
            scope = scope,
            active = { ready && !screenOff && !closed.get() },
            busy = { AppGraph.runner.running.value },
            flickerFree = { runCatching { LiveDeviceController.windowCaptureReady() }.getOrDefault(false) },
            consumeSoon = { val s = frameSoon; frameSoon = false; s },
            maySend = {
                val pkg = runCatching { LiveDeviceController.activePackageName() }.getOrNull()
                val own = if (pkg != null) {
                    pkg == context.packageName
                } else {
                    runCatching { LiveDeviceController.snapshot() }.getOrNull()?.ownAppInFront ?: false
                }
                LiveScreenGuard.sends(own)
            },
            onSize = { w0, h0 ->
                val w = minOf(w0, LiveFrame.MAX_WIDTH).coerceAtLeast(1)
                frameWidth = w
                frameHeight = (h0.toLong() * w / w0.coerceAtLeast(1)).toInt().coerceAtLeast(1)
            },
            capture = { runCatching { LiveDeviceController.liveFrame(LiveFrame.MAX_WIDTH, LiveFrame.QUALITY) }.getOrNull() },
            send = { jpeg -> runCatching { socket?.send(OpenAiRealtimeProtocol.imageItem(jpeg).toString()) } },
        )
        screenPump = pump
        pump.start()
    }

    private suspend fun answer(call: OpenAiRealtimeProtocol.Event.FunctionCall, run: (suspend (String) -> String)?): String =
        when (call.name) {
            OpenAiRealtimeProtocol.RUN_PHONE_TASK -> {
                val instruction = call.args["instruction"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                when {
                    run == null -> tr("The phone cannot take tasks in this call.", "이 통화에서는 폰 작업을 실행할 수 없어요.")
                    instruction.isBlank() -> tr("I did not catch what to do.", "무엇을 할지 못 들었어요.")
                    else -> runCatching { run(instruction) }.getOrElse { tr("The task could not run.", "작업을 실행하지 못했어요.") }
                }
            }
            in LiveTools.DIRECT -> direct(call.name, call.args)
            else -> tr("This call cannot do that.", "이 통화에서는 그건 못 해요.")
        }

    private suspend fun direct(name: String, args: JsonObject): String {
        val command = LiveTools.command(name, args, frameWidth, frameHeight)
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

    private suspend fun tapAt(x: Int, y: Int): String {
        val size = LiveDeviceController.displaySize()
            ?: return tr("I cannot see the screen yet.", "아직 화면이 안 보여요.")
        val px = LivePoint.px(x, size.first)
        val py = LivePoint.px(y, size.second)
        return if (act { LiveDeviceController.tap(px, py) }) {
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

    private suspend fun steerTask(instruction: String): String {
        if (runCatching { AppGraph.runner.steer(instruction) }.getOrDefault(false)) {
            return tr("Told the running task.", "진행 중인 작업에 새 지시를 넣었어요.")
        }
        val started = runCatching { AppGraph.runner.steerOrSend(instruction) }.getOrDefault(false)
        return if (started) tr("Started that.", "그걸 새로 시작했어요.")
        else tr("The phone could not take it.", "폰이 지금 그걸 못 받아요.")
    }

    private suspend fun act(block: suspend () -> Boolean): Boolean =
        runCatching { block() }.getOrDefault(false)

    private fun directionWord(direction: String): String = when (direction) {
        "up" -> tr("Scrolled up", "위로")
        "left" -> tr("Scrolled left", "왼쪽으로")
        "right" -> tr("Scrolled right", "오른쪽으로")
        else -> tr("Scrolled down", "밑으로")
    }

    private fun speak(pcm: ByteArray) {
        if (closed.get()) return
        if (!hasFocus) requestFocus()
        speaking = true
        onPhase(CallPhase.SPEAKING)
        audioOut?.enqueue(pcm)
    }

    private fun cutIn() {
        speaking = false
        audioOut?.clear()
        onPhase(CallPhase.LISTENING)
    }

    private suspend fun openMicrophone() = withContext(Dispatchers.Default) {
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
        echoCancel = runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            } else {
                null
            }
        }.getOrNull()
        val buffer = ByteArray(CHUNK)
        val echo = EchoGuard()
        val silence = ByteArray(buffer.size)
        val held = ArrayDeque<ByteArray>()
        var lastPlayedAt = 0L
        micJob = scope.launch {
            var ambient = 0f
            while (isActive && !closed.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val level = levelOf(buffer, read)
                onLevel(level)
                val now = android.os.SystemClock.elapsedRealtime()
                val playing = speaking || audioOut?.playing == true
                if (muted || !ready) {
                    if (playing) lastPlayedAt = now
                    echo.reset()
                    held.clear()
                    continue
                }
                if (playing) lastPlayedAt = now
                if (!playing && level <= BargeIn.AMBIENT_CEIL) ambient += (level - ambient) * BargeIn.AMBIENT_ALPHA
                val frame = buffer.copyOf(read)
                val route = echo.route(
                    playing = playing,
                    sinceSpeechMs = if (lastPlayedAt == 0L) Long.MAX_VALUE else now - lastPlayedAt,
                    level = level,
                    bar = BargeIn.threshold(ambient),
                )
                if (route == EchoGuard.Route.INTERRUPT) {
                    cutIn()
                    lastPlayedAt = 0L
                    while (held.isNotEmpty()) sendAudio(held.removeFirst())
                }
                val out = when (route) {
                    EchoGuard.Route.SEND -> frame
                    EchoGuard.Route.MUTE -> {
                        echo.keep(held, frame)
                        silence
                    }
                    EchoGuard.Route.INTERRUPT -> frame
                }
                sendAudio(out)
            }
        }
    }

    private fun sendAudio(frame: ByteArray) {
        if (closed.get() || frame.isEmpty()) return
        runCatching { socket?.send(OpenAiRealtimeProtocol.audioAppend(frame).toString()) }
    }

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

    companion object {
        private const val TAG = "OpenAiRealtime"
        private const val IN_RATE = 16_000
        private const val CHUNK = 640
        private const val PING_MS = 10_000L
        private val RECONNECT_DELAYS = longArrayOf(0L, 300L, 800L, 1_500L, 2_500L)
        private const val RECENT_KEEP = 10
    }
}

/**
 * The OpenAI Realtime wire protocol (v0.0.80), pure JSON so every frame and every event is checked on the JVM.
 *
 * Frames go out as `session.update` (instructions, voice, audio formats, server VAD, tools), then
 * `input_audio_buffer.append` for every 20 ms of 16 kHz PCM16 microphone audio, `conversation.item.create`
 * (`input_image` for a live screen frame, `input_text` for a typed or injected turn, `function_call_output` for a
 * tool result) and `response.create`. Events read back: session ready, `response.audio.delta` (24 kHz PCM16, base64),
 * audio transcripts, input transcription, server-VAD speech start, function calls and `response.done`.
 */
internal object OpenAiRealtimeProtocol {
    const val BASE_URL = "wss://api.openai.com/v1/realtime"
    const val DEFAULT_MODEL = "gpt-realtime"
    const val RUN_PHONE_TASK = "run_phone_task"

    val VOICES = listOf("alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse")

    fun url(model: String = DEFAULT_MODEL): String = "$BASE_URL?model=${model.trim().ifBlank { DEFAULT_MODEL }}"

    /** The nearest OpenAI Realtime voice for the Gemini voice name saved in Settings. */
    fun voiceOf(geminiVoice: String?): String = when (geminiVoice?.trim()) {
        "Aoede", "Leda" -> "coral"
        "Kore" -> "sage"
        "Zephyr" -> "shimmer"
        "Puck", "Fenrir" -> "ash"
        "Charon" -> "echo"
        "Orus" -> "ballad"
        else -> "alloy"
    }

    fun sessionUpdate(
        instructions: String,
        voice: String = "alloy",
        tools: JsonArray = tools(),
        legacy: Boolean = false,
        transcribe: Boolean = true,
    ): JsonObject = buildJsonObject {
        put("type", "session.update")
        put(
            "session",
            buildJsonObject {
                put("instructions", instructions)
                if (legacy) {
                    put("modalities", buildJsonArray { add(JsonPrimitive("audio")); add(JsonPrimitive("text")) })
                } else {
                    put("output_modalities", buildJsonArray { add(JsonPrimitive("audio")) })
                }
                put("voice", if (voice in VOICES) voice else "alloy")
                put("input_audio_format", "pcm16")
                put("output_audio_format", "pcm16")
                if (transcribe) put("input_audio_transcription", buildJsonObject { put("model", "gpt-4o-mini-transcribe") })
                put(
                    "turn_detection",
                    buildJsonObject {
                        put("type", "server_vad")
                        put("threshold", 0.5)
                        put("prefix_padding_ms", 250)
                        put("silence_duration_ms", 500)
                    },
                )
                put("tools", tools)
                put("tool_choice", "auto")
            },
        )
    }

    fun audioAppend(pcm: ByteArray): JsonObject = buildJsonObject {
        put("type", "input_audio_buffer.append")
        put("audio", java.util.Base64.getEncoder().encodeToString(pcm))
    }

    fun imageItem(jpeg: ByteArray, mime: String = "image/jpeg"): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        put(
            "item",
            buildJsonObject {
                put("type", "message")
                put("role", "user")
                put(
                    "content",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("type", "input_image")
                                put("image_url", "data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(jpeg))
                            },
                        )
                    },
                )
            },
        )
    }

    fun textItem(text: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        put(
            "item",
            buildJsonObject {
                put("type", "message")
                put("role", "user")
                put(
                    "content",
                    buildJsonArray {
                        add(buildJsonObject { put("type", "input_text"); put("text", text.take(600)) })
                    },
                )
            },
        )
    }

    fun responseCreate(): JsonObject = buildJsonObject { put("type", "response.create") }

    fun functionOutput(callId: String, output: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        put(
            "item",
            buildJsonObject {
                put("type", "function_call_output")
                put("call_id", callId)
                put("output", output.take(600))
            },
        )
    }

    /** True when a server error says [field] is unknown/unsupported (the fallback retry reads this). */
    fun refusedField(message: String, field: String): Boolean {
        if (!message.contains(field, ignoreCase = true)) return false
        return listOf("unknown", "invalid", "unexpected", "not recognized", "not supported", "cannot find", "no such")
            .any { message.contains(it, ignoreCase = true) }
    }

    sealed interface Event {
        data object Ignore : Event
        data object Ready : Event
        data class Audio(val pcm: ByteArray) : Event
        data class InputText(val text: String, val final: Boolean) : Event
        data class OutputText(val delta: String) : Event
        data class OutputDone(val text: String) : Event
        data object SpeechStarted : Event
        data class FunctionCall(val callId: String, val name: String, val args: JsonObject) : Event
        data object TurnDone : Event
        data class Failure(val message: String) : Event
    }

    /** Reads one server event. Unknown events and fields of another shape read as [Event.Ignore], never throw. */
    fun parse(raw: String): Event {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return Event.Ignore
        val type = root["type"]?.jsonPrimitive?.contentOrNull ?: return Event.Ignore
        return when (type) {
            "session.created", "session.updated" -> Event.Ready
            "response.audio.delta", "response.output_audio.delta" -> {
                val data = root["delta"]?.jsonPrimitive?.contentOrNull ?: return Event.Ignore
                val pcm = runCatching { java.util.Base64.getDecoder().decode(data) }.getOrNull() ?: return Event.Ignore
                Event.Audio(pcm)
            }
            "response.audio_transcript.delta", "response.output_audio_transcript.delta" ->
                Event.OutputText(root["delta"]?.jsonPrimitive?.contentOrNull.orEmpty())
            "response.audio_transcript.done", "response.output_audio_transcript.done" ->
                Event.OutputDone(root["transcript"]?.jsonPrimitive?.contentOrNull.orEmpty())
            "conversation.item.input_audio_transcription.completed" ->
                Event.InputText(root["transcript"]?.jsonPrimitive?.contentOrNull.orEmpty(), final = true)
            "conversation.item.input_audio_transcription.delta" ->
                Event.InputText(root["delta"]?.jsonPrimitive?.contentOrNull.orEmpty(), final = false)
            "input_audio_buffer.speech_started" -> Event.SpeechStarted
            "response.output_item.done" -> {
                val item = root["item"]?.jsonObject ?: return Event.Ignore
                if (item["type"]?.jsonPrimitive?.contentOrNull != "function_call") return Event.Ignore
                val callId = item["call_id"]?.jsonPrimitive?.contentOrNull
                    ?: item["id"]?.jsonPrimitive?.contentOrNull ?: return Event.Ignore
                val name = item["name"]?.jsonPrimitive?.contentOrNull ?: return Event.Ignore
                val argsText = item["arguments"]?.jsonPrimitive?.contentOrNull ?: "{}"
                val args = runCatching { Json.parseToJsonElement(argsText).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                Event.FunctionCall(callId, name, args)
            }
            "response.done" -> Event.TurnDone
            "error" -> {
                val err = (root["error"] as? JsonObject) ?: root
                Event.Failure(err["message"]?.jsonPrimitive?.contentOrNull ?: "error")
            }
            else -> Event.Ignore
        }
    }

    /** The function tools in the OpenAI Realtime `tools` shape: the same names and arguments as the Gemini lane. */
    fun tools(): JsonArray = buildJsonArray {
        add(fn("run_phone_task", "Do something that takes several steps, on this phone or the user's PC: open an app and go through it, search the web, send or draft a message, set an alarm, read or write a calendar, or work on the PC. Runs on the same assistant as the chat, with every tool the chat has. Use tap_screen, swipe_screen, type_text and press_back for one press you can already see.", obj(mapOf("instruction" to str("The task in one clear Korean sentence, with every detail the user said.")), listOf("instruction"))))
        add(fn("tap_screen", "Tap one point on the screen you can see: a close or X button, a chip, an item, a field. x and y are on a 0-1000 scale of the screen (0,0 top-left).", obj(mapOf("x" to int("Left to right, 0-1000."), "y" to int("Top to bottom, 0-1000.")), listOf("x", "y"))))
        add(fn("swipe_screen", "Move the screen: give direction to scroll (up, down, left, right), or a start and an end point on the 0-1000 scale to drag.", obj(mapOf("direction" to str("up, down, left or right."), "x" to int("Start x, 0-1000."), "y" to int("Start y, 0-1000."), "to_x" to int("End x, 0-1000."), "to_y" to int("End y, 0-1000."), "duration_ms" to int("How long the drag takes; about 260 is a natural flick.")), emptyList())))
        add(fn("type_text", "Type into the field that has the caret, or the only field on the screen. Set enter true to also press the keyboard's enter.", obj(mapOf("text" to str("The exact words to type."), "enter" to bool("Also press enter afterwards.")), listOf("text"))))
        add(fn("press_back", "Press the system back (leave a screen, a keyboard or a dialog).", obj(emptyMap(), emptyList())))
        add(fn("point_screen", "Point at something on the screen instead of pressing it: an arrow, a ring and a label over the app, and the user presses it himself.", obj(mapOf("x" to int("Left to right, 0-1000."), "y" to int("Top to bottom, 0-1000."), "label" to str("Two or three words to show with the arrow.")), listOf("x", "y"))))
        add(fn("draw_screen", "Draw click-through ink on the user's screen while you talk, pressing nothing: a box, a highlighted circle, an arrow, a pointer, a floating text bubble, a freehand line or a tap ripple. Coordinates are on the 0-1000 scale of the screen you see. The marks fade after seconds (default 8).", obj(mapOf("marks" to marksArray(), "seconds" to int("How long the marks stay, 1-60 (default 8).")), listOf("marks"))))
        add(fn("clear_screen", "Take every ink mark off the user's screen right now.", obj(emptyMap(), emptyList())))
        add(fn("steer_task", "Change what the phone task that is already running should do, in the middle of it.", obj(mapOf("instruction" to str("The new instruction, one Korean sentence.")), listOf("instruction"))))
        add(fn("stop_task", "Stop the phone task that is running now. Nothing is undone.", obj(emptyMap(), emptyList())))
    }

    private fun fn(name: String, description: String, parameters: JsonObject): JsonObject = buildJsonObject {
        put("type", "function")
        put("name", name)
        put("description", description)
        put("parameters", parameters)
    }

    private fun obj(props: Map<String, JsonObject>, required: List<String>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    private fun str(description: String): JsonObject = buildJsonObject { put("type", "string"); put("description", description) }
    private fun int(description: String): JsonObject = buildJsonObject { put("type", "integer"); put("description", description) }
    private fun bool(description: String): JsonObject = buildJsonObject { put("type", "boolean"); put("description", description) }

    private fun marksArray(): JsonObject = buildJsonObject {
        put("type", "array")
        put("description", "1 to ${com.phoneuse.agent.GuidePlan.MAX_MARKS} marks.")
        put(
            "items",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("kind", str("box (default), circle, arrow, point, underline, text, line or ripple."))
                        put("x", int("Left to right, 0-1000."))
                        put("y", int("Top to bottom, 0-1000."))
                        put("to_x", int("End x (box/circle edge, arrow tip), 0-1000."))
                        put("to_y", int("End y (box/circle edge, arrow tip), 0-1000."))
                        put("radius", int("Radius for a circle given with x and y, 0-1000."))
                        put("text", str("Words for a text mark."))
                        put("label", str("Short words shown with the mark."))
                        put(
                            "points",
                            buildJsonObject {
                                put("type", "array")
                                put("description", "For a line: [x, y] pairs on the 0-1000 scale.")
                                put("items", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "integer") }) })
                            },
                        )
                    },
                )
            },
        )
    }
}
