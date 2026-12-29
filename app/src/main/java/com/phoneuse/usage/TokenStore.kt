package com.phoneuse.usage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Tokens one model call spent, as the provider reported them: [input] includes the part served from the prompt
 * cache ([cached]), and [output] is what the model wrote.
 */
data class TokenRow(
    val day: LocalDate,
    val model: String,
    /** The user's request this call belonged to (a short label, see [TokenStore.label]). */
    val task: String,
    val calls: Int,
    val input: Long,
    val cached: Long,
    val output: Long,
)

/** Everything the token board shows, read from the rows in one go. */
data class TokenSummary(
    val today: List<TokenRow> = emptyList(),
    val all: List<TokenRow> = emptyList(),
) {
    val todayCalls: Int get() = today.sumOf { it.calls }
    val todayInput: Long get() = today.sumOf { it.input }
    val todayCached: Long get() = today.sumOf { it.cached }
    val todayOutput: Long get() = today.sumOf { it.output }
    val calls: Int get() = all.sumOf { it.calls }
    val input: Long get() = all.sumOf { it.input }
    val cached: Long get() = all.sumOf { it.cached }
    val output: Long get() = all.sumOf { it.output }

    /** All-time use of one model, most expensive first. */
    fun byModel(): List<TokenRow> = all.groupBy { it.model }.map { (model, rows) ->
        TokenRow(rows.first().day, model, "", rows.sumOf { it.calls }, rows.sumOf { it.input }, rows.sumOf { it.cached }, rows.sumOf { it.output })
    }.sortedByDescending { it.input + it.output }

    /** All-time use of each task label (the distinct things that were asked for), most expensive first. */
    fun byTask(limit: Int = 12): List<TokenRow> = all.filter { it.task.isNotBlank() }.groupBy { it.task }.map { (task, rows) ->
        TokenRow(rows.first().day, rows.first().model, task, rows.sumOf { it.calls }, rows.sumOf { it.input }, rows.sumOf { it.cached }, rows.sumOf { it.output })
    }.sortedByDescending { it.input + it.output }.take(limit)

    /** Input tokens that came from the prompt cache, as a share of all input. */
    val cacheShare: Double get() = if (input <= 0) 0.0 else cached.toDouble() / input
}

/**
 * Token use on the device: one row per day, model and task (`tokens.db`, a small database of its own; rows older
 * than [KEEP_DAYS] are dropped). Nothing here is sent anywhere — the numbers the provider returned are kept so the
 * user can see what a model and a task cost, and the board can be cleared at once.
 */
class TokenStore(context: Context, private val zone: () -> ZoneId = { ZoneId.systemDefault() }) {
    private val helper = Helper(context.applicationContext)
    private val writeLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _version = MutableStateFlow(0L)

    /** Bumped after every write and reset, so the board re-reads [summary]. */
    val version: StateFlow<Long> = _version.asStateFlow()

    /** Records one model call. A provider that reports nothing adds nothing (a zero call is not a cost). */
    fun record(model: String, task: String, input: Int, cached: Int, output: Int, at: Long = System.currentTimeMillis()) {
        if (input <= 0 && output <= 0) return
        val day = Instant.ofEpochMilli(at).atZone(zone()).toLocalDate().toString()
        val name = model.ifBlank { "unknown" }.take(80)
        val what = label(task)
        scope.launch {
            writeLock.withLock {
                guarded {
                    val db = helper.writableDatabase
                    db.execSQL(
                        "INSERT INTO tokens(day, model, task, n, tin, tcached, tout) VALUES(?, ?, ?, 1, ?, ?, ?) " +
                            "ON CONFLICT(day, model, task) DO UPDATE SET n = n + 1, tin = tin + excluded.tin, " +
                            "tcached = tcached + excluded.tcached, tout = tout + excluded.tout",
                        arrayOf<Any>(day, name, what, input.coerceAtLeast(0), cached.coerceIn(0, input.coerceAtLeast(0)), output.coerceAtLeast(0)),
                    )
                    prune(db, LocalDate.parse(day).minusDays(KEEP_DAYS.toLong()))
                }
                _version.value++
            }
        }
    }

    /** The Mine tab uses only today's totals. Avoid loading the entire retention window on every update. */
    suspend fun todaySummary(): TokenSummary = withContext(Dispatchers.IO) {
        TokenSummary(today = read(Instant.now().atZone(zone()).toLocalDate().toString()))
    }

    /** Today's rows and every kept row; reads off the main thread. */
    suspend fun summary(): TokenSummary = withContext(Dispatchers.IO) {
        val today = Instant.now().atZone(zone()).toLocalDate()
        val all = read(null)
        TokenSummary(today = read(today.toString()), all = all)
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        writeLock.withLock {
            guarded { helper.writableDatabase.delete("tokens", null, null) }
            _version.value++
        }
    }

    private fun read(day: String?): List<TokenRow> {
        val rows = ArrayList<TokenRow>()
        guarded {
            val cursor = if (day == null) {
                helper.readableDatabase.rawQuery("SELECT day, model, task, n, tin, tcached, tout FROM tokens ORDER BY day DESC", null)
            } else {
                helper.readableDatabase.rawQuery(
                    "SELECT day, model, task, n, tin, tcached, tout FROM tokens WHERE day = ? ORDER BY tin + tout DESC",
                    arrayOf(day),
                )
            }
            cursor.use { c ->
                while (c.moveToNext()) {
                    rows += TokenRow(
                        day = runCatching { LocalDate.parse(c.getString(0)) }.getOrDefault(LocalDate.MIN),
                        model = c.getString(1) ?: "",
                        task = c.getString(2) ?: "",
                        calls = c.getInt(3),
                        input = c.getLong(4),
                        cached = c.getLong(5),
                        output = c.getLong(6),
                    )
                }
            }
        }
        return rows
    }

    private fun prune(db: SQLiteDatabase, before: LocalDate) {
        db.delete("tokens", "day < ?", arrayOf(before.toString()))
    }

    /** A short, one-line label of what was asked, so the board can group a task without keeping the message. */
    private fun label(task: String): String = task.trim().replace(Regex("\\s+"), " ").take(48)

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // The token board is a convenience: a full or broken database must never fail the run that was working.
            Log.w("TokenStore", "token log: ${e.javaClass.simpleName}")
        }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "tokens.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE tokens(day TEXT NOT NULL, model TEXT NOT NULL, task TEXT NOT NULL, n INTEGER NOT NULL DEFAULT 0, " +
                    "tin INTEGER NOT NULL DEFAULT 0, tcached INTEGER NOT NULL DEFAULT 0, tout INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(day, model, task))",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS tokens")
            onCreate(db)
        }
    }

    private companion object {
        /** How long a day's rows are kept; the board shows the whole period and a year of labels is plenty. */
        const val KEEP_DAYS = 400L
    }
}

/** A compact number for the token board: 1,234 below ten thousand, then 12.3k, then 1.2M. */
fun tokenCount(n: Long): String = when {
    n < 10_000 -> "%,d".format(n)
    n < 1_000_000 -> "%.1fk".format(n / 1_000.0)
    else -> "%.1fM".format(n / 1_000_000.0)
}
