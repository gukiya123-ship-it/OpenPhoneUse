/*
 * Ported from Mika (github.com/wangzan101/Mika), core/device/adb/AdbConnectPort.kt, Apache-2.0.
 * See licenses/THIRD_PARTY_NOTICES.md for the notice.
 */
package com.phoneuse.virtual.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** The connect port used last time (kept in the app's own storage). */
interface PortCache {
    fun load(): Int?
    fun save(port: Int)
}

/**
 * How many candidates each source gave on one attempt (not the ports themselves; for diagnostics).
 * [scanned] means this device was swept: [scanOpen] ports were open, of which [scanAdb] looked like adbd; [manual]
 * means the user's own port was tried this time.
 */
data class ConnectCandidates(
    val property: Int,
    val mdns: Int,
    val cache: Int,
    val connected: Boolean,
    val scanned: Boolean = false,
    val scanOpen: Int = 0,
    val scanAdb: Int = 0,
    val manual: Boolean = false,
)

/**
 * Finds this device's wireless debugging connect port and connects to it, stopping at the first port that works: the
 * one used last time, the system property (when readable), every port mDNS knows, a sweep of this device's own ports
 * (only when [scan] is given and nothing else worked), and the port the user typed ([manual]).
 *
 * mDNS alone is not enough: adbd registers its service only when wireless debugging is switched on, the registration
 * disappears when the mDNS daemon restarts, some networks block multicast, and stale ports can come back too — so
 * every port found is tried. A cached port that stopped working is refused quickly, hence it goes first. When the user
 * typed a port, nothing is swept (they typed it because sweeping found nothing) and that port is tried directly.
 *
 * A TLS rejection (UNAUTHORIZED, TLS_FAILED) does not always mean the key is wrong: on some builds another service
 * takes the first TLS handshake on the same port and refuses everyone, and the next connection reaches adbd. So the
 * same port is tried once more after [tlsRetryDelayMs], and only when every candidate failed and a port did reject us
 * is UNAUTHORIZED reported (asking for a new pairing). A port that rejected us does not stop the sweep: the cache,
 * the property and mDNS may hold old ports where a service answers but does not know this key while adbd has moved on.
 */
class AdbConnectPort(
    private val property: () -> Int?,
    private val finder: AdbServiceFinder,
    private val cache: PortCache,
    private val mdnsTimeoutMs: Long = 3_000,
    /** Reports the candidate counts once per attempt (connected or not). */
    private val report: (ConnectCandidates) -> Unit = {},
    private val scan: LocalPortScan? = null,
    /** The port the user typed this time; null when they did not. */
    private val manual: () -> Int? = { null },
    /** Called when a local sweep starts and ends (so a screen can say "searching this phone…"). */
    private val scanning: (Boolean) -> Unit = {},
    private val localHost: String = LOCALHOST,
    private val tlsRetryDelayMs: Long = 300,
) {
    /** Tries the candidates with [open] in order; throws UNAUTHORIZED when a port rejected us, else the last error. */
    suspend fun <T> connect(open: (host: String, port: Int) -> T): T {
        val tried = HashSet<AdbEndpoint>()
        val triedPorts = HashSet<Int>()
        var last: AdbConnectionException? = null
        var rejected: AdbConnectionException? = null
        val manualPort = manual()?.takeIf { it in 1..65535 }
        var scanResult: ScanResult? = null
        fun local(vararg ports: Int?) = ports.filterNotNull().map { AdbEndpoint(localHost, it) }
        val sources: List<suspend () -> List<AdbEndpoint>> = listOf(
            { local(cache.load()) },
            { local(property()) },
            { finder.findPorts(AdbServiceTypes.CONNECT, mdnsTimeoutMs).map { AdbEndpoint(localHost, it) } },
            {
                if (scan == null || manualPort != null) emptyList() else {
                    scanning(true)
                    try {
                        scan.scan(triedPorts).also { scanResult = it }.endpoints
                    } finally {
                        scanning(false)
                    }
                }
            },
            { local(manualPort) },
        )
        val counts = IntArray(sources.size)
        var connected = false
        try {
            for ((i, source) in sources.withIndex()) {
                // A source that cannot even be read (blocked property, mDNS not starting) counts as empty, not as a failure.
                val endpoints = try {
                    source()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                counts[i] = endpoints.size
                for (ep in endpoints) {
                    if (ep.port !in 1..65535 || !tried.add(ep)) continue
                    triedPorts += ep.port
                    var retried = false
                    while (true) {
                        try {
                            return open(ep.host, ep.port).also { cache.save(ep.port); connected = true }
                        } catch (e: AdbConnectionException) {
                            // An address-policy failure is not "this port is busy now": no other port, no automatic retry.
                            if (e.reason == AdbConnectionException.Reason.NOT_LOCAL) throw e
                            val tls = e.reason == AdbConnectionException.Reason.UNAUTHORIZED ||
                                e.reason == AdbConnectionException.Reason.TLS_FAILED
                            if (tls && !retried) {
                                retried = true
                                delay(tlsRetryDelayMs)
                                continue
                            }
                            if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) rejected = e
                            last = e
                            break
                        }
                    }
                }
            }
            throw rejected ?: last ?: AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no wireless debugging port found")
        } finally {
            val s = scanResult
            report(
                ConnectCandidates(
                    property = counts[1], mdns = counts[2], cache = counts[0], connected = connected,
                    scanned = s != null, scanOpen = s?.open ?: 0, scanAdb = s?.adb ?: 0, manual = manualPort != null,
                ),
            )
        }
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
    }
}
