package com.phoneuse.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.phoneuse.R
import com.phoneuse.app.AppGraph
import com.phoneuse.app.ReadAloud
import com.phoneuse.assist.VoiceBridge
import com.phoneuse.i18n.tr
import com.phoneuse.notify.AppScreen
import com.phoneuse.notify.Notifier
import com.phoneuse.overlay.BubbleAskActivity
import com.phoneuse.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The wake word: a foreground service that keeps a speech recognizer listening for "데이지야" and routes final commands
 * to the runner. With direct commands off, the existing floating sheet handles the order.
 * The phrase is the app's name called out ("데이지야"): the name alone, because a greeting in front of it is what the
 * phone's own assistant answers to ("하이 빅스비") on a Galaxy — though a greeting that the recognizer does return
 * ("하이 데이지") is accepted too (see [Hotword.PHRASES]).
 *
 * It runs a loop of Android's own `SpeechRecognizer` (the on-device one when the phone has Korean for it), because
 * a hotword that costs nothing per use needs no paid SDK. That loop is why the service says what it costs: the mic
 * is open whenever it listens and a notification stays up — and why it says what it is doing ([status]), so a
 * phone where something holds the microphone reads as that, not as a phrase that was not heard.
 *
 * It gives the microphone back rather than taking it:
 * - another app recording (a call, a voice memo, the app's own mic) pauses it — the engine's ERROR_AUDIO and the
 *   in-call audio mode say when, and so does [VoiceBridge] for the app's own voice sheets;
 * - the app's screens are in front (the chat, the assistant sheet, the floating button's order sheet), or a reply
 *   is being read aloud: nothing to wake.
 * It keeps listening with the screen off, which is what makes it work from a pocket, and holds a partial wake lock
 * while it does (a sleeping CPU cannot run a recognizer loop). That is the real cost of the feature: listening
 * through the screen-off hours is what the battery pays for, and the exemption in Settings › 폰 권한 is what keeps
 * Doze from cutting it off.
 * It never holds audio focus in the meantime: a waiter that silenced the user's music would cost more than it gives.
 */
class HotwordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    /** The recognizer in use; kept between sessions of the same engine, dropped when the mic is given back. */
    private var recognizer: SpeechRecognizer? = null
    private var engineInUse: VoiceEngine? = null

    /** Bumped on every stop, so callbacks and the watchdog of an older session are ignored. */
    private var session = 0

    /** The wait before listening again (a restart, or the pause after waking). */
    private var retry: Job? = null

    @Volatile
    private var running = true

    // What decides whether the mic may be open now; each one has its own listener that calls sync().
    private val commands = VoiceCommand()
    private var direct = false
    private var settingOn = false
    /** v0.0.86: false until the saved switch has been read once, so an early sync() cannot report "꺼져 있어요" by mistake. */
    private var switchKnown = false
    private var screenOn = true
    private var appInFront = false
    private var speaking = false
    private var bridging = false

    /** The on-device recognizer could not listen (its Korean, its audio, its server): the installed one is used. */
    private var onDeviceFailed = false

    /** Sessions that ended in silence in a row, to back off on a phone that keeps hearing nothing. */
    private var quietEndings = 0

    /**
     * The ear (v0.0.73): the recognizer's own loudness readings decide whether a session that ended had somebody
     * speaking in it, so the next one opens at once instead of after the quiet gap (see [HotwordEar]).
     */
    private val ear = HotwordEar()

    /** Errors of the engine itself in a row: what makes the loop breathe longer on the installed recognizer. */
    private var engineErrors = 0

    /** Until when the microphone is left alone: a session that could not record (ERROR_AUDIO) sets this. */
    private var micBlockedUntil = 0L

    /** Taken-microphone errors in a row: the cool-down grows, so a long recording is not fought every few seconds. */
    private var micBusyStreak = 0

    /** When the recognizer last said anything: a session that goes quiet on its own is replaced. */
    private val progress = HotwordProgress()

    // Ask for a final when the provider ignores the silence extras. Never dispatch partial text.
    private val finishWake = Runnable {
        if (running && listening && direct) runCatching { recognizer?.stopListening() }
    }

    /** When a wake last failed to open the sheet, so the idle line does not wipe the one thing to act on. */
    private var cannotOpenAt = 0L

    /** Counts the wakes asked for, so only the latest one checks on its own launch. */
    private var wakeAttempt = 0

    /** True between startForeground and the end: the notification can only be updated while it exists. */
    private var foreground = false

    /** Held while listening with the screen off: without it the CPU sleeps and the loop stalls. */
    private var wakeLock: PowerManager.WakeLock? = null

    /** v0.0.77: a Wi-Fi lock beside it, so a network recognizer's audio is not parked by Wi-Fi power save. */
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    private val recordings = object : AudioManager.AudioRecordingCallback() {
        /**
         * Only a cue to look again: the list on a Galaxy holds entries of the phone's own listeners whether or not
         * anything records, so [MicGate] decides from the audio mode and the engine's own errors instead. A change
         * is still the first sign that a call ended or a recorder started.
         */
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) = sync()
    }

    private val screens = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val on = intent?.action == Intent.ACTION_SCREEN_ON
            if (on == screenOn) return
            screenOn = on
            // Listening goes on either way; the wake lock is what changes with the screen.
            updateWakeLock()
            sync()
        }
    }

    /**
     * A session the engine has abandoned (a lost connection, a provider that never calls back) would leave the
     * microphone open and nothing listening. Level readings alone do not prove recognition is working.
     *
     * It only ticks while a session is open ([watch] / [unwatch]): with the mic closed — app in front, a call, a
     * wake's pause — there is nothing to watch, and a timer waking the CPU every five seconds for hours is battery
     * spent on nothing.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running || recognizer == null) return
            if (progress.stalled(SystemClock.elapsedRealtime(), WATCHDOG_MS)) {
                Log.w(TAG, "the recognizer went quiet; opening another session")
                if (engineInUse == VoiceEngine.OnDevice) onDeviceFailed = true
                report(HotwordStatus.Kind.ENGINE_ERROR, "no results")
                restart(HotwordPolicy.SILENCE_MS, recreate = true)
                return
            }
            main.postDelayed(this, WATCHDOG_CHECK_MS)
        }
    }

    /** When the session now open was told to listen, and whether the engine has called back "ready" since. */
    private var listening = false
    private var listeningSince = 0L
    @Volatile
    private var sessionReady = false

    /**
     * v0.0.86: a session that was told to listen but never heard "ready" from the engine would leave the line at
     * "듣고 있어요" while nothing was really listening. After [READY_TIMEOUT_MS] it is a dead engine: say so and start
     * over (the on-device one hands over to the installed one, like any other engine failure).
     */
    private val readyTimeout = Runnable {
        if (!running || recognizer == null) return@Runnable
        if (!HotwordStatusRule.neverBecameReady(sessionReady, status.value.kind, listeningSince, SystemClock.elapsedRealtime(), READY_TIMEOUT_MS)) return@Runnable
        Log.w(TAG, "the recognizer did not become ready; starting over")
        if (engineInUse == VoiceEngine.OnDevice && !onDeviceFailed) {
            onDeviceFailed = true
            engineErrors = 0
        } else {
            engineErrors++
        }
        report(HotwordStatus.Kind.ENGINE_ERROR, READY_TIMEOUT_DETAIL)
        restart(HotwordPolicy.SILENCE_MS, recreate = true)
    }

    /**
     * v0.0.86: "켜는 중…" must not sit forever (the v0.0.85 실기기 bug). The lines fed by the settings/app flows may
     * not have arrived yet when the service is created, so the guard looks at the conditions once more and starts a
     * session — or says what is holding the microphone and keeps looking.
     */
    private val startingGuard = Runnable {
        if (!running) return@Runnable
        if (status.value.kind != HotwordStatus.Kind.STARTING) return@Runnable
        if (recognizer == null && retry?.isActive != true) sync()
        if (status.value.kind == HotwordStatus.Kind.STARTING && recognizer == null && retry?.isActive != true) {
            report(HotwordStatusRule.idle(settingOn, hasMic(), appInFront))
            retryListen(HotwordPolicy.AUDIO_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        screenOn = power?.isInteractive ?: true
        ContextCompat.registerReceiver(
            this,
            screens,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        runCatching { audio?.registerAudioRecordingCallback(recordings, main) }
        if (!startInForeground()) return
        report(HotwordStatusRule.starting())
        scope.launch {
            combine(AppGraph.settings.hotword, AppGraph.settings.voiceCommands) { on, enabled -> on to enabled }
                .distinctUntilChanged().collect { (on, enabled) ->
                    if (direct != enabled) quiet()
                    direct = enabled
                    settingOn = on
                    switchKnown = true
                    if (on) sync() else {
                        quiet()
                        stopSelf()
                    }
                }
        }
        scope.launch { AppGraph.appInFront.collect { front -> appInFront = front; sync() } }
        scope.launch { ReadAloud.speaking.collect { now -> speaking = now; sync() } }
        scope.launch { VoiceBridge.activeSession.collect { id -> bridging = id != null; sync() } }
        scope.launch { CallSession.state.map { it.active }.distinctUntilChanged().collect { sync() } }
        main.postDelayed(startingGuard, STARTING_GUARD_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TURN_OFF) {
            running = false
            quiet()
            scope.launch {
                try {
                    AppGraph.settings.setHotword(false)
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "Could not persist wake word switch")
                } finally {
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }
        return if (foreground) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        quiet()
        scope.cancel()
        runCatching { unregisterReceiver(screens) }
        runCatching { audio?.unregisterAudioRecordingCallback(recordings) }
        wakeLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
        wakeLock = null
        com.phoneuse.service.WifiLocks.release(wifiLock)
        wifiLock = null
        foreground = false
        status.value = HotwordStatus(HotwordStatus.Kind.OFF)
        Notifier.cancel(this, null, WAKE_NOTIFICATION_ID)
        // v0.0.87: the live state card goes with the service too (it is a separate ordinary notification).
        runCatching { notifications?.cancel(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    // ---- the loop ---------------------------------------------------------------------------------

    /** Re-reads everything that decides the mic, and opens or closes it to match. Main thread. */
    private fun sync() {
        if (!running) return
        // Never decide on a switch that has not been read yet: the line stays at "켜는 중…" for the few ms it takes.
        if (!switchKnown) return
        // Every state change is also the moment to make sure the screen-off lock is what it should be.
        updateWakeLock()
        if (!wantListen()) {
            quiet()
            // A call or another recorder ends with nobody telling us: look again, less and less often the longer it
            // goes on, so a ten-minute call is not fought with a wake-up every two seconds.
            if (micHeldElsewhere()) retryListen(HotwordCadence.micHoldPoll(micBusyStreak))
            reportIdle()
            return
        }
        if (listening || retry?.isActive == true) return
        listen()
    }

    private fun wantListen(): Boolean =
        settingOn && !CallSession.state.value.active && !appInFront && !speaking && !bridging && hasMic() && micFree()

    /** Everything else is fine and only the microphone itself is taken, by a call or another app. */
    private fun micHeldElsewhere(): Boolean =
        settingOn && !CallSession.state.value.active && !appInFront && !speaking && !bridging && hasMic() && !micFree()

    private fun hasMic(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun micFree(): Boolean =
        MicGate.free(audio?.mode, listening = false, blockedUntil = micBlockedUntil, now = SystemClock.elapsedRealtime())

    private fun reportIdle() {
        // A wake that could not open the sheet keeps its line for a few seconds: it is the one thing to act on.
        if (SystemClock.elapsedRealtime() - cannotOpenAt < CANNOT_OPEN_SHOWN_MS) return
        report(HotwordStatusRule.idle(settingOn, hasMic(), appInFront))
    }

    /** Looks again shortly: a held microphone has no callback of its own that outlives the recording. */
    private fun retryListen(delayMs: Long) {
        if (retry?.isActive == true) return
        retry = scope.launch {
            delay(delayMs)
            retry = null
            sync()
        }
    }

    /**
     * Keeps the CPU awake while the screen is off and we mean to be listening: a sleeping CPU runs no recognizer
     * loop. Released the moment the screen comes back, so a lit phone pays nothing extra for it. A timeout, renewed
     * on every sync, so a service that dies without cleaning up cannot pin the CPU forever.
     */
    private fun updateWakeLock() {
        val wanted = running && settingOn && !screenOn
        val lock = wakeLock ?: if (!wanted) return else (power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            ?.apply { setReferenceCounted(false) }
            ?.also { wakeLock = it } ?: return)
        if (wanted) {
            if (!lock.isHeld) runCatching { lock.acquire(WAKE_LOCK_TIMEOUT_MS) }
            if (wifiLock == null) {
                wifiLock = com.phoneuse.service.WifiLocks.acquire(this, WAKE_LOCK_TAG)
            } else {
                wifiLock?.let { runCatching { if (!it.isHeld) it.acquire() } }
            }
        } else {
            if (lock.isHeld) runCatching { lock.release() }
            com.phoneuse.service.WifiLocks.release(wifiLock)
            wifiLock = null
        }
    }

    /** One recognition session: the same recognizer again, or a new one for a new engine. */
    private fun listen() {
        val engine = engine() ?: run {
            // No usable engine right now (one is being installed or the phone is out of the mic): try again
            // slowly instead of letting the wake word die quietly.
            Log.w(TAG, "no recognizer for the wake word; retrying")
            report(HotwordStatus.Kind.NO_ENGINE)
            retryListen(HotwordPolicy.SLOW_MS)
            return
        }
        if (recognizer != null && engineInUse != engine) release()
        val r = recognizer ?: create(engine)?.also {
            recognizer = it
            engineInUse = engine
        } ?: run {
            Log.w(TAG, "recognizer unavailable: $engine; retrying")
            if (engine == VoiceEngine.OnDevice) onDeviceFailed = true
            report(HotwordStatus.Kind.ENGINE_ERROR, engineError(engine))
            retryListen(HotwordPolicy.SLOW_MS)
            return
        }
        listening = true
        val id = ++session
        ear.reset()
        listeningSince = SystemClock.elapsedRealtime()
        progress.start(listeningSince)
        sessionReady = false
        try {
            r.setRecognitionListener(Listener(id))
            // One intent for the service's whole life: the same extras on every restart were an allocation every
            // few seconds for a phone that listens all day.
            r.startListening(if (direct) commandIntent else listenIntent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not start listening", e)
            if (engine == VoiceEngine.OnDevice) onDeviceFailed = true
            restart(HotwordPolicy.SILENCE_MS, recreate = true)
            return
        }
        watch()
        // v0.0.86: the line follows at once ("듣고 있어요") and the engine gets READY_TIMEOUT_MS to confirm the
        // microphone is really open (onReadyForSpeech); a session that never does is reported and retried.
        report(HotwordStatusRule.listening())
        main.removeCallbacks(readyTimeout)
        main.postDelayed(readyTimeout, READY_TIMEOUT_MS)
    }

    /** Ends the session (if any), waits [delayMs] and starts another one. */
    private fun restart(delayMs: Long, recreate: Boolean = false) {
        listening = false
        session++
        unwatch()
        recognizer?.let { runCatching { it.cancel() } }
        retry?.cancel()
        if (recreate) release()
        retry = scope.launch {
            delay(delayMs)
            retry = null
            sync()
        }
    }

    /** Closes the mic and drops any restart in flight. Called from the conditions and on the way to the app. */
    private fun quiet() {
        commands.cancel()
        listening = false
        session++
        unwatch()
        retry?.cancel()
        retry = null
        release()
    }

    private fun release() {
        unwatch()
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
        engineInUse = null
    }

    /** The extras of one listening session: identical every time, so they are built once. */
    private val listenIntent: Intent by lazy {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Hotword.LANGUAGE_TAG)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Hotword.LANGUAGE_TAG)
            // v0.0.73: let a session live through a pause. The engine's own end-of-speech timers used to close the
            // session a moment after the user stopped talking, so the next thing he said landed in a microphone that
            // was opening again. Asking for the longest of both timers keeps one session listening through a breath.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SESSION_SILENCE_MS)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SESSION_SILENCE_MS)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
    }

    /** Starts the watchdog's clock again: only a live session has anything to watch. */
    private val commandIntent by lazy {
        Intent(listenIntent)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_100L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_100L)
    }

    private fun watch() {
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_CHECK_MS)
    }

    private fun unwatch() {
        main.removeCallbacks(finishWake)
        main.removeCallbacks(watchdog)
        main.removeCallbacks(readyTimeout)
    }

    /** The on-device recognizer first (no audio leaves the phone), then the installed one. */
    private fun engine(): VoiceEngine? {
        if (!onDeviceFailed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        ) {
            return VoiceEngine.OnDevice
        }
        return when (val detected = VoiceRecognizer.detectEngine(this)) {
            is VoiceEngine.Service -> detected
            VoiceEngine.OnDevice -> detected
            // The dialog is the system's own sheet: it cannot run unseen in a loop.
            VoiceEngine.Dialog -> null
        }
    }

    private fun create(engine: VoiceEngine): SpeechRecognizer? = try {
        when (engine) {
            is VoiceEngine.Service ->
                SpeechRecognizer.createSpeechRecognizer(this, android.content.ComponentName(engine.packageName, engine.className))
            VoiceEngine.OnDevice ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else null
            VoiceEngine.Dialog -> null
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "speech recognizer could not be created", e)
        null
    }

    /**
     * Heard the phrase: let the mic go first, then raise the floating button's order sheet over the app in front,
     * already listening — the same thing holding the floating button does, so the order lands in the app the user
     * was using instead of in this app's own chat.
     *
     * A background activity start can be refused without an exception (Android 10 and later, and more strictly
     * from Android 14: a launch the system blocks only leaves a line in logcat). So the sheet's own state is what
     * says whether the wake arrived; when it did not, the phrase becomes a notification to tap instead of nothing.
     */
    private fun wake() {
        // v0.0.72: never over a task that is still going. While the agent works the phone it talks (and reads its
        // reply aloud), and its own voice said "데이지" often enough to wake the listener in the middle of a task —
        // the sheet then opened over the app being worked in, and with notifications off the chat was brought
        // forward instead (the owner: "자꾸 작업중에 돌아오는데 작업 다 끝나기 전까지 못 돌아오게 해줘"). A call is
        // the same voice on the speaker, so it is left alone too.
        if (!HotwordPolicy.wakeAllowed(
                running = AppGraph.runner.running.value,
                callActive = com.phoneuse.voice.CallSession.state.value.active,
                speaking = com.phoneuse.app.ReadAloud.speaking.value,
            )
        ) {
            // Heard and ignored: the listening goes straight on (a fresh session), and nothing is opened.
            restart(HotwordCadence.FIRST_MS)
            return
        }
        val attempt = ++wakeAttempt
        quiet()
        lightUp()
        alert()
        if (openSheet()) {
            main.postDelayed({
                if (attempt != wakeAttempt) return@postDelayed
                if (BubbleAskActivity.isOpen()) Notifier.cancel(this, null, WAKE_NOTIFICATION_ID) else askToTap()
            }, WAKE_VERIFY_MS)
        } else {
            askToTap()
        }
        // If the screen stays off (a refusal), the loop picks itself up again.
        retry = scope.launch {
            delay(WAKE_PAUSE_MS)
            retry = null
            sync()
        }
    }

    /** The floating button's sheet, listening at once. False when the system refused the activity outright. */
    private fun openSheet(): Boolean = try {
        startActivity(sheetIntent())
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "the order sheet could not be opened", e)
        false
    }

    private fun sheetIntent(): Intent = Intent(this, BubbleAskActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        .putExtra(BubbleAskActivity.EXTRA_VOICE, true)

    /**
     * The launch was blocked, so the phrase arrives as a notification instead: one tap opens the same sheet, and
     * a tap is a launch the system always allows. [overlayAllowed] turns the tap into a one-time setting change —
     * the overlay permission is the exemption that lets the sheet open by itself with the screen off.
     */
    private fun askToTap() {
        report(HotwordStatus.Kind.CANNOT_OPEN)
        val open = PendingIntent.getActivity(
            this, REQUEST_WAKE, sheetIntent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = if (overlayAllowed(this)) {
            tr(
                "The system would not let the sheet open by itself. Tap to open it.",
                "시스템이 창을 스스로 열지 못하게 했어요. 눌러서 열어 주세요.",
            )
        } else {
            tr(
                "The system would not let the sheet open by itself with the screen off. Allow \"Display over other apps\" to make this one tap unnecessary.",
                "화면이 꺼진 상태에서는 창이 스스로 열리지 못했어요. '다른 앱 위에 표시'를 허용하면 이 탭 없이 열려요.",
            )
        }
        val builder = Notifier.builder(this, Notifier.Channel.NEEDS_OK)
            .setContentTitle(tr("\"${Hotword.SPOKEN_EN}\" — tap to open", "\"${Hotword.SPOKEN}\" — 눌러서 열기"))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        // A full-screen intent is the one launch the system still allows with the screen off, even when a background
        // activity start is refused (v0.0.52): with overlay permission, a wake that could not open the sheet by
        // itself opens it from the notification instead of only asking for a tap.
        if (overlayAllowed(this)) builder.setFullScreenIntent(open, true)
        val notification = builder.build()
        val posted = Notifier.post(this, null, WAKE_NOTIFICATION_ID, notification)
        if (!posted) {
            // Notifications are off, so the tap is not available either: bring the app up instead of nothing.
            Log.w(TAG, "the wake could not be shown; opening the app")
            openChat()
        }
    }

    /** No sheet and no notification (an activity start the system refused): the chat opens ready for the order. */
    private fun openChat() {
        // A task in progress is not interrupted to show the chat (v0.0.72, see [wake]).
        if (AppGraph.runner.running.value) return
        AppGraph.focusComposer()
        // The activity is the one that turns the screen on (setTurnScreenOn); this only says it is that launch.
        AppGraph.markHotwordWake()
        try {
            startActivity(MainActivity.screenIntent(this, AppScreen.HOME))
        } catch (e: RuntimeException) {
            Log.w(TAG, "the app could not be brought forward", e)
        }
    }

    /** A short tick in the hand, the way a phone says it heard you. */
    private fun alert() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        runCatching { vibrator.vibrate(VibrationEffect.createOneShot(28, 120)) }
    }

    /**
     * Lights the screen for the few seconds it takes the app to arrive. The activity asks for this too
     * (`setTurnScreenOn`), but a launch with the phone locked stays behind the keyguard and may not be shown at all,
     * and the phrase is meant to bring the phone up in the user's hand either way. It releases itself.
     */
    private fun lightUp() {
        val pm = power ?: return
        runCatching {
            @Suppress("DEPRECATION") // SCREEN_BRIGHT_WAKE_LOCK is the only screen lock an app may still take
            val lock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "$WAKE_LOCK_TAG:screen",
            )
            lock.setReferenceCounted(false)
            lock.acquire(SCREEN_KICK_MS)
        }.onFailure { Log.w(TAG, "could not light the screen", it) }
    }

    private inner class Listener(private val id: Int) : RecognitionListener {
        /** Only a session that reached this point counts as started: errors before it back off. */
        override fun onReadyForSpeech(params: Bundle?) {
            if (id != session) return
            // The microphone is ours again (v0.0.75): a run of ERROR_AUDIOs built up while a call or the voice sheet
            // held it (each one lengthening the cool-down), and without this the wake word stayed deaf for the longest
            // of them after the call ended. A session that reached "ready" is proof the microphone came back.
            micBusyStreak = 0
            micBlockedUntil = 0L
            sessionReady = true
            report(HotwordStatusRule.listening())
        }

        override fun onBeginningOfSpeech() {
            if (id == session && progress.beganAt == null) progress.speech(SystemClock.elapsedRealtime())
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (id == session) ear.onLevel(rmsdB)
        }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            if (id == session) main.removeCallbacks(finishWake)
        }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        /** Partial text wakes it at once: the phrase is usually the first thing said, and a sentence carries on. */
        override fun onPartialResults(partialResults: Bundle?) {
            if (id != session) return
            val words = text(partialResults) ?: return
            // Some providers skip onBeginningOfSpeech. Keep the earliest evidence for late finals.
            if (!progress.partial(words, SystemClock.elapsedRealtime())) return
            main.removeCallbacks(finishWake)
            if (direct && VoiceCommand.wakeOnly(words)) main.postDelayed(finishWake, 1_800L)
            worked()
            if (!direct && Hotword.matches(words)) wake()
        }

        override fun onResults(results: Bundle?) {
            if (id != session) return
            val words = text(results)
            if (words != null) progress.finalWords()
            if (direct && words != null) {
                if (!wantListen() || ReadAloud.speaking.value || VoiceBridge.activeSession.value != null) {
                    quiet()
                    sync()
                    return
                }
                val now = SystemClock.elapsedRealtime()
                val order = commands.accept(words, now, progress.beganAt ?: now)
                if (order != null) {
                    worked()
                    alert()
                    val waiting = order.isEmpty()
                    val notice = Notifier.builder(this@HotwordService, Notifier.Channel.LISTENING_STATUS)
                        .setVisibility(Notification.VISIBILITY_SECRET)
                        .setContentTitle(if (waiting) tr("Listening", "명령을 듣고 있어요") else tr("Voice command", "음성 명령"))
                        .setContentText(if (waiting) tr("Speak within 7 seconds", "7초 안에 말씀하세요") else com.phoneuse.memory.MemorySecrets.redact(order).take(80))
                        .setTimeoutAfter(if (waiting) VoiceCommand.WINDOW_MS else 3500L)
                        .build()
                    Notifier.post(this@HotwordService, null, WAKE_NOTIFICATION_ID, notice)
                    if (!waiting && !AppGraph.runner.steerOrSend(order)) {
                        android.widget.Toast.makeText(this@HotwordService, tr("Command declined", "명령을 접수하지 못했어요"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    restart(if (waiting) 80L else HotwordCadence.FIRST_MS)
                    return
                }
            } else if (words != null && Hotword.matches(words)) {
                worked()
                wake()
                return
            }
            if (words != null) {
                // The engine heard words, so it works; it just was not the phrase.
                engineErrors = 0
                micBusyStreak = 0
            }
            // Nothing said, or something else: a quiet session in a row, and the next one comes a little later.
            // A session that heard a voice but no phrase gets no gap at all: the person who spoke is still there and
            // may say the name again (v0.0.73, see [HotwordEar]).
            val gap = ear.gapFor(HotwordCadence.quietGap(quietEndings, screenOn))
            quietEndings++
            restart(gap)
        }

        override fun onError(error: Int) {
            if (id != session) return
            val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val retry = HotwordPolicy.afterError(error, engineInUse, quietEndings, engineErrors, screenOn)
            if (silence) quietEndings++
            val failed = "engine=$engineInUse" + if (silence) "" else ", ${engineErrors + 1} in a row"
            Log.w(TAG, "recognizer error $error ($failed)")
            when {
                retry.stop -> {
                    Log.w(TAG, "microphone permission lost; the wake word stops")
                    stopSelf()
                    return
                }
                // The microphone is someone else's for a moment; the engine is fine and stays.
                retry.micBusy -> {
                    commands.cancel()
                    micBusyStreak++
                    val quietFor = minOf(retry.delayMs * micBusyStreak, MAX_MIC_BUSY_MS)
                    micBlockedUntil = SystemClock.elapsedRealtime() + quietFor
                    report(HotwordStatus.Kind.MIC_BUSY)
                }
                error == SpeechRecognizer.ERROR_NO_MATCH && engineInUse == VoiceEngine.OnDevice &&
                    !onDeviceFailed && progress.missed(ear.heardVoice()) -> {
                    onDeviceFailed = true
                    report(HotwordStatus.Kind.ENGINE_ERROR, errorName(error))
                    restart(HotwordPolicy.SILENCE_MS, recreate = true)
                    return
                }
                silence -> Unit
                retry.fallback && engineInUse == VoiceEngine.OnDevice && !onDeviceFailed -> {
                    // The on-device recognizer cannot listen here: the installed one takes over for the rest of
                    // this run, at once, instead of two more failures on an engine that will not work.
                    Log.w(TAG, "on-device recognition keeps failing; using the installed recognizer")
                    onDeviceFailed = true
                    engineErrors = 0
                    report(HotwordStatus.Kind.ENGINE_ERROR, errorName(error))
                }
                else -> {
                    engineErrors++
                    report(HotwordStatus.Kind.ENGINE_ERROR, errorName(error))
                }
            }
            restart(if (silence) ear.gapFor(retry.delayMs) else retry.delayMs, recreate = retry.recreate || retry.fallback)
        }

        /** Words came back: the engine works, so the failure count starts over. */
        private fun worked() {
            quietEndings = 0
            engineErrors = 0
            micBusyStreak = 0
        }

        private fun text(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    // ---- what it is doing -------------------------------------------------------------------------

    /** Records the current state and keeps the notification's line in step with it. */
    private fun report(kind: HotwordStatus.Kind, detail: String = "") {
        if (kind == HotwordStatus.Kind.CANNOT_OPEN) cannotOpenAt = SystemClock.elapsedRealtime()
        val next = HotwordStatus(kind, detail)
        if (status.value == next) {
            // v0.0.87: a state card that was swiped away or cleared comes back on the next look, even when the state
            // itself did not change (a new task, screen on/off, the microphone freed).
            if (!statusPosted()) pushNotification()
            return
        }
        status.value = next
        pushNotification()
    }

    /**
     * v0.0.87: the foreground notification keeps ONE fixed line (see [buildForeground]) and is never reposted; the live
     * state line is an ordinary notification on [Notifier.Channel.LISTENING_STATUS] (IMPORTANCE_LOW, silent) with its own
     * id. The v0.0.85/v0.0.86 device checks showed the owner's Galaxy never refreshed the FGS notification's text —
     * neither `notify()` nor a second `startForeground()` — while ordinary notifications refreshed fine (the Digital
     * Wellbeing card moved every few minutes). So the live line is replaced with cancel + notify, the way every other
     * ordinary notification on this phone updates.
     */
    private fun pushNotification() {
        if (!foreground || !running) return
        val n = runCatching { buildStatus() }.getOrNull() ?: return
        val nm = notifications ?: return
        // Cancel first, then notify: replacing a posted notification outright is what moved the timestamp and text on
        // this OneUI build; setOnlyAlertOnce + the silent LOW channel keep it quiet either way.
        runCatching { nm.cancel(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID) }
        runCatching { nm.notify(STATUS_NOTIFICATION_TAG, STATUS_NOTIFICATION_ID, n) }
    }

    /** Whether the live state card is still in the shade (false after a swipe or a clear-all). */
    private fun statusPosted(): Boolean = runCatching {
        notifications?.activeNotifications?.any { it.tag == STATUS_NOTIFICATION_TAG && it.id == STATUS_NOTIFICATION_ID } == true
    }.getOrDefault(false)

    /** The engine's name and its error, short enough for a Settings line and a notification. */
    private fun engineError(engine: VoiceEngine): String = when (engine) {
        is VoiceEngine.Service -> "Google"
        VoiceEngine.OnDevice -> "on-device"
        VoiceEngine.Dialog -> "dialog"
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK -> "network"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
        SpeechRecognizer.ERROR_AUDIO -> "audio"
        SpeechRecognizer.ERROR_SERVER -> "server"
        SpeechRecognizer.ERROR_CLIENT -> "client"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "server disconnected"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language unavailable"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "too many requests"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
        else -> "code $error"
    }

    // ---- the notification -------------------------------------------------------------------------

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this, REQUEST_OPEN, MainActivity.screenIntent(this, AppScreen.HOME),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun turnOffAction(): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(this, R.drawable.ic_stat_phoneuse),
        tr("Turn off", "끄기"),
        PendingIntent.getService(
            this, REQUEST_OFF,
            Intent(this, HotwordService::class.java).setAction(ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).build()

    /**
     * The foreground service's notification (v0.0.87): one fixed line, posted once by [startInForeground] and never
     * reposted — Android only requires an FGS to have one, and this phone does not refresh an FGS notification's text.
     */
    private fun buildForeground(): Notification {
        val builder = Notifier.builder(this, Notifier.Channel.LISTENING)
            .setContentTitle(tr("Wake word \"${Hotword.SPOKEN_EN}\" standby", "호출어 \"${Hotword.SPOKEN}\" 대기"))
            .setContentText(tr("Wake word service is running", "호출어 서비스가 켜져 있어요"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
            .addAction(turnOffAction())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    /**
     * v0.0.87: the live state card — an ordinary (non-FGS) notification on the silent LOW channel, so the shade shows
     * what the wake word is doing right now ("앱 화면을 보는 동안은 쉬어요" ↔ "…를 듣고 있어요") and updates with the state.
     */
    private fun buildStatus(): Notification {
        val builder = Notifier.builder(this, Notifier.Channel.LISTENING_STATUS)
            .setContentTitle(tr("Wake word \"${Hotword.SPOKEN_EN}\"", "호출어 \"${Hotword.SPOKEN}\""))
            .setContentText(status.value.text())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
            .addAction(turnOffAction())
        return builder.build()
    }

    /** False when the system refuses to make this a foreground service (the app is being torn down). */
    private fun startInForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildForeground(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        foreground = true
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "foreground service refused", e)
        stopSelf()
        false
    }

    companion object {
        private const val TAG = "Hotword"

        /** Set in Settings and from the notification's "끄기". */
        const val ACTION_TURN_OFF = "com.phoneuse.hotword.TURN_OFF"

        private const val NOTIFICATION_ID = 4016

        /** v0.0.87: the live state card, a separate ordinary notification (not the FGS one). */
        private const val STATUS_NOTIFICATION_ID = 4020
        private const val STATUS_NOTIFICATION_TAG = "hotword_status"
        private const val REQUEST_OPEN = 4016
        private const val REQUEST_OFF = 4017

        /** The wake that could not open its sheet: its notification and the tap that opens it. */
        private const val WAKE_NOTIFICATION_ID = 4019
        private const val REQUEST_WAKE = 4019

        /** The longest a session may stay silent before it is replaced. */
        private const val WATCHDOG_MS = 25_000L
        private const val WATCHDOG_CHECK_MS = 5_000L

        /** v0.0.86: how long a session told to listen may take to say "ready" (onReadyForSpeech) before it counts as a dead engine. */
        private const val READY_TIMEOUT_MS = 5_000L
        private const val READY_TIMEOUT_DETAIL = "no response"

        /** v0.0.86: how long after the service is created the line may still say "켜는 중…" before the guard looks again. */
        private const val STARTING_GUARD_MS = 1_500L

        /** The longest a taken-microphone cool-down grows to, so a long recording is not fought. */
        private const val MAX_MIC_BUSY_MS = 30_000L

        /** The longest a session waits through a pause before the engine calls it over (v0.0.73). */
        private const val SESSION_SILENCE_MS = 10_000L

        /** How long a refused launch keeps its line in Settings before the ordinary state is shown again. */
        private const val CANNOT_OPEN_SHOWN_MS = 8_000L

        /** How long the screen stays lit after the phrase, long enough for the app to come up. */
        private const val SCREEN_KICK_MS = 8_000L

        /** The mic stays shut for a moment after waking, so the app opening is not heard as another word. */
        private const val WAKE_PAUSE_MS = 2_500L

        /** How long the sheet has to appear before the wake counts as refused by the system. */
        private const val WAKE_VERIFY_MS = 1_200L

        /** The screen-off listening lock; renewed on every sync so a stale one still expires. */
        private const val WAKE_LOCK_TAG = "PhoneUse:hotword"
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L

        private val status = MutableStateFlow(HotwordStatus(HotwordStatus.Kind.OFF))

        /** What the service is doing, for Settings and for anything else that has to say it. */
        val state: StateFlow<HotwordStatus> = status.asStateFlow()

        /** The running service, or null; [start] is a no-op while it is up. */
        @Volatile
        var instance: HotwordService? = null
            private set

        /** True when this app may draw over other apps: the exemption that opens the sheet from the background. */
        fun overlayAllowed(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun needed(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED

        /**
         * Turns the service on. False when it cannot run (no microphone permission, or the system refuses a
         * foreground service started from the background — a boot or an update).
         */
        fun start(context: Context): Boolean {
            val app = context.applicationContext
            if (instance != null) return true
            if (needed(app)) return false
            return try {
                app.startForegroundService(Intent(app, HotwordService::class.java))
                true
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not start the wake word", e)
                false
            }
        }

        fun stop(context: Context) {
            context.applicationContext.stopService(Intent(context.applicationContext, HotwordService::class.java))
        }

        /**
         * Starts it when Settings has it on. Called when a screen of the app comes up, which is also how it comes
         * back after a reboot or an update (Android 14 refuses a microphone foreground service from the
         * background; while the app is in front the same start is allowed).
         */
        fun arm(context: Context) {
            val app = context.applicationContext
            if (instance != null) return
            CoroutineScope(Dispatchers.IO).launch {
                val on = runCatching { AppGraph.settings.hotword.first() }.getOrDefault(false)
                if (on) start(app)
            }
        }
    }
}

/** After a reboot or an update the wake word cannot start by itself on Android 14+; this asks for one tap. */
class HotwordBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val app = context.applicationContext
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val on = runCatching { AppGraph.settings.hotword.first() }.getOrDefault(false)
                        if (on && !HotwordService.start(app)) postOnce(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private fun postOnce(context: Context) {
        val open = PendingIntent.getActivity(
            context, 4018, MainActivity.screenIntent(context, AppScreen.HOME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notifier.builder(context, Notifier.Channel.LISTENING)
            .setContentTitle(tr("Wake word is off until you open the app", "호출어가 앱을 열 때까지 꺼져 있어요"))
            .setContentText(tr("Tap to start listening for \"${Hotword.SPOKEN_EN}\" again", "눌러서 \"${Hotword.SPOKEN}\"를 다시 듣게 하기"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        Notifier.post(context, null, 4018, notification)
    }
}
