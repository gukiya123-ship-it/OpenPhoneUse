package com.phoneuse.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

/** The schedules file: saving, next moments, reload, and a broken file never losing the old one (v0.0.74). */
class ScheduleStoreTest {
    private val zone: ZoneId = ZoneId.of("Asia/Seoul")

    private fun temp(): File = File(Files.createTempDirectory("schedules").toFile(), ScheduleStore.FILE_NAME)

    private fun now(text: String = "2026-12-18T12:00:00+09:00"): Long = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test fun aNewScheduleGetsAnIdAndItsNextMoment() {
        // The store reads the phone's own zone, which is not the test machine's on CI: noon and tomorrow are local.
        val local = ZoneId.systemDefault()
        val noon = ZonedDateTime.now(local).withHour(12).withMinute(0).withSecond(0).withNano(0)
        var clock = noon.toInstant().toEpochMilli()
        val store = ScheduleStore(temp()) { clock }
        val saved = store.save(Schedule(title = "아침", prompt = "날씨", repeat = ScheduleRepeat.DAILY, hour = 8, minute = 0))
        assertEquals(1L, saved.id)
        // Saved at noon, the next eight is tomorrow's (today's already passed).
        val next = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(saved.nextAt), local)
        assertEquals(8, next.hour)
        assertEquals(noon.toLocalDate().plusDays(1), next.toLocalDate())
        val second = store.save(Schedule(title = "저녁", prompt = "일정", repeat = ScheduleRepeat.DAILY, hour = 21, minute = 0))
        assertEquals(2L, second.id)
        clock = noon.toInstant().toEpochMilli()
        assertEquals(2, store.all().size)
    }

    @Test fun whatWasSavedIsStillThereAfterARestart() {
        val file = temp()
        val first = ScheduleStore(file) { now() }
        first.save(Schedule(title = "아침", prompt = "날씨랑 일정", repeat = ScheduleRepeat.DAILY, hour = 8, minute = 0, days = listOf(1, 2, 3)))
        val again = ScheduleStore(file) { now() }.all().single()
        assertEquals("아침", again.title)
        assertEquals("날씨랑 일정", again.prompt)
        assertEquals(ScheduleRepeat.DAILY, again.repeat)
        assertEquals(listOf(1, 2, 3), again.days)
    }

    @Test fun anUpdateKeepsTheIdAndACancelRemovesIt() {
        val store = ScheduleStore(temp()) { now() }
        val s = store.save(Schedule(title = "아침", prompt = "날씨", repeat = ScheduleRepeat.DAILY, hour = 8, minute = 0))
        val off = store.update(s.id) { it.copy(enabled = false, nextAt = 0) }!!
        assertEquals(s.id, off.id)
        assertFalse(off.enabled)
        assertTrue(store.delete(s.id))
        assertFalse(store.delete(s.id))
        assertTrue(store.all().isEmpty())
    }

    @Test fun nextWakeIgnoresOffSchedulesAndPastMoments() {
        val store = ScheduleStore(temp()) { now() }
        val on = store.save(Schedule(title = "a", prompt = "x", repeat = ScheduleRepeat.DAILY, hour = 8, minute = 0))
        val off = store.save(Schedule(title = "b", prompt = "y", repeat = ScheduleRepeat.DAILY, hour = 9, minute = 0))
        store.update(off.id) { it.copy(enabled = false, nextAt = 0) }
        assertEquals(on.nextAt, store.nextWake(now()))
        // A moment already past still rings now rather than tomorrow.
        val wake = store.nextWake(on.nextAt + 60_000)
        assertNotNull(wake)
        assertTrue(wake!! <= on.nextAt + 60_000 + 1_000)
    }

    @Test fun aBrokenFileIsSetAsideAndTheListStartsEmpty() {
        val file = temp()
        file.writeText("{not json")
        val store = ScheduleStore(file) { now() }
        assertTrue(store.all().isEmpty())
        assertNotNull(store.brokenAside)
        assertTrue(store.brokenAside!!.isFile)
        // The old content is kept, not overwritten.
        assertEquals("{not json", store.brokenAside!!.readText())
    }

    @Test fun aOneShotSavedInThePastHasNoNextMoment() {
        val store = ScheduleStore(temp()) { now() }
        val s = store.save(Schedule(title = "지난 것", prompt = "x", repeat = ScheduleRepeat.ONCE, atMillis = now("2026-12-17T09:00:00+09:00")))
        assertEquals(0, s.nextAt)
        assertNull(store.nextWake(now()))
    }
}
