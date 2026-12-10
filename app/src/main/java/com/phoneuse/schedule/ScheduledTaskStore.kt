package com.phoneuse.schedule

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
import java.time.LocalDate

/** The SQL of [SqliteScheduledTaskStore]; exercised on plain SQLite in the schema test. */
object ScheduledTaskSql {
    const val COLUMNS = "id, title, prompt, hour, minute, repeat_type, days_of_week, date, enabled, " +
        "unlock_before_run, last_run_at, last_run_status, conversation_id, created_at"

    const val ALL = "SELECT $COLUMNS FROM scheduled_tasks ORDER BY enabled DESC, hour, minute, id"
}

/** What the app runs by itself: stored in chat.db, read as a flow by the schedule screen. */
interface ScheduledTaskStore {
    fun observe(): Flow<List<ScheduledTask>>

    suspend fun all(): List<ScheduledTask>
    suspend fun get(id: Long): ScheduledTask?

    /** Stores a new task; returns its id. */
    suspend fun add(task: ScheduledTask): Long

    /** Saves the editable fields of [task]; false when it is gone. */
    suspend fun update(task: ScheduledTask): Boolean
    suspend fun setEnabled(id: Long, enabled: Boolean): Boolean

    /** Records a firing: when, and a short line on how it went. */
    suspend fun markRun(id: Long, at: Long, status: String)

    suspend fun setConversation(id: Long, conversationId: Long)
    suspend fun delete(id: Long): Boolean
    suspend fun deleteAll()

    companion object {
        const val MAX_TASKS = 60
        const val MAX_TITLE = 60
        const val MAX_PROMPT = 2_000
    }
}

/**
 * [ScheduledTaskStore] on chat.db. The alarm set for a task is not stored: [ScheduleTime] derives it from the task
 * and the clock, so a reboot or a time-zone change only has to re-read the rows.
 */
class SqliteScheduledTaskStore(private val db: ChatDb) : ScheduledTaskStore {
    constructor(context: Context) : this(ChatDb.get(context))

    private val version = MutableStateFlow(0L)

    override fun observe(): Flow<List<ScheduledTask>> =
        version.map { read() }.flowOn(Dispatchers.IO)

    override suspend fun all(): List<ScheduledTask> = withContext(Dispatchers.IO) { read() }

    override suspend fun get(id: Long): ScheduledTask? = withContext(Dispatchers.IO) {
        db.readable.rawQuery("SELECT ${ScheduledTaskSql.COLUMNS} FROM scheduled_tasks WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) task(c) else null
        }
    }

    override suspend fun add(task: ScheduledTask): Long = write { w ->
        val id = w.insertOrThrow("scheduled_tasks", null, editable(task).apply {
            put("created_at", if (task.createdAt != 0L) task.createdAt else System.currentTimeMillis())
            put("last_run_at", task.lastRunAt)
            put("last_run_status", task.lastRunStatus)
            task.conversationId?.let { put("conversation_id", it) }
        })
        // The oldest are dropped once the list is longer than the screen can use.
        w.execSQL(
            "DELETE FROM scheduled_tasks WHERE id NOT IN " +
                "(SELECT id FROM scheduled_tasks ORDER BY created_at DESC, id DESC LIMIT ${ScheduledTaskStore.MAX_TASKS})",
        )
        id
    }

    override suspend fun update(task: ScheduledTask): Boolean = write { w ->
        w.update("scheduled_tasks", editable(task), "id = ?", arrayOf(task.id.toString())) > 0
    }

    override suspend fun setEnabled(id: Long, enabled: Boolean): Boolean = write { w ->
        w.update("scheduled_tasks", ContentValues().apply { put("enabled", if (enabled) 1 else 0) }, "id = ?", arrayOf(id.toString())) > 0
    }

    override suspend fun markRun(id: Long, at: Long, status: String) {
        write { w ->
            w.update(
                "scheduled_tasks",
                ContentValues().apply {
                    put("last_run_at", at)
                    put("last_run_status", status.take(120))
                },
                "id = ?",
                arrayOf(id.toString()),
            )
        }
    }

    override suspend fun setConversation(id: Long, conversationId: Long) {
        write { w ->
            w.update("scheduled_tasks", ContentValues().apply { put("conversation_id", conversationId) }, "id = ?", arrayOf(id.toString()))
        }
    }

    override suspend fun delete(id: Long): Boolean = write { w ->
        w.delete("scheduled_tasks", "id = ?", arrayOf(id.toString())) > 0
    }

    override suspend fun deleteAll() {
        write { w -> w.delete("scheduled_tasks", null, null) }
    }

    private fun editable(task: ScheduledTask) = ContentValues().apply {
        put("title", task.title.replace(Regex("\\s+"), " ").trim().take(ScheduledTaskStore.MAX_TITLE))
        put("prompt", task.prompt.trim().take(ScheduledTaskStore.MAX_PROMPT))
        put("hour", task.hour.coerceIn(0, 23))
        put("minute", task.minute.coerceIn(0, 59))
        put("repeat_type", task.repeat.name)
        put("days_of_week", task.daysOfWeek and 0x7f)
        put("date", task.date?.toString())
        put("enabled", if (task.enabled) 1 else 0)
        put("unlock_before_run", if (task.unlockBeforeRun) 1 else 0)
    }

    private fun read(): List<ScheduledTask> =
        db.readable.rawQuery(ScheduledTaskSql.ALL, null).use { c -> buildList { while (c.moveToNext()) add(task(c)) } }

    private fun task(c: Cursor) = ScheduledTask(
        id = c.getLong(0),
        title = c.getString(1),
        prompt = c.getString(2),
        hour = c.getInt(3),
        minute = c.getInt(4),
        repeat = RepeatType.fromWire(c.getString(5)),
        daysOfWeek = c.getInt(6),
        date = c.getString(7)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        enabled = c.getInt(8) != 0,
        unlockBeforeRun = c.getInt(9) != 0,
        lastRunAt = if (c.isNull(10)) null else c.getLong(10),
        lastRunStatus = c.getString(11),
        conversationId = if (c.isNull(12)) null else c.getLong(12),
        createdAt = c.getLong(13),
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
