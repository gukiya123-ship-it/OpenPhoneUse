package com.phoneuse.schedule

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.phoneuse.app.AppGraph
import com.phoneuse.app.Source
import com.phoneuse.i18n.tr
import com.phoneuse.notify.AppScreen
import com.phoneuse.notify.Notifier
import com.phoneuse.notify.Tap
import com.phoneuse.notify.Taps
import com.phoneuse.routine.RoutineRun
import com.phoneuse.security.ScreenUnlocker
import com.phoneuse.security.UnlockResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/**
 * Scheduled tasks end to end: the alarms ([ScheduledTaskScheduler]), the row ([ScheduledTaskStore]), and firing one —
 * wake and unlock the screen when the task asks for it, send the prompt to the agent as a background run, keep the
 * result with the task, and arm the next occurrence. Nothing here asks the user anything; a task that cannot run
 * (locked phone without unlock, no PIN, another run going) says so in a notification and a line on the list.
 */
class ScheduledTaskSystem private constructor(context: Context) {
    private val app = context.applicationContext
    val store = SqliteScheduledTaskStore(app)
    private val scheduler = ScheduledTaskScheduler(app)
    private val unlocker = ScreenUnlocker(app, AppGraph.vault)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Whether the system lets this app set exact alarms right now (the screen offers the setting when not). */
    fun exactAllowed(): Boolean = scheduler.exactAllowed()

    /** Every enabled task is armed from its schedule; disabled ones are cancelled. */
    suspend fun rescheduleAll() {
        val now = ZonedDateTime.now()
        for (task in store.all()) {
            if (task.enabled) scheduler.arm(task, now) else scheduler.cancel(task.id)
        }
    }

    /** Something changed in the list: arm again, off the caller's thread. */
    fun changed() {
        scope.launch {
            try {
                rescheduleAll()
            } catch (e: Exception) {
                Log.w(TAG, "re-arming tasks failed", e)
            }
        }
    }

    /** "지금 실행" and the unlock notification's button. */
    fun runNow(id: Long) {
        scope.launch {
            try {
                fire(id, manual = true)
            } catch (e: Exception) {
                Log.e(TAG, "running task $id now failed", e)
            }
        }
    }

    /** The task's alarm is dropped (before its row is deleted, so a pending alarm cannot ring for a gone task). */
    fun cancel(id: Long) {
        scheduler.cancel(id)
    }

    /** Every task's alarm is cancelled and every row removed (settings' "모든 데이터 지우기"). */
    suspend fun clearAll() {
        for (task in store.all()) scheduler.cancel(task.id)
        store.deleteAll()
    }

    /**
     * The task's time came (or the user ran it now). A one-off is switched off first, so a second alarm or a tap
     * cannot run it twice; a repeating task is armed again for its next time whatever this run does.
     */
    suspend fun fire(id: Long, manual: Boolean = false) {
        var task = store.get(id) ?: return
        if (!task.enabled) return
        if (task.repeat == RepeatType.ONCE) {
            store.setEnabled(id, false)
            task = task.copy(enabled = false)
        }
        val now = System.currentTimeMillis()
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        val locked = keyguard?.isKeyguardLocked == true
        // A task allowed to unlock may also have to turn a dark (but unlocked) screen on; the run needs it lit.
        if (task.unlockBeforeRun && !locked && app.getSystemService(android.os.PowerManager::class.java)?.isInteractive == false) {
            unlocker.wake()
        }
        if (locked) {
            if (!task.unlockBeforeRun) {
                store.markRun(id, now, tr("Locked · unlock to run", "잠김 · 잠금 해제 후 실행"))
                postLocked(task)
                armNext(task)
                return
            }
            when (val result = unlocker.unlock()) {
                UnlockResult.UNLOCKED, UnlockResult.NOT_LOCKED -> Unit
                else -> {
                    store.markRun(id, now, result.status)
                    post(task, result.message, task.conversationId)
                    armNext(task)
                    return
                }
            }
        }
        val chat = task.conversationId ?: AppGraph.chats.createConversation(
            tr("Scheduled · ${task.title}", "예약 · ${task.title}").take(TITLE_CHARS),
        )
        if (task.conversationId == null) store.setConversation(id, chat)
        val text = ScheduledPrompt.build(task)
        val started = AppGraph.runner.send(
            chat,
            text,
            Source.ROUTINE,
            routine = RoutineRun(
                // Its own notification id space, apart from routines.
                routineId = NOTIFICATION_BASE + task.id,
                title = task.title,
                trustSend = false,
                thirdParty = false,
                titleLabel = tr("Scheduled · ${task.title}", "예약 · ${task.title}"),
                onDone = { reply ->
                    val status = reply?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
                        ?: tr("Stopped without a result", "결과 없이 멈춤")
                    scope.launch {
                        try {
                            store.markRun(id, System.currentTimeMillis(), status)
                        } catch (e: Exception) {
                            Log.w(TAG, "saving the result of task $id failed", e)
                        }
                    }
                },
            ),
        )
        if (started) {
            store.markRun(id, now, if (manual) tr("Running now", "지금 실행 중") else tr("Running", "실행 중"))
        } else {
            store.markRun(id, now, tr("Skipped · another task was running", "건너뜀 · 다른 작업 중"))
            post(task, tr("Another task was running, so this one did not start", "다른 작업이 실행 중이라 이번에는 시작하지 못했어요"), chat)
        }
        armNext(task)
    }

    /** Arms the task's next time (nothing for a one-off that just ran). */
    private suspend fun armNext(task: ScheduledTask) {
        val current = store.get(task.id) ?: return
        scheduler.arm(current)
    }

    private fun postLocked(task: ScheduledTask) {
        if (!Notifier.canPost(app)) return
        val run = PendingIntent.getActivity(
            app,
            (LOCKED_REQUEST_BASE + task.id).toInt(),
            ScheduledTaskRunActivity.intent(app, task.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notifier.builder(app, Notifier.Channel.ROUTINES)
            .setContentTitle(tr("Runs after unlock · ${task.title}", "잠금 해제 후 실행 · ${task.title}"))
            .setContentText(tr("The phone is locked. Tap to run it now", "폰이 잠겨 있어요. 눌러서 지금 실행"))
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setContentIntent(run)
            .addAction(android.app.Notification.Action.Builder(null, tr("Run", "실행"), run).build())
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        Notifier.post(app, TAG_NOTIFICATION, task.id.toInt(), n)
    }

    private fun post(task: ScheduledTask, text: String, conversationId: Long?) {
        if (!Notifier.canPost(app)) return
        val n = Notifier.builder(app, Notifier.Channel.ROUTINES)
            .setContentTitle(tr("Scheduled · ${task.title}", "예약 · ${task.title}"))
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setContentIntent(
                Notifier.open(app, conversationId?.let { Tap.Conversation(it, reveal = true) } ?: Tap.Screen(AppScreen.SCHEDULE)),
            )
            .setAutoCancel(true)
            .build()
        Notifier.post(app, TAG_NOTIFICATION, task.id.toInt(), n)
    }

    companion object {
        private const val TAG = "Scheduled"
        private const val TAG_NOTIFICATION = "schedule"
        private const val TITLE_CHARS = 30
        private const val NOTIFICATION_BASE = 500_000L
        private const val LOCKED_REQUEST_BASE = 40_000L

        @Volatile private var instance: ScheduledTaskSystem? = null

        /** The process's scheduler; the first call starts it and arms every enabled task. */
        fun get(context: Context): ScheduledTaskSystem =
            instance ?: synchronized(this) {
                instance ?: ScheduledTaskSystem(context.applicationContext).also {
                    instance = it
                    it.changed()
                }
            }

        /** On app start: whichever task's alarm was lost (an update, a force stop) is armed again. */
        fun start(context: Context) {
            get(context)
        }
    }
}

/** The prompt a scheduled task sends: its own words, plus the note that nobody is watching and how to end. */
object ScheduledPrompt {
    fun build(task: ScheduledTask): String = buildString {
        append(tr("[Scheduled task '", "[예약 작업 '")).append(task.title).append("' · ").append(ScheduleTime.describe(task)).append("]\n")
        append(task.prompt.trim())
        append(
            tr(
                "\n\nThis task ran automatically at its scheduled time. The user may not be looking at the screen. When done, finish with the result in one or two sentences.",
                "\n\n예약한 시각에 자동으로 실행된 작업이에요. 사용자는 지금 화면을 보고 있지 않을 수 있어요. 끝나면 결과를 한두 문장으로 finish 하세요.",
            ),
        )
    }
}

/** The "잠금 해제 후 실행" notification's target: Android asks for the unlock, then the task runs and this closes. */
class ScheduledTaskRunActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(EXTRA_ID, 0)
        if (id != 0L) ScheduledTaskSystem.get(this).runNow(id)
        finish()
    }

    companion object {
        private const val EXTRA_ID = "task_id"

        fun intent(context: Context, id: Long): Intent =
            Intent(context, ScheduledTaskRunActivity::class.java).putExtra(EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
