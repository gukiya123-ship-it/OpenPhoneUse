package com.phoneuse.schedule

import com.phoneuse.i18n.tr
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** How often a scheduled task runs. */
enum class ScheduleRepeat(val wire: String) {
    /** Once, at [Schedule.atMillis]. */
    ONCE("once"),

    /** Every day at [Schedule.hour]:[Schedule.minute]. */
    DAILY("daily"),

    /** On [Schedule.days] (ISO 1=월 … 7=일) at [Schedule.hour]:[Schedule.minute]; empty days = every day. */
    WEEKLY("weekly"),

    /** Every [Schedule.everyMinutes] minutes, counted from the run before (v0.0.74: "10분마다 확인해"). */
    INTERVAL("interval"),
    ;

    companion object {
        fun fromWire(s: String?): ScheduleRepeat? = entries.firstOrNull { it.wire == s?.trim()?.lowercase() }
    }
}

/**
 * One task the user asked Daisy to run by itself later: "매일 아침 8시에 날씨랑 오늘 일정 알려 줘", "10분 뒤에 이
 * 페이지 다시 확인해 줘". [prompt] is what the agent is told at that moment, in the user's own words where possible;
 * [title] is the one line the schedule list and its notification show. [nextAt] is when the alarm is set, kept in the
 * store so a reboot, an update or a killed process finds it again. [conversationId] is the chat the results go to (the
 * same one every time, so "아까 그 예약 결과" has somewhere to be).
 */
data class Schedule(
    val id: Long = 0,
    val title: String,
    val prompt: String,
    val repeat: ScheduleRepeat = ScheduleRepeat.ONCE,
    /** ONCE: the moment it runs. DAILY/WEEKLY: unused. INTERVAL: the first run (0 = right away). */
    val atMillis: Long = 0,
    val hour: Int = 8,
    val minute: Int = 0,
    /** WEEKLY: ISO days (1=월 … 7=일); empty = every day. */
    val days: List<Int> = emptyList(),
    val everyMinutes: Int = 0,
    val enabled: Boolean = true,
    val createdAt: Long = 0,
    val nextAt: Long = 0,
    val lastRunAt: Long? = null,
    val lastResult: String? = null,
    val conversationId: Long? = null,
) {
    /** The hours and minutes this repeats at, as a local time (INTERVAL and ONCE have none). */
    val atTime: LocalTime get() = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
}

/**
 * When a schedule runs next, and whether one is due (pure, so the alarm and the store are not needed to check it).
 *
 * A run that was missed while the phone was off still happens once, inside [LATE_MAX_MS]; a missed daily run after
 * that is skipped to its next day rather than fired at a wrong hour (an 8 o'clock briefing at noon is not one).
 */
object SchedulePlan {
    /** The shortest interval a repeating check may have: anything faster is a poll, not a task. */
    const val MIN_INTERVAL_MIN = 5

    /** How late a missed run may still be run. */
    const val LATE_MAX_MS = 3 * 60 * 60_000L

    /** The longest prompt kept (the model's tool text is short; this only stops a runaway). */
    const val MAX_PROMPT = 2_000
    const val MAX_TITLE = 60

    /**
     * The first moment strictly after [afterMs] that matches [repeat], or null for an ONCE that has passed.
     * [atMillis] is the ONCE moment and, for INTERVAL, the first run (0 = one interval after [afterMs]).
     */
    fun next(
        repeat: ScheduleRepeat,
        atMillis: Long,
        hour: Int,
        minute: Int,
        days: List<Int>,
        everyMinutes: Int,
        afterMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val after = Instant.ofEpochMilli(afterMs).atZone(zone)
        return when (repeat) {
            ScheduleRepeat.ONCE -> atMillis.takeIf { it > afterMs }
            ScheduleRepeat.DAILY -> nextAtClock(after, LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)), null, zone)
            ScheduleRepeat.WEEKLY -> {
                val set = days.filter { it in 1..7 }.toSet().ifEmpty { (1..7).toSet() }
                nextAtClock(after, LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)), set, zone)
            }
            ScheduleRepeat.INTERVAL -> {
                val step = maxOf(everyMinutes, MIN_INTERVAL_MIN) * 60_000L
                val from = if (atMillis > afterMs) atMillis else afterMs + step
                from
            }
        }
    }

    private fun nextAtClock(after: ZonedDateTime, time: LocalTime, days: Set<Int>?, zone: ZoneId): Long {
        // One week is enough: every day pattern repeats inside it.
        for (i in 0..7) {
            val day = after.toLocalDate().plusDays(i.toLong())
            if (days != null && day.dayOfWeek.value !in days) continue
            val at = ZonedDateTime.of(day, time, zone)
            if (at.toInstant().toEpochMilli() > after.toInstant().toEpochMilli()) return at.toInstant().toEpochMilli()
        }
        // Unreachable with a valid time, but a clock change could skip a day: land a week out rather than at 0.
        return ZonedDateTime.of(after.toLocalDate().plusDays(7), time, zone).toInstant().toEpochMilli()
    }

    /** The next moment [s] should run, counted from [nowMs]; null = nothing more (a passed one-shot, or disabled). */
    fun nextOf(s: Schedule, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!s.enabled) return null
        return next(s.repeat, s.atMillis, s.hour, s.minute, s.days, s.everyMinutes, nowMs, zone)
    }

    /** Whether [s] is due at [nowMs]: its moment came, and not so long ago that the hour no longer fits. */
    fun isDue(s: Schedule, nowMs: Long, lateMaxMs: Long = LATE_MAX_MS): Boolean {
        if (!s.enabled || s.nextAt <= 0) return false
        if (nowMs < s.nextAt) return false
        return nowMs - s.nextAt <= lateMaxMs
    }

    /** After a run at [nowMs]: the schedule's next moment, or disabled for a one-shot that just ran. */
    fun afterRun(s: Schedule, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Schedule {
        val next = nextOf(s, nowMs, zone)
        return s.copy(
            enabled = next != null,
            nextAt = next ?: 0,
            lastRunAt = nowMs,
        )
    }

    /** "매일 08:00", "월·수·금 07:30", "한 번 · 12월 18일 (금) 09:00", "5분마다". */
    fun describe(s: Schedule, zone: ZoneId = ZoneId.systemDefault()): String = when (s.repeat) {
        ScheduleRepeat.ONCE -> tr("once · ", "한 번 · ") + stamp(s.atMillis, zone)
        ScheduleRepeat.DAILY -> tr("every day ", "매일 ") + clock(s.atTime)
        ScheduleRepeat.WEEKLY -> {
            val names = listOf("월", "화", "수", "목", "금", "토", "일")
            val shown = s.days.filter { it in 1..7 }.sorted().ifEmpty { (1..7).toList() }
            shown.joinToString("·") { names[it - 1] } + " " + clock(s.atTime)
        }
        ScheduleRepeat.INTERVAL -> tr("every ${maxOf(s.everyMinutes, MIN_INTERVAL_MIN)} min", "${maxOf(s.everyMinutes, MIN_INTERVAL_MIN)}분마다")
    }

    /** "12월 18일 (금) 09:00" / "12/18 (Fri) 09:00". */
    fun stamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val at = Instant.ofEpochMilli(atMs).atZone(zone)
        val weekday = at.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.KOREAN)
        return tr(
            "${at.monthValue}/${at.dayOfMonth} ($weekday) ${clock(at.toLocalTime())}",
            "${at.monthValue}월 ${at.dayOfMonth}일 ($weekday) ${clock(at.toLocalTime())}",
        )
    }

    fun clock(t: LocalTime): String = String.format(java.util.Locale.US, "%02d:%02d", t.hour, t.minute)

    /** "2026-12-18 09:00" / "2026-12-18" in [zone]; null when it is not one. */
    fun parseAt(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val s = text.trim().replace('\u00A0', ' ').replace('T', ' ')
        if (s.isEmpty()) return null
        val date = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[ ](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?$").find(s) ?: return null
        val g = date.groupValues
        val day = runCatching { LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt()) }.getOrNull() ?: return null
        val time = if (g[4].isEmpty()) LocalTime.MIDNIGHT else runCatching { LocalTime.of(g[4].toInt(), g[5].toInt()) }.getOrNull() ?: return null
        return ZonedDateTime.of(day, time, zone).toInstant().toEpochMilli()
    }

    /** A title from the prompt when the model did not give one: its first words, one line. */
    fun titleFrom(prompt: String): String =
        prompt.replace(Regex("\\s+"), " ").trim().take(MAX_TITLE).ifBlank { tr("Scheduled task", "예약 작업") }
}
