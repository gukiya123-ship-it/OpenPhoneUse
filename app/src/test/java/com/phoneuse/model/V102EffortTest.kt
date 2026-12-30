package com.phoneuse.model

import com.phoneuse.agent.StepEffort
import com.phoneuse.app.AuthMode
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.ReasoningEffort
import com.anthropic.core.jsonMapper
import com.phoneuse.agent.EffortPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v0.1.02 — "어디서든 추론선택가능하게해" + "본 모델 성능 최대한 뽑기":
 * - no provider or model hides or locks a reasoning level (effortCap is null everywhere, the chosen level is sent as
 *   it is, no host whitelist lowers it);
 * - a server that refuses a level (400) steps it down by itself (max→xhigh→…);
 * - a generous output-token budget is sent with each request, switching to max_completion_tokens or halving when a
 *   server refuses the field or the amount; parallel_tool_calls is on and dropped on a 400.
 */
class V102EffortTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun endpoint() = ChatCompletionsClient.Endpoint(server.url("/v1/").toString(), "check the key")
    private fun client(model: String, effort: String = "max") =
        ChatCompletionsClient(endpoint(), "test-key", ModelOptions(model, fast = false, effort = effort), http)

    private val tool = ToolSpec("tap", "Tap a node", buildJsonObject { put("type", "object") })

    private fun sse() = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    private fun bodyOf(req: okhttp3.mockwebserver.RecordedRequest) =
        Json.parseToJsonElement(req.body.readUtf8()).jsonObject

    private fun textOf(body: kotlinx.serialization.json.JsonObject, key: String) =
        body[key]?.jsonPrimitive?.content

    // ---- every provider and model offers every level ------------------------------------------

    @Test
    fun noProviderOrModelCapsTheReasoningLevel() {
        for (mode in AuthMode.entries) {
            assertNull("$mode must have no effort cap", ModelProviders.effortCap(mode))
        }
        // Every step the settings offer (끄기/낮음/보통/높음/매우높음/최대) survives the clamp for every provider.
        for (mode in AuthMode.entries) {
            val cap = ModelProviders.effortCap(mode)
            for (level in ReasoningEffort.entries) {
                val wanted = StepEffort.normalize(level.wire)
                assertEquals("$mode $level", wanted, StepEffort.clamp(wanted, cap))
            }
        }
    }

    @Test
    fun theOutputBudgetGrowsWithTheReasoningLevel() {
        assertEquals(8_192, ChatCompletionsClient.outputBudget("none"))
        assertEquals(12_288, ChatCompletionsClient.outputBudget("low"))
        assertEquals(16_384, ChatCompletionsClient.outputBudget("medium"))
        assertEquals(24_576, ChatCompletionsClient.outputBudget("high"))
        assertEquals(32_768, ChatCompletionsClient.outputBudget("xhigh"))
        assertEquals(32_768, ChatCompletionsClient.outputBudget("max"))
        // The ladder the client steps down: max → xhigh → high → medium → low → dropped.
        assertEquals("xhigh", EffortPolicy.down("max"))
        assertEquals("high", EffortPolicy.down("xhigh"))
        assertNull(EffortPolicy.down("low"))
    }

    // ---- the chosen level is sent as is --------------------------------------------------------

    @Test
    fun aChosenMaxIsSentAsMaxWithAGenerousOutputBudgetAndParallelCalls() = runBlocking {
        server.enqueue(sse())
        client("m-effort-raw", "max").next("i", listOf(InputItem.UserText("go")), listOf(tool)) {}
        val body = bodyOf(server.takeRequest())
        assertEquals("max", textOf(body, "reasoning_effort"))
        assertEquals("32768", textOf(body, "max_tokens"))
        assertEquals("true", textOf(body, "parallel_tool_calls"))
        assertNull(body["max_completion_tokens"])
    }

    @Test
    fun anOpenCheapModelAlsoGetsTheChosenLevelAndBudget() = runBlocking {
        // An arbitrary OpenCheap model id (753-model catalog): no whitelist maps or caps its level.
        server.enqueue(sse())
        client("kimi-k3.1-pro", "xhigh").next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        val body = bodyOf(server.takeRequest())
        assertEquals("kimi-k3.1-pro", textOf(body, "model"))
        assertEquals("xhigh", textOf(body, "reasoning_effort"))
        assertEquals("32768", textOf(body, "max_tokens"))
    }

    @Test
    fun noneSendsNoReasoningFieldButKeepsTheBaseBudget() = runBlocking {
        server.enqueue(sse())
        client("m-effort-none", "none").next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        val body = bodyOf(server.takeRequest())
        assertNull(body["reasoning_effort"])
        assertEquals("8192", textOf(body, "max_tokens"))
    }

    // ---- 400 fallbacks -------------------------------------------------------------------------

    @Test
    fun aRefusedLevelStepsDownAndTheLowerLevelSticksForTheSession() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Invalid reasoning_effort 'max'. Supported values: low, medium, high, xhigh"}}"""),
        )
        server.enqueue(sse())
        val c = client("m-effort-step", "max")
        val turn = c.next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        assertEquals("ok", turn.text)
        assertEquals("max", textOf(bodyOf(server.takeRequest()), "reasoning_effort"))
        assertEquals("xhigh", textOf(bodyOf(server.takeRequest()), "reasoning_effort"))
        // The next call of the same client already asks for the level the server did take.
        server.enqueue(sse())
        c.next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        assertEquals("xhigh", textOf(bodyOf(server.takeRequest()), "reasoning_effort"))
    }

    @Test
    fun aModelThatRefusesMaxTokensGetsMaxCompletionTokensInstead() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Unsupported parameter: 'max_tokens' is not supported with this model. Use 'max_completion_tokens' instead."}}"""),
        )
        server.enqueue(sse())
        val turn = client("m-token-switch", "high").next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        assertEquals("ok", turn.text)
        val first = bodyOf(server.takeRequest())
        val second = bodyOf(server.takeRequest())
        assertEquals("24576", textOf(first, "max_tokens"))
        assertFalse(second.containsKey("max_tokens"))
        assertEquals("24576", textOf(second, "max_completion_tokens"))
    }

    @Test
    fun aBudgetAboveTheModelsCeilingIsHalved() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"max_tokens is too large: 32768. This model supports at most 8192 completion tokens."}}"""),
        )
        server.enqueue(sse())
        val turn = client("m-token-amount", "max").next("i", listOf(InputItem.UserText("go")), emptyList()) {}
        assertEquals("ok", turn.text)
        assertEquals("32768", textOf(bodyOf(server.takeRequest()), "max_tokens"))
        assertEquals("16384", textOf(bodyOf(server.takeRequest()), "max_tokens"))
    }

    @Test
    fun aServerWithoutParallelToolCallsIsAskedAgainWithoutIt() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"error":{"message":"Unrecognized request argument supplied: parallel_tool_calls"}}"""),
        )
        server.enqueue(sse())
        val turn = client("m-parallel", "medium").next("i", listOf(InputItem.UserText("go")), listOf(tool)) {}
        assertEquals("ok", turn.text)
        val first = bodyOf(server.takeRequest())
        val second = bodyOf(server.takeRequest())
        assertEquals("true", textOf(first, "parallel_tool_calls"))
        assertFalse(second.containsKey("parallel_tool_calls"))
        assertEquals("16384", textOf(second, "max_tokens"))
    }

    // ---- Claude: the level reaches output_config.effort, with 64k of output --------------------

    @Test
    fun claudeSendsTheChosenLevelAndA64kOutputBudget() {
        val c = ClaudeClient(ClaudeClient.build("test-key", "http://127.0.0.1:1/"), ModelOptions("claude-sonnet-5-6-v102", fast = false, effort = "xhigh"))
        val params = c.params("be helpful", c.messages(listOf(InputItem.UserText("hi"))), listOf(tool))
        val body = Json.parseToJsonElement(jsonMapper().writeValueAsString(params._body())).jsonObject
        assertEquals("xhigh", body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        assertEquals("64000", body["max_tokens"]!!.jsonPrimitive.content)
        // No forced temperature: the model's own default stands.
        assertNull(body["temperature"])
    }

    @Test
    fun claudeEffortIsNotCappedForAnyLevel() {
        for (level in listOf("low", "medium", "high", "xhigh", "max")) {
            val c = ClaudeClient(ClaudeClient.build("k", "http://127.0.0.1:1/"), ModelOptions("claude-opus-5-6-$level", fast = false, effort = level))
            val params = c.params("i", c.messages(listOf(InputItem.UserText("hi"))), emptyList())
            val body = Json.parseToJsonElement(jsonMapper().writeValueAsString(params._body())).jsonObject
            assertEquals(level, body["output_config"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
        }
    }
}
