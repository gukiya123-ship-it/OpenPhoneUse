package com.phoneuse.voice

import android.Manifest
import android.app.Notification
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The wake word: a foreground service that keeps a speech recognizer listening for "헤이 웬디" and raises the
 * floating button's order sheet when it hears it, so a task starts without looking for the app first.
 * The phrase is a name of its own ("헤이 웬디"): a greeting in front of the app's name collided with the
 * phone's own assistant ("하이 빅스비"), which then answered instead.
 *
 * It runs a loop of Android's own `SpeechRecognizer` (the on-device one when the phone has Korean for it), because
 * a hotword that costs nothing per use needs no paid SDK. That loop is why the service says what it costs: the mic
 * is open whenever it listens and a notification stays up.
 *
 * It gives the microphone back rather than taking it:
 * - another app recording (a call, a voice memo, the app's own mic) pauses it until that is over — the
 *   `AudioRecordingCallback` says when, and so does [VoiceBridge] for the app's own voice sheets;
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
    private var settingOn = false
    private var screenOn = true
    private var appInFront = false
    private var speaking = false
    private var bridging = false

    /** The on-device recognizer refused Korean: fall back to the installed one for the rest of this run. */
    private var onDeviceFailed = false

    /** Speech that ended without a result counts up, to back off on a phone that keeps failing. */
    private var failures = 0

    /** Errors that are the engine's own fault in a row: after a few the listening changes engines. */
    private var engineFailures = 0

    /** When our own microphone closed: its recording configuration can outlive the cancel by a moment. */
    private var micClosedAt = Long.MIN_VALUE

    /** Held while listening with the screen off: without it the CPU sleeps and the loop stalls. */
    private var wakeLock: PowerManager.WakeLock? = null

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }

    private val recordings = object : AudioManager.AudioRecordingCallback() {
        /**
         * Only a cue to look again: the API on this compile SDK does not tell whose recording it is, so
         * [micFree] reads the configurations with our own session in mind.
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

    override fun onCreate() {
        super.onCreate()
        instance = this
        screenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true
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
        scope.launch { AppGraph.settings.hotword.collect { on ->
            settingOn = on
            // Switched off (in Settings or from the notification): the notification goes with it.
            if (!on) stopSelf() else {
                updateWakeLock()
                sync()
            }
        } }
        scope.launch { AppGraph.appInFront.collect { front -> appInFront = front; sync() } }
        scope.launch { ReadAloud.speaking.collect { now -> speaking = now; sync() } }
        scope.launch { VoiceBridge.activeSession.collect { id -> bridging = id != null; sync() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TURN_OFF) {
            scope.launch {
                AppGraph.settings.setHotword(false)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        if (instance === this) instance = null
        quiet()
        scope.cancel()
        runCatching { unregisterReceiver(screens) }
        runCatching { audio?.unregisterAudioRecordingCallback(recordings) }
        wakeLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    // ---- the loop ---------------------------------------------------------------------------------

    /** Re-reads everything that decides the mic, and opens or closes it to match. Main thread. */
    private fun sync() {
        if (!running) return
        // Every state change is also the moment to make sure the screen-off lock is what it should be.
        updateWakeLock()
        if (!wantListen()) {
            quiet()
            // While another app records there is nobody to tell us it ended: the configurations are looked at again.
            if (heldByAnotherMic()) poll()
            return
        }
        if (recognizer != null || retry?.isActive == true) return
        listen()
    }

    private fun wantListen(): Boolean =
        settingOn && !appInFront && !speaking && !bridging && hasMic() && micFree()

    /** Everything else is fine and only the microphone itself is taken, by a call or another app. */
    private fun heldByAnotherMic(): Boolean =
        settingOn && !appInFront && !speaking && !bridging && hasMic() && !micFree()

    private fun hasMic(): Boolean = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * False while a call or another app's recording has the microphone. Our own session is one of the recording
     * configurations too, so a configuration that is left once our session is closed is someone else's.
     */
    private fun micFree(): Boolean {
        val mode = audio?.mode ?: return true
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) return false
        if (recognizer != null) return true
        val configs = runCatching { audio?.activeRecordingConfigurations.orEmpty() }.getOrDefault(emptyList())
        if (configs.isEmpty()) return true
        // The session that just closed is still listed for a moment; that one is ours.
        return SystemClock.elapsedRealtime() - micClosedAt < OWN_MIC_LINGER_MS
    }

    /** Looks again shortly: a held microphone has no callback of its own that outlives the recording. */
    private fun poll() {
        if (retry?.isActive == true) return
        retry = scope.launch {
            delay(HOLD_POLL_MS)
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
        } else if (lock.isHeld) {
            runCatching { lock.release() }
        }
    }

    /** One recognition session: the same recognizer again, or a new one for a new engine. */
    private fun listen() {
        val engine = engine() ?: run {
            // No usable engine right now (one is being installed or the phone is out of the mic): try again
            // slowly instead of letting the wake word die quietly.
            Log.w(TAG, "no recognizer for the wake word; retrying")
            retryListen(SLOW_MS)
            return
        }
        if (recognizer != null && engineInUse != engine) release()
        val r = recognizer ?: create(engine)?.also {
            recognizer = it
            engineInUse = engine
        } ?: run {
            Log.w(TAG, "recognizer unavailable: $engine; retrying")
            onDeviceFailed = onDeviceFailed || engine == VoiceEngine.OnDevice
            retryListen(SLOW_MS)
            return
        }
        val id = ++session
        r.setRecognitionListener(Listener(id))
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Hotword.LANGUAGE_TAG)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Hotword.LANGUAGE_TAG)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        try {
            r.startListening(intent)
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not start listening", e)
            restart(RESTART_MS, recreate = true)
            return
        }
        // A provider that never calls back (a lost connection, a busy engine) would leave the mic open silently.
        main.postDelayed({ if (id == session) restart(0, recreate = true) }, WATCHDOG_MS)
    }

    /** A fresh attempt after a failure that never opened a session (no recognizer to cancel). */
    private fun retryListen(delayMs: Long) {
        if (retry?.isActive == true) return
        retry = scope.launch {
            delay(delayMs)
            retry = null
            sync()
        }
    }

    /** Ends the session (if any), waits [delayMs] and starts another one. */
    private fun restart(delayMs: Long, recreate: Boolean = false) {
        session++
        recognizer?.let {
            runCatching { it.cancel() }
            micClosedAt = SystemClock.elapsedRealtime()
        }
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
        session++
        retry?.cancel()
        retry = null
        release()
    }

    private fun release() {
        recognizer?.let {
            runCatching { it.cancel() }
            micClosedAt = SystemClock.elapsedRealtime()
            runCatching { it.destroy() }
        }
        recognizer = null
        engineInUse = null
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
     */
    private fun wake(heard: String) {
        Log.i(TAG, "wake word heard: ${heard.take(60)}")
        quiet()
        lightUp()
        alert()
        if (!openSheet()) openChat()
        // If the screen stays off (a refusal), the loop picks itself up again.
        retry = scope.launch {
            delay(WAKE_PAUSE_MS)
            retry = null
            sync()
        }
    }

    /** The floating button's sheet, listening at once. False when the system refused the activity. */
    private fun openSheet(): Boolean = try {
        startActivity(
            Intent(this, BubbleAskActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(BubbleAskActivity.EXTRA_VOICE, true),
        )
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "the order sheet could not be opened", e)
        false
    }

    /** No sheet (an activity start the system refused): the chat opens ready for the order instead. */
    private fun openChat() {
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
            if (id == session) {
                failures = 0
                engineFailures = 0
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        /** Partial text wakes it at once: the phrase is usually the first thing said. */
        override fun onPartialResults(partialResults: Bundle?) {
            if (id != session) return
            val heard = text(partialResults) ?: return
            if (Hotword.matches(heard)) wake(heard)
        }

        override fun onResults(results: Bundle?) {
            if (id != session) return
            val heard = text(results)
            if (heard != null && Hotword.matches(heard)) wake(heard) else restart(RESTART_MS)
        }

        override fun onError(error: Int) {
            if (id != session) return
            failures++
            when (error) {
                // Silence is not a fault: whatever the engine reports for an empty session, the next one is
                // ordinary and the same engine keeps listening.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    restart(if (failures > FAILURES_BEFORE_SLOW) SLOW_MS else RESTART_MS)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    Log.w(TAG, "microphone permission lost; the wake word stops")
                    stopSelf()
                }
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                    // No Korean on this engine: the other one takes over for the rest of this run; with both
                    // out of Korean, keep trying slowly rather than going quiet for good.
                    engineFailures++
                    if (engineInUse == VoiceEngine.OnDevice && !onDeviceFailed) {
                        onDeviceFailed = true
                        engineFailures = 0
                        restart(RESTART_MS, recreate = true)
                    } else {
                        restart(SLOW_MS, recreate = true)
                    }
                }
                // The engine is busy or rate-limited: a longer breath, a new session, the same engine.
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                    restart(BUSY_MS, recreate = true)
                // Anything else is the engine itself failing (network, audio, server, client): give it a couple
                // of sessions, then hand the listening to another engine so it cannot fail here unnoticed.
                else -> {
                    engineFailures++
                    Log.w(TAG, "recognizer error $error (engine=$engineInUse, $engineFailures in a row)")
                    if (engineFailures >= FAILURES_BEFORE_FALLBACK) {
                        engineFailures = 0
                        if (engineInUse == VoiceEngine.OnDevice && !onDeviceFailed) {
                            onDeviceFailed = true
                            restart(RESTART_MS, recreate = true)
                        } else {
                            restart(SLOW_MS, recreate = true)
                        }
                    } else {
                        restart(if (failures > FAILURES_BEFORE_SLOW) SLOW_MS else RESTART_MS, recreate = true)
                    }
                }
            }
        }

        private fun text(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    // ---- the notification -------------------------------------------------------------------------

    /** The notification the foreground service must show, and the way out of it. */
    private fun build(): Notification {
        val open = PendingIntent.getActivity(
            this, REQUEST_OPEN, MainActivity.screenIntent(this, AppScreen.HOME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val off = PendingIntent.getService(
            this, REQUEST_OFF,
            Intent(this, HotwordService::class.java).setAction(ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notifier.builder(this, Notifier.Channel.LISTENING)
            .setContentTitle(tr("Wake word ready", "호출어 대기 중"))
            .setContentText(tr("Say \"Hey Wendy\" to open the order sheet", "\"헤이 웬디\"라고 말하면 입력창이 열려요"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat_phoneuse),
                    tr("Turn off", "끄기"),
                    off,
                ).build(),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    /** False when the system refuses to make this a foreground service (the app is being torn down). */
    private fun startInForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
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
        private const val REQUEST_OPEN = 4016
        private const val REQUEST_OFF = 4017

        /** How long to wait after speech ends with nothing in it. */
        private const val RESTART_MS = 350L

        /** A busy or broken engine needs longer. */
        private const val BUSY_MS = 1_500L

        /** After repeated failures: a phone that keeps failing should not run the mic in a tight loop. */
        private const val FAILURES_BEFORE_SLOW = 3
        private const val SLOW_MS = 4_000L

        /** Engine errors in a row before the other recognizer is tried (on-device → installed). */
        private const val FAILURES_BEFORE_FALLBACK = 2

        /** The longest a session may stay silent before it is replaced. */
        private const val WATCHDOG_MS = 15_000L

        /** While another app records: how often to see whether it still does (there is no callback for the end). */
        private const val HOLD_POLL_MS = 2_000L

        /** How long our own recording configuration may still be listed after the session closed. */
        private const val OWN_MIC_LINGER_MS = 1_500L

        /** The screen-off listening lock; renewed on every sync so a stale one still expires. */
        private const val WAKE_LOCK_TAG = "PhoneUse:hotword"
        private const val WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L

        /** How long the screen stays lit after the phrase, long enough for the app to come up. */
        private const val SCREEN_KICK_MS = 8_000L

        /** The mic stays shut for a moment after waking, so the app opening is not heard as another word. */
        private const val WAKE_PAUSE_MS = 2_500L

        /** The running service, or null; [start] is a no-op while it is up. */
        @Volatile
        var instance: HotwordService? = null
            private set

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
            .setContentText(tr("Tap to start listening for \"Hey Wendy\" again", "눌러서 \"헤이 웬디\"를 다시 듣게 하기"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        Notifier.post(context, null, 4018, notification)
    }
}
