package com.phoneuse.voice

import kotlinx.coroutines.runBlocking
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
 * The dictation cleanup of 0.0.38: which takes are worth a request, what the request says, what may become of the
 * model's answer, and that a server which fails, refuses or answers with something else leaves the words as heard.
 */
class VoicePolishTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config(enabled: Boolean = true, key: String = "ci_live_test", model: String = VoicePolish.MODEL) =
        PolishConfig(enabled = enabled, baseUrl = server.url("/v1/").toString(), model = model, key = key)

    private fun answer(content: String) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody("""{"choices":[{"message":{"role":"assistant","content":${quote(content)}}}]}""")

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    // ---- which takes go to the model -----------------------------------------------------------------

    @Test fun onlyWordsWorthCleaningAreSent() {
        assertTrue(VoicePolish.shouldPolish("어 그 내일 시간 돼?"))
        assertFalse(VoicePolish.shouldPolish(""))
        assertFalse(VoicePolish.shouldPolish("  "))
        // A single short word is what the user meant; the round trip would only delay it.
        assertFalse(VoicePolish.shouldPolish("카톡"))
        assertFalse(VoicePolish.shouldPolish("음"))
        // A stutter on its own, or a long single word, is worth a look.
        assertFalse(VoicePolish.shouldPolish("어어"))
        assertTrue(VoicePolish.shouldPolish("ㅋㅋㅋㅋㅋㅋㅋㅋㅋㅋㅋㅋ"))
        // A dictation past the limit is left as it is.
        assertFalse(VoicePolish.shouldPolish("가 ".repeat(VoicePolish.MAX_CHARS)))
    }

    // ---- what the answer may become ------------------------------------------------------------------

    @Test fun aCleanAnswerReplacesTheWords() {
        assertEquals("내일 시간 돼?", VoicePolish.result("어 그 내일 시간 돼?", "내일 시간 돼?"))
        // The speaker corrected themselves: only the corrected part is kept, as asked of the model.
        assertEquals("모레 시간 돼?", VoicePolish.result("내일 아니 모레 시간 돼?", "모레 시간 돼?"))
    }

    @Test fun quotesLabelsAndFencesComeOff() {
        assertEquals("내일 시간 돼?", VoicePolish.clean("\"내일 시간 돼?\""))
        assertEquals("내일 시간 돼?", VoicePolish.clean("다듬은 문장: 내일 시간 돼?"))
        assertEquals("내일 시간 돼?", VoicePolish.clean("Cleaned sentence: 내일 시간 돼?"))
        assertEquals("내일 시간 돼?", VoicePolish.clean("```\n내일 시간 돼?\n```"))
        assertEquals("내일 시간 돼?", VoicePolish.clean("  내일   시간   돼?  "))
        assertNull(VoicePolish.clean(""))
        assertNull(VoicePolish.clean("   "))
        assertNull(VoicePolish.clean(null))
    }

    @Test fun anAnswerThatIsNotACleanupIsThrownAway() {
        val heard = "내일 시간 돼?"
        // A blank answer, an answer to the question, or an explanation is not the sentence that was spoken.
        assertEquals(heard, VoicePolish.result(heard, ""))
        assertEquals(heard, VoicePolish.result(heard, null))
        val explained = "네, 내일은 오후 3시부터 시간이 됩니다. 필요하시면 알려 주세요. 제가 확인해 봤는데 내일은 괜찮습니다."
        assertEquals(heard, VoicePolish.result(heard, explained))
    }

    // ---- the request ---------------------------------------------------------------------------------

    @Test fun theRequestCarriesTheTranscriptAndTheRules() {
        val body = VoicePolish.requestBody(config(), "어 그 내일 시간 돼?")
        assertTrue(body.contains("\"model\":\"${VoicePolish.MODEL}\""))
        assertTrue(body.contains("Transcript"))
        assertTrue(body.contains("내일 시간 돼?"))
        // The rules that keep the answer a cleanup, not an answer.
        assertTrue(body.contains("Do not answer"))
        assertTrue(body.contains("Never change the meaning"))
        assertTrue(body.contains("Output only the cleaned sentence"))
        assertTrue(body.contains("\"temperature\":0"))
    }

    @Test fun theUrlIsTheChatEndpointOfTheServer() {
        assertEquals("https://api.cheaperinference.com/v1/chat/completions", VoicePolish.url("https://api.cheaperinference.com/v1/"))
        assertEquals("http://localhost:11434/v1/chat/completions", VoicePolish.url("http://localhost:11434/v1"))
        assertEquals("https://api.cheaperinference.com/v1/chat/completions", VoicePolish.url(""))
        // A base that already is the endpoint is used as it is.
        assertEquals("https://x.test/v1/chat/completions", VoicePolish.url("https://x.test/v1/chat/completions"))
    }

    @Test fun aResponseIsReadFromEitherShape() {
        assertEquals("내일 시간 돼?", VoicePolish.responseText(quote("내일 시간 돼?").let { "{\"choices\":[{\"message\":{\"content\":$it}}]}" }))
        assertEquals("내일 시간 돼?", VoicePolish.responseText("{\"choices\":[{\"text\":\"내일 시간 돼?\"}]}"))
        assertNull(VoicePolish.responseText("{\"error\":\"no\"}"))
        assertNull(VoicePolish.responseText("not json"))
        assertNull(VoicePolish.responseText(""))
    }

    // ---- the client ----------------------------------------------------------------------------------

    @Test fun theCleanedSentenceComesBackFromTheServer() = runBlocking {
        server.enqueue(answer("내일 시간 돼?"))
        val out = PolishClient(OkHttpClient()).polish(config(), "어 그 내일 시간 돼?")
        assertEquals("내일 시간 돼?", out)
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer ci_live_test", recorded.getHeader("Authorization"))
    }

    @Test fun withoutAKeyNothingIsSent() = runBlocking {
        assertNull(PolishClient(OkHttpClient()).polish(config(key = ""), "어 그 내일 시간 돼?"))
        assertNull(PolishClient(OkHttpClient()).polish(config(enabled = false), "어 그 내일 시간 돼?"))
        assertEquals(0, server.requestCount)
    }

    @Test fun aRefusalOrAFailureGivesNullSoTheWordsStand() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"slow down"}"""))
        assertNull(PolishClient(OkHttpClient()).polish(config(), "어 그 내일 시간 돼?"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("not json"))
        assertNull(PolishClient(OkHttpClient()).polish(config(), "어 그 내일 시간 돼?"))
        // And the caller keeps what was heard.
        assertEquals("어 그 내일 시간 돼?", VoicePolish.result("어 그 내일 시간 돼?", null))
    }

    @Test fun aServerThatNeverAnswersTimesOut() = runBlocking {
        server.enqueue(MockResponse().setBodyDelay(5, java.util.concurrent.TimeUnit.SECONDS).setBody("{}"))
        val started = System.currentTimeMillis()
        val out = PolishClient(OkHttpClient(), timeoutMs = 300).polish(config(), "어 그 내일 시간 돼?")
        assertNull(out)
        assertTrue(System.currentTimeMillis() - started < 3_000)
    }
}
