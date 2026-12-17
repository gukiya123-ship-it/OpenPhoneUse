package com.phoneuse.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The user's scheduled tasks, in one JSON file in the app's private storage (`schedules.json`). A file rather than a
 * chat.db table for the same reason routines use one: a short settings-like list that the alarm and boot receivers
 * read at once. Writes go to `.new`, are synced, then moved over the old file, so a crash never leaves half a file; a
 * file that still cannot be read is moved aside (never overwritten) and named in [brokenAside].
 */
class ScheduleStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val fresh = File(file.path + ".new")
    private val json = Json { ignoreUnknownKeys = true }

    /** The unreadable file this store moved aside when it opened, if any. */
    var brokenAside: File? = null
        private set

    private data class Data(val nextId: Long = 1, val schedules: List<Schedule> = emptyList())

    private var data: Data = load()
    private val _schedules = MutableStateFlow(data.schedules)

    /** Every schedule, in the order they were made (the screen's order). */
    val schedules: StateFlow<List<Schedule>> = _schedules.asStateFlow()

    fun all(): List<Schedule> = synchronized(lock) { data.schedules }

    fun get(id: Long): Schedule? = synchronized(lock) { data.schedules.firstOrNull { it.id == id } }

    /** Saves [s] (id 0 = new) with its next moment filled in; returns it as stored. */
    fun save(s: Schedule): Schedule = synchronized(lock) {
        val now = clock()
        val created = s.copy(
            id = if (s.id == 0L) data.nextId else s.id,
            createdAt = if (s.createdAt == 0L) now else s.createdAt,
        )
        val withNext = created.copy(nextAt = SchedulePlan.nextOf(created, now) ?: 0)
        data = if (s.id == 0L) {
            data.copy(nextId = maxOf(data.nextId, withNext.id) + 1, schedules = data.schedules + withNext)
        } else {
            data.copy(schedules = data.schedules.map { if (it.id == withNext.id) withNext else it })
        }
        write(data)
        _schedules.value = data.schedules
        withNext
    }

    /** Changes the schedule [id] if it still exists; returns the new value. */
    fun update(id: Long, change: (Schedule) -> Schedule): Schedule? = synchronized(lock) {
        val old = data.schedules.firstOrNull { it.id == id } ?: return@synchronized null
        val new = change(old).copy(id = id)
        data = data.copy(schedules = data.schedules.map { if (it.id == id) new else it })
        write(data)
        _schedules.value = data.schedules
        new
    }

    fun delete(id: Long): Boolean = synchronized(lock) {
        if (data.schedules.none { it.id == id }) return@synchronized false
        data = data.copy(schedules = data.schedules.filterNot { it.id == id })
        write(data)
        _schedules.value = data.schedules
        true
    }

    /** The earliest moment a schedule is due, for the one alarm; null when nothing is pending. */
    fun nextWake(nowMs: Long): Long? = synchronized(lock) {
        data.schedules.filter { it.enabled && it.nextAt > 0 }.minOfOrNull { it.nextAt }?.let { at ->
            // A moment already past is still returned so the alarm fires now rather than tomorrow.
            if (at <= nowMs) nowMs + 1_000 else at
        }
    }

    private fun write(d: Data) {
        try {
            val text = buildJsonObject {
                put("nextId", d.nextId)
                put("schedules", buildJsonArray { d.schedules.forEach { add(encode(it)) } })
            }.toString()
            FileOutputStream(fresh).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            // Kept in memory for this process; the next write tries again.
        }
    }

    private fun load(): Data = try {
        if (!file.isFile) {
            Data()
        } else {
            val root = json.parseToJsonElement(file.readText()).let { it as? JsonObject }
            if (root == null) {
                aside()
            } else {
                val list = (root["schedules"] as? JsonArray).orEmpty().mapNotNull { el -> decode(el as? JsonObject ?: return@mapNotNull null) }
                Data(
                    nextId = (root["nextId"] as? JsonPrimitive)?.longOrNull ?: (list.maxOfOrNull { it.id } ?: 0) + 1,
                    schedules = list,
                )
            }
        }
    } catch (e: Exception) {
        aside()
    }

    private fun aside(): Data {
        try {
            val moved = File(file.parentFile, "schedules.broken-${clock()}.json")
            Files.move(file.toPath(), moved.toPath(), StandardCopyOption.REPLACE_EXISTING)
            brokenAside = moved
        } catch (e: Exception) {
            // Nothing else to do: an empty list is safer than a crash at start.
        }
        return Data()
    }

    private fun encode(s: Schedule): JsonObject = buildJsonObject {
        put("id", s.id)
        put("title", s.title)
        put("prompt", s.prompt)
        put("repeat", s.repeat.wire)
        put("at", s.atMillis)
        put("hour", s.hour)
        put("minute", s.minute)
        put("every", s.everyMinutes)
        put("days", buildJsonArray { s.days.forEach { add(JsonPrimitive(it)) } })
        put("enabled", s.enabled)
        put("createdAt", s.createdAt)
        put("nextAt", s.nextAt)
        s.lastRunAt?.let { put("lastRunAt", it) }
        s.lastResult?.let { put("lastResult", it) }
        s.conversationId?.let { put("conversationId", it) }
    }

    private fun decode(o: JsonObject): Schedule? {
        val title = (o["title"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val prompt = (o["prompt"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        fun num(key: String) = (o[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.intOrNull?.toLong() }
        fun flag(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: true
        return Schedule(
            id = num("id") ?: 0,
            title = title,
            prompt = prompt,
            repeat = ScheduleRepeat.fromWire((o["repeat"] as? JsonPrimitive)?.contentOrNull) ?: ScheduleRepeat.ONCE,
            atMillis = num("at") ?: 0,
            hour = (num("hour") ?: 8).toInt(),
            minute = (num("minute") ?: 0).toInt(),
            days = (o["days"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() },
            everyMinutes = (num("every") ?: 0).toInt(),
            enabled = flag("enabled"),
            createdAt = num("createdAt") ?: 0,
            nextAt = num("nextAt") ?: 0,
            lastRunAt = num("lastRunAt"),
            lastResult = (o["lastResult"] as? JsonPrimitive)?.contentOrNull,
            conversationId = num("conversationId"),
        )
    }

    companion object {
        const val FILE_NAME = "schedules.json"
    }
}
