package com.phoneuse.connectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** How the calendar tools read a date or date-time (v0.0.74). */
class CalendarTimeTest {
    private val zone: ZoneId = CalendarTime.SEOUL

    @Test fun aDateAloneIsAWholeDay() {
        val p = CalendarTime.parse("2026-12-18")!!
        assertTrue(p.allDay)
        assertEquals("2026-12-18", p.date)
        assertNull(p.dateTime)
    }

    @Test fun aLocalDateTimeIsReadInKoreanTime() {
        val p = CalendarTime.parse("2026-12-18 09:30")!!
        assertFalse(p.allDay)
        assertEquals("2026-12-18T09:30:00+09:00", p.dateTime)
        // The T form and a single-digit month/day are the same moment.
        assertEquals(p.dateTime, CalendarTime.parse("2026-12-18T09:30")!!.dateTime)
        assertEquals(p.dateTime, CalendarTime.parse("2026-12-18 9:30:00")!!.dateTime)
    }

    @Test fun anOffsetValueIsKeptAsItIs() {
        val p = CalendarTime.parse("2026-12-18T00:30:00Z")!!
        assertEquals("2026-12-18T00:30:00Z", p.dateTime)
        // The same moment as 09:30 in Seoul.
        assertEquals(CalendarTime.parse("2026-12-18 09:30")!!.instant(zone), p.instant(zone))
    }

    @Test fun wordsAndRubbishAreNotGuessed() {
        assertNull(CalendarTime.parse("내일 오후 3시"))
        assertNull(CalendarTime.parse(""))
        assertNull(CalendarTime.parse("2026-13-45"))
    }

    @Test fun aWholeDayEndIsTheDayAfter() {
        val start = CalendarTime.allDay(LocalDate.parse("2026-12-18"))
        assertEquals("2026-12-19", CalendarTime.allDayEnd(start, null).date)
        // An end on the same day would be zero-length, so the first day is the floor.
        assertEquals("2026-12-19", CalendarTime.allDayEnd(start, CalendarTime.allDay(LocalDate.parse("2026-12-18"))).date)
        assertEquals("2026-12-21", CalendarTime.allDayEnd(start, CalendarTime.allDay(LocalDate.parse("2026-12-20"))).date)
    }

    @Test fun theSameDayEndShowsOnlyItsClock() {
        val text = CalendarTime.describe(CalendarTime.parse("2026-12-18 09:00")!!, CalendarTime.parse("2026-12-18 10:30")!!)
        assertTrue(text.contains("09:00"))
        assertTrue(text.contains("10:30"))
        assertTrue(text.contains("18"))
    }

    @Test fun anAllDayEventSaysSo() {
        val text = CalendarTime.describe(CalendarTime.allDay(LocalDate.parse("2026-12-18")), null)
        assertTrue(text.contains("18"))
        assertTrue(text.lowercase().contains("all day") || text.contains("종일"))
    }

    @Test fun onePointOfTheDayIsReadable() {
        assertNotNull(CalendarTime.parse("2026-12-18T09:00:00+09:00"))
        assertEquals(LocalDate.parse("2026-12-18"), CalendarTime.day("2026-12-18"))
        assertNull(CalendarTime.day("12/18"))
    }
}
