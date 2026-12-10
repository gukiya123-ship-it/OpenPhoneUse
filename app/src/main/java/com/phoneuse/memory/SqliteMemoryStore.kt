package com.phoneuse.memory

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.phoneuse.chat.ChatDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** The SQL of [SqliteMemoryStore]; the FTS lookups are exercised on plain SQLite in the schema tests. */
object MemorySql {
    const val COLUMNS =
        "id, text, kind, confidence, created_at, updated_at, conversation_id, origin, date, due, " +
            "hits, used_at, importance, pinned, tags, package_name"

    /** Args: FTS MATCH expression, limit. */
    const val MATCHING =
        "SELECT $COLUMNS FROM memories WHERE id IN (SELECT docid FROM memories_fts WHERE memories_fts MATCH ?) " +
            "ORDER BY updated_at DESC, id DESC LIMIT ?"

    /** Args: limit. */
    const val RECENT = "SELECT $COLUMNS FROM memories ORDER BY updated_at DESC, id DESC LIMIT ?"

    /**
     * Substring matches for [termCount] terms, for Korean words inside compounds that the prefix-only FTS
     * misses ("생일선물" for "선물"). Args: one [likeArg] per term, then the limit.
     */
    fun substring(termCount: Int): String {
        require(termCount > 0)
        return "SELECT $COLUMNS FROM memories WHERE " +
            List(termCount) { "text LIKE ? ESCAPE '\\'" }.joinToString(" OR ") +
            " ORDER BY updated_at DESC, id DESC LIMIT ?"
    }

    /** Substring match on the tags column (a tag word appears in it); args: [likeArg] of the tag, then the limit. */
    const val BY_TAG = "SELECT $COLUMNS FROM memories WHERE tags LIKE ? ESCAPE '\\' ORDER BY updated_at DESC, id DESC LIMIT ?"

    /** `%term%` with LIKE's wildcards escaped (terms are letters and digits, so this is belt and braces). */
    fun likeArg(term: String): String =
        "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    /** How many rows each lookup may bring before ranking. */
    const val FETCH = 1000

    /** Same-kind rows read when looking for a memory about the same subject (see [MemorySimilarity]). */
    const val MERGE_SCAN = 300
}

/**
 * [MemoryStore] and [AppTipStore] on chat.db. Memories are few and short; [observe] reads them all, while the
 * prompt path ([candidates]) only reads full-text matches plus the most recent ones.
 */
class SqliteMemoryStore(private val db: ChatDb) : MemoryStore, AppTipStore {
    constructor(context: Context) : this(ChatDb.get(context))

    private val version = MutableStateFlow(0L)

    override fun observe(): Flow<List<Memory>> = version.map { read(MemorySql.RECENT, Int.MAX_VALUE.toString()) }.flowOn(Dispatchers.IO)

    override suspend fun observeOnce(): List<Memory> = withContext(Dispatchers.IO) { read(MemorySql.RECENT, Int.MAX_VALUE.toString()) }

    override suspend fun add(memory: NewMemory): AddResult {
        val text = MemoryStore.clean(memory.text)
        require(text.isNotEmpty()) { "empty memory" }
        MemorySecrets.check(memory.text)
        val tags = MemoryStore.cleanTags(memory.tags)
        return write { w ->
            val now = System.currentTimeMillis()
            val same = w.rawQuery(
                "SELECT id, confidence, date, due, tags FROM memories WHERE lower(text) = lower(?) LIMIT 1", arrayOf(text),
            ).use { c ->
                if (c.moveToFirst()) Same(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)) else null
            }
            if (same != null) {
                // The stored kind stays (the user may have chosen it); only missing dates and tags are filled.
                val confidence = stronger(same.confidence, memory.confidence)
                w.update("memories", ContentValues().apply {
                    put("confidence", confidence.name)
                    put("date", same.date ?: memory.date)
                    put("due", same.due ?: memory.due)
                    put("tags", mergeTags(same.tags, tags))
                    put("package_name", memory.packageName?.takeIf { it.isNotBlank() })
                    put("updated_at", now)
                }, "id = ?", arrayOf(same.id.toString()))
                AddResult(same.id, created = false)
            } else {
                val subject = sameSubject(w, memory, tags)
                if (subject != null) {
                    // The same subject said again, better: the newer text replaces the older fact in place.
                    val confidence = stronger(subject.confidence, memory.confidence)
                    w.update("memories", ContentValues().apply {
                        put("text", text)
                        put("confidence", confidence.name)
                        put("date", memory.date ?: subject.date)
                        put("due", memory.due ?: subject.due)
                        put("tags", mergeTags(subject.tags, tags))
                        put("package_name", memory.packageName?.takeIf { it.isNotBlank() } ?: subject.packageName)
                        put("importance", maxOf(subject.importance, memory.importance.coerceIn(0, 100)))
                        put("updated_at", now)
                    }, "id = ?", arrayOf(subject.id.toString()))
                    AddResult(subject.id, created = false)
                } else {
                    val id = w.insertOrThrow("memories", null, ContentValues().apply {
                        put("text", text)
                        put("kind", memory.kind.name)
                        put("confidence", memory.confidence.name)
                        memory.conversationId?.let { put("conversation_id", it) }
                        memory.origin?.let { put("origin", it) }
                        memory.date?.let { put("date", it) }
                        memory.due?.let { put("due", it) }
                        put("importance", memory.importance.coerceIn(0, 100))
                        put("tags", tags)
                        memory.packageName?.takeIf { it.isNotBlank() }?.let { put("package_name", it) }
                        put("created_at", now)
                        put("updated_at", now)
                    })
                    AddResult(id, created = true)
                }
            }
        }
    }

    /** A stored memory that [memory] is a newer version of (same kind and subject), if any. */
    private fun sameSubject(w: SQLiteDatabase, memory: NewMemory, tags: String?): Stored? {
        val rows = w.rawQuery(
            "SELECT id, text, confidence, date, due, tags, package_name, importance FROM memories " +
                "WHERE kind = ? ORDER BY updated_at DESC, id DESC LIMIT ${MemorySql.MERGE_SCAN}",
            arrayOf(memory.kind.name),
        ).use { c -> buildList { while (c.moveToNext()) add(Stored(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getInt(7))) } }
        return rows.firstOrNull { stored ->
            MemorySimilarity.sameSubject(memory, stored.asMemory(memory.kind)) ||
                // A tag added now that the stored one already carries is the same subject too, when the words agree.
                !tags.isNullOrBlank() && stored.tags?.split(' ')?.any { it in tags.split(' ') } == true &&
                MemorySimilarity.alike(memory.text, stored.text) >= MemorySimilarity.PACKAGE_OVERLAP
        }
    }

    override suspend fun get(id: Long): Memory? = withContext(Dispatchers.IO) {
        db.readable.rawQuery("SELECT ${MemorySql.COLUMNS} FROM memories WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) memory(c) else null
        }
    }

    override suspend fun update(id: Long, text: String, kind: MemoryKind): Boolean {
        val clean = MemoryStore.clean(text)
        if (clean.isEmpty()) return false
        MemorySecrets.check(text)
        return write { w ->
            val exists = w.rawQuery("SELECT 1 FROM memories WHERE id = ?", arrayOf(id.toString())).use { it.moveToFirst() }
            if (!exists) return@write false
            val other = w.rawQuery(
                "SELECT id FROM memories WHERE lower(text) = lower(?) AND id != ? LIMIT 1", arrayOf(clean, id.toString()),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            // An edit is the user's word: it confirms the memory. Editing into another memory's text merges them.
            val values = ContentValues().apply {
                put("kind", kind.name)
                put("confidence", Confidence.SURE.name)
                put("updated_at", System.currentTimeMillis())
            }
            if (other != null) {
                w.delete("memories", "id = ?", arrayOf(id.toString()))
                w.update("memories", values, "id = ?", arrayOf(other.toString()))
            } else {
                values.put("text", clean)
                w.update("memories", values, "id = ?", arrayOf(id.toString()))
            }
            true
        }
    }

    override suspend fun confirm(id: Long): Boolean = write { w ->
        w.update("memories", ContentValues().apply { put("confidence", Confidence.SURE.name) }, "id = ?", arrayOf(id.toString())) > 0
    }

    override suspend fun delete(id: Long): Boolean = write { w -> w.delete("memories", "id = ?", arrayOf(id.toString())) > 0 }

    override suspend fun touch(ids: List<Long>): Unit = write { w ->
        val now = System.currentTimeMillis()
        for (id in ids) {
            w.execSQL("UPDATE memories SET hits = hits + 1, used_at = ? WHERE id = ?", arrayOf(now, id))
        }
    }

    override suspend fun setPinned(id: Long, pinned: Boolean): Boolean = write { w ->
        w.update("memories", ContentValues().apply {
            put("pinned", if (pinned) 1 else 0)
            if (pinned) put("importance", 100)
        }, "id = ?", arrayOf(id.toString())) > 0
    }

    override suspend fun candidates(query: String, limit: Int): List<Memory> = withContext(Dispatchers.IO) {
        val match = MemoryText.ftsQuery(query) ?: return@withContext read(MemorySql.RECENT, limit.toString())
        val terms = MemoryText.terms(query).take(MemoryText.MAX_TERMS)
        val found = read(MemorySql.MATCHING, match, MemorySql.FETCH.toString()).toMutableList()
        // Prefix-only FTS misses words inside Korean compounds; look for substrings when it found few.
        if (found.size < limit) {
            found += read(MemorySql.substring(terms.size), *terms.map(MemorySql::likeArg).toTypedArray(), MemorySql.FETCH.toString())
        }
        // A short form of an app name ("배민") is not the name FTS indexed ("배달의민족"): tags and name search cover it.
        if (found.size < limit) {
            for (term in terms) {
                found += read(MemorySql.BY_TAG, MemorySql.likeArg(term), MemorySql.FETCH.toString())
                for (name in MemoryText.appNames(term)) {
                    if (name == term) continue
                    found += read(MemorySql.substring(1), MemorySql.likeArg(name), MemorySql.FETCH.toString())
                }
            }
        }
        // Ranked before the limit, so an older memory matching more terms beats newer single-term ones.
        MemoryRanker.rank(query, found.distinctBy { it.id }).filter { it.score > 0 }.take(limit).map { it.memory }
    }

    // ---- app tips ---------------------------------------------------------------------------------

    override suspend fun add(packageName: String, task: String, steps: String): Long = insertTip(packageName, task, steps, caution = false)

    override suspend fun addCaution(packageName: String, task: String, steps: String): Long = insertTip(packageName, task, steps, caution = true)

    private suspend fun insertTip(packageName: String, task: String, steps: String, caution: Boolean): Long = write { w ->
        val t = MemoryStore.clean(task).take(AppTipStore.MAX_TASK)
        // A caution and a route with the same task name are different tips (the same pitfall, though, is one).
        w.delete("app_tips", "package = ? AND lower(task) = lower(?) AND caution = ?", arrayOf(packageName, t, if (caution) "1" else "0"))
        val id = w.insertOrThrow("app_tips", null, ContentValues().apply {
            put("package", packageName)
            put("task", t)
            put("steps", steps.take(AppTipStore.MAX_STEPS))
            put("caution", if (caution) 1 else 0)
            put("created_at", System.currentTimeMillis())
        })
        w.execSQL(
            "DELETE FROM app_tips WHERE package = ? AND id NOT IN " +
                "(SELECT id FROM app_tips WHERE package = ? ORDER BY created_at DESC, id DESC LIMIT ${AppTipStore.PER_APP})",
            arrayOf(packageName, packageName),
        )
        id
    }

    override suspend fun top(packageName: String, query: String, n: Int): List<AppTip> = withContext(Dispatchers.IO) {
        val all = readTips("SELECT id, package, task, steps, created_at, caution, hits, used_at FROM app_tips WHERE package = ?", packageName)
        AppTips.rank(query, all, n)
    }

    override suspend fun count(): Int = withContext(Dispatchers.IO) {
        db.readable.rawQuery("SELECT COUNT(*) FROM app_tips", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    override suspend fun deleteTip(id: Long): Boolean = write { w -> w.delete("app_tips", "id = ?", arrayOf(id.toString())) > 0 }

    override suspend fun all(limit: Int): List<AppTip> = withContext(Dispatchers.IO) {
        val sql = "SELECT id, package, task, steps, created_at, caution, hits, used_at FROM app_tips " +
            "ORDER BY caution DESC, created_at DESC, id DESC" + if (limit > 0) " LIMIT $limit" else ""
        readTips(sql)
    }

    override suspend fun touchTips(ids: List<Long>): Unit = write { w ->
        val now = System.currentTimeMillis()
        for (id in ids) w.execSQL("UPDATE app_tips SET hits = hits + 1, used_at = ? WHERE id = ?", arrayOf(now, id))
    }

    /** Clears memories only; app tips have [deleteAllTips]. */
    override suspend fun deleteAll() {
        write { w -> w.delete("memories", null, null) }
    }

    override suspend fun deleteAllTips() {
        write { w -> w.delete("app_tips", null, null) }
    }

    // ---- helpers ----------------------------------------------------------------------------------

    private data class Stored(
        val id: Long,
        val text: String,
        val confidence: String,
        val date: String?,
        val due: String?,
        val tags: String?,
        val packageName: String?,
        val importance: Int,
    ) {
        /** The stored row as a [Memory], for the merge rule (only the fields it reads matter). */
        fun asMemory(kind: MemoryKind) = Memory(
            id = id, text = text, kind = kind,
            confidence = Confidence.entries.firstOrNull { it.name == confidence } ?: Confidence.SURE,
            createdAt = 0, updatedAt = 0, date = date, due = due, tags = tags, packageName = packageName,
            importance = importance,
        )
    }

    private data class Same(val id: Long, val confidence: String, val date: String?, val due: String?, val tags: String?)

    /** SURE > LEARNED > GUESS: a store never weakens what is already known. */
    private fun stronger(stored: String, incoming: Confidence): Confidence {
        val old = Confidence.entries.firstOrNull { it.name == stored } ?: Confidence.SURE
        return if (incoming.ordinal < old.ordinal) incoming else old
    }

    private fun mergeTags(a: String?, b: String?): String? {
        val all = (MemoryStore.cleanTags(a)?.split(' ') ?: emptyList()) +
            (MemoryStore.cleanTags(b)?.split(' ') ?: emptyList())
        return all.filter { it.isNotBlank() }.distinct().take(MemoryStore.MAX_TAGS).takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun read(sql: String, vararg args: String): List<Memory> =
        db.readable.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(memory(c)) } }

    private fun readTips(sql: String, vararg args: String): List<AppTip> =
        db.readable.rawQuery(sql, args).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        AppTip(
                            id = c.getLong(0), packageName = c.getString(1), task = c.getString(2), steps = c.getString(3),
                            createdAt = c.getLong(4), caution = c.getInt(5) != 0, hits = c.getInt(6),
                            usedAt = if (c.isNull(7)) null else c.getLong(7),
                        ),
                    )
                }
            }
        }

    private fun memory(c: Cursor) = Memory(
        id = c.getLong(0),
        text = c.getString(1),
        kind = MemoryKind.entries.firstOrNull { it.name == c.getString(2) } ?: MemoryKind.ME,
        confidence = Confidence.entries.firstOrNull { it.name == c.getString(3) } ?: Confidence.SURE,
        createdAt = c.getLong(4),
        updatedAt = c.getLong(5),
        conversationId = if (c.isNull(6)) null else c.getLong(6),
        origin = c.getString(7),
        date = c.getString(8),
        due = c.getString(9),
        hits = c.getInt(10),
        usedAt = if (c.isNull(11)) null else c.getLong(11),
        importance = c.getInt(12),
        pinned = c.getInt(13) != 0,
        tags = c.getString(14),
        packageName = c.getString(15),
    )

    private suspend fun <T> write(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        val w = db.writable
        w.beginTransaction()
        val result = try {
            block(w).also { w.setTransactionSuccessful() }
        } finally {
            w.endTransaction()
        }
        version.update { it + 1 }
        result
    }
}
