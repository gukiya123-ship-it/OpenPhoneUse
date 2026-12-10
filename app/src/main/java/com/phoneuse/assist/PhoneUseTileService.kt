package com.phoneuse.assist

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.phoneuse.agent.OtpQuickAction
import com.phoneuse.agent.OtpResult
import com.phoneuse.i18n.tr
import com.phoneuse.notify.Notifier
import com.phoneuse.phone.AndroidNotificationSource
import com.phoneuse.phone.NotificationStore
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The Quick Settings tile: pull the shade down anywhere and tap, and the voice input opens over whatever app is in
 * front, without the bubble and without opening the app first. When the accessibility service is off it opens the app
 * instead, so the switch that matters is one tap away.
 *
 * The tile holds no state and no data. Long-press (Android 13+) opens the app's chat.
 */
class VoiceTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (PhoneUseAccessibilityService.instance != null) {
            launch(Intent(this, AssistVoiceActivity::class.java))
        } else {
            launch(appIntent())
        }
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = PhoneUseAccessibilityService.instance != null
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = tr("PhoneUse", "폰유즈")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (on) tr("Voice input", "음성으로 말하기") else tr("Set up first", "먼저 설정 필요")
        }
        tile.updateTile()
    }

    // The Intent overload is the only one before Android 14; the PendingIntent one is used from there on.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launch(intent: Intent) {
        val open = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(open)
        }
    }

    /** The app's own screen, with no extra the activity would have to trust. */
    private fun appIntent(): Intent = Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}

/**
 * The "최근 인증번호" tile: one tap, no model call, no network. It reads the newest verification code in the
 * notification shade, copies it, and shows it as a card so it can be read at a glance and copied again.
 *
 * It is the local answer to "what was the code?" — nothing leaves the phone, and it works while the app is closed.
 */
class OtpTileService : TileService() {
    private var scope: CoroutineScope? = null
    private var last: String? = null

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onStopListening() {
        super.onStopListening()
        scope?.cancel()
        scope = null
    }

    override fun onClick() {
        super.onClick()
        val action = OtpQuickAction(AndroidNotificationSource(this, NotificationStore.get(this)))
        (scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }).launch {
            val result = action.run()
            when (result) {
                is OtpResult.Found -> {
                    copy(result.code)
                    last = result.code
                    toast(tr("Code ${result.code} copied", "인증번호 ${result.code} 복사했어요"))
                    showCard(result)
                }
                OtpResult.NoneRecent -> toast(tr("No code in the last 10 minutes", "최근 10분 안에 온 인증번호가 없어요"))
                OtpResult.NoAccess -> toast(tr("Turn on notification access first", "먼저 알림 접근을 켜 주세요"))
            }
            render()
        }
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    private fun render() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = tr("Latest code", "최근 인증번호")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = last ?: tr("Tap to read", "탭해서 읽기")
        }
        tile.updateTile()
    }

    private fun copy(code: String) {
        val manager = getSystemService(ClipboardManager::class.java) ?: return
        manager.setPrimaryClip(ClipData.newPlainText("OpenPhoneUse OTP", code))
    }

    /** The code as a card in the shade: readable at a glance, and copyable again from the notification. */
    private fun showCard(found: OtpResult.Found) {
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val card = Notifier.builder(this, Notifier.Channel.OTP)
            .setContentTitle(tr("Verification code", "인증번호"))
            .setContentText("${found.code}  ·  ${found.from}")
            .setStyle(android.app.Notification.BigTextStyle().bigText("${found.code}\n${found.from} · ${tr("${found.minutesAgo} min ago", "${found.minutesAgo}분 전")}"))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        Notifier.post(this, Notifier.TAG_OTP, NOTIFICATION_ID, card)
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val NOTIFICATION_ID = 7311
    }
}
