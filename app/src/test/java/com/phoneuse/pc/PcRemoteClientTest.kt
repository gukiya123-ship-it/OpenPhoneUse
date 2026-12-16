package com.phoneuse.pc

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/**
 * [HttpPcRemote] against a stand-in for pc-agent.py: the real paths, the Bearer header, the JSON bodies and the
 * answers the agent gives (run → job id, status → lines and offsets, stop, /health with the Aside block, and its
 * `{"ok": false, "error": ...}` refusal).
 */
class PcRemoteClientTest {
    private lateinit var server: HttpServer
    private lateinit var base: String
    private val seen = mutableListOf<String>()

    /** What each endpoint answers; a test changes one before it calls. */
    private var healthBody = """{"ok":true,"host":"BOOK-TEST","agent_version":"3.4.4","screen":{"w":1920,"h":1080},"aside":{"available":true,"path":"aside.exe"}}"""
    /** `/screenshot`: the agent's own fields (w/h are the picture's pixels, `image_b64` the JPEG). */
    private var screenBody = """{"ok":true,"mode":"turbo","hash":"a1b2","w":1280,"h":720,"bytes":41000,"ms":96,"unchanged":false,"image_b64":"/9j/4A=="}"""
    /** Every `/click`, `/scroll`, `/type`… answer carries the new screen too (the agent attaches it). */
    private var actionBody = """{"ok":true,"x":640,"y":360,"button":"left","w":1280,"h":720,"hash":"c3d4","image_bytes":41000,"shot_mode":"turbo","unchanged":false,"image_b64":"/9j/4A=="}"""
    private var windowsBody = """{"ok":true,"windows":[{"id":131204,"title":"보고서.docx - Word","proc":"WINWORD","pid":88,"min":false,"fore":true},{"id":5566,"title":"Chrome","proc":"chrome","pid":99,"min":true,"fore":false}],"count":2,"foreground":131204,"truncated":false}"""
    private var filesBody = """{"ok":true,"query":"보고서","root":"documents","entries":[{"name":"보고서.docx","dir":false,"size":24000,"mtime":"2026-12-01 10:22","rel":"보고서.docx","parent":""}],"count":1,"scanned":84,"truncated":false}"""
    private var shellBody = """{"ok":true,"stdout":"total 3","stderr":"","exit_code":0}"""
    private var clipboardBody = """{"ok":true,"text":"복사해 둔 글","length":6,"truncated":false,"method":"pyperclip"}"""
    private var runBody = """{"ok":true,"job_id":"job_abc123","state":"running"}"""
    private var statusBody = """{"ok":true,"job_id":"job_abc123","state":"running","running":true,"exit_code":null,"session_id":"ses_abc123","elapsed":12.5,"lines":["step 1","step 2"],"offset":0,"next":2,"total":2,"error":""}"""
    private var stopBody = """{"ok":true,"stopped":true,"job_id":"job_abc123","state":"stopped"}"""

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { ex -> answer(ex, healthBody) }
        server.createContext("/aside/run") { ex -> answer(ex, runBody) }
        server.createContext("/aside/status") { ex -> answer(ex, statusBody) }
        server.createContext("/aside/stop") { ex -> answer(ex, stopBody) }
        server.createContext("/screenshot") { ex -> answer(ex, screenBody) }
        server.createContext("/click") { ex -> answer(ex, actionBody) }
        server.createContext("/scroll") { ex -> answer(ex, actionBody) }
        server.createContext("/drag") { ex -> answer(ex, actionBody) }
        server.createContext("/type") { ex -> answer(ex, actionBody) }
        server.createContext("/hotkey") { ex -> answer(ex, actionBody) }
        server.createContext("/window_action") { ex -> answer(ex, actionBody) }
        server.createContext("/open_url") { ex -> answer(ex, actionBody) }
        server.createContext("/windows") { ex -> answer(ex, windowsBody) }
        server.createContext("/files/search") { ex -> answer(ex, filesBody) }
        server.createContext("/files/open") { ex -> answer(ex, actionBody) }
        server.createContext("/shell") { ex -> answer(ex, shellBody) }
        server.createContext("/clipboard") { ex -> answer(ex, if (ex.requestMethod == "POST") actionBody else clipboardBody) }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After fun stop() = server.stop(0)

    private fun answer(ex: HttpExchange, body: String) {
        val auth = ex.requestHeaders.getFirst("Authorization")
        val query = ex.requestURI.query.orEmpty()
        val sent = ex.requestBody.readBytes().toString(Charsets.UTF_8)
        seen += "${ex.requestURI.path}|$auth|$query|$sent"
        if (auth != "Bearer test-token") {
            val denied = """{"ok":false,"error":"토큰이 필요합니다."}""".toByteArray()
            ex.sendResponseHeaders(401, denied.size.toLong())
            ex.responseBody.use { it.write(denied) }
            return
        }
        val bytes = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun client() = HttpPcRemote(PcRemoteConfig(url = base, token = "test-token", autoDiscover = false))

    @Test fun healthReadsTheHostAndAsideState() = runBlocking {
        val health = client().health().getOrThrow()
        assertEquals("BOOK-TEST", health.host)
        assertEquals("3.4.4", health.agentVersion)
        assertTrue(health.asideAvailable)
        assertEquals("aside.exe", health.asidePath)
        assertTrue(health.summary(), health.summary().contains("BOOK-TEST"))
    }

    @Test fun runSendsTheTaskWithTheBearerTokenAndTheGuardPermission() = runBlocking {
        val job = client().runAside("open the budget sheet").getOrThrow()
        assertEquals("job_abc123", job.jobId)
        val line = seen.single { it.startsWith("/aside/run") }
        assertTrue(line, line.contains("|Bearer test-token|"))
        assertTrue(line, line.contains("\"prompt\":\"open the budget sheet\""))
        assertTrue(line, line.contains("\"permission\":\"guard\""))
    }

    @Test fun runCarriesTheOptionalModelSessionAndPermission() = runBlocking {
        client().runAside("go on", model = "muse-ember", permission = "full-access", resumeId = "ses_abc123", effort = "high").getOrThrow()
        val body = seen.single { it.startsWith("/aside/run") }
        assertTrue(body, body.contains("\"model\":\"muse-ember\""))
        assertTrue(body, body.contains("\"resume_id\":\"ses_abc123\""))
        assertTrue(body, body.contains("\"permission\":\"full-access\""))
        assertTrue(body, body.contains("\"effort\":\"high\""))
    }

    @Test fun statusReadsTheLinesOffsetAndSession() = runBlocking {
        val st = client().status("job_abc123", offset = 4).getOrThrow()
        assertEquals(listOf("step 1", "step 2"), st.lines)
        assertEquals(2, st.next)
        assertTrue(st.running)
        assertEquals("ses_abc123", st.sessionId)
        assertEquals(12.5, st.elapsed, 0.001)
        val query = seen.single { it.startsWith("/aside/status") }
        assertTrue(query, query.contains("offset=4") && query.contains("job_id=job_abc123"))
    }

    @Test fun stopNamesTheJob() = runBlocking {
        assertEquals("job_abc123", client().stop("job_abc123").getOrThrow())
        assertTrue(seen.single { it.startsWith("/aside/stop") }.contains("{\"job_id\":\"job_abc123\"}"))
    }

    @Test fun aRefusalCarriesTheAgentsOwnError() = runBlocking {
        runBody = """{"ok":false,"error":"PC에 어사이드(Aside) CLI가 없습니다."}"""
        val failure = client().runAside("open it").exceptionOrNull()
        assertTrue(failure is PcRemoteException)
        assertTrue(failure!!.message!!, failure.message!!.contains("어사이드(Aside) CLI가 없습니다"))
    }

    @Test fun aWrongTokenIsToldApartFromAPcThatIsOff() = runBlocking {
        val wrong = HttpPcRemote(PcRemoteConfig(url = base, token = "wrong", autoDiscover = false))
        val denied = wrong.health().exceptionOrNull()
        assertTrue(denied is PcRemoteException)
        assertTrue(denied!!.message!!, denied.message!!.contains("토큰이 필요합니다"))

        // A port with nothing on it: unreachable, so with the lookup on the tunnel would be re-read.
        stop()
        val off = client().health().exceptionOrNull()
        assertTrue(off is PcRemoteException)
        assertTrue((off as PcRemoteException).unreachable)
        start()
    }

    @Test fun aTypedAddressIsUsedWhileTheLookupIsOn() = runBlocking {
        // With the lookup on as well, the address the user typed answers first (no ntfy call in the way).
        val both = HttpPcRemote(PcRemoteConfig(url = base, token = "test-token", autoDiscover = true))
        assertEquals("BOOK-TEST", both.health().getOrThrow().host)
    }

    @Test fun healthAlsoCarriesTheScreenSize() = runBlocking {
        val health = client().health().getOrThrow()
        assertEquals(1920, health.screenWidth)
        assertEquals(1080, health.screenHeight)
    }

    @Test fun theScreenshotComesBackAsAJpegWithItsSize() = runBlocking {
        val shot = client().screenshot("sharp", since = "a1b2").getOrThrow()
        // The base64 is decoded into the bytes themselves, not left as text: the first is the JPEG magic 0xFF.
        assertEquals(4, shot.jpeg!!.size)
        assertEquals(0xFF.toByte(), shot.jpeg!!.first())
        assertEquals(1280, shot.width)
        assertEquals(720, shot.height)
        assertEquals("a1b2", shot.hash)
        assertEquals(96, shot.ms)
        val query = seen.single { it.startsWith("/screenshot") }
        assertTrue(query, query.contains("mode=sharp") && query.contains("since=a1b2"))
        assertTrue(query, query.contains("|Bearer test-token|"))
    }

    @Test fun aClickSendsFractionsAndTheButtonAndKeepsTheNewScreen() = runBlocking {
        val click = client().click(0.5, 0.25, "double").getOrThrow()
        assertEquals(640, click.x)
        assertEquals(360, click.y)
        assertEquals(1280, click.width)
        assertEquals("c3d4", click.hash)
        assertTrue(click.jpeg!!.isNotEmpty())
        val line = seen.single { it.startsWith("/click") }
        assertTrue(line, line.contains("\"rx\":0.5") && line.contains("\"ry\":0.25"))
        assertTrue(line, line.contains("\"button\":\"double\"") && line.contains("\"shot\":true"))
    }

    @Test fun scrollDragTypeAndHotkeySendWhatTheAgentExpects() = runBlocking {
        client().scroll(-3, 0.4, 0.6).getOrThrow()
        client().drag(0.1, 0.2, 0.8, 0.9).getOrThrow()
        client().typeText("보고서", enter = true).getOrThrow()
        client().hotkey(listOf("ctrl", "s")).getOrThrow()
        val scroll = seen.single { it.startsWith("/scroll") }
        assertTrue(scroll, scroll.contains("\"dy\":-3") && scroll.contains("\"rx\":0.4"))
        val drag = seen.single { it.startsWith("/drag") }
        assertTrue(drag, drag.contains("\"rx1\":0.1") && drag.contains("\"ry2\":0.9"))
        val type = seen.single { it.startsWith("/type") }
        assertTrue(type, type.contains("\"text\":\"보고서\"") && type.contains("\"enter\":true"))
        val keys = seen.single { it.startsWith("/hotkey") }
        assertTrue(keys, keys.contains("\"keys\":[\"ctrl\",\"s\"]"))
    }

    @Test fun windowsComeBackWithTheirIdsAndTheActiveOne() = runBlocking {
        val list = client().windows().getOrThrow()
        assertEquals(2, list.count)
        assertEquals(131204L, list.foreground)
        assertEquals("보고서.docx - Word", list.windows.first().title)
        assertTrue(list.windows.first().foreground)
        assertEquals("chrome", list.windows[1].process)
        assertTrue(list.windows[1].minimized)
    }

    @Test fun aWindowActionAndAUrlNameWhatTheyActOn() = runBlocking {
        client().windowAction(131204, "focus").getOrThrow()
        assertTrue(seen.single { it.startsWith("/window_action") }.contains("\"id\":131204"))
        client().openUrl("map.naver.com", "google").getOrThrow()
        val url = seen.single { it.startsWith("/open_url") }
        assertTrue(url, url.contains("\"url\":\"map.naver.com\"") && url.contains("\"engine\":\"google\""))
    }

    @Test fun aShellAnswerKeepsStdoutStderrAndTheExitCode() = runBlocking {
        val out = client().shell("dir", "powershell", 3).getOrThrow()
        assertEquals("total 3", out.stdout)
        assertEquals(0, out.exitCode)
        assertTrue(seen.single { it.startsWith("/shell") }.contains("\"timeout\":3"))
    }

    @Test fun theClipboardIsReadWithGetAndWrittenWithPost() = runBlocking {
        val clip = client().clipboardGet().getOrThrow()
        assertEquals("복사해 둔 글", clip.text)
        assertEquals(6, clip.length)
        client().clipboardSet("붙여넣을 글", paste = true).getOrThrow()
        val write = seen.single { it.startsWith("/clipboard|") && it.contains("\"text\"") }
        assertTrue(write, write.contains("\"paste\":true"))
    }

    @Test fun aFileSearchKeepsThePathSizeAndTime() = runBlocking {
        val found = client().searchFiles("documents", "보고서").getOrThrow()
        assertEquals(1, found.count)
        assertEquals("보고서.docx", found.entries.first().name)
        assertEquals(24_000L, found.entries.first().size)
        assertEquals("2026-12-01 10:22", found.entries.first().modified)
        val query = seen.single { it.startsWith("/files/search") }
        assertTrue(query, query.contains("root=documents") && query.contains("q=보고서"))
        assertTrue(query, query.contains("max=40") && query.contains("depth=4"))
    }

    @Test fun openingAFileAndARefusalFromTheAgent() = runBlocking {
        client().openFile("documents", "보고서.docx").getOrThrow()
        assertTrue(seen.single { it.startsWith("/files/open") }.contains("\"root\":\"documents\""))
        actionBody = """{"ok":false,"error":"그 파일이나 폴더가 없습니다."}"""
        val failure = client().openFile("documents", "없는 파일.docx").exceptionOrNull()
        assertTrue(failure is PcRemoteException)
        assertTrue(failure!!.message!!, failure.message!!.contains("그 파일이나 폴더가 없습니다"))
    }

    @Test fun noAddressAndNoLookupIsItsOwnError() = runBlocking {
        val bare = HttpPcRemote(PcRemoteConfig(url = "", autoDiscover = false))
        val failure = bare.health().exceptionOrNull()
        assertTrue(failure is PcRemoteException)
        assertTrue(failure!!.message!!, failure.message!!.contains("PC 주소가 없어요"))
    }
}
