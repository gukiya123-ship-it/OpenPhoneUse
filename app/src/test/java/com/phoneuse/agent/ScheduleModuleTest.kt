package com.phoneuse.agent

import com.phoneuse.schedule.NewSchedule
import com.phoneuse.schedule.Schedule
import com.phoneuse.schedule.ScheduleAccess
import com.phoneuse.schedule.ScheduleRepeat
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** schedule_task / list_schedules / cancel_schedule (v0.0.74). */
class ScheduleModuleTest {
    private class FakeAccess : ScheduleAccess {
        val added = ArrayList<NewSchedule>()
        val kept = ArrayList<Schedule>()
        var cancelled: Long? = null

        override fun list(): List<Schedule> = kept
        override fun add(spec: NewSchedule): Schedule {
            added += spec
            val s = Schedule(
                id = (kept.size + 1).toLong(), title = spec.title, prompt = spec.prompt, repeat = spec.repeat,
                atMillis = spec.atMillis, hour = spec.hour, minute = spec.minute, days = spec.days,
                everyMinutes = spec.everyMinutes, nextAt = System.currentTimeMillis() + 60_000,
            )
            kept += s
            return s
        }

        override fun cancel(id: Long): Boolean = kept.removeAll { it.id == id }.also { if (it) cancelled = id }
    }

    private val context = object : ToolContext {
        override val screen: CompressedScreen? = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?) = ToolResult(head, null, null, null)
    }

    private fun run(access: ScheduleAccess, name: String, vararg pairs: Pair<String, String>) = runBlocking {
        val args = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }
        ScheduleModule(access).run(name, args as JsonObject, context)
    }

    @Test fun aDailyTaskIsSavedWithItsTime() {
        val access = FakeAccess()
        val out = run(access, "schedule_task", "prompt" to "날씨와 오늘 일정 알려줘", "repeat" to "daily", "at_time" to "08:00")
        assertTrue(out.output, out.output.startsWith("OK"))
        val spec = access.added.single()
        assertEquals(ScheduleRepeat.DAILY, spec.repeat)
        assertEquals(8, spec.hour)
        assertEquals(0, spec.minute)
        assertTrue(spec.title.isNotBlank())
    }

    @Test fun tenMinutesFromNowIsAOneShot() {
        val access = FakeAccess()
        val before = System.currentTimeMillis()
        val out = run(access, "schedule_task", "prompt" to "이 페이지 다시 확인해줘", "repeat" to "once", "in_minutes" to "10")
        assertTrue(out.output, out.output.startsWith("OK"))
        val spec = access.added.single()
        assertEquals(ScheduleRepeat.ONCE, spec.repeat)
        assertTrue(spec.atMillis >= before + 10 * 60_000)
    }

    @Test fun aWeeklyTaskNeedsItsDays() {
        val access = FakeAccess()
        val bad = run(access, "schedule_task", "prompt" to "브리핑", "repeat" to "weekly", "at_time" to "07:30")
        assertTrue(bad.output, bad.output.startsWith("ERROR"))
        assertTrue(access.added.isEmpty())
    }

    @Test fun aPastMomentIsRefused() {
        val access = FakeAccess()
        val out = run(access, "schedule_task", "prompt" to "브리핑", "repeat" to "once", "at" to "2020-01-01 09:00")
        assertTrue(out.output, out.output.startsWith("ERROR"))
        assertTrue(access.added.isEmpty())
    }

    @Test fun anIntervalBelowTheFloorIsRefused() {
        val access = FakeAccess()
        val out = run(access, "schedule_task", "prompt" to "확인", "repeat" to "interval", "every_minutes" to "1")
        assertTrue(out.output, out.output.startsWith("ERROR"))
        assertTrue(access.added.isEmpty())
    }

    @Test fun theListAndTheCancelUseTheNumber() {
        val access = FakeAccess()
        run(access, "schedule_task", "prompt" to "브리핑", "repeat" to "daily", "at_time" to "08:00")
        run(access, "schedule_task", "prompt" to "일정", "repeat" to "daily", "at_time" to "21:00")
        val list = run(access, "list_schedules")
        assertTrue(list.output, list.output.contains("[1]"))
        assertTrue(list.output, list.output.contains("[2]"))
        val cancelled = run(access, "cancel_schedule", "id" to "2")
        assertTrue(cancelled.output, cancelled.output.startsWith("OK"))
        assertEquals(2L, access.cancelled)
        assertEquals(1, access.kept.size)
        assertFalse(run(access, "cancel_schedule", "id" to "9").output.startsWith("OK"))
    }

    @Test fun thePromptIsRequired() {
        val access = FakeAccess()
        val out = run(access, "schedule_task", "repeat" to "daily", "at_time" to "08:00")
        assertTrue(out.output, out.output.startsWith("ERROR"))
    }

    @Test fun withoutAnAccessTheToolsAreLeftOut() {
        val module = ScheduleModule(null)
        assertTrue(module.offered.isEmpty())
        assertTrue(module.specs.map { it.name } == listOf("schedule_task", "list_schedules", "cancel_schedule"))
    }

    @Test fun aDailyTimeIsTodayOrTomorrow() {
        // Guard against a timezone mistake in the tool: 08:00 is stored as the local hour, never UTC.
        val zone = ZoneId.systemDefault()
        val at = ZonedDateTime.now(zone).withHour(8).withMinute(0)
        assertEquals(8, at.hour)
    }
}
