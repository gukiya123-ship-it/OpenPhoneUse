package com.phoneuse.media

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v0.0.96 — image and video generation without a phone: the model catalog, the three providers' request shapes
 * and answers, the exact sentences failures turn into, and the key rotation / 45-second limit / 403 answers
 * replayed against a local mock server.
 */
class MediaGenTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun base() = server.url("/").toString().trimEnd('/')

    private fun generator(
        keys: List<String> = listOf("k1", "k2"),
        apiKey: String = "am-key",
    ) = MediaGenerator(
        http = http,
        liveKeys = { keys },
        apiMasterKey = { apiKey },
        geminiBase = base() + "/v1beta/models/",
        pollinationsBase = base() + "/prompt/",
        apiMasterBase = base() + "/v1",
        pollSeconds = 0,
        pollAttempts = 3,
        seed = { 42 },
    )

    // ---------------------------------------------------------------- catalog and defaults

    @Test fun theFreeImageModelAndTheHonestVideoDefaultAreTheCatalogDefaults() {
        assertEquals("pollinations-sana", ImageModels.FREE)
        assertEquals(ImageModels.FREE, ImageModels.coerce(null))
        assertEquals(ImageModels.FREE, ImageModels.coerce("no-such-model"))
        assertTrue(ImageModels.of(ImageModels.FREE).free)
        assertEquals(GenProvider.POLLINATIONS, ImageModels.of(ImageModels.FREE).provider)
        assertEquals("auto", VideoModels.AUTO)
        assertEquals(VideoModels.AUTO, VideoModels.coerce("nope"))
        assertEquals(ImageModels.all.size, ImageModels.all.map { it.id }.toSet().size)
        assertEquals(VideoModels.all.size, VideoModels.all.map { it.id }.toSet().size)
        // No video model claims to be free: nothing worked for free on 2026-12-26.
        assertTrue(VideoModels.all.none { it.free })
        // Every non-free image model is Gemini or APIMaster, and the four Gemini image models are offered.
        assertTrue(ImageModels.all.filter { !it.free }.all { it.provider == GenProvider.GEMINI || it.provider == GenProvider.APIMASTER })
        for (id in listOf("gemini-3.1-flash-image", "gemini-3.1-flash-lite-image", "gemini-3-pro-image", "gemini-nano-banana-3")) {
            assertTrue(id, ImageModels.all.any { it.id == id && it.provider == GenProvider.GEMINI })
        }
        // The labels are the Korean ones in a Korean-locale test run.
        assertTrue(ImageModels.of(ImageModels.FREE).label.contains("무료"))
        assertTrue(VideoModels.of(VideoModels.AUTO).label.contains("무료 경로 없음"))
    }

    @Test fun aspectRatiosAreNormalizedAndFitTheFreeBox() {
        assertEquals("1:1", MediaGen.aspect(null))
        assertEquals("16:9", MediaGen.aspect("landscape"))
        assertEquals("9:16", MediaGen.aspect("portrait"))
        assertEquals("4:3", MediaGen.aspect(" 4:3 "))
        assertEquals("16:9", MediaGen.aspect("bogus", MediaGen.DEFAULT_VIDEO_ASPECT))
        assertEquals("1:1", MediaGen.aspect("bogus"))
        assertEquals(768 to 768, MediaGen.dimensions("1:1"))
        assertEquals(768 to 432, MediaGen.dimensions("16:9"))
        assertEquals(432 to 768, MediaGen.dimensions("9:16"))
        for (a in MediaGen.ASPECTS) {
            val (w, h) = MediaGen.dimensions(a)
            assertTrue("$a $w x $h", w <= 768 && h <= 768 && w == 768 || h == 768)
        }
        assertEquals(4, MediaGen.seconds(null).coerceAtLeast(4))
        assertEquals(5, MediaGen.seconds(null))
        assertEquals(15, MediaGen.seconds(99))
        assertEquals(4, MediaGen.seconds(1))
    }

    // ---------------------------------------------------------------- request shapes

    @Test fun theFreePollinationsUrlCarriesThePromptSizeAndModel() {
        val url = MediaGen.pollinationsUrl("https://image.pollinations.ai/prompt/", "A red car, sunset", "16:9", 42)
        assertTrue(url, url.startsWith("https://image.pollinations.ai/prompt/A%20red%20car%2C%20sunset?"))
        assertTrue(url.contains("width=768"))
        assertTrue(url.contains("height=432"))
        assertTrue(url.contains("seed=42"))
        assertTrue(url.contains("model=sana"))
        assertFalse("a raw space must never reach the URL", url.contains(" "))
        // A missing trailing slash in the base is fine too.
        val again = MediaGen.pollinationsUrl("https://x.test/prompt", "cat", "1:1", 1)
        assertTrue(again.startsWith("https://x.test/prompt/cat?"))
    }

    @Test fun theGeminiImageBodyAsksForTheImageModalityAndTheAspectRatio() {
        val body = Json.parseToJsonElement(MediaGen.geminiImageBody("a cat", "9:16")).jsonObject
        val part = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject
        assertEquals("a cat", part["text"]!!.jsonPrimitive.content)
        val gen = body["generationConfig"]!!.jsonObject
        assertEquals(listOf("TEXT", "IMAGE"), gen["responseModalities"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("9:16", gen["imageConfig"]!!.jsonObject["aspectRatio"]!!.jsonPrimitive.content)
        val video = Json.parseToJsonElement(MediaGen.geminiVideoBody("a cat walking", "16:9")).jsonObject
        assertEquals(
            listOf("TEXT", "VIDEO"),
            video["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.1-flash-image:generateContent",
            MediaGen.geminiImageUrl(MediaGen.GEMINI_BASE, "gemini-3.1-flash-image"),
        )
    }

    @Test fun theApiMasterBodiesUseTheOpenAiStyleImagesAndVideosFields() {
        val image = Json.parseToJsonElement(MediaGen.apiMasterImageBody("gemini-nano-banana-3", "a cat", "1:1")).jsonObject
        assertEquals("gemini-nano-banana-3", image["model"]!!.jsonPrimitive.content)
        assertEquals("a cat", image["prompt"]!!.jsonPrimitive.content)
        assertEquals("1", image["n"]!!.jsonPrimitive.content)
        val video = Json.parseToJsonElement(MediaGen.apiMasterVideoBody("seedance-2.0-mini", "a cat", 6, "16:9")).jsonObject
        assertEquals("seedance-2.0-mini", video["model"]!!.jsonPrimitive.content)
        assertEquals("6", video["duration"]!!.jsonPrimitive.content)
        assertEquals("720p", video["resolution"]!!.jsonPrimitive.content)
        assertEquals("16:9", video["aspect_ratio"]!!.jsonPrimitive.content)
    }

    // ---------------------------------------------------------------- answers and failures

    @Test fun geminiInlineReadsTheBase64MediaPartAndTextOnlyAnswersReadAsNull() {
        val b64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4))
        val json = """{"candidates":[{"content":{"parts":[{"text":"here"},{"inlineData":{"mimeType":"image/png","data":"$b64"}}]}}]}"""
        val inline = MediaGen.geminiInline(json) ?: throw AssertionError("inline media expected")
        assertEquals("image/png", inline.mime)
        assertEquals(listOf<Byte>(1, 2, 3, 4), inline.bytes.toList())
        val textOnly = """{"candidates":[{"content":{"parts":[{"text":"I can't make that picture."}]}}]}"""
        assertNull(MediaGen.geminiInline(textOnly))
        assertEquals("I can't make that picture.", MediaGen.geminiText(textOnly))
        val blocked = """{"promptFeedback":{"blockReason":"SAFETY"}}"""
        assertNull(MediaGen.geminiInline(blocked))
        assertEquals("SAFETY", MediaGen.geminiText(blocked))
    }

    @Test fun theFreeTierLimitZeroAnswerIsReportedAsExactlyThat() {
        val body = """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"You exceeded your current quota. * Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-3.1-flash-image, description: Generate content requests per day limit exceeded on Free Tier."}}"""
        assertTrue(MediaGen.isFreeTierZero(body))
        val model = ImageModels.of("gemini-3.1-flash-image")
        val msg = MediaGen.geminiFailure(429, body, model)
        assertTrue(msg, msg.startsWith("ERROR: "))
        assertTrue(msg, msg.contains("한도가 0"))
        assertTrue(msg, msg.contains("HTTP 429"))
        assertTrue(msg, msg.contains("Pollinations Sana"))
        assertFalse(MediaGen.isFreeTierZero("""{"error":{"code":429,"message":"rate limit per minute"}}"""))
        val other = MediaGen.geminiFailure(429, """{"error":{"code":429,"message":"rate limit per minute"}}""", model)
        assertTrue(other, other.contains("한도") && !other.contains("한도가 0"))
        assertEquals("no model", MediaGen.geminiFailure(404, """{"error":{"message":"models/x is not found"}}""", model).let { if (it.contains("404")) "no model" else it })
    }

    @Test fun apiMasterNoAccessAndPollinationsLimitSpeakPlainly() {
        val model = ImageModels.of("apimaster:gemini-nano-banana-3")
        val denied = MediaGen.apiMasterFailure(403, """{"error":{"message":"This token has no access to model gemini-nano-banana-3 (request id: x)"}}""", model)
        assertTrue(denied, denied.contains("403"))
        assertTrue(denied, denied.contains("권한이 없어요"))
        assertTrue(denied, denied.contains("This token has no access"))
        val limitBody = """{"status":402,"success":false,"error":{"code":"FREE_LIMIT","message":"Free limit reached: 1 image every 45 seconds per network. Retry after 38s, or get unlimited images with a Pollinations API key"}}"""
        assertEquals(38, MediaGen.retrySeconds(limitBody))
        val limit = MediaGen.pollinationsLimitMessage(MediaGen.retrySeconds(limitBody))
        assertTrue(limit, limit.contains("45초에 1장"))
        assertTrue(limit, limit.contains("38초"))
        val noFree = MediaGen.noFreeVideoMessage()
        assertTrue(noFree, noFree.contains("HTTP 404") && noFree.contains("HTTP 429") && noFree.contains("HTTP 403"))
        assertTrue(noFree, noFree.contains("유료 키"))
        assertTrue(noFree, noFree.contains("만든 척하지 마세요"))
    }

    @Test fun apiMasterImageAndVideoTaskAnswersAreParsed() {
        val b64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7))
        val ref = MediaGen.apiMasterImage("""{"data":[{"b64_json":"$b64"}]}""")
        assertEquals(b64, ref?.b64)
        assertNull(ref?.url)
        val viaUrl = MediaGen.apiMasterImage("""{"data":[{"url":"https://cdn.test/a.png"}]}""")
        assertEquals("https://cdn.test/a.png", viaUrl?.url)
        assertNull(MediaGen.apiMasterImage("""{"data":[]}"""))
        assertEquals("task_123", MediaGen.taskId("""{"task_id":"task_123","status":"queued"}"""))
        assertEquals("abc", MediaGen.taskId("""{"data":[{"task_id":"abc"}]}"""))
        assertEquals("waiting", MediaGen.videoState("""{"status":"running"}"""))
        assertEquals("done", MediaGen.videoState("""{"status":"completed"}"""))
        assertEquals("failed", MediaGen.videoState("""{"status":"failed"}"""))
        assertEquals("https://cdn.test/v.mp4", MediaGen.videoUrl("""{"status":"completed","data":[{"url":"https://cdn.test/v.mp4"}]}"""))
        assertEquals("https://cdn.test/v.mp4", MediaGen.videoUrl("""{"video_url":"https://cdn.test/v.mp4"}"""))
        assertNull(MediaGen.videoUrl("""{"status":"running"}"""))
    }

    // ---------------------------------------------------------------- against a local mock server

    @Test fun theFreeImageServiceAnswersWithThePictureItself() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3))))
        val out = generator().image("고양이 한 마리", "1:1", ImageModels.FREE)
        assertTrue(out is GenOutcome.Ok)
        out as GenOutcome.Ok
        assertEquals("image/jpeg", out.mime)
        assertEquals(5, out.bytes.size)
        assertEquals(ImageModels.FREE, out.model.id)
        val request = server.takeRequest()
        assertTrue(request.path!!, request.path!!.startsWith("/prompt/") && request.path!!.contains("width=768") && request.path!!.contains("model=sana"))
        assertNull("the free service needs no key", request.getHeader("Authorization"))
    }

    @Test fun theFreeServiceLimitBecomesTheWaitSeconds() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(402).setHeader("Content-Type", "application/json")
                .setBody("""{"status":402,"success":false,"error":{"code":"FREE_LIMIT","message":"Free limit reached: 1 image every 45 seconds per network. Retry after 38s"}}"""),
        )
        val out = generator().image("a cat", "1:1", ImageModels.FREE)
        assertTrue(out is GenOutcome.Failed)
        val msg = (out as GenOutcome.Failed).message
        assertTrue(msg, msg.startsWith("ERROR: ") && msg.contains("45초에 1장") && msg.contains("38초"))
    }

    @Test fun geminiRotatesToTheNextKeyAfterAFreeTier429AndSendsTheKeyInTheHeader() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-3.1-flash-image, description: Generate content requests per day limit exceeded on Free Tier."}}"""))
        val b64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$b64"}}]}}]}"""))
        val out = generator(keys = listOf("k1", "k2")).image("a cat", "1:1", "gemini-3.1-flash-image")
        assertTrue(out is GenOutcome.Ok)
        out as GenOutcome.Ok
        assertEquals("image/png", out.mime)
        assertEquals(6, out.bytes.size)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("k1", first.getHeader("x-goog-api-key"))
        assertEquals("k2", second.getHeader("x-goog-api-key"))
        assertFalse("the key must not ride in the URL", first.path!!.contains("key="))
        assertEquals("/v1beta/models/gemini-3.1-flash-image:generateContent", first.path)
        assertTrue(first.body.readUtf8().contains("aspectRatio"))
    }

    @Test fun geminiFreeTierLimitZeroOnEveryKeyIsReportedHonestly() = runBlocking {
        repeat(2) {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"code":429,"message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-3.1-flash-image, description: Generate content requests per day limit exceeded on Free Tier."}}"""))
        }
        val out = generator(keys = listOf("k1", "k2")).image("a cat", "1:1", "gemini-3.1-flash-image")
        assertTrue(out is GenOutcome.Failed)
        val msg = (out as GenOutcome.Failed).message
        assertTrue(msg, msg.contains("한도가 0") && msg.contains("키 2개 모두 확인"))
        assertEquals("k1", server.takeRequest().getHeader("x-goog-api-key"))
        assertEquals("k2", server.takeRequest().getHeader("x-goog-api-key"))
    }

    @Test fun aGeminiKeyMissingIsSaidInsteadOfCalling() = runBlocking {
        val out = generator(keys = emptyList()).image("a cat", "1:1", "gemini-3.1-flash-image")
        assertTrue(out is GenOutcome.Failed)
        assertTrue((out as GenOutcome.Failed).message.contains("Gemini 키가 없어요"))
        assertEquals(0, server.requestCount)
    }

    @Test fun apiMaster403And401AreReportedWithTheRealReason() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"code":"","message":"This token has no access to model gemini-nano-banana-3 (request id: x)","type":"new_api_error"}}"""))
        val out = generator().image("a cat", "1:1", "apimaster:gemini-nano-banana-3")
        assertTrue(out is GenOutcome.Failed)
        val msg = (out as GenOutcome.Failed).message
        assertTrue(msg, msg.contains("403") && msg.contains("권한이 없어요"))
        val req = server.takeRequest()
        assertEquals("Bearer am-key", req.getHeader("Authorization"))
        assertEquals("/v1/images/generations", req.path)

        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"insufficient balance"}}"""))
        val broke = generator().image("a cat", "1:1", "apimaster:gemini-nano-banana-3")
        assertTrue(broke is GenOutcome.Failed)
        assertTrue((broke as GenOutcome.Failed).message.contains("잔액이 부족"))
    }

    @Test fun apiMasterImageByUrlIsDownloaded() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[{"url":"${base()}/files/out.png"}]}"""))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "image/png").setBody(Buffer().write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 9))))
        val out = generator().image("a cat", "1:1", "apimaster:gemini-nano-banana-3")
        assertTrue(out is GenOutcome.Ok)
        out as GenOutcome.Ok
        assertEquals("image/png", out.mime)
        assertEquals(6, out.bytes.size)
        server.takeRequest()
        assertEquals("/files/out.png", server.takeRequest().path)
    }

    @Test fun theVideoDefaultSaysNoFreeRouteAndCallsNobody() = runBlocking {
        val out = generator().video("a cat walking", "16:9", 5, VideoModels.AUTO)
        assertTrue(out is GenOutcome.Failed)
        val msg = (out as GenOutcome.Failed).message
        assertTrue(msg, msg.startsWith("ERROR: ") && msg.contains("무료로 열리지 않아요") && msg.contains("HTTP 404"))
        assertEquals(0, server.requestCount)
    }

    @Test fun anApiMasterVideoTaskIsPolledAndDownloaded() = runBlocking {
        // A finished MP4 starts with ....ftyp at bytes 4..7.
        val mp4 = byteArrayOf(0, 0, 0, 0x20, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6F, 0x6D)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"task_id":"t1","status":"queued"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"running"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"completed","data":[{"url":"${base()}/files/out.mp4"}]}"""))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "video/mp4").setBody(Buffer().write(mp4)))
        val out = generator().video("a cat walking", "16:9", 5, "apimaster:seedance-2.0-mini")
        assertTrue(out is GenOutcome.Ok)
        out as GenOutcome.Ok
        assertEquals("video/mp4", out.mime)
        assertEquals(mp4.size, out.bytes.size)
        assertEquals("/v1/videos/generations", server.takeRequest().path)
        assertEquals("/v1/videos/t1", server.takeRequest().path)
        assertEquals("/v1/videos/t1", server.takeRequest().path)
        assertEquals("/files/out.mp4", server.takeRequest().path)
    }

    @Test fun aFailedVideoTaskIsReportedAsFailed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"task_id":"t2"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"failed","error":{"message":"content review"}}"""))
        val out = generator().video("a cat walking", "16:9", 5, "apimaster:seedance-2.0-mini")
        assertTrue(out is GenOutcome.Failed)
        assertTrue((out as GenOutcome.Failed).message.contains("APIMaster 영상 생성 실패"))
    }
}
