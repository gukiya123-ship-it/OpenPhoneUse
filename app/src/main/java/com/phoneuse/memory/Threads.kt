package com.phoneuse.memory

import com.phoneuse.i18n.tr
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** What a thread is waiting on; the label is what the memory screen's "진행 중" list shows. */
enum class ThreadKind(val wire: String, private val en: String, private val ko: String) {
    /** Something the user has to finish by a date (an assignment, a form, a renewal). */
    DEADLINE("deadline", "deadline", "마감"),

    /** Sent, with an answer still to come (a mail, a message, an application). */
    REPLY("reply", "answer expected", "답변 대기"),

    /** Ordered and on its way. */
    DELIVERY("delivery", "delivery", "배송"),

    /** Money to pay or that is coming back. */
    PAYMENT("payment", "payment", "결제·입금"),

    /** A booking or an appointment already made. */
    BOOKING("booking", "booking", "예약"),

    OTHER("other", "other", "기타"),
    ;

    val label: String get() = tr(en, ko)

    companion object {
        fun fromWire(s: String?): ThreadKind? = entries.firstOrNull { it.wire == s?.trim()?.lowercase() }
    }
}

/**
 * One thing still in the air: "PwC 지원서 답변 기다리는 중 (12/20까지)", "쿠팡 흑미밥 배송 중 (12/19 도착 예정)".
 * This is what Daisy brings up first in a new chat or a call — not a preference, but a job with an end still to come.
 * [due] is free text the model was given ("2026-12-20", "12/20", "내일 오전"); [status] is OPEN until it is done,
 * dropped or cancelled. [resolution] is what ended it, kept with the closed row for a while so "그거 어떻게 됐지"
 * has an answer.
 */
data class OpenThread(
    val id: Long,
    val text: String,
    val kind: ThreadKind = ThreadKind.OTHER,
    val due: String? = null,
    val status: ThreadStatus = ThreadStatus.OPEN,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val conversationId: Long? = null,
    val origin: String? = null,
    val resolution: String? = null,
) {
    val open: Boolean get() = status == ThreadStatus.OPEN
}

enum class ThreadStatus(val wire: String) {
    OPEN("open"),
    DONE("done"),
    DROPPED("dropped"),
    ;

    companion object {
        fun fromWire(s: String?): ThreadStatus? = entries.firstOrNull { it.wire == s?.trim()?.lowercase() }
    }
}

/** A thread the app is adding (id 0). */
data class NewThread(
    val text: String,
    val kind: ThreadKind = ThreadKind.OTHER,
    val due: String? = null,
    val conversationId: Long? = null,
    val origin: String? = null,
)

/**
 * The user's open threads, in one JSON file (`threads.json`) in the app's private storage: a handful of rows the
 * prompt, the memory screen and the call read on every start, so a file (like routines and schedules) rather than a
 * chat.db table. Writes are atomic (`.new`, synced, moved over), and an unreadable file is set aside, not lost.
 *
 * Deduplication: a thread with the same text as an open one is not added again; it is touched instead, so the same
 * delivery noticed in ten conversations stays one row.
 */
class ThreadStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val fresh = File(file.path + ".new")
    private val json = Json { ignoreUnknownKeys = true }

    private data class Data(val nextId: Long = 1, val threads: List<OpenThread> = emptyList())

    private var data: Data = load()
    private val _threads = MutableStateFlow(data.threads)

    /** Every thread (open and closed), newest first. */
    val threads: StateFlow<List<OpenThread>> = _threads.asStateFlow()

    fun all(): List<OpenThread> = synchronized(lock) { data.threads }

    /** The open threads, due soonest first (an undated one after the dated), at most [limit]. */
    fun open(limit: Int = MAX_OPEN): List<OpenThread> = synchronized(lock) {
        data.threads.filter { it.open }
            .sortedWith(compareBy({ it.due == null }, { it.createdAt }))
            .take(limit)
    }

    fun get(id: Long): OpenThread? = synchronized(lock) { data.threads.firstOrNull { it.id == id } }

    /** The open thread whose text best matches [query] (all of its words present), if any. */
    fun find(query: String): OpenThread? = synchronized(lock) {
        val words = MemoryText.terms(query)
        if (words.isEmpty()) return@synchronized null
        data.threads.filter { it.open }.firstOrNull { t ->
            val text = MemoryStore.clean(t.text)
            words.all { text.contains(it, ignoreCase = true) }
        }
    }

    /** Adds [t] (or touches the open thread with the same text); returns it as stored. */
    fun add(t: NewThread): OpenThread = synchronized(lock) {
        val now = clock()
        val text = MemoryStore.clean(t.text)
        val existing = data.threads.firstOrNull { it.open && MemoryStore.sameText(it.text, text) }
        if (existing != null) {
            val touched = existing.copy(updatedAt = now, due = existing.due ?: t.due)
            data = data.copy(threads = data.threads.map { if (it.id == existing.id) touched else it })
            write(data)
            _threads.value = data.threads
            return@synchronized touched
        }
        val made = OpenThread(
            id = data.nextId,
            text = text,
            kind = t.kind,
            due = t.due?.trim()?.takeIf { it.isNotEmpty() }?.take(40),
            status = ThreadStatus.OPEN,
            createdAt = now,
            updatedAt = now,
            conversationId = t.conversationId,
            origin = t.origin,
        )
        val kept = (data.threads + made).sortedByDescending { it.createdAt }.let { list ->
            // Only a handful of open threads are useful: the oldest is closed when the list overflows.
            val open = list.filter { it.open }
            if (open.size <= MAX_OPEN) list else {
                val drop = open.minByOrNull { it.createdAt }?.id
                list.map { if (it.id == drop) it.copy(status = ThreadStatus.DROPPED, updatedAt = now) else it }
            }
        }
        data = Data(nextId = data.nextId + 1, threads = kept)
        write(data)
        _threads.value = data.threads
        made
    }

    /** Changes a thread (nothing when it is gone). */
    fun update(id: Long, change: (OpenThread) -> OpenThread): OpenThread? = synchronized(lock) {
        val old = data.threads.firstOrNull { it.id == id } ?: return@synchronized null
        val new = change(old).copy(id = id, updatedAt = clock())
        data = data.copy(threads = data.threads.map { if (it.id == id) new else it })
        write(data)
        _threads.value = data.threads
        new
    }

    /** Closes [id] as done ([resolution]: what ended it). False when there is no such open thread. */
    fun resolve(id: Long, resolution: String? = null): OpenThread? {
        val t = get(id)?.takeIf { it.open } ?: return null
        return update(id) { it.copy(status = ThreadStatus.DONE, resolution = resolution?.take(MAX_TEXT)?.takeIf { r -> r.isNotBlank() }) }
    }

    fun drop(id: Long): Boolean = update(id) { it.copy(status = ThreadStatus.DROPPED) } != null

    /** Removes a row for good (the memory screen's delete). */
    fun delete(id: Long): Boolean = synchronized(lock) {
        if (data.threads.none { it.id == id }) return@synchronized false
        data = data.copy(threads = data.threads.filterNot { it.id == id })
        write(data)
        _threads.value = data.threads
        true
    }

    /** Closed rows older than [keepMs] are forgotten; open ones never are. */
    fun prune(nowMs: Long = clock(), keepMs: Long = KEEP_CLOSED_MS) {
        synchronized(lock) {
            val kept = data.threads.filter { it.open || nowMs - it.updatedAt <= keepMs }
            if (kept.size == data.threads.size) return
            data = data.copy(threads = kept)
            write(data)
            _threads.value = data.threads
        }
    }

    private fun write(d: Data) {
        try {
            val text = buildJsonObject {
                put("nextId", d.nextId)
                put("threads", buildJsonArray { d.threads.forEach { add(encode(it)) } })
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
            val root = json.parseToJsonElement(file.readText()) as? JsonObject
            if (root == null) Data() else {
                val list = (root["threads"] as? JsonArray).orEmpty().mapNotNull { el -> decode(el as? JsonObject ?: return@mapNotNull null) }
                Data(nextId = (root["nextId"] as? JsonPrimitive)?.longOrNull ?: (list.maxOfOrNull { it.id } ?: 0) + 1, threads = list)
            }
        }
    } catch (e: Exception) {
        try {
            Files.move(file.toPath(), File(file.parentFile, "threads.broken-${clock()}.json").toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (x: Exception) {
            // Nothing else to do: an empty list is safer than a crash at start.
        }
        Data()
    }

    private fun encode(t: OpenThread): JsonObject = buildJsonObject {
        put("id", t.id)
        put("text", t.text)
        put("kind", t.kind.wire)
        put("status", t.status.wire)
        t.due?.let { put("due", it) }
        put("createdAt", t.createdAt)
        put("updatedAt", t.updatedAt)
        t.conversationId?.let { put("conversationId", it) }
        t.origin?.let { put("origin", it) }
        t.resolution?.let { put("resolution", it) }
    }

    private fun decode(o: JsonObject): OpenThread? {
        val text = (o["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        fun num(key: String) = (o[key] as? JsonPrimitive)?.longOrNull
        return OpenThread(
            id = num("id") ?: 0,
            text = text,
            kind = ThreadKind.fromWire((o["kind"] as? JsonPrimitive)?.contentOrNull) ?: ThreadKind.OTHER,
            due = (o["due"] as? JsonPrimitive)?.contentOrNull,
            status = ThreadStatus.fromWire((o["status"] as? JsonPrimitive)?.contentOrNull) ?: ThreadStatus.OPEN,
            createdAt = num("createdAt") ?: 0,
            updatedAt = num("updatedAt") ?: 0,
            conversationId = num("conversationId"),
            origin = (o["origin"] as? JsonPrimitive)?.contentOrNull,
            resolution = (o["resolution"] as? JsonPrimitive)?.contentOrNull,
        )
    }

    companion object {
        const val FILE_NAME = "threads.json"

        /** The most open threads kept (and put in front of the model); older ones are dropped on overflow. */
        const val MAX_OPEN = 30

        const val MAX_TEXT = 200

        /** A closed thread is kept this long, so "그거 어떻게 됐지" still has its answer. */
        const val KEEP_CLOSED_MS = 30L * 24 * 60 * 60 * 1000
    }
}
