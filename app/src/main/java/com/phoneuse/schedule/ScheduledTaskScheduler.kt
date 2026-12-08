package com.phoneuse.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Arms each scheduled task's exact alarm. One alarm per task, so turning one off never disturbs another. Exact alarms
 * need USE_EXACT_ALARM (granted at install on this personal build) or SCHEDULE_EXACT_ALARM (Android 12–12L); when
 * neither is available the alarm is set inexactly instead, and [exactAllowed] lets the screen say so.
 */
class ScheduledTaskScheduler(context: Context) {
    private val app = context.applicationContext

    fun exactAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return app.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    /** Sets the task's next alarm from its schedule; cancels it when it has no next run. */
    fun arm(task: ScheduledTask, now: ZonedDateTime = ZonedDateTime.now()) {
        set(task.id, ScheduleTime.nextRun(task, now)?.toInstant())
    }

    /** Sets the alarm for [id] at [at], or cancels it when null. */
    fun set(id: Long, at: Instant?) {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pending = pending(id)
        if (at == null) {
            am.cancel(pending)
            return
        }
        val millis = at.toEpochMilli()
        if (exactAllowed()) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
                return
            } catch (e: SecurityException) {
                // Access was taken away meanwhile: the inexact alarm below still runs it.
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
    }

    fun cancel(id: Long) {
        app.getSystemService(AlarmManager::class.java)?.cancel(pending(id))
    }

    private fun pending(id: Long): PendingIntent = PendingIntent.getBroadcast(
        app,
        (REQUEST_BASE + id).toInt(),
        Intent(app, ScheduledTaskReceiver::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val ACTION_RUN = "com.phoneuse.SCHEDULED_TASK"
        const val EXTRA_ID = "task_id"
        private const val REQUEST_BASE = 30_000L
    }
}

/** A scheduled task's alarm rang: hand it to [ScheduledTaskSystem] and keep the process alive until it has started. */
class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ScheduledTaskScheduler.ACTION_RUN) return
        val id = intent.getLongExtra(ScheduledTaskScheduler.EXTRA_ID, 0)
        if (id == 0L) return
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                ScheduledTaskSystem.get(context).fire(id)
            } catch (e: Exception) {
                Log.e("Scheduled", "running task $id failed", e)
            } finally {
                done.finish()
            }
        }
    }
}

/**
 * The phone restarted, the app updated, or the clock or time zone changed: every alarm is gone or stale, so the
 * enabled tasks are armed again from the stored rows.
 */
class ScheduledTaskBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Unit
            else -> return
        }
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                ScheduledTaskSystem.get(context).rescheduleAll()
            } catch (e: Exception) {
                Log.e("Scheduled", "re-arming after ${intent.action} failed", e)
            } finally {
                done.finish()
            }
        }
    }
}
