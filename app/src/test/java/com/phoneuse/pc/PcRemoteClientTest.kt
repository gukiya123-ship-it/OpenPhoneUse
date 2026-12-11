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
    private var healthBody = """{"ok":true,"host":"BOOK-TEST","agent_version":"3.4.4","aside":{"available":true,"path":"aside.exe"}}"""
    private var runBody = """{"ok":true,"job_id":"job_abc123","state":"running"}"""
    private var statusBody = """{"ok":true,"job_id":"job_abc123","state":"running","running":true,"exit_code":null,"session_id":"ses_abc123","elapsed":12.5,"lines":["step 1","step 2"],"offset":0,"next":2,"total":2,"error":""}"""
    private var stopBody = """{"ok":true,"stopped":true,"job_id":"job_abc123","state":"stopped"}"""

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/health") { ex -> answer(ex, healthBody) }
        server.createContext("/aside/run") { ex -> answer(ex, runBody) }
        server.createContext("/aside/status") { ex -> answer(ex, statusBody) }
        server.createContext("/aside/stop") { ex -> answer(ex, stopBody) }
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

    @Test fun noAddressAndNoLookupIsItsOwnError() = runBlocking {
        val bare = HttpPcRemote(PcRemoteConfig(url = "", autoDiscover = false))
        val failure = bare.health().exceptionOrNull()
        assertTrue(failure is PcRemoteException)
        assertTrue(failure!!.message!!, failure.message!!.contains("PC 주소가 없어요"))
    }
}
