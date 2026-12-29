package com.phoneuse.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import com.phoneuse.widget.WidgetLinks
import java.util.Locale

internal data class LiveWindow(val deadline: Long) {
    fun seconds(now: Long) = ((deadline - now).coerceAtLeast(0) + 999) / 1000
    fun minutesLeft(now: Long) = (seconds(now) + 59) / 60
    fun permits(current: LiveWindow?, ownsCall: Boolean, now: Long) =
        this === current && ownsCall && seconds(now) > 0

    fun clock(now: Long): String {
        val left = seconds(now)
        return String.format(Locale.ROOT, "%02d:%02d", left / 60, left % 60)
    }

    companion object {
        val choices = listOf(10, 30, 60)
        fun limit(minutes: Int?) = minutes?.takeIf { it in choices } ?: 60
        fun start(now: Long, minutes: Int?) = LiveWindow(now + limit(minutes) * 60_000L)
    }
}

internal enum class LiveTile { START, STOP, BUSY }

internal fun liveTile(live: Boolean, calling: Boolean) = when {
    live -> LiveTile.STOP
    calling -> LiveTile.BUSY
    else -> LiveTile.START
}

internal fun LiveVoiceCall.startWithMic(muted: Boolean) {
    setMuted(muted)
    start()
}

internal object JoyrideSession {
    val remaining = kotlinx.coroutines.flow.MutableStateFlow(0L)
    @Volatile var window: LiveWindow? = null
    val active get() = window?.seconds(SystemClock.elapsedRealtime())?.let { it > 0 } == true
    fun intent(context: Context) = WidgetLinks.sessionStart(context)
        .setClass(context, LiveStartActivity::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
}

// A separate translucent task gives the microphone FGS a visible caller even on Android 14+.
class LiveStartActivity : Activity() {
    private var waiting = false

    override fun onResume() {
        super.onResume()
        if (waiting || isFinishing) return
        if (!WidgetLinks.sessionStartOf(this, intent) || CallSession.state.value.active) {
            finish()
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            waiting = true
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 99)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("데이지 라이브에 다른 앱 위에 표시 권한을 허용한 뒤 다시 눌러 주세요")
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri())) }
            finish()
            return
        }
        // Stay visible until Android has accepted the microphone foreground type.
        waiting = true
        val receiver = object : android.os.ResultReceiver(android.os.Handler(mainLooper)) {
            override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) {
                if (!isFinishing && !isDestroyed) {
                    if (resultCode == RESULT_OK) finish() else fallback()
                }
            }
        }
        if (!CallService.launch(this, receiver)) fallback()
    }

    private fun fallback() {
        toast("라이브를 시작하지 못했어요. 데이지에서 다시 시도해 주세요")
        packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        waiting = false
        if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toast("라이브에는 마이크 권한이 필요해요")
            finish()
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
