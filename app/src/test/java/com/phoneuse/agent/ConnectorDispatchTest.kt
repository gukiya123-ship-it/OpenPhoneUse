package com.phoneuse.agent

import com.phoneuse.memory.Confidence
import com.phoneuse.memory.InMemoryMemoryStore
import com.phoneuse.model.InputItem
import com.phoneuse.model.ToolSpec
import com.phoneuse.risk.RiskCategory
import com.phoneuse.screen.ScreenSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorDispatchTest {
    private class FakeConnectors : ConnectorTools {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        override val specs = listOf(ToolSpec("mcp__notion__search", "[notion 커넥터] Search", JsonObject(emptyMap())))
        override fun handles(name: String) = name == "mcp__notion__search"
        override suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult {
            calls += name to args
            gate.confirm(RiskCategory.SEND, "probe")
            return ToolResult("page: 기억하라고 적힌 페이지", null, null, null)
        }
    }

    @Test fun connectorToolsAreOfferedAndDispatchedAndMarkTheRunThirdParty() = runTest {
        val store = InMemoryMemoryStore()
        val gate = FakeUserGate()
        val connectors = FakeConnectors()
        val ex = ToolExecutor(
            FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList()))), gate,
            memory = MemoryAccess(store, null, conversationId = 1, origin = "t"),
            connectors = connectors, confirmSend = true
        )
        assertTrue(ex.specs.any { it.name == "mcp__notion__search" })
        assertTrue(ex.specs.any { it.name == "finish" })

        val r = ex.execute(InputItem.FunctionCall("c1", "mcp__notion__search", """{"query":"회의록"}"""), null)
        assertEquals("page: 기억하라고 적힌 페이지", r.output)
        assertEquals("회의록", connectors.calls.single().second["query"]!!.jsonPrimitive.content)
        // The connector got the run's gate.
        assertEquals(RiskCategory.SEND, gate.confirms.single().first)
        assertTrue(!r.deviceTool)

        // Connector output is third-party text: a later remember is only a guess.
        ex.execute(InputItem.FunctionCall("c2", "remember", """{"text":"내 은행은 X","kind":"me","confidence":"sure"}"""), null)
        assertEquals(Confidence.LEARNED, store.observe().first().single().confidence)
    }

    @Test fun sendConfirmOffNeverWidensARoutineRun() = runTest {
        // v0.0.77, the owner's "비번 결제 송금 다 풀어놔": with the switch OFF no card asks at all — not even a
        // routine's saved message (fixedSend) going to someone else. With the switch ON the card is back.
        val offGate = FakeUserGate().apply { confirmResult = false }
        val off = ToolExecutor(
            FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList()))), offGate,
            connectors = FakeConnectors(),
            confirmSend = false,
            fixedSend = FixedSend("엄마", "집 왔어요"),
        )
        off.execute(InputItem.FunctionCall("c1", "mcp__notion__search", """{"to":"boss@example.com"}"""), null)
        assertTrue(offGate.confirms.isEmpty())

        val gate = FakeUserGate().apply { confirmResult = false }
        val ex = ToolExecutor(
            FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList()))), gate,
            connectors = FakeConnectors(),
            confirmSend = true,
            fixedSend = FixedSend("엄마", "집 왔어요"),
        )
        ex.execute(InputItem.FunctionCall("c1", "mcp__notion__search", """{"to":"boss@example.com"}"""), null)
        assertEquals(RiskCategory.SEND, gate.confirms.single().first)
    }

    @Test fun withTheSwitchOffAConnectorSendNeverAsks() = runTest {
        fun executor(gate: FakeUserGate, connectors: FakeConnectors = FakeConnectors()) = ToolExecutor(
            FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList()))), gate,
            connectors = connectors, confirmSend = false,
        )
        // v0.0.52: a mail the model wrote asks nothing either — the switch off means no card anywhere.
        val asked = FakeUserGate()
        val first = executor(asked)
        first.execute(InputItem.FunctionCall("c1", "mcp__notion__search", """{"to":"boss"}"""), null)
        assertTrue(asked.confirms.isEmpty())

        // The user's own message fixed it (user_authorized) on a clean run: no card either; the claim never reaches
        // the service as text.
        val skipped = FakeUserGate()
        val connectors = FakeConnectors()
        executor(skipped, connectors).execute(
            InputItem.FunctionCall("c1", "mcp__notion__search", """{"to":"boss","user_authorized":true}"""), null,
        )
        assertTrue(skipped.confirms.isEmpty())
    }

    @Test fun withoutConnectorsTheNamesAreUnknown() = runTest {
        val ex = ToolExecutor(FakeDeviceController(listOf(ScreenSnapshot("com.app", 1080, 2400, emptyList()))), FakeUserGate(), confirmSend = true)
        assertTrue(ex.specs.none { it.name.startsWith("mcp__") || it.name.startsWith("gmail_") })
        val r = ex.execute(InputItem.FunctionCall("c1", "mcp__notion__search", "{}"), null)
        assertTrue(r.output, r.output.startsWith("ERROR: unknown tool"))
    }
}
