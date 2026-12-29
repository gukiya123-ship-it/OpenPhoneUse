package com.phoneuse.voice

import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import android.os.SystemClock
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.phoneuse.i18n.tr
import com.phoneuse.notify.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps a call alive while the app is not in front: the assistant may be operating another app mid-call, and the
 * microphone and the voice have to keep working while it does. A foreground service of the `microphone` type is what
 * Android allows that for (the same type the wake word uses), and its notification says the microphone is in use and
 * gives one tap to end the call.
 *
 * The session itself is [CallSession]; this service only holds the process and the foreground state, and stops itself
 * the moment the call is over.
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hud = com.phoneuse.overlay.PillHud
    private var timer: Job? = null
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            CallSession.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        @Suppress("DEPRECATION")
        val receiver = intent?.getParcelableExtra<android.os.ResultReceiver>(EXTRA_LIVE)
        if (CallSession.state.value.active || timer != null) {
            receiver?.send(android.app.Activity.RESULT_OK, null)
            return START_NOT_STICKY
        }
        val live = receiver != null
        try {
            startForeground(ID, notification(CallSession.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Without the microphone type the system refuses the service: the call cannot run in the background.
            Log.w(TAG, "the call service could not come to the front", e)
            receiver?.send(android.app.Activity.RESULT_CANCELED, null)
            stopSelf()
            return START_NOT_STICKY
        }
        receiver?.send(android.app.Activity.RESULT_OK, null)
        if (live) {
            timer = scope.launch {
                val minutes = runCatching { com.phoneuse.app.AppGraph.settings.liveMinutes.first() }.getOrDefault(60)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val session = LiveWindow.start(SystemClock.elapsedRealtime(), minutes)
                JoyrideSession.window = session
                try {
                    hud.showLive(this@CallService)
                    beginCall()
                    var lastMinute = -1L
                    while (JoyrideSession.window === session && CallSession.state.value.active) {
                        val left = session.seconds(SystemClock.elapsedRealtime())
                        if (left == 0L) {
                            CallSession.stop()
                            break
                        }
                        val minute = session.minutesLeft(SystemClock.elapsedRealtime())
                        if (lastMinute != minute) {
                            lastMinute = minute
                            JoyrideSession.remaining.value = minute
                            refreshWidget()
                        }
                        updatePill(CallSession.state.value)
                        delay((session.deadline - SystemClock.elapsedRealtime()).coerceIn(1L, 1000L))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Live controls unavailable", e)
                    android.widget.Toast.makeText(this@CallService, "라이브 제어창을 열지 못했어요", android.widget.Toast.LENGTH_LONG).show()
                    CallSession.stop()
                } finally {
                    clearLive()
                    stopSelf()
                }
            }
        } else beginCall()
        return START_NOT_STICKY
    }

    private fun updatePill(state: CallState) {
        val label = when (state.phase) {
            CallPhase.THINKING -> "생각 중"
            CallPhase.SPEAKING -> "말하는 중"
            CallPhase.LISTENING -> "듣는 중"
            else -> "연결 중"
        }
        JoyrideSession.window?.let { hud.updateLive(state, label, it.clock(SystemClock.elapsedRealtime())) }
    }

    private fun refreshWidget() {
        val app = applicationContext
        CoroutineScope(Dispatchers.IO).launch { com.phoneuse.widget.WidgetSync.update(app, com.phoneuse.widget.OneTapWidget()) }
    }

    private fun clearLive() {
        if (JoyrideSession.window == null) return
        JoyrideSession.window = null
        JoyrideSession.remaining.value = 0L
        hud.closeLive()
        com.phoneuse.service.CallProjection.endLive(this)
        refreshWidget()
    }

    private fun beginCall() {
        com.phoneuse.service.KeepAlive.acquire(this, com.phoneuse.service.KeepAlive.CALL_REASON)
        CallSession.begin(this)
        watch?.cancel()
        watch = scope.launch {
            // Only a change worth showing redraws the notification; the microphone's level moves fifty times a second.
            CallSession.state
                .map { it.phase to it.muted }
                .distinctUntilChanged()
                .collect {
                    val state = CallSession.state.value
                    when (state.phase) {
                        CallPhase.IDLE, CallPhase.ERROR -> {
                            if (JoyrideSession.window != null) state.error?.let {
                                android.widget.Toast.makeText(this@CallService, it, android.widget.Toast.LENGTH_LONG).show()
                            }
                            clearLive()
                            stopSelf()
                        }
                        else -> runCatching {
                            updatePill(state)
                            (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
                                .notify(ID, notification(state))
                        }
                    }
                }
        }
    }

    override fun onDestroy() {
        timer?.cancel()
        clearLive()
        com.phoneuse.service.KeepAlive.release(this, com.phoneuse.service.KeepAlive.CALL_REASON)
        watch?.cancel()
        scope.cancel()
        // A service that goes away takes its call with it: nothing should be left listening in the background. An
        // error the user has not closed yet stays on screen (its text is why the call ended).
        if (CallSession.state.value.active) CallSession.stop()
        super.onDestroy()
    }

    private fun notification(state: CallState): Notification {
        val channel = Notifier.Channel.CALL
        val text = when (state.phase) {
            CallPhase.STARTING -> tr("Opening the microphone…", "마이크를 여는 중…")
            CallPhase.LISTENING -> if (state.muted) tr("Microphone off", "마이크 꺼짐") else tr("Listening", "듣는 중")
            CallPhase.THINKING -> tr("Thinking…", "생각하는 중…")
            CallPhase.SPEAKING -> tr("Speaking", "말하는 중")
            CallPhase.ERROR -> state.error ?: tr("The call ended", "통화가 끝났어요")
            CallPhase.IDLE -> tr("The call ended", "통화가 끝났어요")
        }
        val end = PendingIntent.getService(
            this,
            0,
            Intent(this, CallService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notifier.builder(this, channel)
            .setContentTitle(tr("On a call with Daisy", "데이지와 통화 중"))
            .setContentText(text)
            .apply {
                JoyrideSession.window?.let {
                    setContentTitle("데이지 라이브")
                    setWhen(System.currentTimeMillis() + it.deadline - SystemClock.elapsedRealtime())
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                }
            }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_CALL)
            .addAction(Notification.Action.Builder(null, tr("End call", "통화 종료"), end).build())
            .build()
    }

    companion object {
        private const val TAG = "CallService"
        private const val ID = 4411
        private const val EXTRA_LIVE = "com.phoneuse.voice.LIVE"
        const val ACTION_START = "com.phoneuse.voice.CALL_START"
        const val ACTION_END = "com.phoneuse.voice.CALL_END"

        /**
         * Starts a call from a screen of the app (which is in front, so the microphone foreground service is allowed
         * to start). Returns false when the system refused to start the service at all.
         */
        fun launch(context: Context, live: android.os.ResultReceiver? = null): Boolean {
            val intent = Intent(context, CallService::class.java).setAction(ACTION_START)
            if (live != null) intent.putExtra(EXTRA_LIVE, live)
            return try {
                ContextCompat.startForegroundService(context.applicationContext, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "the call service did not start", e)
                false
            }
        }
    }
}
