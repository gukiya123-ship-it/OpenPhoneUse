package com.phoneuse.voice

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The menu's one line of call history: when the last call was, and how long it went. */
class CallLogTest {
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun aDurationReadsAsMinutesAndSeconds() {
        assertEquals("40초", CallLog.duration(40, korean = true))
        assertEquals("1분", CallLog.duration(60, korean = true))
        assertEquals("1분 20초", CallLog.duration(80, korean = true))
        assertEquals("0초", CallLog.duration(-5, korean = true))
    }

    @Test fun theLineNamesTheLastCall() {
        val now = at(2026, 12, 13, 10, 0)
        val entries = listOf(CallEntry(at(2026, 12, 13, 9, 50), 80, live = true))
        val line = CallLog.line(entries, now, zone, korean = true)
        assertTrue(line, line.contains("오늘"))
        assertTrue(line, line.contains("1분 20초"))
    }

    @Test fun aCallAMinuteAgoIsJustNow() {
        val now = at(2026, 12, 13, 10, 0)
        val entry = CallEntry(at(2026, 12, 13, 9, 59), 20)
        assertEquals("방금", CallLog.label(entry, now, zone, korean = true))
    }

    @Test fun anOlderCallNamesItsDay() {
        val now = at(2026, 12, 13, 10, 0)
        assertEquals("어제", CallLog.label(CallEntry(at(2026, 12, 12, 10, 0), 30), now, zone, korean = true))
        assertEquals("12월 9일", CallLog.label(CallEntry(at(2026, 12, 9, 10, 0), 30), now, zone, korean = true))
    }

    @Test fun noCallsYetSaysSo() {
        assertEquals("아직 통화가 없어요", CallLog.line(emptyList(), 0, zone, korean = true))
    }
}
