package com.phoneuse.connectors

import com.phoneuse.i18n.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * A start or end as Google's Calendar API wants it: [dateTime] (RFC 3339 with an offset) for a timed event, or
 * [date] ("2026-12-18") for a whole-day one. Exactly one of the two is set.
 */
data class CalendarPoint(val dateTime: String?, val date: String?, val allDay: Boolean) {
    /** The request body's start/end object. */
    fun json(zone: ZoneId): JsonObject = buildJsonObject {
        if (allDay) put("date", date.orEmpty()) else put("dateTime", dateTime.orEmpty())
        put("timeZone", zone.id)
    }

    /** The moment it begins (a whole-day event at local midnight); null when unreadable. */
    fun instant(zone: ZoneId): Instant? = when {
        allDay -> date?.let { d -> runCatching { LocalDate.parse(d).atStartOfDay(zone).toInstant() }.getOrNull() }
        else -> dateTime?.let { d ->
            runCatching { OffsetDateTime.parse(d).toInstant() }.getOrNull() ?: runCatching { Instant.parse(d) }.getOrNull()
        }
    }

    val text: String get() = date ?: dateTime.orEmpty()
}

/**
 * Turns what the model says into Google's two shapes, and back into something readable.
 *
 * Accepted: "2026-12-18" (whole day), "2026-12-18 09:00", "2026-12-18T09:00", "2026-12-18T09:00:00", and an RFC
 * 3339 value with an offset ("2026-12-18T09:00:00+09:00", "…Z"). A value with no offset is read in [zone] (the
 * phone's own), which is what the user means. Words like "내일" or "오후 3시" are not accepted: the tool asks for a
 * date and time, because a wrong guess writes the wrong hour into the user's calendar.
 */
object CalendarTime {
    val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

    private val DATE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")
    private val LOCAL = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})[T ](\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")

    /** [text] as a point, or null when it is not a date or date-time this tool understands. */
    fun parse(text: String, zone: ZoneId = SEOUL): CalendarPoint? {
        val raw = text.trim().replace('\u00A0', ' ')
        if (raw.isEmpty()) return null
        DATE.find(raw)?.let { m ->
            val day = day(m) ?: return null
            return allDay(day)
        }
        LOCAL.find(raw)?.let { m ->
            val day = day(m) ?: return null
            val h = m.groupValues[4].toInt()
            val min = m.groupValues[5].toInt()
            val sec = m.groupValues[6].toIntOrNull() ?: 0
            val at = runCatching { LocalDateTime.of(day, LocalTime.of(h, min, sec)) }.getOrNull() ?: return null
            return timed(at.atZone(zone))
        }
        runCatching { OffsetDateTime.parse(raw) }.getOrNull()?.let { return timed(it.toZonedDateTime()) }
        runCatching { Instant.parse(raw) }.getOrNull()?.let { return timed(it.atZone(zone)) }
        return null
    }

    private fun day(m: MatchResult): LocalDate? {
        val g = m.groupValues
        return runCatching { LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt()) }.getOrNull()
    }

    private fun timed(at: ZonedDateTime): CalendarPoint = CalendarPoint(at.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), null, false)

    /** "2026-1-5" -> "2026-01-05": LocalDate/LocalDateTime parse want two digits. */
    fun normalizeDate(s: String): String = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(.*)$").find(s)?.let { m ->
        "%04d-%02d-%02d%s".format(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4])
    } ?: s

    /** A whole-day point on [day]. */
    fun allDay(day: LocalDate): CalendarPoint = CalendarPoint(null, day.toString(), true)

    /**
     * The end of a whole-day event: the day after it begins, because Google's end is exclusive. An end on or before
     * the start would make a zero-length event, so the whole first day is the floor.
     */
    fun allDayEnd(start: CalendarPoint, end: CalendarPoint?, zone: ZoneId = SEOUL): CalendarPoint {
        val from = start.date?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() } ?: LocalDate.now(zone)
        val wanted = end?.date?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() }
        val last = if (wanted == null || !wanted.isAfter(from)) from else wanted
        return allDay(last.plusDays(1))
    }

    /** "12월 18일 (금) 09:00~10:00", "12월 18일 종일" — what the tool result and the chat show. */
    fun describe(start: CalendarPoint, end: CalendarPoint?, zone: ZoneId = SEOUL): String {
        val from = start.instant(zone)
        if (start.allDay || from == null) {
            val day = start.date?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() }
            return day?.let { dayText(it) + tr(" all day", " 종일") } ?: start.text
        }
        val z = from.atZone(zone)
        val head = dayText(z.toLocalDate()) + " " + clock(z.toLocalTime())
        val to = end?.instant(zone)?.atZone(zone) ?: return head
        return if (to.toLocalDate() == z.toLocalDate()) {
            head + "~" + clock(to.toLocalTime())
        } else {
            head + " ~ " + dayText(to.toLocalDate()) + " " + clock(to.toLocalTime())
        }
    }

    fun dayText(day: LocalDate): String {
        val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
        return tr("${day.monthValue}/${day.dayOfMonth} ($weekday)", "${day.monthValue}월 ${day.dayOfMonth}일 ($weekday)")
    }

    fun clock(time: LocalTime): String = String.format(Locale.US, "%02d:%02d", time.hour, time.minute)

    /** The day a token like "2026-12-18" names; null when it is not one. */
    fun day(s: String): LocalDate? = runCatching { LocalDate.parse(normalizeDate(s.trim())) }.getOrNull()

    /** The moment of the call, for a window that starts now. */
    fun now(zone: ZoneId = SEOUL): CalendarPoint = timed(ZonedDateTime.now(zone))

    /** A moment [days] from now, as a window's end. */
    fun daysAhead(days: Long, zone: ZoneId = SEOUL): CalendarPoint = timed(ZonedDateTime.now(zone).plusDays(days))
}
