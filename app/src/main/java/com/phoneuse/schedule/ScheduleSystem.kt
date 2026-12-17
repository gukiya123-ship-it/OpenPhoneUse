package com.phoneuse.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.phoneuse.i18n.tr
import com.phoneuse.notify.Notifier
import com.phoneuse.notify.NotifyText
import com.phoneuse.notify.Tap
import com.phoneuse.app.AppGraph
import com.phoneuse.routine.RoutineRun
import com.phoneuse.app.Source
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** What a scheduled task runs; the agent module builds one from the model's arguments. */
data class NewSchedule(
    val title: String,
    val prompt: String,
    val repeat: ScheduleRepeat,
    val atMillis: Long = 0,
    val hour: Int = 8,
    val minute: Int = 0,
    val days: List<Int> = emptyList(),
    val everyMinutes: Int = 0,
)

/** What the schedule tools may do with the user's schedules. */
interface ScheduleAccess {
    /** A one-line status of every schedule, for the model's list_schedules. */
    fun list(): List<Schedule>

    /** Saves a new schedule and sets its alarm; returns it as stored. */
    fun add(spec: NewSchedule): Schedule

    /** Removes one by id; false when there is no such schedule. */
    fun cancel(id: Long): Boolean
}

/** The user message of a scheduled run: who asked for it, when it was meant to run, and that nobody may be looking. */
object SchedulePrompt {
    fun build(s: Schedule, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String = buildString {
        append(tr("[Scheduled task '", "[예약 '")).append(s.title).append("' · ").append(SchedulePlan.describe(s, zone)).append("]\n")
        append(s.prompt.trim())
        append(
            tr(
                "\n\nThis task was set to run by itself at this time. The user may not be looking at the screen. When done, finish with the result in one or two sentences.",
                "\n\n정해진 시각에 알아서 실행된 예약 작업이에요. 사용자는 지금 화면을 보고 있지 않을 수 있어요. 끝나면 결과를 한두 문장으로 finish 하세요.",
            ),
        )
    }
}

/**
 * The user's scheduled tasks on Android: the store, the one exact alarm, and what happens when it rings — the agent
 * runs the task in its own conversation and the result lands in a notification (and in that chat). One per process
 * ([get]); the alarm and boot receivers reach it through [tick] and [resync].
 *
 * A run uses the runner's routine path ([Source.SCHEDULE] with a [RoutineRun]), so the same rules hold as for a
 * routine: no confirm cards for the user's own pre-approved work, no side-button suggestions, and the reply is kept
 * as the schedule's last result. When the runner is busy the schedule is tried again in [RETRY_MS] instead of being
 * dropped.
 */
class ScheduleSystem private constructor(private val app: Context) : ScheduleAccess {
    val store = ScheduleStore(File(app.filesDir, ScheduleStore.FILE_NAME))
    private val alarms = ScheduleScheduler(app)
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e(TAG, "schedule error", e) },
    )
    private val lock = Mutex()

    init {
        // A file that could not be read is set aside and said so once, the way routines do it.
        store.brokenAside?.let { aside -> scope.launch { notifyBroken(aside) } }
    }

    override fun list(): List<Schedule> = store.all()

    override fun add(spec: NewSchedule): Schedule {
        val saved = store.save(
            Schedule(
                title = spec.title.take(SchedulePlan.MAX_TITLE),
                prompt = spec.prompt.take(SchedulePlan.MAX_PROMPT),
                repeat = spec.repeat,
                atMillis = spec.atMillis,
                hour = spec.hour,
                minute = spec.minute,
                days = spec.days,
                everyMinutes = spec.everyMinutes,
            ),
        )
        setAlarm()
        return saved
    }

    override fun cancel(id: Long): Boolean {
        val removed = store.delete(id)
        if (removed) setAlarm()
        return removed
    }

    /** Turns a schedule on or off from its screen. */
    fun setEnabled(id: Long, enabled: Boolean): Schedule? {
        val updated = store.update(id) { s ->
            val next = if (enabled) SchedulePlan.nextOf(s.copy(enabled = true), System.currentTimeMillis()) ?: 0 else 0
            s.copy(enabled = enabled, nextAt = next)
        }
        setAlarm()
        return updated
    }

    /** After a reboot, an update or a clock change: the alarm is gone, the store is not. */
    fun resync() {
        // A daily time that passed while the phone was off keeps its next day; a missed one-shot that is still
        // inside the late window runs now.
        val now = System.currentTimeMillis()
        for (s in store.all()) {
            if (!s.enabled) continue
            if (s.nextAt > 0 && s.nextAt > now) continue
            val next = SchedulePlan.nextOf(s, now)
            store.update(s.id) { it.copy(enabled = next != null, nextAt = next ?: 0) }
        }
        setAlarm()
    }

    /** The alarm rang (or anything else asks): runs what is due now and sets the next alarm. */
    suspend fun tick() = lock.withLock {
        val now = System.currentTimeMillis()
        for (s in store.all()) {
            if (!SchedulePlan.isDue(s, now)) continue
            start(s, now)
        }
        setAlarm()
    }

    private suspend fun start(s: Schedule, now: Long) {
        // The moment is taken first: a run that fails must not fire again in a loop.
        store.update(s.id) { SchedulePlan.afterRun(it, now) }
        val chats = AppGraph.chats
        val existing = s.conversationId?.takeIf { id -> chats.conversations().first().any { it.id == id } }
        val conversation = try {
            existing ?: chats.createConversation(tr("Schedule · ${s.title}", "예약 · ${s.title}").take(TITLE_CHARS))
        } catch (e: Exception) {
            Log.e(TAG, "creating the schedule's conversation failed", e)
            retryLater(s.id)
            return
        }
        if (existing == null) store.update(s.id) { it.copy(conversationId = conversation) }
        val run = RoutineRun(
            routineId = s.id,
            title = s.title,
            trustSend = false,
            thirdParty = false,
            onDone = { reply -> record(s.id, reply) },
        )
        val sent = try {
            AppGraph.runner.send(conversation, SchedulePrompt.build(s), Source.SCHEDULE, routine = run, quiet = true, internal = true)
        } catch (e: Exception) {
            Log.e(TAG, "starting the scheduled run failed", e)
            false
        }
        if (!sent) {
            // Another task is running: this one keeps its moment for a little later.
            retryLater(s.id)
        } else {
            post(s, tr("Running now", "지금 실행해요"), manage = true)
        }
    }

    private fun retryLater(id: Long) {
        store.update(id) { it.copy(enabled = true, nextAt = System.currentTimeMillis() + RETRY_MS) }
        setAlarm()
    }

    private fun record(id: Long, reply: String?) {
        val text = reply?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(RESULT_CHARS) ?: tr("No result", "결과 없음")
        val s = store.update(id) { it.copy(lastResult = text) } ?: return
        post(s, reply?.take(RESULT_CHARS) ?: text)
    }

    private fun setAlarm() {
        val wake = store.nextWake(System.currentTimeMillis())
        alarms.set(wake?.let { java.time.Instant.ofEpochMilli(it) })
    }

    private fun post(s: Schedule, text: String, manage: Boolean = false) {
        if (!Notifier.canPost(app)) return
        val plain = NotifyText.plain(text).ifBlank { text }
        val n = Notifier.builder(app, Notifier.Channel.ROUTINES)
            .setContentTitle(NotifyText.title(s.title, tr("Scheduled task", "예약")))
            .setContentText(NotifyText.firstLine(plain))
            .setStyle(Notification.BigTextStyle().bigText(NotifyText.clip(plain, NotifyText.BIG_CHARS)))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(Notifier.open(app, s.conversationId?.let { Tap.Conversation(it, reveal = true) } ?: Tap.Screen(com.phoneuse.notify.AppScreen.HOME)))
            .setAutoCancel(true)
            .apply { if (manage) addAction(Notifier.manageUsageAction(app)) }
            .build()
        Notifier.post(app, TAG_SCHEDULE, s.id.toInt(), n)
    }

    private fun notifyBroken(aside: File) {
        if (!Notifier.canPost(app)) return
        val text = tr(
            "Couldn't read the schedules file, so I started with an empty list. The old file was kept as ${aside.name}.",
            "예약 파일을 읽지 못해 빈 목록으로 시작했어요. 예전 파일은 ${aside.name}로 남겨 뒀어요.",
        )
        val n = Notifier.builder(app, Notifier.Channel.ROUTINES)
            .setContentTitle(tr("Schedules", "예약"))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentIntent(Notifier.open(app, Tap.Screen(com.phoneuse.notify.AppScreen.SCHEDULES)))
            .setAutoCancel(true)
            .build()
        Notifier.post(app, TAG_SCHEDULE, 0, n)
    }

    companion object {
        private const val TAG = "Schedules"
        private const val TAG_SCHEDULE = "schedule"
        private const val TITLE_CHARS = 30
        private const val RESULT_CHARS = 200

        /** A run that could not start (the runner was busy) is tried again after this. */
        const val RETRY_MS = 2 * 60_000L

        @Volatile private var instance: ScheduleSystem? = null

        /** The process's schedule system; the first call starts it and sets the alarm. */
        fun get(context: Context): ScheduleSystem =
            instance ?: synchronized(this) {
                instance ?: ScheduleSystem(context.applicationContext).also {
                    instance = it
                    it.resync()
                }
            }
    }
}

/**
 * The schedule alarm: only the earliest moment is set, with setExactAndAllowWhileIdle (inexact without exact-alarm
 * access). When it rings, [ScheduleSystem.tick] runs what is due and sets the next one.
 */
class ScheduleScheduler(context: Context) {
    private val app = context.applicationContext

    fun set(at: java.time.Instant?) {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            app, REQUEST_CODE,
            Intent(app, ScheduleAlarmReceiver::class.java).setAction(ScheduleAlarmReceiver.ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (at == null) {
            am.cancel(pending)
            return
        }
        val millis = at.toEpochMilli()
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
        }
    }

    companion object {
        private const val REQUEST_CODE = 7400
    }
}

/** The alarm's broadcast: runs what is due, then sets the next alarm. */
class ScheduleAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TICK) return
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                ScheduleSystem.get(context).tick()
            } catch (e: Exception) {
                Log.e("Schedules", "tick failed", e)
            } finally {
                done.finish()
            }
        }
    }

    companion object {
        const val ACTION_TICK = "com.phoneuse.SCHEDULE_TICK"
    }
}

/** After a reboot, an update or a clock change: alarms do not survive them, the store does. */
class ScheduleBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            -> Unit
            else -> return
        }
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                ScheduleSystem.get(context).resync()
            } catch (e: Exception) {
                Log.e("Schedules", "resync failed", e)
            } finally {
                done.finish()
            }
        }
    }
}
