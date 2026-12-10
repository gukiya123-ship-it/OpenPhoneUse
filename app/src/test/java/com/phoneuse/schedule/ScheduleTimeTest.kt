package com.phoneuse.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTimeTest {
    private val seoul = ZoneId.of("Asia/Seoul")

    // 2026-12-11 is a Friday.
    private val fridayFivePm = ZonedDateTime.of(2026, 12, 11, 17, 0, 0, 0, seoul)

    private fun task(
        hour: Int,
        minute: Int = 0,
        repeat: RepeatType = RepeatType.DAILY,
        days: Int = 0,
        date: LocalDate? = null,
        enabled: Boolean = true,
        lastRunAt: Long? = null,
    ) = ScheduledTask(
        id = 1, title = "t", prompt = "p", hour = hour, minute = minute, repeat = repeat,
        daysOfWeek = days, date = date, enabled = enabled, lastRunAt = lastRunAt,
    )

    @Test
    fun dailyRunsTodayOrTomorrow() {
        assertEquals(ZonedDateTime.of(2026, 12, 11, 23, 0, 0, 0, seoul), ScheduleTime.nextRun(task(23), fridayFivePm))
        assertEquals(ZonedDateTime.of(2026, 12, 12, 7, 30, 0, 0, seoul), ScheduleTime.nextRun(task(7, 30), fridayFivePm))
        // Exactly now is already due, not next.
        assertEquals(ZonedDateTime.of(2026, 12, 12, 17, 0, 0, 0, seoul), ScheduleTime.nextRun(task(17), fridayFivePm))
    }

    @Test
    fun weekdaysSkipTheWeekend() {
        assertEquals(ZonedDateTime.of(2026, 12, 14, 8, 0, 0, 0, seoul), ScheduleTime.nextRun(task(8, repeat = RepeatType.WEEKDAYS), fridayFivePm))
        // Friday afternoon still has Monday ahead; Friday morning time is still today.
        assertEquals(
            ZonedDateTime.of(2026, 12, 11, 8, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(8, repeat = RepeatType.WEEKDAYS), fridayFivePm.withHour(6)),
        )
    }

    @Test
    fun customFollowsTheChosenDays() {
        // Monday (bit 0) and Wednesday (bit 2); from Friday afternoon the next is Monday.
        val monWed = (1 shl 0) or (1 shl 2)
        assertEquals(
            ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(9, repeat = RepeatType.CUSTOM, days = monWed), fridayFivePm),
        )
        // Only Friday, before its time: today.
        assertEquals(
            ZonedDateTime.of(2026, 12, 11, 18, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(18, repeat = RepeatType.CUSTOM, days = 1 shl 4), fridayFivePm),
        )
        assertNull(ScheduleTime.nextRun(task(9, repeat = RepeatType.CUSTOM, days = 0), fridayFivePm))
    }

    @Test
    fun onceUsesItsDate() {
        assertNull(ScheduleTime.nextRun(task(9, repeat = RepeatType.ONCE, date = LocalDate.of(2026, 12, 1)), fridayFivePm))
        assertEquals(
            ZonedDateTime.of(2026, 12, 20, 9, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(9, repeat = RepeatType.ONCE, date = LocalDate.of(2026, 12, 20)), fridayFivePm),
        )
        // No date: the next time that clock time comes, today or tomorrow.
        assertEquals(
            ZonedDateTime.of(2026, 12, 12, 9, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(9, repeat = RepeatType.ONCE), fridayFivePm),
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 11, 19, 0, 0, 0, seoul),
            ScheduleTime.nextRun(task(19, repeat = RepeatType.ONCE), fridayFivePm),
        )
    }

    @Test
    fun neverRunsAgainWhenDoneOrOff() {
        assertNull(ScheduleTime.nextRun(task(19, repeat = RepeatType.ONCE, lastRunAt = 1L), fridayFivePm))
        assertNull(ScheduleTime.nextRun(task(19, enabled = false), fridayFivePm))
    }

    @Test
    fun describesTheSchedule() {
        assertEquals("매일 09:05", ScheduleTime.describe(task(9, 5)))
        assertEquals("평일 08:00", ScheduleTime.describe(task(8, repeat = RepeatType.WEEKDAYS)))
        assertEquals("월·수 19:00", ScheduleTime.describe(task(19, repeat = RepeatType.CUSTOM, days = (1 shl 0) or (1 shl 2))))
        assertEquals("12월 20일 09:00", ScheduleTime.describe(task(9, repeat = RepeatType.ONCE, date = LocalDate.of(2026, 12, 20))))
    }
}
