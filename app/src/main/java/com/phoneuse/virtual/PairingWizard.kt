package com.phoneuse.virtual

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one-step wireless debugging setup: find the phone's own ADB pairing service, take the six-digit code the user
 * reads off Developer options, and pair with it.
 *
 * Android publishes two mDNS services while wireless debugging is on: `_adb-tls-pairing._tcp` (the pairing port, with
 * the code) and `_adb-tls-connect._tcp` (the connect port). This finds them and runs `adb pair` / `adb connect`
 * through the shell user ([ShellAccess]); a phone without the `adb` binary says so instead of pretending.
 *
 * Pairing is what unlocks the shell user without a cable — Shizuku's own wireless mode does the same thing — and the
 * shell user is what the background display and input injection need.
 */
object PairingWizard {
    const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
    const val CONNECT_SERVICE = "_adb-tls-connect._tcp"

    /** One ADB endpoint the phone advertises. */
    data class Endpoint(val name: String, val host: String, val port: Int, val pairing: Boolean) {
        val address: String get() = "$host:$port"
    }

    /**
     * Starts looking for ADB endpoints; every one found is passed to [onFound]. Returns the listeners so the caller
     * can stop them ([NsdManager.stopServiceDiscovery]).
     */
    fun discover(context: Context, onFound: (Endpoint) -> Unit): List<NsdManager.DiscoveryListener> {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val started = ArrayList<NsdManager.DiscoveryListener>(2)
        for (type in listOf(PAIRING_SERVICE, CONNECT_SERVICE)) {
            val listener = listener(nsd, type, onFound)
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                started += listener
            } catch (e: Exception) {
                // One service type unavailable (older builds): the other still works.
            }
        }
        return started
    }

    /** A listener for one service type; NsdManager allows each listener only one discovery at a time. */
    private fun listener(nsd: NsdManager, type: String, onFound: (Endpoint) -> Unit) =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onServiceFound(info: NsdServiceInfo) {
                nsd.resolveService(
                    info,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            val host = serviceInfo.host?.hostAddress ?: return
                            onFound(Endpoint(serviceInfo.serviceName, host, serviceInfo.port, type == PAIRING_SERVICE))
                        }
                    },
                )
            }
        }

    /** Whether the shell has an `adb` binary to pair with (most phones do not; Shizuku's wireless mode does). */
    suspend fun adbAvailable(): Boolean =
        ShellAccess.exec("command -v adb || ls /system/bin/adb /data/local/tmp/adb 2>/dev/null | head -n 1", 8_000)
            .output.trim().isNotEmpty()

    /** Pairs with the endpoint using the six-digit code; the phone then trusts this host. */
    suspend fun pair(host: String, port: Int, code: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = code.filter(Char::isDigit)
        if (clean.length !in 6..8) {
            return@withContext Result.failure(IllegalArgumentException(tr("The pairing code is six digits.", "페어링 코드는 6자리예요.")))
        }
        val result = ShellAccess.exec("adb pair $host:$port $clean", 30_000)
        if (result.ok || "Successfully paired" in result.output) {
            Result.success(result.output.trim())
        } else {
            Result.failure(IllegalStateException(result.output.trim().ifBlank { "pairing failed" }))
        }
    }

    /** Connects to the endpoint the phone advertises for connections. */
    suspend fun connect(host: String, port: Int): Result<String> = withContext(Dispatchers.IO) {
        val result = ShellAccess.exec("adb connect $host:$port", 20_000)
        if (result.ok || "connected" in result.output) {
            Result.success(result.output.trim())
        } else {
            Result.failure(IllegalStateException(result.output.trim().ifBlank { "connect failed" }))
        }
    }

    /** Where the code is read: Developer options, wireless debugging, "Pair device with pairing code". */
    fun instructions(): String = tr(
        "1. Turn on Developer options > Wireless debugging.\n" +
            "2. Tap \"Pair device with pairing code\": a code and a port appear.\n" +
            "3. This screen finds the port (${PAIRING_SERVICE}); type the six-digit code and press Pair.\n" +
            "Shizuku's own \"Wireless debugging\" button does the same thing if you already have Shizuku.",
        "1. 개발자 옵션 > 무선 디버깅을 켜세요.\n" +
            "2. \"페어링 코드로 기기 페어링\"을 누르면 코드와 포트가 나와요.\n" +
            "3. 이 아래에서 포트를 찾아 드려요(${PAIRING_SERVICE}). 6자리 코드를 넣고 페어링을 누르세요.\n" +
            "Shizuku가 이미 있다면 Shizuku의 \"무선 디버깅\" 버튼도 같은 일을 해요.",
    )
}
