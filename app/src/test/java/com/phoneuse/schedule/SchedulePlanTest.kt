package com.phoneuse.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** When a scheduled task runs next (v0.0.74). */
class SchedulePlanTest {
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private fun at(text: String): Long = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    private fun daily(hour: Int, minute: Int) =
        Schedule(id = 1, title = "아침 브리핑", prompt = "날씨랑 일정", repeat = ScheduleRepeat.DAILY, hour = hour, minute = minute)

    @Test fun aDailyTimeIsTodayOrTomorrow() {
        val morning = at("2026-12-18T06:00:00+09:00")
        val next = Instant.ofEpochMilli(SchedulePlan.next(ScheduleRepeat.DAILY, 0, 8, 0, emptyList(), 0, morning, zone)!!).atZone(zone)
        assertEquals(18, next.dayOfMonth)
        assertEquals(8, next.hour)
        assertEquals(0, next.minute)

        // After eight, it is tomorrow's eight — never a run at the wrong hour.
        val noon = at("2026-12-18T12:00:00+09:00")
        val tomorrow = SchedulePlan.next(ScheduleRepeat.DAILY, 0, 8, 0, emptyList(), 0, noon, zone)!!
        assertEquals(19, Instant.ofEpochMilli(tomorrow).atZone(zone).dayOfMonth)
        assertEquals(8, Instant.ofEpochMilli(tomorrow).atZone(zone).hour)
    }

    @Test fun aOneShotIsItsMomentAndThenNothing() {
        val target = at("2026-12-18T15:00:00+09:00")
        assertEquals(target, SchedulePlan.next(ScheduleRepeat.ONCE, target, 0, 0, emptyList(), 0, target - 60_000, zone))
        assertNull(SchedulePlan.next(ScheduleRepeat.ONCE, target, 0, 0, emptyList(), 0, target, zone))
    }

    @Test fun weeklyWaitsForItsDay() {
        // 2026-12-18 is a Friday (ISO 5); asking for Monday (1) lands on the 21st.
        val friday = at("2026-12-18T12:00:00+09:00")
        val next = SchedulePlan.next(ScheduleRepeat.WEEKLY, 0, 7, 30, listOf(1), 0, friday, zone)!!
        val at = Instant.ofEpochMilli(next).atZone(zone)
        assertEquals(21, at.dayOfMonth)
        assertEquals(7, at.hour)
        assertEquals(30, at.minute)
    }

    @Test fun anIntervalCountsFromNowAndHasAFloor() {
        val now = at("2026-12-18T12:00:00+09:00")
        assertEquals(now + 10 * 60_000, SchedulePlan.next(ScheduleRepeat.INTERVAL, 0, 0, 0, emptyList(), 10, now, zone))
        // Under the floor is a poll, not a task.
        assertEquals(now + SchedulePlan.MIN_INTERVAL_MIN * 60_000, SchedulePlan.next(ScheduleRepeat.INTERVAL, 0, 0, 0, emptyList(), 1, now, zone))
    }

    @Test fun dueOnlyInsideTheLateWindow() {
        val s = daily(8, 0).copy(nextAt = at("2026-12-18T08:00:00+09:00"))
        assertFalse(SchedulePlan.isDue(s, s.nextAt - 1))
        assertTrue(SchedulePlan.isDue(s, s.nextAt))
        assertTrue(SchedulePlan.isDue(s, s.nextAt + SchedulePlan.LATE_MAX_MS))
        assertFalse(SchedulePlan.isDue(s, s.nextAt + SchedulePlan.LATE_MAX_MS + 1))
        // Off is never due.
        assertFalse(SchedulePlan.isDue(s.copy(enabled = false), s.nextAt))
    }

    @Test fun afterARunTheNextMomentIsSetOrTheOneShotTurnsOff() {
        val s = daily(8, 0).copy(nextAt = at("2026-12-18T08:00:00+09:00"))
        val after = SchedulePlan.afterRun(s, at("2026-12-18T08:00:20+09:00"), zone)
        assertTrue(after.enabled)
        assertEquals(19, Instant.ofEpochMilli(after.nextAt).atZone(zone).dayOfMonth)
        assertEquals(at("2026-12-18T08:00:20+09:00"), after.lastRunAt)

        val once = Schedule(
            id = 2, title = "한 번", prompt = "확인", repeat = ScheduleRepeat.ONCE,
            atMillis = at("2026-12-18T15:00:00+09:00"), nextAt = at("2026-12-18T15:00:00+09:00"),
        )
        val done = SchedulePlan.afterRun(once, once.nextAt, zone)
        assertFalse(done.enabled)
        assertEquals(0, done.nextAt)
    }

    @Test fun theDescriptionSaysTheScheduleInWords() {
        assertTrue(SchedulePlan.describe(daily(8, 0)).contains("08:00"))
        val weekly = daily(7, 30).copy(repeat = ScheduleRepeat.WEEKLY, days = listOf(1, 3, 5))
        val text = SchedulePlan.describe(weekly)
        assertTrue(text, text.contains("07:30"))
        assertTrue(text, text.contains("월"))
        assertTrue(SchedulePlan.describe(daily(0, 0).copy(repeat = ScheduleRepeat.INTERVAL, everyMinutes = 15)).contains("15"))
    }

    @Test fun aDateAndTimeIsParsedInLocalTime() {
        assertEquals(
            at("2026-12-18T09:00:00+09:00"),
            SchedulePlan.parseAt("2026-12-18 09:00", zone),
        )
        assertEquals(
            at("2026-12-18T00:00:00+09:00"),
            SchedulePlan.parseAt("2026-12-18", zone),
        )
        assertNull(SchedulePlan.parseAt("내일", zone))
        assertNotNull(SchedulePlan.parseAt("2026-12-18T09:00", zone))
    }

    @Test fun nextWakeTakesTheEarliestPendingMoment() {
        val a = daily(8, 0).copy(id = 1, nextAt = 100)
        val b = daily(9, 0).copy(id = 2, nextAt = 200)
        val c = daily(10, 0).copy(id = 3, nextAt = 50, enabled = false)
        assertEquals(100, listOf(a, b, c).filter { it.enabled }.minOf { it.nextAt })
    }
}
