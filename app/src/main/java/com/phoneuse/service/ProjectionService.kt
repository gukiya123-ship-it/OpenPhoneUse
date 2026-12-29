package com.phoneuse.service

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.app.PendingIntent
import android.os.IBinder
import android.util.Log
import com.phoneuse.i18n.tr
import com.phoneuse.notify.Notifier

/**
 * Keeps a MediaProjection (and so the continuous mirrored VirtualDisplay of [VirtualDisplaySupport]) alive while
 * the phone is used: Android 14+ only lets a foreground service with the mediaProjection type hold one, and the
 * capture ends when that service ends.
 *
 * v0.0.80 lifecycle hardening: an empty restart (the system bringing a non-sticky service back after it was killed
 * a moment ago) stops itself instead of showing a notification that does nothing, and a projection the system ends
 * ([VirtualDisplaySupport.onStopped], e.g. the user revokes the capture from the status bar or another app takes the
 * single capture slot) stops this service at once so the notice matches reality and the next request starts fresh.
 *
 * The service holds no data. Its notification says the screen is being read and offers to stop it.
 */
class ProjectionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val stop = PendingIntent.getService(
            this, ID, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notifier.builder(this, Notifier.Channel.PROGRESS)
            .setContentTitle(tr("Reading the screen in the background", "백그라운드로 화면을 읽는 중"))
            .setContentText(tr("Tap to stop.", "탭하면 멈춰요."))
            .setContentIntent(stop)
            .setOngoing(true)
            .build()
        try {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screen capture foreground service refused")
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (VirtualDisplaySupport.projection == null && resultCode == Activity.RESULT_OK && data != null) {
            val deadline = intent?.getLongExtra(ProjectionPermissionActivity.LIVE, 0) ?: 0L
            if (deadline != 0L && deadline != com.phoneuse.voice.JoyrideSession.window?.deadline) {
                stopSelf()
                return START_NOT_STICKY
            }
            val manager = getSystemService(MediaProjectionManager::class.java)
            val projection = try {
                manager?.getMediaProjection(resultCode, data)
            } catch (e: Exception) {
                Log.w(TAG, "media projection could not be created", e)
                null
            }
            VirtualDisplaySupport.attach(projection, this)
            if (deadline != 0L) {
                CallProjection.attachedLive(projection)
                if (projection != null) VirtualDisplaySupport.warmMirror(this)
            }
            if (projection == null) stopSelf()
            else VirtualDisplaySupport.onStopped = { stopSelf() }
        } else if (VirtualDisplaySupport.projection == null) {
            // Nothing to mirror (or a restart with no consent): stop instead of showing a notification that does nothing.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        VirtualDisplaySupport.onStopped = null
        VirtualDisplaySupport.release()
        VirtualDisplaySupport.attach(null)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PhoneUse"
        private const val ACTION_STOP = "com.phoneuse.projection.STOP"
        private const val ID = 4211
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        /** Asks Android to stop the projection, ending the service with it. */
        fun stop(context: Context) {
            context.stopService(Intent(context, ProjectionService::class.java))
        }
    }
}
