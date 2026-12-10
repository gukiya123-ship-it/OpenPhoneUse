package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.phone.NotificationSource
import kotlinx.coroutines.CancellationException

/** What "최근 인증번호" found in the notification shade. */
sealed interface OtpResult {
    /** [code] is the digits only; [from] the app or title it came from; [minutesAgo] how long ago it arrived. */
    data class Found(val code: String, val from: String, val minutesAgo: Int) : OtpResult

    /** Notification access is on, but no notification in the window held a code. */
    data object NoneRecent : OtpResult

    /** The app has no notification access, so the shade cannot be read. */
    data object NoAccess : OtpResult
}

/**
 * "최근 인증번호": finds the newest one-time code in the notification shade without a model call, so nothing leaves
 * the phone and it works offline. It deliberately looks at every stored notification, bank texts and muted apps
 * included: the answer is one code the user already received.
 *
 * A source that fails gives [OtpResult.NoneRecent] rather than crashing the caller.
 */
class OtpQuickAction(
    private val notifications: NotificationSource,
    private val wallMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(): OtpResult {
        if (!notifications.accessEnabled()) return OtpResult.NoAccess
        val items = try {
            notifications.recent(WINDOW_HOURS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return OtpResult.NoneRecent
        }
        val now = wallMs()
        var best: Pair<Long, OtpResult.Found>? = null
        for (n in items) {
            val age = now - n.postedAt
            if (age > WINDOW_MS) continue
            val code = CodeFinder.findIn(listOf(n.title, n.appLabel, n.text)) ?: continue
            if (best == null || n.postedAt > best.first) {
                val minutes = (maxOf(age, 0L) / 60_000L).toInt()
                best = n.postedAt to OtpResult.Found(code, n.title.ifBlank { n.appLabel }, minutes)
            }
        }
        return best?.second ?: OtpResult.NoneRecent
    }

    /** The result as the model reads it: JSON on success, one plain line otherwise. */
    fun describe(result: OtpResult): String = when (result) {
        is OtpResult.Found ->
            """{"code":"${result.code}","from":${quote(result.from)},"minutes_ago":${result.minutesAgo}}"""
        OtpResult.NoneRecent -> tr(
            "No verification code arrived in the last 10 minutes.",
            "최근 10분 안에 도착한 인증번호가 없어요.",
        )
        OtpResult.NoAccess -> tr(
            "ERROR: notification access is off, so the shade cannot be read",
            "ERROR: 알림 접근 권한이 꺼져 있어 알림을 읽을 수 없어요",
        )
    }

    private fun quote(text: String): String =
        '"' + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ") + '"'

    private companion object {
        const val WINDOW_MS = 10 * 60_000L
        const val WINDOW_HOURS = 1
    }
}
