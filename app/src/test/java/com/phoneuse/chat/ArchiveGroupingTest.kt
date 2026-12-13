package com.phoneuse.chat

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 보관함's day grouping and its labels: today, yesterday, then the date, newest first. */
class ArchiveGroupingTest {
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    private fun item(id: String, time: Long, image: Boolean = false) = ArchivedAttachment(
        id = id,
        conversationId = 1,
        conversationTitle = "대화",
        at = time,
        kind = if (image) AttachmentKind.IMAGE else AttachmentKind.TEXT,
        name = if (image) null else "$id.pdf",
        file = if (image) "a.jpg" else null,
    )

    @Test fun daysComeNewestFirstAndItemsInsideADayNewestFirst() {
        val now = at(2026, 12, 13, 10)
        val items = listOf(
            item("old", at(2026, 12, 10, 9)),
            item("today-early", at(2026, 12, 13, 8)),
            item("today-late", at(2026, 12, 13, 9)),
            item("yesterday", at(2026, 12, 12, 22)),
        )
        val days = ArchiveGrouping.groups(items, now, zone)
        assertEquals(3, days.size)
        assertEquals(listOf("today-late", "today-early"), days[0].items.map { it.id })
        assertEquals(listOf("yesterday"), days[1].items.map { it.id })
        assertEquals(listOf("old"), days[2].items.map { it.id })
    }

    @Test fun todayAndYesterdayHaveTheirOwnNames() {
        val now = at(2026, 12, 13, 10)
        assertEquals("오늘", label(at(2026, 12, 13, 1), now))
        assertEquals("어제", label(at(2026, 12, 12, 23), now))
        assertEquals("12월 9일", label(at(2026, 12, 9, 12), now))
    }

    @Test fun aDayIsTheUsersOwnDayNotUtc() {
        // 00:30 on the 13th in Seoul is still the 12th in UTC; the archive must say 오늘.
        val now = at(2026, 12, 13, 10)
        val justAfterMidnight = ZonedDateTime.of(2026, 12, 13, 0, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("오늘", label(justAfterMidnight, now))
    }

    @Test fun aRowShowsTheClockInTheAppsLanguage() {
        assertEquals("오후 3:12", ArchiveGrouping.timeLabel(at(2026, 12, 13, 15, 12), zone, korean = true))
        assertEquals("오전 12:05", ArchiveGrouping.timeLabel(at(2026, 12, 13, 0, 5), zone, korean = true))
    }

    @Test fun anAttachmentIsAMediaOrAFileAndNamed() {
        val photo = item("p", at(2026, 12, 13), image = true)
        assertTrue(photo.isMedia)
        assertEquals("사진", photo.label("사진", "파일"))
        val file = item("f", at(2026, 12, 13))
        assertFalse(file.isMedia)
        assertEquals("f.pdf", file.label("사진", "파일"))
    }

    private fun label(time: Long, now: Long, korean: Boolean = true) =
        ArchiveGrouping.dayLabel(time, now, zone, korean, "오늘", "어제")
}
