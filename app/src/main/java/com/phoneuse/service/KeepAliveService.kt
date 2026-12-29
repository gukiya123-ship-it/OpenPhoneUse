package com.phoneuse.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.phoneuse.i18n.tr
import com.phoneuse.notify.AppScreen
import com.phoneuse.notify.Notifier
import com.phoneuse.notify.Tap

/**
 * Keeps the process running while a task works, so Android's Doze and battery limits cannot freeze it mid-task.
 *
 * The trick is the one a media app uses: a foreground service of the `mediaPlayback` type, an active [MediaSession]
 * that says it is playing, an inaudible 8 kHz loop through [AudioTrack] (volume 0) and a partial wake lock. The
 * system then treats this app as a media app that is playing, keeps its process scheduled and does not put it into
 * app standby or freeze it — which is what used to stop a background task (or the background display) after a while
 * with the screen off.
 *
 * It runs only as long as something needs it ([KeepAlive.acquire]/[KeepAlive.release]): a run's start and its end,
 * a Stop, or the user's own "백그라운드 실행" toggle going off all release it at once, and with it the session, the
 * silence and the wake lock.
 */
class KeepAliveService : Service() {

    private var session: MediaSession? = null
    private var track: AudioTrack? = null
    private var writer: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    /** v0.0.77: a Wi-Fi lock beside the CPU lock, so Wi-Fi power save / Doze does not park the radio mid-task. */
    private var wifi: WifiManager.WifiLock? = null
    private val renew = Handler(Looper.getMainLooper())
    private val renewLock = Runnable { holdWakeLock() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        up = true
        startSession()
        startSilence()
        holdWakeLock()
        holdWifiLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The notification of a foreground service, in the app's own look; the channel is silent and icon-less.
        // With the user's own "백그라운드 실행" switch the service outlives every task, and says so.
        val standing = KeepAlive.holds(KeepAlive.SETTING_REASON)
        val notification = Notifier.builder(this, Notifier.Channel.RUNNING)
            .setContentTitle(
                if (standing) tr("Background execution on", "백그라운드 실행 켜짐")
                else tr("Keeping the task running", "작업이 멈추지 않게 유지 중"),
            )
            .setContentText(
                if (standing) tr("The app stays open until you turn it off in Settings.", "설정에서 끌 때까지 앱이 꺼지지 않아요.")
                else tr("It ends by itself when the task does.", "작업이 끝나면 저절로 꺼져요."),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(Notifier.open(this, Tap.Screen(AppScreen.HOME)))
            .build()
        try {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Keep-alive foreground service refused")
            stopSelf()
            return START_NOT_STICKY
        }
        // Re-asserted on every start: the system may have dropped a lock while the service sat idle between tasks.
        holdWakeLock()
        holdWifiLock()
        if (!KeepAlive.needed()) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        up = false
        renew.removeCallbacks(renewLock)
        writer?.interrupt()
        writer = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        runCatching { session?.isActive = false }
        runCatching { session?.release() }
        session = null
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
        WifiLocks.release(wifi)
        wifi = null
        KeepAlive.playing = false
        super.onDestroy()
    }

    /** An active "playing" session: the system files this app under media playback, not under a frozen background app. */
    private fun startSession() {
        if (session != null) return
        val s = try {
            MediaSession(this, "PhoneUse")
        } catch (e: RuntimeException) {
            Log.w(TAG, "media session unavailable", e)
            return
        }
        runCatching {
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE)
                    .build(),
            )
            s.isActive = true
        }
        session = s
    }

    /**
     * The inaudible loop: one second of silent 16-bit samples written over and over at volume 0. It costs almost
     * nothing, and it is what makes the session (and the process behind it) count as playing.
     */
    private fun startSilence() {
        if (track != null) return
        val rate = SILENT_RATE
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val buffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(MIN_BUFFER)
        val t = try {
            AudioTrack(attributes, format, buffer, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
        } catch (e: RuntimeException) {
            Log.w(TAG, "silent track unavailable", e)
            return
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { t.release() }
            return
        }
        // Volume 0 keeps it inaudible whatever the phone's volume is; the stream itself is how the system knows.
        runCatching { t.setVolume(0f) }
        t.play()
        track = t
        KeepAlive.playing = true
        val zeros = ByteArray(buffer)
        writer = Thread({
            while (!Thread.currentThread().isInterrupted) {
                val written = try {
                    t.write(zeros, 0, zeros.size)
                } catch (e: RuntimeException) {
                    break
                }
                // A released or paused track stops here instead of spinning.
                if (written <= 0 && t.playState != AudioTrack.PLAYSTATE_PLAYING) break
            }
        }, "phoneuse-silence").apply {
            isDaemon = true
            start()
        }
    }

    /** A partial wake lock so the CPU keeps running between the agent's steps, renewed for as long as the service is. */
    private fun holdWakeLock() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        val lock = wake ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneUse:task").apply {
            setReferenceCounted(false)
            wake = this
        }
        runCatching { lock.acquire(WAKE_LOCK_MS) }
        renew.removeCallbacks(renewLock)
        renew.postDelayed(renewLock, WAKE_LOCK_MS - RENEW_MARGIN_MS)
    }

    /** The Wi-Fi lock beside the wake lock (v0.0.77): the radio stays fully on, and the network stays awake. */
    private fun holdWifiLock() {
        if (wifi == null) wifi = WifiLocks.acquire(this, "PhoneUse:task")
        else wifi?.let { runCatching { if (!it.isHeld) it.acquire() } }
    }

    companion object {
        private const val TAG = "PhoneUse"
        private const val ID = 4312
        private const val SILENT_RATE = 8_000
        private const val MIN_BUFFER = 4_096
        private const val WAKE_LOCK_MS = 10 * 60 * 1000L
        private const val RENEW_MARGIN_MS = 60 * 1000L

        /** The service is up (its `onCreate` ran and `onDestroy` has not). */
        @Volatile
        internal var up = false
    }
}

/**
 * Who needs the process kept awake, from anywhere in the app: a run while it goes, the background display while the
 * user works on the main screen with it, and the user's own "백그라운드 실행" switch, which keeps it up between tasks.
 * The service comes up with the first [acquire] and goes with the last [release], so nothing of it (session,
 * silence, wake lock, notification) outlives the work it was for.
 */
object KeepAlive {
    /** The reason the user's own "백그라운드 실행" switch holds: it does not go with any task. */
    const val SETTING_REASON = "setting"

    /** A live call (voice/CallService) holds the process too: a call working a task must not be frozen mid-call. */
    const val CALL_REASON = "call"

    /** Who is asking for it right now, apart from Android, so the rule can be checked without a device. */
    private val held = KeepAliveReasons()

    /** The app's own inaudible loop is playing. Other parts of the app must not take it for another app's music. */
    @Volatile
    var playing = false
        internal set

    /** Reasons currently asking for it (a run, the background display, the user's switch). */
    fun needed(): Boolean = held.needed()

    /** Whether [reason] is one of the reasons right now. */
    fun holds(reason: String): Boolean = held.holds(reason)

    /**
     * Whether another app is playing music right now. The app's own inaudible keep-alive loop is an active media
     * track too, so it is taken out: it is never music anyone hears, and treating it as one would make a finished
     * task "stay" on a game's screen and tell the media tool that sound is playing.
     */
    fun otherAudioPlaying(audio: AudioManager): Boolean = audio.isMusicActive && !playing

    /** Keeps the process awake for [reason] until the same reason is released. */
    fun acquire(context: Context, reason: String) {
        val app = context.applicationContext ?: context
        held.add(reason)
        if (KeepAliveService.up) return
        try {
            app.startForegroundService(Intent(app, KeepAliveService::class.java))
        } catch (e: RuntimeException) {
            // Refused (a background start the system would not allow): the task still runs, just without the guard.
            Log.w("PhoneUse", "keep-alive service refused", e)
        }
    }

    /** Drops [reason]; the service goes when nothing else asks for it. */
    fun release(context: Context, reason: String) {
        if (held.remove(reason)) return
        val app = context.applicationContext ?: context
        runCatching { app.stopService(Intent(app, KeepAliveService::class.java)) }
    }
}

/**
 * A Wi-Fi lock for background work (v0.0.77): Android's Wi-Fi power save and Doze leave the radio parked
 * between packets while the screen is off, which is the latency spike a task or a call feels as a hang. Held
 * with the CPU lock and released with it. `WIFI_MODE_FULL_LOW_LATENCY` (API 29+) keeps the radio in its
 * lowest-latency state without the old high-performance scan implications.
 */
object WifiLocks {
    fun acquire(context: Context, tag: String): WifiManager.WifiLock? {
        val wm = runCatching { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager }.getOrNull() ?: return null
        val lock = runCatching {
            wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, tag).apply { setReferenceCounted(false) }
        }.getOrNull() ?: return null
        runCatching { if (!lock.isHeld) lock.acquire() }.onFailure { Log.w("PhoneUse", "wifi lock refused", it) }
        return lock
    }

    fun release(lock: WifiManager.WifiLock?) {
        if (lock == null) return
        runCatching { if (lock.isHeld) lock.release() }
    }
}

/**
 * The set of reasons that keep the process awake, without the Android side: [KeepAlive.acquire] adds one and
 * [KeepAlive.release] drops it, and the service lives exactly as long as the set is not empty. Apart from the
 * service so the rule (a task ending does not stop it while the user's switch is on) can be checked without a device.
 */
class KeepAliveReasons {
    private val reasons = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun add(reason: String) {
        reasons.add(reason)
    }

    /** Drops [reason]; true when something else still asks for the process. */
    fun remove(reason: String): Boolean {
        reasons.remove(reason)
        return needed()
    }

    fun needed(): Boolean = reasons.isNotEmpty()

    fun holds(reason: String): Boolean = reason in reasons
}
