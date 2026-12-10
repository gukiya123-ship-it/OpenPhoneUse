package com.phoneuse.schedule

import com.phoneuse.i18n.tr
import java.time.LocalDate
import java.time.ZonedDateTime

/** How often a scheduled task runs. [WEEKDAYS] is Monday to Friday; [CUSTOM] follows [ScheduledTask.daysOfWeek]. */
enum class RepeatType {
    ONCE, DAILY, WEEKDAYS, CUSTOM;

    val label: String get() = when (this) {
        ONCE -> tr("Once", "한 번")
        DAILY -> tr("Every day", "매일")
        WEEKDAYS -> tr("Weekdays", "평일")
        CUSTOM -> tr("Choose days", "요일 고르기")
    }

    companion object {
        fun fromWire(s: String?): RepeatType = entries.firstOrNull { it.name == s?.trim()?.uppercase() } ?: DAILY
    }
}

/**
 * One thing the app runs by itself at [hour]:[minute]: a prompt sent to the agent, like a routine but written as a
 * task. [daysOfWeek] is a bitmask with Monday as bit 0 through Sunday as bit 6 (only read by [RepeatType.CUSTOM]).
 * [date] is the day of a [RepeatType.ONCE] task (ISO yyyy-MM-dd, null = the next time this clock time comes).
 * [unlockBeforeRun] lets the task wake the phone and type the device PIN from the vault when the screen is locked;
 * without it a locked phone is left alone and a notification says so. [lastRunStatus] is the last run's outcome as
 * one short line for the list.
 */
data class ScheduledTask(
    val id: Long = 0,
    val title: String,
    val prompt: String,
    val hour: Int,
    val minute: Int,
    val repeat: RepeatType = RepeatType.DAILY,
    val daysOfWeek: Int = 0,
    val date: LocalDate? = null,
    val enabled: Boolean = true,
    val unlockBeforeRun: Boolean = false,
    val lastRunAt: Long? = null,
    val lastRunStatus: String? = null,
    val conversationId: Long? = null,
    val createdAt: Long = 0,
) {
    val days: List<Int> get() = (0..6).filter { daysOfWeek and (1 shl it) != 0 }
}

/** The clock time of a task as "09:05". */
fun clock(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

/**
 * When a task runs next. Pure and zone-explicit so the calendar rules (weekday picking, a past time rolling to
 * tomorrow, a date in the past never firing) are tested without a device. Null = it never runs again (disabled,
 * a one-off that already ran, a past one-off date, or a custom repeat with no day chosen).
 */
object ScheduleTime {
    /** The next run strictly after [now]. */
    fun nextRun(task: ScheduledTask, now: ZonedDateTime): ZonedDateTime? {
        if (!task.enabled) return null
        val date = task.date
        return when (task.repeat) {
            RepeatType.ONCE -> {
                // Already ran: a one-off does not come back even if it is left enabled.
                if (task.lastRunAt != null) return null
                if (date == null) {
                    val today = at(task, now.toLocalDate(), now.zone)
                    if (today.isAfter(now)) today else at(task, now.toLocalDate().plusDays(1), now.zone)
                } else {
                    at(task, date, now.zone).takeIf { it.isAfter(now) }
                }
            }
            RepeatType.DAILY -> {
                val today = at(task, now.toLocalDate(), now.zone)
                if (today.isAfter(now)) today else at(task, now.toLocalDate().plusDays(1), now.zone)
            }
            RepeatType.WEEKDAYS -> nextOn(task, now) { it.dayOfWeek.value in 1..5 }
            RepeatType.CUSTOM -> {
                if (task.daysOfWeek and 0x7f == 0) null else nextOn(task, now) { task.daysOfWeek and (1 shl (it.dayOfWeek.value - 1)) != 0 }
            }
        }
    }

    /** The next run among the days from today to a week out that [allowed] accepts. */
    private fun nextOn(task: ScheduledTask, now: ZonedDateTime, allowed: (LocalDate) -> Boolean): ZonedDateTime? {
        for (i in 0..7) {
            val day = now.toLocalDate().plusDays(i.toLong())
            if (!allowed(day)) continue
            val candidate = at(task, day, now.zone)
            if (candidate.isAfter(now)) return candidate
        }
        return null
    }

    private fun at(task: ScheduledTask, day: LocalDate, zone: java.time.ZoneId): ZonedDateTime =
        day.atTime(task.hour, task.minute).atZone(zone)

    /** "매일 09:00", "평일 08:30", "월·수 19:00", "12월 3일 09:00 한 번". */
    fun describe(task: ScheduledTask): String {
        val time = clock(task.hour, task.minute)
        return when (task.repeat) {
            RepeatType.ONCE -> task.date?.let { tr("${it.monthValue}/${it.dayOfMonth} $time", "${it.monthValue}월 ${it.dayOfMonth}일 $time") }
                ?: tr("Once at $time", "한 번 $time")
            RepeatType.DAILY -> tr("Every day $time", "매일 $time")
            RepeatType.WEEKDAYS -> tr("Weekdays $time", "평일 $time")
            RepeatType.CUSTOM -> {
                val names = task.days.map { if (com.phoneuse.i18n.Lang.korean) DAY_NAMES_KO[it] else DAY_NAMES[it] }
                if (names.isEmpty()) tr("No days chosen", "요일 없음") else tr("${names.joinToString("·")} $time", "${names.joinToString("·")} $time")
            }
        }
    }

    private val DAY_NAMES = arrayOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private val DAY_NAMES_KO = arrayOf("월", "화", "수", "목", "금", "토", "일")

    /** The short day names in the app language, Monday first (the custom-repeat chips). */
    fun dayNames(): List<String> = if (com.phoneuse.i18n.Lang.korean) DAY_NAMES_KO.toList() else DAY_NAMES.toList()
}
