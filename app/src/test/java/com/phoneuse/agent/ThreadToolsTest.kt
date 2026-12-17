package com.phoneuse.agent

import com.phoneuse.memory.InMemoryMemoryStore
import com.phoneuse.memory.ThreadStore
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** track_thread and resolve_thread, the tools the model uses for jobs that end later (v0.0.74). */
class ThreadToolsTest {
    private var clock = 1_000_000L
    private val file: File = File(Files.createTempDirectory("threads-tool").toFile(), ThreadStore.FILE_NAME)
    private val threads = ThreadStore(file) { clock }

    private val context = object : ToolContext {
        override val screen: CompressedScreen? = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?) = ToolResult(head, null, null, null)
    }

    private fun module(store: ThreadStore? = threads) =
        MemoryModule(MemoryAccess(InMemoryMemoryStore(), null, threads = store))

    private fun call(name: String, vararg pairs: Pair<String, String>) = runBlocking {
        val args = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }
        module().run(name, args as JsonObject, context)
    }

    @Test fun trackingAJobPutsItInTheOpenList() {
        val out = call("track_thread", "text" to "PwC 지원서 답변 기다리는 중", "kind" to "reply", "due" to "2026-12-20")
        assertTrue(out.output, out.output.startsWith("OK"))
        val t = threads.open().single()
        assertEquals("PwC 지원서 답변 기다리는 중", t.text)
        assertEquals("2026-12-20", t.due)
        assertTrue(out.output.contains("[${t.id}]"))
    }

    @Test fun theSameJobTwiceIsStillOne() {
        call("track_thread", "text" to "쿠팡 흑미밥 배송 중", "kind" to "delivery")
        clock += 100
        call("track_thread", "text" to "쿠팡 흑미밥 배송 중", "kind" to "delivery", "due" to "12/19")
        assertEquals(1, threads.all().size)
        assertEquals("12/19", threads.open().single().due)
    }

    @Test fun resolvingByNumberClosesIt() {
        call("track_thread", "text" to "스터디룸 예약 완료", "kind" to "booking")
        val id = threads.open().single().id
        val out = call("resolve_thread", "id" to id.toString(), "result" to "다녀옴")
        assertTrue(out.output, out.output.startsWith("OK"))
        assertTrue(threads.open().isEmpty())
        assertEquals("다녀옴", threads.all().single().resolution)
    }

    @Test fun resolvingByWordsFindsTheRow() {
        call("track_thread", "text" to "회계감사 과제 제출", "kind" to "deadline")
        val out = call("resolve_thread", "query" to "회계감사 과제")
        assertTrue(out.output, out.output.startsWith("OK"))
        assertTrue(threads.open().isEmpty())
    }

    @Test fun anUnknownNumberIsAnError() {
        val out = call("resolve_thread", "id" to "77")
        assertTrue(out.output, out.output.startsWith("ERROR"))
    }

    @Test fun withoutAThreadStoreTheToolsAreLeftOut() {
        val m = module(store = null)
        assertFalse(m.offered.contains("track_thread"))
        assertFalse(m.offered.contains("resolve_thread"))
        // remember is still there: the fact tool did not change.
        assertTrue(m.offered.contains("remember"))
    }

    @Test fun theThreadComesBackIntoThePromptBlock() {
        call("track_thread", "text" to "PwC 답변 기다리는 중", "kind" to "reply", "due" to "12/20")
        val note = AgentPrompt.threadNote(threads.open(), memoryOn = true)!!
        assertTrue(note, note.contains("PwC 답변 기다리는 중"))
        assertTrue(note, note.contains("12/20"))
        // Memory off keeps the block out, like the memories.
        assertNull(AgentPrompt.threadNote(threads.open(), memoryOn = false))
    }
}
