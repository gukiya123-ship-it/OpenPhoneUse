package com.phoneuse.app

import android.content.Context
import android.util.Log
import com.phoneuse.i18n.tr
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v0.0.92: the app's own crash recorder and safe-mode recovery.
 *
 * v0.0.91 crashed on the device right after the [화면] preview was switched on and a chat message was sent, and then
 * on every launch — and with no adb/logcat on the phone the stack was lost. From this build on:
 *
 * - [install] puts a [Thread.setDefaultUncaughtExceptionHandler] in front of the process (the first thing
 *   [com.phoneuse.PhoneUseApp.onCreate] does). A crash is written to `filesDir/crash/last_crash.txt` and to
 *   SharedPreferences **synchronously** before the system's own handler ends the process as usual.
 * - [recoverIfNeeded] runs at the next start: a crash flagged as "pending" turns on the SAFE MODE — the [화면]
 *   preview toggle is reset to off (`wanted=false`) and the background display is not brought back by itself
 *   (`on=false`, the preference to use it for tasks is kept), so a crash left in a persisted state of those
 *   preview / virtual-display paths cannot repeat at launch. Keys, conversations and memories are never touched.
 * - The recorded stack is also posted as a silent, low-importance notification so it can be read on the phone (or
 *   by the phone tooling) without a debugger.
 *
 * The pure parts ([CrashGuardPolicy]) are unit-tested in [com.phoneuse.app.V092IntegrityTest].
 */
object CrashGuardPolicy {
    /** How much of one stack trace is kept. */
    const val MAX_STACK_CHARS = 12_000

    /** Safe mode is for a start that followed a crash the app recorded itself. */
    fun safeMode(pending: Boolean): Boolean = pending

    /** The text stored for one crash: when, which thread, and the whole stack (cause chain included). */
    fun describe(threadName: String, error: Throwable, atMs: Long): String {
        val sw = StringWriter()
        PrintWriter(sw).use { error.printStackTrace(it) }
        val when_ = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(atMs))
        return "time=$when_\nthread=$threadName\n${sw}"
    }

    /** A short excerpt (the exception line and the first frames) for a notification or a one-line report. */
    fun excerpt(stack: String, maxLines: Int = 6, maxChars: Int = 600): String {
        val text = stack.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("time=") && !it.startsWith("thread=") }
            .take(maxLines.coerceAtLeast(1))
            .joinToString("\n")
            .trim()
        return if (text.length <= maxChars) text else text.take(maxChars.coerceAtLeast(1)) + "…"
    }

    /** Keeps only what fits in the prefs entry. */
    fun keep(stack: String, maxChars: Int = MAX_STACK_CHARS): String =
        if (stack.length <= maxChars) stack else stack.take(maxChars.coerceAtLeast(1))
}

object CrashGuard {
    private const val TAG = "CrashGuard"
    private const val PREFS = "daisy_crash_guard"
    private const val FILE_DIR = "crash"
    private const val FILE_LAST = "last_crash.txt"
    private const val KEY_PENDING = "pending"
    private const val KEY_COUNT = "count"
    private const val KEY_LAST_AT = "last_at_ms"
    private const val KEY_LAST_THREAD = "last_thread"
    private const val KEY_LAST_STACK = "last_stack"

    // The persisted preview toggle and background-display state (written directly by name: these are the same
    // SharedPreferences files [com.phoneuse.overlay.SystemPip] and [com.phoneuse.virtual.BackgroundDisplay] read).
    private const val PIP_PREFS = "daisy_pip"
    private const val PIP_WANTED = "wanted"
    private const val PIP_DISMISSED = "dismissed"
    private const val BG_PREFS = "background_display"
    private const val BG_ON = "on"
    private const val BG_ID = "display_id"
    private const val BG_ROUTE = "route"

    private const val CHANNEL_ID = "phoneuse_crash_report"
    private const val NOTIFY_ID = 4592

    @Volatile private var installed = false

    /**
     * Hooks the process's uncaught-exception handler. Call first in [com.phoneuse.PhoneUseApp.onCreate]. The crash is
     * recorded synchronously, then the handler that was there before (the system's own, which shows the crash dialog
     * and ends the process) runs as usual.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(app, thread, error) }
            try {
                previous?.uncaughtException(thread, error)
            } catch (t: Throwable) {
                Log.w(TAG, "previous crash handler failed", t)
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(10)
        }
    }

    /** Records one crash: the file and the pending flag the next start reads. */
    internal fun record(context: Context, thread: Thread, error: Throwable, now: Long = System.currentTimeMillis()) {
        val text = runCatching { CrashGuardPolicy.describe(thread.name, error, now) }.getOrElse { "time=$now\nthread=${thread.name}\n${error}" }
        runCatching {
            val dir = File(context.filesDir, FILE_DIR).apply { mkdirs() }
            File(dir, FILE_LAST).writeText(text)
        }
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(KEY_PENDING, true)
                .putInt(KEY_COUNT, prefs.getInt(KEY_COUNT, 0) + 1)
                .putLong(KEY_LAST_AT, now)
                .putString(KEY_LAST_THREAD, thread.name)
                .putString(KEY_LAST_STACK, CrashGuardPolicy.keep(text))
                .commit()
        }
    }

    /**
     * Called first at the next start. When the previous start crashed (the pending flag is set), turns on SAFE MODE
     * ([applySafeMode]), clears the flag and posts the recorded stack as a silent notification. True when it did.
     */
    fun recoverIfNeeded(context: Context): Boolean {
        val app = context.applicationContext
        val prefs = runCatching { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull() ?: return false
        val pending = runCatching { prefs.getBoolean(KEY_PENDING, false) }.getOrDefault(false)
        if (!CrashGuardPolicy.safeMode(pending)) return false
        val stack = runCatching { prefs.getString(KEY_LAST_STACK, "").orEmpty() }.getOrDefault("")
        runCatching { applySafeMode(app) }.onFailure { Log.w(TAG, "safe mode reset failed", it) }
        runCatching { prefs.edit().putBoolean(KEY_PENDING, false).commit() }
        runCatching { notifyLastCrash(app, stack) }
        Log.w(TAG, "the previous start crashed — safe mode applied (preview off, background display not restored at launch)")
        return true
    }

    /**
     * SAFE MODE: the preview toggle off and the background display not auto-restored at the next launch. The
     * preference to use the background display for tasks (kept under its own key) and everything else (keys,
     * conversations, memories, settings) stay as they are.
     */
    internal fun applySafeMode(context: Context) {
        context.getSharedPreferences(PIP_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(PIP_WANTED, false)
            .putBoolean(PIP_DISMISSED, false)
            .commit()
        context.getSharedPreferences(BG_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(BG_ON, false)
            .remove(BG_ID)
            .remove(BG_ROUTE)
            .commit()
    }

    /** The last recorded crash text (null when nothing was recorded). */
    fun lastCrash(context: Context): String? = runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_LAST_STACK, null)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** How many crashes were recorded (for a status line or a report). */
    fun crashCount(context: Context): Int = runCatching {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_COUNT, 0)
    }.getOrDefault(0)

    /**
     * Posts the recorded stack as a silent, minimum-importance notification (its own channel; not through
     * [com.phoneuse.notify.Notifier], whose master switch keeps ordinary notifications off — this one is a
     * diagnostic the owner asked for: "다음부턴 원인 바로 보이게"). Never throws.
     */
    private fun notifyLastCrash(context: Context, stack: String) {
        val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = android.app.NotificationChannel(
                CHANNEL_ID,
                tr("Startup crash log", "시작 오류 기록"),
                android.app.NotificationManager.IMPORTANCE_MIN,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
        val text = CrashGuardPolicy.excerpt(stack)
        val notification = android.app.Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.phoneuse.R.drawable.ic_stat_phoneuse)
            .setContentTitle(tr("Last start crashed — safe mode reset", "지난 시작이 오류로 꺼졌어 · 안전 모드로 다시 켬"))
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(stack.take(4000)))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFY_ID, notification)
    }
}
