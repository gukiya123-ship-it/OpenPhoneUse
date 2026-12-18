package com.phoneuse.voice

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
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            CallSession.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(ID, notification(CallSession.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Without the microphone type the system refuses the service: the call cannot run in the background.
            Log.w(TAG, "the call service could not come to the front", e)
            CallSession.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        // v0.0.77: a live call keeps the process awake (partial wake lock + Wi-Fi lock) for as long as it runs, so a
        // call that is working a phone task in the background is not frozen when the screen goes off.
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
                        CallPhase.IDLE, CallPhase.ERROR -> stopSelf()
                        else -> runCatching {
                            (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
                                .notify(ID, notification(state))
                        }
                    }
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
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
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_CALL)
            .addAction(Notification.Action.Builder(null, tr("End call", "통화 종료"), end).build())
            .build()
    }

    companion object {
        private const val TAG = "CallService"
        private const val ID = 4411
        const val ACTION_START = "com.phoneuse.voice.CALL_START"
        const val ACTION_END = "com.phoneuse.voice.CALL_END"

        /**
         * Starts a call from a screen of the app (which is in front, so the microphone foreground service is allowed
         * to start). Returns false when the system refused to start the service at all.
         */
        fun launch(context: Context): Boolean {
            val intent = Intent(context, CallService::class.java).setAction(ACTION_START)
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
