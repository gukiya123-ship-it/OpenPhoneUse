package com.phoneuse.pc

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/**
 * v0.0.76: the PC's own address on the local network is tried before its cloudflared tunnel, so a phone on the same
 * Wi-Fi talks to the PC directly and a phone anywhere else falls back to the tunnel without noticing.
 *
 * Two stand-in agents are started: one standing for the PC on the phone's network, one for the tunnel. Whichever
 * answers is recorded, so "the LAN one was used" is a fact about what was asked, not about what was returned.
 */
class PcLanFirstTest {
    private lateinit var lan: HttpServer
    private lateinit var tunnel: HttpServer
    private val lanSeen = mutableListOf<String>()
    private val tunnelSeen = mutableListOf<String>()

    private val health = """{"ok":true,"host":"BOOK-LAN","agent_version":"3.4.4","screen":{"w":1920,"h":1080},"aside":{"available":false,"path":""}}"""

    @Before fun start() {
        lan = server("BOOK-LAN", lanSeen)
        tunnel = server("BOOK-TUNNEL", tunnelSeen)
    }

    @After fun stop() {
        runCatching { lan.stop(0) }
        runCatching { tunnel.stop(0) }
    }

    private fun server(host: String, seen: MutableList<String>): HttpServer {
        // Wildcard, so the same stand-in answers on the loopback address and on this machine's own network address.
        val s = HttpServer.create(InetSocketAddress(0), 0)
        s.createContext("/health") { ex ->
            seen += ex.requestURI.path
            answer(ex, health.replace("BOOK-LAN", host))
        }
        s.createContext("/screenshot") { ex ->
            seen += ex.requestURI.path
            answer(ex, """{"ok":true,"hash":"h1","w":1280,"h":720,"bytes":10,"ms":4,"unchanged":false,"image_b64":"/9j/4A=="}""")
        }
        s.start()
        return s
    }

    private fun answer(ex: HttpExchange, body: String) {
        val bytes = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun at(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

    /**
     * This machine's own address on its network, when it has a private one (a CI runner in a container does): then a
     * LAN address really is what the app calls a LAN address, and [HttpPcRemote.onLan] can be asserted. Empty on a
     * machine whose only address is loopback.
     */
    private fun privateAddress(): String =
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .map { it.hostAddress.orEmpty() }
            .firstOrNull { PcEndpoints.isLan("http://$it:1") }
            .orEmpty()

    /** A client whose published addresses are [lanUrl] and [tunnelUrl], as the ntfy message would carry them. */
    private fun client(lanUrl: String, tunnelUrl: String) = HttpPcRemote(
        PcRemoteConfig(token = "test-token", autoDiscover = true),
        lookup = { PcEndpoints(lan = lanUrl, tunnel = tunnelUrl, host = "BOOK-LAN") },
    )

    /**
     * The address of a PC that is not on this network any more: a private address nothing answers on. That is the
     * case the short LAN wait exists for (the phone left the house), so it is what the timeout is measured on.
     */
    private fun noPcHere(): String = "http://192.168.255.254:8765"

    @Test fun theLanAddressIsUsedWhenItAnswersAndTheTunnelIsNeverAsked() = runBlocking {
        val remote = client(at(lan), at(tunnel))
        val health = remote.health().getOrThrow()
        assertEquals("BOOK-LAN", health.host)
        assertEquals(at(lan), remote.endpoint)
        assertEquals(listOf("/health"), lanSeen)
        assertTrue("the tunnel was asked: $tunnelSeen", tunnelSeen.isEmpty())
    }

    @Test fun aPcOnThisNetworkIsRecognisedAsSuch() = runBlocking {
        val own = privateAddress()
        if (own.isEmpty()) return@runBlocking
        val remote = client("http://$own:${lan.address.port}", at(tunnel))
        assertEquals("BOOK-LAN", remote.health().getOrThrow().host)
        assertTrue(remote.onLan)
        assertTrue(tunnelSeen.isEmpty())
    }

    @Test fun theTunnelTakesOverAtOnceWhenNoPcAnswersOnThisNetwork() = runBlocking {
        val started = System.currentTimeMillis()
        val remote = client(noPcHere(), at(tunnel))
        val health = remote.health().getOrThrow()
        val took = System.currentTimeMillis() - started
        assertEquals("BOOK-TUNNEL", health.host)
        assertFalse(remote.onLan)
        assertEquals(at(tunnel), remote.endpoint)
        // The short LAN wait (900 ms), not the six seconds a connection to a tunnel is given.
        assertTrue("took ${took}ms", took < 5_000)
        assertEquals(listOf("/health"), tunnelSeen)
    }

    @Test fun theAddressThatAnsweredIsUsedAgainWithoutLookingAnythingUp() = runBlocking {
        var lookups = 0
        val remote = HttpPcRemote(
            PcRemoteConfig(token = "test-token", autoDiscover = true),
            lookup = {
                lookups++
                PcEndpoints(lan = at(lan), tunnel = at(tunnel))
            },
        )
        remote.health().getOrThrow()
        remote.screenshot().getOrThrow()
        // One lookup for the first call and the same address for the second: the topic is not read on every request.
        assertEquals(1, lookups)
        assertEquals(listOf("/health", "/screenshot"), lanSeen)
    }

    @Test fun anOlderAgentThatPublishesOnlyATunnelStillWorks() = runBlocking {
        val remote = client("", at(tunnel))
        assertEquals("BOOK-TUNNEL", remote.health().getOrThrow().host)
        assertFalse(remote.onLan)
    }

    @Test fun theNewestMessageCarriesBothAddressesAndAnOlderOneOnlyTheTunnel() {
        val body = listOf(
            """{"event":"message","time":100,"message":"{\"url\":\"https://old-name.trycloudflare.com\",\"host\":\"PC\"}"}""",
            """{"event":"message","time":200,"message":"{\"url\":\"https://new-name.trycloudflare.com\",\"local_url\":\"http://192.168.0.12:8765\",\"host\":\"BOOK-87ES\"}"}""",
        ).joinToString("\n")
        val found = PcRemote.endpointsFrom(body)
        assertEquals("http://192.168.0.12:8765", found.lan)
        assertEquals("https://new-name.trycloudflare.com", found.tunnel)
        assertEquals("BOOK-87ES", found.host)
        assertEquals(listOf("http://192.168.0.12:8765", "https://new-name.trycloudflare.com"), found.addresses)

        val older = PcRemote.endpointsFrom(
            """{"event":"message","time":100,"message":"{\"url\":\"https://old-name.trycloudflare.com\"}"}""",
        )
        assertEquals("", older.lan)
        assertEquals("https://old-name.trycloudflare.com", older.tunnel)
        assertEquals(listOf("https://old-name.trycloudflare.com"), older.addresses)
    }

    @Test fun onlyAPrivateAddressIsTakenAsTheLanOne() {
        // A message naming a public address (an old field, a typo) is not treated as the PC beside the phone.
        val found = PcRemote.endpointsFrom(
            """{"event":"message","time":100,"message":"{\"url\":\"https://name.trycloudflare.com\",\"local_url\":\"http://8.8.8.8:8765\"}"}""",
        )
        assertEquals("", found.lan)
        assertTrue(PcEndpoints.isLan("http://192.168.1.20:8765"))
        assertTrue(PcEndpoints.isLan("http://10.0.0.7:8765"))
        assertTrue(PcEndpoints.isLan("http://172.16.3.4:8765"))
        // A path after the port is the usual case (every request names one), so it is still the PC's own network.
        assertTrue(PcEndpoints.isLan("http://192.168.0.12:8765/health?mode=turbo"))
        assertFalse(PcEndpoints.isLan("https://name.trycloudflare.com"))
        assertFalse(PcEndpoints.isLan("http://172.32.0.1:8765"))
        assertFalse(PcEndpoints.isLan("http://127.0.0.1:8765"))
    }

    @Test fun aTopicTypedInSettingsIsLookedInEvenWithTheLookupSwitchedOff() = runBlocking {
        // 자동 찾기 off but a topic named: the owner said where to look, so the address is read from there.
        var usedTopic = ""
        val remote = HttpPcRemote(
            PcRemoteConfig(token = "test-token", autoDiscover = false, topic = "picklepc-test"),
            lookup = {
                usedTopic = "asked"
                PcEndpoints(tunnel = at(tunnel))
            },
        )
        assertEquals("BOOK-TUNNEL", remote.health().getOrThrow().host)
        assertEquals("asked", usedTopic)
    }
}
