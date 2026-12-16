package com.phoneuse.virtual

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import com.phoneuse.R
import com.phoneuse.i18n.tr
import com.phoneuse.ui.MainActivity

/**
 * The pairing notice: a reply field in the notification shade, so the six digits of the pairing window can be sent
 * without leaving that window. This is the way in when the accessibility service is off, or when reading the window
 * found no code (a Samsung build that hides it, a scrolled layout).
 *
 * One channel of its own ("무선 디버깅 페어링"), high importance, so it pops over the Settings screen the code is read
 * from. The same notification then carries the result — what worked, or why it did not with the field still there.
 */
object PairingNotifier {
    /** The RemoteInput's key: [PairingCodeReceiver] reads the code under it. */
    const val KEY_CODE = "pairing_code"

    /** The port read on screen, if any, so the reply field needs nothing else from the user. */
    const val EXTRA_PORT = "pairing_port"

    private const val CHANNEL = "phoneuse_pairing"
    private const val ID_INPUT = 4401
    private const val ID_RESULT = 4402
    private const val ACCENT = 0xFF00CEC8.toInt()
    private const val TAG = "PhoneUsePairing"

    /** Ten minutes: as long as a pairing window stays open before the code expires anyway. */
    private const val INPUT_TIMEOUT_MS = 10 * 60_000L

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Shows the reply field, with [error] (the last attempt's reason) when this is a retry. */
    fun showInput(context: Context, port: Int?, error: String? = null): Boolean {
        if (!canPost(context)) {
            Log.w(TAG, "notifications are off; the pairing notice cannot be shown")
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(nm)
        val text = error ?: tr(
            "Type the six digits from the pairing window here. It pairs and connects by itself.",
            "페어링 창에 나온 6자리 코드를 여기에 입력하세요. 알아서 페어링하고 연결해요.",
        )
        val input = RemoteInput.Builder(KEY_CODE)
            .setLabel(tr("Six-digit pairing code", "6자리 페어링 코드 입력"))
            .setAllowFreeFormInput(true)
            .build()
        // The result of the reply field is written into this intent, so it has to be mutable.
        val reply = PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, PairingCodeReceiver::class.java).apply { port?.let { putExtra(EXTRA_PORT, it) } },
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_stat_phoneuse),
            tr("Enter code", "코드 입력"),
            reply,
        )
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_phoneuse)
            .setColor(ACCENT)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setContentTitle(tr("Wireless debugging pairing", "무선 디버깅 페어링"))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(context))
            .setCategory(Notification.CATEGORY_STATUS)
            .setDefaults(0)
            .setSound(null)
            .setVibrate(null)
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(INPUT_TIMEOUT_MS)
            .addAction(action.build())
            .apply { if (port != null) setSubText(tr("Pairing port found · $port", "페어링 포트 찾음 · $port")) }
            .build()
        return try {
            nm.notify(ID_INPUT, notification)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "pairing notice refused", e)
            false
        }
    }

    /** The pairing started (a sent code, or a code read on screen). */
    fun showWorking(context: Context) {
        if (!canPost(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_phoneuse)
            .setColor(ACCENT)
            .setContentTitle(tr("Pairing…", "페어링하는 중…"))
            .setContentText(tr("Talking to this phone's own adb.", "휴대폰 자신의 adb와 연결하는 중이에요."))
            .setContentIntent(open(context))
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setDefaults(0)
            .setSound(null)
            .setVibrate(null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build()
        runCatching { nm.notify(ID_INPUT, notification) }
    }

    /**
     * The outcome. [auto] marks a pairing the accessibility service started by itself, so the title says so. A failure
     * leaves the reply field up with the reason, ready for another code.
     */
    fun showResult(context: Context, result: PairingResult, auto: Boolean) {
        if (!result.ok) {
            showInput(context, result.port, error = listOfNotNull(result.message, result.detail).joinToString(" · "))
            return
        }
        if (!canPost(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        nm.cancel(ID_INPUT)
        val title = if (auto) {
            tr("Wireless debugging paired and connected automatically", "무선 디버깅 자동 페어링 및 연결 완료")
        } else {
            tr("Wireless debugging connected", "무선 디버깅 연결 완료")
        }
        val text = result.port?.let { tr("adb connected on port $it. Background mode can run.", "포트 $it 으로 adb에 연결됐어요. 백그라운드 모드를 쓸 수 있어요.") }
            ?: tr("adb connected. Background mode can run.", "adb에 연결됐어요. 백그라운드 모드를 쓸 수 있어요.")
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_phoneuse)
            .setColor(ACCENT)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(context))
            .setCategory(Notification.CATEGORY_STATUS)
            .setDefaults(0)
            .setSound(null)
            .setVibrate(null)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .build()
        runCatching { nm.notify(ID_RESULT, notification) }
    }

    /** Takes the reply field away (the dialog was used instead). */
    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID_INPUT)
    }

    /**
     * v0.0.69: low importance and silent, like the rest of the app's notifications — the pairing field still arrives
     * in the shade (the wizard points at it) but nothing pops over the screen while the user reads the code.
     */
    private fun ensureChannel(nm: NotificationManager) {
        val existing = nm.getNotificationChannel(CHANNEL)
        if (existing != null && existing.importance <= NotificationManager.IMPORTANCE_LOW) return
        if (existing != null) nm.deleteNotificationChannel(CHANNEL)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                tr("Wireless debugging pairing", "무선 디버깅 페어링"),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                },
        )
    }

    private fun open(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        4401,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
