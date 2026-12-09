package com.phoneuse.virtual

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.phoneuse.i18n.tr
import com.phoneuse.virtual.adb.AdbLink
import com.phoneuse.virtual.adb.AdbPairingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        if (clean.length !in 6..8) {
            return@withContext Result.failure(IllegalArgumentException(tr("The pairing code is six digits.", "페어링 코드는 6자리예요.")))
        }
        AdbLink.pair(host, port, clean).mapCatching {
            try {
                AdbLink.connect()
                tr("Paired and connected. This needs no Shizuku.", "페어링하고 연결했어요. Shizuku 없이 동작해요.")
            } catch (e: Exception) {
                tr(
                    "Paired. The connect port was not found yet — turn wireless debugging off and on, then press Connect.",
                    "페어링은 됐어요. 연결 포트를 아직 못 찾았어요. 무선 디버깅을 껐다 켠 뒤 '연결'을 눌러 주세요.",
                )
            }
        }.recoverCatching { e -> throw IllegalStateException(pairMessage(e), e) }
    }

    /** Connects (or reconnects) with the pairing this phone already has. */
    suspend fun connect(): Result<String> = withContext(Dispatchers.IO) {
        try {
            AdbLink.connect()
            Result.success(tr("Connected to this phone's adb. Background mode can run.", "휴대폰 adb에 연결됐어요. 백그라운드 모드를 쓸 수 있어요."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException(pairMessage(e), e))
        }
    }

    /** Drops the pairing key; the next pairing starts fresh. */
    fun forget() = AdbLink.forget()

    private fun pairMessage(e: Throwable): String = when ((e as? AdbPairingException)?.reason) {
        AdbPairingException.Reason.WRONG_CODE -> tr("Wrong pairing code. Check the six digits and try again.", "페어링 코드가 맞지 않아요. 6자리를 다시 확인하세요.")
        AdbPairingException.Reason.CONNECT_FAILED -> tr(
            "Could not reach the pairing port. The dialog may have closed — open \"Pair device with pairing code\" again.",
            "페어링 포트에 닿지 않았어요. 페어링 창이 닫혔을 수 있어요. \"페어링 코드로 기기 페어링\"을 다시 여세요.",
        )
        AdbPairingException.Reason.TLS_FAILED -> tr("The phone refused the secure handshake. Try again.", "휴대폰이 보안 연결을 거절했어요. 다시 시도하세요.")
        AdbPairingException.Reason.NOT_LOCAL -> tr("That is not this phone's own address.", "이 휴대폰 자신의 주소가 아니에요.")
        else -> e.message ?: tr("Pairing failed.", "페어링에 실패했어요.")
    }

    /** Where the code is read: Developer options, wireless debugging, "Pair device with pairing code". */
    fun instructions(): String = tr(
        "1. Turn on Developer options > Wireless debugging.\n" +
            "2. Tap \"Pair device with pairing code\": a code and a port appear.\n" +
            "3. This screen finds the port (${PAIRING_SERVICE}); type the six-digit code and press Pair.\n" +
            "Pairing happens inside this app, so no computer and no Shizuku are needed.",
        "1. 개발자 옵션 > 무선 디버깅을 켜세요.\n" +
            "2. \"페어링 코드로 기기 페어링\"을 누르면 코드와 포트가 나와요.\n" +
            "3. 이 아래에서 포트를 찾아 드려요(${PAIRING_SERVICE}). 6자리 코드를 넣고 페어링을 누르세요.\n" +
            "페어링은 이 앱 안에서 끝나요. 컴퓨터도 Shizuku도 필요 없어요.",
    )
}
