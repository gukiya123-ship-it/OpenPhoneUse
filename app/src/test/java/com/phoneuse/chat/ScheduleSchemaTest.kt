package com.phoneuse.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v10: scheduled tasks and task memories, on plain SQLite as the phone's SQLiteDatabase runs it. */
class ScheduleSchemaTest {
    private val v2 = listOf(
        "CREATE TABLE conversations (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, updated_at INTEGER NOT NULL)",
        "CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id INTEGER NOT NULL, role TEXT NOT NULL, " +
            "text TEXT NOT NULL, steps_json TEXT NOT NULL, created_at INTEGER NOT NULL, cards_json TEXT)",
        "CREATE INDEX idx_messages_conversation ON messages(conversation_id)",
    )

    private fun db(): Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    private fun Connection.exec(vararg sql: String) = createStatement().use { s -> sql.forEach { s.execute(it) } }

    private fun Connection.long(sql: String): Long =
        createStatement().use { s -> s.executeQuery(sql).use { r -> r.next(); r.getLong(1) } }

    private fun Connection.string(sql: String): String? =
        createStatement().use { s -> s.executeQuery(sql).use { r -> if (r.next()) r.getString(1) else null } }

    @Test
    fun upgradeKeepsEverythingAndAddsTheTwoTables() {
        db().use { c ->
            c.exec(*v2.toTypedArray())
            c.exec(*ChatDbSchema.migrations(2, 9).toTypedArray())
            c.exec(
                "INSERT INTO conversations (id, title, updated_at) VALUES (1, '쿠팡', 10)",
                "INSERT INTO messages (conversation_id, role, text, steps_json, created_at) VALUES (1, 'USER', '장바구니에 담아줘', '[]', 11)",
                "INSERT INTO app_routes (task, actions, slots, outline, created_at) VALUES ('담기', '[]', 0, '검색', 12)",
            )
            val sql = ChatDbSchema.migrations(9, 10)
            // Additive only: no table rebuild, no data loss.
            for (s in sql) {
                val u = s.uppercase()
                assertTrue(s, "DROP" !in u && "ALTER" !in u && "DELETE" !in u)
            }
            c.exec(*sql.toTypedArray())

            assertEquals(1L, c.long("SELECT COUNT(*) FROM messages"))
            assertEquals(1L, c.long("SELECT COUNT(*) FROM app_routes"))
            // The new tables are there and take a default for everything the screen does not set.
            c.exec(
                "INSERT INTO scheduled_tasks (title, prompt, hour, minute, repeat_type, created_at) " +
                    "VALUES ('아침 브리핑', '오늘 일정 알려줘', 7, 30, 'DAILY', 100)",
            )
            assertEquals(1L, c.long("SELECT enabled FROM scheduled_tasks WHERE id = 1"))
            assertEquals(0L, c.long("SELECT days_of_week FROM scheduled_tasks WHERE id = 1"))
            assertEquals(0L, c.long("SELECT unlock_before_run FROM scheduled_tasks WHERE id = 1"))
            assertEquals(null, c.string("SELECT last_run_status FROM scheduled_tasks WHERE id = 1"))
            c.exec(
                "INSERT INTO agent_memories (scope, package, content, source, created_at, updated_at) " +
                    "VALUES ('APP', 'com.coupang.mobile', '검색 → 담기', 'LEARNED', 5, 5)",
            )
            assertEquals(0L, c.long("SELECT hit_count FROM agent_memories WHERE id = 1"))
            assertEquals("LEARNED", c.string("SELECT source FROM agent_memories WHERE id = 1"))
            assertEquals("APP", c.string("SELECT scope FROM agent_memories WHERE id = 1"))
        }
    }

    @Test
    fun freshInstallHasTheSameTables() {
        db().use { c ->
            c.exec(*ChatDbSchema.create.toTypedArray())
            assertEquals(0L, c.long("SELECT COUNT(*) FROM scheduled_tasks"))
            assertEquals(0L, c.long("SELECT COUNT(*) FROM agent_memories"))
            val names = c.createStatement().use { s ->
                s.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").use { r ->
                    buildList { while (r.next()) add(r.getString(1)) }
                }
            }
            assertTrue("scheduled_tasks" in names)
            assertTrue("agent_memories" in names)
        }
    }
}
