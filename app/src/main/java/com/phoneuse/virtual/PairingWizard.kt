package com.phoneuse.virtual

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.phoneuse.i18n.tr
import com.phoneuse.virtual.adb.AdbLink
import com.phoneuse.virtual.adb.AdbPairingException
import com.phoneuse.virtual.adb.AdbServiceTypes
import com.phoneuse.virtual.adb.LocalHosts
import com.phoneuse.virtual.adb.NsdPortResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one-step wireless debugging setup: find the phone's own ADB pairing service, take the six-digit code the user
 * reads off Developer options, pair with it — and then connect, all inside this app.
 *
 * Android publishes two mDNS services while wireless debugging is on: `_adb-tls-pairing._tcp` (the pairing port, with
 * the code) and `_adb-tls-connect._tcp` (the connect port). Discovery here finds the endpoints to show; the pairing
 * itself is spoken by the app's own adb client (see [com.phoneuse.virtual.adb.AdbPairing]), so no `adb` binary and no
 * Shizuku are needed. The resulting connection is the shell user that the background display and input injection need.
 */
object PairingWizard {
    const val PAIRING_SERVICE = AdbServiceTypes.PAIRING
    const val CONNECT_SERVICE = AdbServiceTypes.CONNECT

    /** The address every pairing and connection is spoken to: the phone's own adbd, never a neighbour's. */
    const val LOCAL_HOST = "127.0.0.1"

    /**
     * One ADB endpoint the phone advertises. [local] is false for another phone on the same Wi-Fi advertising the
     * same service name; it is listed for the user to see but never paired with.
     */
    data class Endpoint(
        val name: String,
        val host: String,
        val port: Int,
        val pairing: Boolean,
        val local: Boolean = true,
    ) {
        val address: String get() = "$host:$port"
    }

    /**
     * Discovery in progress. [stop] ends it and with it every resolution still running; the caller keeps this and
     * calls [stop] when its screen goes away.
     */
    class Discovery internal constructor(
        val listeners: List<NsdManager.DiscoveryListener>,
        private val onStop: () -> Unit,
    ) {
        fun stop() = onStop()
    }

    /**
     * Starts looking for ADB endpoints; every one found is passed to [onFound], and every one that disappears while
     * discovery runs to [onLost] (a closed pairing window leaves nothing behind for the next attempt to fall into).
     *
     * Resolution is serialized: NsdManager answers a second `resolveService` with `FAILURE_ALREADY_ACTIVE` while a
     * callback of the first is still pending, and that failure is what used to hide the pairing port.
     */
    fun discover(
        context: Context,
        onFound: (Endpoint) -> Unit,
        onLost: (Endpoint) -> Unit = {},
    ): Discovery {
        val nsd = context.getSystemService(NsdManager::class.java)
            ?: return Discovery(emptyList()) {}
        val resolver = NsdPortResolver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val stopped = AtomicBoolean(false)
        // One entry per advertised service, so a lost service removes exactly what was shown for it.
        val shown = ConcurrentHashMap<String, Endpoint>()
        val listeners = ArrayList<NsdManager.DiscoveryListener>(2)
        for (type in listOf(PAIRING_SERVICE, CONNECT_SERVICE)) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onDiscoveryStopped(serviceType: String) {}

                override fun onServiceFound(info: NsdServiceInfo) {
                    if (stopped.get()) return
                    scope.launch {
                        val resolved = resolveOne(nsd, resolver, info) ?: return@launch
                        if (stopped.get()) return@launch
                        val endpoint = Endpoint(
                            name = info.serviceName ?: resolved.host,
                            host = resolved.host,
                            port = resolved.port,
                            pairing = type == PAIRING_SERVICE,
                            local = resolved.local,
                        )
                        shown[key(type, info)] = endpoint
                        onFound(endpoint)
                    }
                }

                override fun onServiceLost(info: NsdServiceInfo) {
                    val gone = shown.remove(key(type, info)) ?: return
                    onLost(gone)
                }
            }
            try {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                listeners += listener
            } catch (e: Exception) {
                // One service type unavailable (older builds): the other still works.
            }
        }
        return Discovery(listeners) {
            stopped.set(true)
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
            shown.clear()
            scope.cancel()
        }
    }

    /** A resolved endpoint: the address it answered on, and whether that address is this phone's own. */
    private class Resolved(val host: String, val port: Int, val local: Boolean)

    /**
     * Resolves one advertised service, one at a time (see [NsdPortResolver]). Null when it could not be resolved in
     * time — a service that is gone usually is.
     */
    private suspend fun resolveOne(nsd: NsdManager, resolver: NsdPortResolver, info: NsdServiceInfo): Resolved? {
        var host: String? = null
        var local = true
        val port = try {
            resolver.resolve { done ->
                val listener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        done.complete(null)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val address = serviceInfo.host
                        host = address?.hostAddress
                        local = LocalHosts.isLocal(address)
                        @Suppress("DEPRECATION")
                        done.complete(serviceInfo.port.takeIf { it in 1..65535 })
                    }
                }
                nsd.resolveService(info, listener)
                done.await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val address = host ?: return null
        val found = port ?: return null
        return Resolved(address, found, local)
    }

    private fun key(type: String, info: NsdServiceInfo): String = type + "|" + info.serviceName

    /** Whether this phone has been paired with its own adbd before (the device may still have revoked it). */
    fun paired(): Boolean = AdbLink.isPaired()

    /** Whether the app's own adb connection is up right now. */
    fun connected(): Boolean = AdbLink.isConnected()

    /** Why the last pairing or connection failed, or null. */
    fun lastError(): String? = AdbLink.lastError

    /**
     * Pairs with the endpoint using the six-digit code, then connects to the phone's adbd on the connect port and
     * leaves the connection ready for the background display. A pairing that works but a connection that does not is
     * reported as such: the code was right, the port is the thing to look at.
     */
    suspend fun pair(host: String, port: Int, code: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = code.filter(Char::isDigit)
        if (clean.length != 6) {
            return@withContext Result.failure(IllegalArgumentException(tr("The pairing code is six digits.", "페어링 코드는 6자리예요.")))
        }
        AdbLink.pair(host, port, clean).mapCatching {
            try {
                AdbLink.connect()
                tr("Paired and connected. This needs no Shizuku.", "페어링하고 연결했어요. Shizuku 없이 동작해요.")
            } catch (e: Exception) {
                throw AdbConnectAfterPairException(e)
            }
        }.recoverCatching { e ->
            if (e is AdbConnectAfterPairException) {
                throw IllegalStateException(
                    tr(
                        "Paired, but the connection port was not found. Turn wireless debugging off and on, then press Connect.",
                        "페어링은 됐는데 연결 포트를 못 찾았어요. 무선 디버깅을 껐다 켠 뒤 '연결'을 눌러 주세요.",
                    ),
                    e,
                )
            }
            throw IllegalStateException(describe(e), e)
        }
    }

    /** Connects (or reconnects) with the pairing this phone already has. */
    suspend fun connect(): Result<String> = withContext(Dispatchers.IO) {
        try {
            AdbLink.connect()
            Result.success(tr("Connected to this phone's adb. Background mode can run.", "휴대폰 adb에 연결됐어요. 백그라운드 모드를 쓸 수 있어요."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(describe(e), e))
        }
    }

    /** Drops the pairing key; the next pairing starts fresh. */
    fun forget() = AdbLink.forget()

    /** A pairing that succeeded followed by a connection that did not: kept apart from a pairing failure. */
    internal class AdbConnectAfterPairException(cause: Throwable) : Exception(cause)

    /**
     * The line to show the user for a failed pairing or connection: what went wrong, in the user's language, with the
     * technical reason appended when there is one (so a screenshot of the dialog is enough to see why).
     */
    fun describe(e: Throwable?): String {
        if (e == null) return tr("Pairing failed.", "페어링에 실패했어요.")
        val reason = (e as? AdbPairingException)?.reason
        val plain = when (reason) {
            AdbPairingException.Reason.WRONG_CODE ->
                tr("Wrong pairing code. Check the six digits and try again.", "페어링 코드가 맞지 않아요. 6자리를 다시 확인하세요.")
            AdbPairingException.Reason.CONNECT_FAILED ->
                tr(
                    "Could not reach the pairing port. The dialog may have closed — open \"Pair device with pairing code\" again.",
                    "페어링 포트에 닿지 않았어요. 페어링 창이 닫혔을 수 있어요. \"페어링 코드로 기기 페어링\"을 다시 여세요.",
                )
            AdbPairingException.Reason.TLS_FAILED ->
                tr("The phone refused the secure handshake. Try again.", "휴대폰이 보안 연결을 거절했어요. 다시 시도하세요.")
            AdbPairingException.Reason.NOT_LOCAL ->
                tr("That is not this phone's own address.", "이 휴대폰 자신의 주소가 아니에요.")
            AdbPairingException.Reason.PROTOCOL ->
                tr("The phone answered in a way this app does not understand. Try again.", "휴대폰이 알아볼 수 없는 응답을 보냈어요. 다시 시도하세요.")
            null -> e.message ?: e.toString()
        }
        val detail = e.message ?: AdbLink.lastError
        return if (detail != null && detail.isNotBlank() && detail != plain) "$plain ($detail)" else plain
    }

    /** Where the code is read: Developer options, wireless debugging, "Pair device with pairing code". */
    fun instructions(): String = tr(
        "1. Turn on Developer options > Wireless debugging.\n" +
            "2. Tap \"Pair device with pairing code\": a code and a port appear.\n" +
            "3. With accessibility on, that window is read and paired on the spot — or type the code here, or send it from the notification.\n" +
            "Pairing happens inside this app, so no computer and no Shizuku are needed.",
        "1. 개발자 옵션 > 무선 디버깅을 켜세요.\n" +
            "2. \"페어링 코드로 기기 페어링\"을 누르면 코드와 포트가 나와요.\n" +
            "3. 접근성이 켜져 있으면 그 창을 읽어 바로 페어링해요. 아니면 여기에 코드를 넣거나 알림에서 보내세요.\n" +
            "페어링은 이 앱 안에서 끝나요. 컴퓨터도 Shizuku도 필요 없어요.",
    )

    /** Where the port is when mDNS does not show it: the "IP address & Port" line of the same window. */
    fun portHint(): String = tr(
        "Port not found? Type the 5-digit port from \"IP address & Port\" above.",
        "포트를 못 찾았나요? 위의 \"IP 주소 및 포트\"에 있는 5자리 포트를 직접 넣어도 돼요.",
    )
}
