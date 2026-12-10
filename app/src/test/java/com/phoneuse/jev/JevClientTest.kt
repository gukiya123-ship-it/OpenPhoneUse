package com.phoneuse.jev

import com.phoneuse.risk.RiskCategory
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The assistant model's two request shapes and the answers the app reads from them, plus the pure mapping of a Box
 * answer onto a screen (fractions -> pixels -> the element under it).
 */
class JevClientTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    @Before fun up() {
        server = MockWebServer()
        server.start()
    }

    @After fun down() {
        server.shutdown()
    }

    private fun client(protocol: JevProtocol, key: String = "test-key", timeoutMs: Long = 3_500) =
        JevClient(http, key, protocol, baseUrl = server.url("/").toString().trimEnd('/'), timeoutMs = timeoutMs)

    private fun enqueue(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body))
    }

    @Test fun typeSafeRequestCarriesKeyModelQuestionsAndImage() = runBlocking {
        enqueue(
            """{"model":"jev-1.14.0","answers":{"risky":{"type":"choice","choice":"money","confidence":0.93,"probabilities":{"money":0.93}},
               "visible":{"type":"noul","noul":0.81},
               "at":{"type":"box","box":{"top":0.2,"bottom":0.3,"left":0.4,"right":0.6},"confidence":0.9}},"usage":{"input_tokens":10,"output_tokens":2}}""",
        )
        val answers = client(JevProtocol.TYPESAFE).ask(
            state = "앱: com.example\n[3] 결제하기",
            questions = mapOf(
                "risky" to JevQuestion.Choice("이 동작은?", JevAssist.RISK_OPTIONS),
                "visible" to JevQuestion.Noul("보이나요?", "보인다" to "안 보인다"),
                "at" to JevQuestion.Box("`photo`에서 버튼"),
            ),
            image = byteArrayOf(1, 2, 3, 4),
        )
        assertNotNull(answers)
        val request = server.takeRequest()
        assertEquals("/v1/systemone", request.path)
        assertEquals("Bearer test-key", request.getHeader("Authorization"))
        // An image (and a Box question) needs the danger-zone header.
        assertEquals("true", request.getHeader(JevClient.IMAGES_HEADER))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("jev-latest", body["model"]!!.jsonPrimitive.content)
        assertTrue(body["state"]!!.jsonPrimitive.content.endsWith("`photo`"))
        val questions = body["questions"]!!.jsonObject
        assertEquals("choice", questions["risky"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(questions["risky"]!!.jsonObject["criteria"]!!.jsonObject.containsKey("money"))
        assertEquals("noul", questions["visible"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("box", questions["at"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val asset = body["assets"]!!.jsonObject["photo"]!!.jsonObject
        assertEquals("image", asset["type"]!!.jsonPrimitive.content)
        assertEquals("jpeg", asset["format"]!!.jsonPrimitive.content)
        assertTrue(asset["data_base64"]!!.jsonPrimitive.content.isNotEmpty())

        assertEquals(RiskCategory.MONEY, JevAssist.risk(answers!!["risky"]))
        assertEquals(0.81, (answers["visible"] as JevAnswer.Noul).yes, 0.0001)
        assertEquals(0.9, (answers["at"] as JevAnswer.Box).confidence, 0.0001)
    }

    @Test fun cheaperInferenceUsesTheDecisionsShape() = runBlocking {
        enqueue(
            """{"id":"r1","model":"jev-1.14.0","answers":[
               {"type":"predicate","name":"done","probability":0.08},
               {"type":"choice","name":"risk","choice":"send","confidence":0.71,"probabilities":[]}],
               "usage":{"input_tokens":5,"output_tokens":0}}""",
        )
        val answers = client(JevProtocol.CHEAPER).ask(
            state = "앱: com.example\n[1] 보내기",
            questions = mapOf(
                "done" to JevQuestion.Noul("끝났나요?"),
                "risk" to JevQuestion.Choice("이 동작은?", JevAssist.RISK_OPTIONS),
            ),
        )
        assertNotNull(answers)
        val request = server.takeRequest()
        assertEquals("/decisions", request.path)
        // No image is ever sent to this endpoint, so no danger-zone header.
        assertNull(request.getHeader(JevClient.IMAGES_HEADER))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("jev-1.14.0", body["model"]!!.jsonPrimitive.content)
        assertEquals("앱: com.example\n[1] 보내기", body["input"]!!.jsonPrimitive.content)
        val questions = body["questions"]!!.jsonArray
        assertEquals("predicate", questions[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("done", questions[0].jsonObject["name"]!!.jsonPrimitive.content)
        val choice = questions[1].jsonObject
        assertEquals("choice", choice["type"]!!.jsonPrimitive.content)
        assertTrue(choice["choices"]!!.jsonArray.any { it.jsonObject["value"]!!.jsonPrimitive.content == "money" })

        assertEquals(0.08, (answers!!["done"] as JevAnswer.Noul).yes, 0.0001)
        assertEquals(RiskCategory.SEND, JevAssist.risk(answers["risk"]))
    }

    @Test fun aBoxQuestionOnAnEndpointWithoutImagesIsLeftOutInsteadOfFailing() = runBlocking {
        val answers = client(JevProtocol.CHEAPER).ask(
            state = "screen",
            questions = mapOf("at" to JevQuestion.Box("`photo`에서 버튼")),
            image = byteArrayOf(1, 2),
        )
        assertNull(answers)
        // Nothing was sent: no request that can only fail.
        assertEquals(0, server.requestCount)
    }

    @Test fun anUnreadableOrFailedAnswerIsNull() = runBlocking {
        enqueue("not json")
        assertNull(client(JevProtocol.TYPESAFE).ask("s", mapOf("q" to JevQuestion.Noul("?"))))

        enqueue("""{"error":{"message":"bad key"}}""", code = 401)
        assertNull(client(JevProtocol.TYPESAFE).ask("s", mapOf("q" to JevQuestion.Noul("?"))))

        // A slow answer past the ceiling is dropped rather than held: the run goes on without it.
        server.enqueue(MockResponse().setBodyDelay(800, TimeUnit.MILLISECONDS).setBody("""{"answers":{"q":{"type":"noul","noul":0.9}}}"""))
        assertNull(client(JevProtocol.TYPESAFE, timeoutMs = 250).ask("s", mapOf("q" to JevQuestion.Noul("?"))))
    }

    @Test fun noKeyMeansNoRequest() = runBlocking {
        assertNull(client(JevProtocol.TYPESAFE, key = "").ask("s", mapOf("q" to JevQuestion.Noul("?"))))
        assertEquals(0, server.requestCount)
    }

    @Test fun aMalformedBoxIsNotAnAnswer() {
        val bad = Json.parseToJsonElement("""{"answers":{"a":{"type":"box","box":{"top":0.6,"bottom":0.2,"left":0.1,"right":0.4},"confidence":0.9}}}""").jsonObject
        assertNull(client(JevProtocol.TYPESAFE).parse(bad.toString(), setOf("a")))
        val offImage = Json.parseToJsonElement("""{"answers":{"a":{"type":"box","box":{"top":-0.1,"bottom":0.2,"left":0.1,"right":0.4},"confidence":0.9}}}""").jsonObject
        assertNull(client(JevProtocol.TYPESAFE).parse(offImage.toString(), setOf("a")))
    }

    @Test fun confidenceAndLabelsDecideWhetherItIsWorthAsking() {
        assertEquals(RiskCategory.MONEY, JevAssist.risk(JevAnswer.Choice("money", 0.9)))
        // An unsure answer changes nothing.
        assertNull(JevAssist.risk(JevAnswer.Choice("money", 0.4)))
        // A change of setting never asks by itself (the gate's rule, see RiskCombine).
        assertNull(JevAssist.risk(JevAnswer.Choice("change", 1.0)))
        assertNull(JevAssist.risk(JevAnswer.Noul(0.99)))

        assertTrue(JevAssist.ambiguous("확인"))
        assertTrue(JevAssist.ambiguous("OK"))
        assertTrue(JevAssist.ambiguous(""))
        // A bare Send is as uninformative as a bare 확인: both are worth a second opinion.
        assertTrue(JevAssist.ambiguous("Send"))
        assertFalse(JevAssist.ambiguous("주문하기"))
        assertFalse(JevAssist.ambiguous("쿠폰 받기"))
    }

    @Test fun aBoxBecomesPixelsAndTheElementUnderIt() {
        // A 200x400 button in the middle of a 1080x2400 screen, and a small nearby icon.
        val big = node("주문하기", Bounds(400, 1000, 600, 1400), clickable = true)
        val small = node("쿠폰", Bounds(40, 100, 120, 180), clickable = true)
        val screen = TreeCompressor.compress(ScreenSnapshot("com.shop", 1080, 2400, listOf(big, small)))

        // Box over the middle of the big button: (500/1080, 1200/2400).
        val box = JevAnswer.Box(top = 0.45, bottom = 0.55, left = 0.42, right = 0.52, confidence = 0.9)
        val rect = JevAssist.pixels(box, 1080, 2400)
        assertEquals(453, rect.left)
        assertEquals(1080, rect.top)
        assertEquals(561, rect.right)
        assertEquals(1320, rect.bottom)

        val index = JevAssist.element(box, screen)
        assertNotNull(index)
        assertEquals("주문하기", screen.fullLabels[index!!])

        // A box near the top-right corner lands on nothing far away: no element is close enough.
        assertNull(JevAssist.element(JevAnswer.Box(0.02, 0.06, 0.9, 0.95, 0.8), screen))
    }

    private fun node(text: String, bounds: Bounds, clickable: Boolean) = UiNode(
        windowId = 1,
        path = listOf(0),
        className = "android.widget.Button",
        text = text,
        contentDescription = null,
        hint = null,
        viewId = null,
        bounds = bounds,
        clickable = clickable,
    )
}
