package com.phoneuse.virtual

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.phoneuse.i18n.tr
import com.phoneuse.virtual.adb.AdbLink
import com.phoneuse.virtual.adb.AdbPairingException
import com.phoneuse.virtual.adb.AdbServiceTypes
import com.phoneuse.virtual.adb.NsdAdbServiceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How one pairing turned out: [message] is the line to show, [detail] the technical reason when there is one. */
data class PairingResult(
    val ok: Boolean,
    val message: String,
    val detail: String? = null,
    val port: Int? = null,
)

/**
 * Pairs with this phone's own adbd and connects, from wherever the code came: the pairing window the accessibility
 * service read, the notification's reply field, or the pairing dialog.
 *
 * The port is the one read on screen when there is one; when that port is stale, or the screen did not show it, the
 * pairing service is looked up over mDNS (`_adb-tls-pairing._tcp`) and every port found is tried. A wrong code stops
 * the whole attempt — the pairing service answered, so another port cannot help — while an unreachable port only
 * moves on to the next candidate.
 */
object AdbAutoPair {
    private const val TAG = "PhoneUsePairing"

    /** The pairing window was read by the accessibility service. */
    const val SOURCE_ACCESSIBILITY = "accessibility"

    /** The user sent the code from the notification's reply field. */
    const val SOURCE_NOTIFICATION = "notification"

    /** The user typed the code into the pairing dialog. */
    const val SOURCE_SCREEN = "screen"

    private const val MDNS_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One pairing at a time: two TLS handshakes with the same adbd would each spend the code. */
    private val gate = Mutex()

    private val _running = MutableStateFlow(false)

    /** Whether a pairing is in progress right now, for whatever screen wants to show it. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _last = MutableStateFlow<PairingResult?>(null)

    /** The last result, whoever asked for it. */
    val last: StateFlow<PairingResult?> = _last.asStateFlow()

    /** Pairs and connects in the background, then tells the user in the notification shade (and a toast if it can). */
    fun start(context: Context, port: Int?, code: String, source: String): Job {
        val app = context.applicationContext
        if (source != SOURCE_SCREEN) PairingNotifier.showWorking(app)
        return scope.launch {
            val result = pairAndConnect(app, port, code)
            _last.value = result
            Log.i(TAG, "pairing from $source: ${if (result.ok) "connected on port ${result.port}" else "failed (${result.message})"}")
            when (source) {
                SOURCE_ACCESSIBILITY -> {
                    PairingNotifier.showResult(app, result, auto = true)
                    toast(app, result.message)
                }
                SOURCE_NOTIFICATION -> PairingNotifier.showResult(app, result, auto = false)
                else -> Unit
            }
        }
    }

    /** Pairs with [port] (or the ports mDNS finds) using [code] and connects. Safe to call from any thread. */
    suspend fun pairAndConnect(context: Context, port: Int?, code: String): PairingResult = gate.withLock {
        val clean = code.filter(Char::isDigit)
        if (clean.length != 6) {
            return@withLock PairingResult(
                false,
                tr("The pairing code is six digits.", "페어링 코드는 6자리예요."),
            )
        }
        _running.value = true
        try {
            AdbLink.init(context)
            val first = port?.takeIf { it in 1..65535 }?.let { listOf(it) }.orEmpty()
            var pairedPort: Int? = null
            var failure: Throwable? = null

            for (candidate in first) {
                val attempt = AdbLink.pair(PairingWizard.LOCAL_HOST, candidate, clean)
                if (attempt.isSuccess) {
                    pairedPort = candidate
                    break
                }
                failure = attempt.exceptionOrNull() ?: failure
                // The pairing service itself answered: the code is what is wrong, no other port will do.
                if (wrongCode(failure)) break
            }

            if (pairedPort == null && !wrongCode(failure)) {
                val found = runCatching {
                    NsdAdbServiceFinder(context).findPorts(AdbServiceTypes.PAIRING, MDNS_MS)
                }.getOrDefault(emptyList())
                for (candidate in found) {
                    if (candidate in first) continue
                    val attempt = AdbLink.pair(PairingWizard.LOCAL_HOST, candidate, clean)
                    if (attempt.isSuccess) {
                        pairedPort = candidate
                        break
                    }
                    failure = attempt.exceptionOrNull() ?: failure
                    if (wrongCode(failure)) break
                }
            }

            if (pairedPort == null) {
                val message = PairingWizard.describe(failure)
                return@withLock PairingResult(false, message, AdbLink.lastError)
            }

            return@withLock try {
                AdbLink.connect()
                PairingResult(
                    true,
                    tr("Paired and connected. This needs no Shizuku.", "페어링하고 연결했어요. Shizuku 없이 동작해요."),
                    port = pairedPort,
                )
            } catch (e: Exception) {
                PairingResult(
                    false,
                    tr(
                        "Paired, but the connection port was not found. Turn wireless debugging off and on, then press Connect.",
                        "페어링은 됐는데 연결 포트를 못 찾았어요. 무선 디버깅을 껐다 켠 뒤 '연결'을 눌러 주세요.",
                    ) + " " + (e.message ?: ""),
                    AdbLink.lastError,
                    pairedPort,
                )
            }
        } catch (e: Exception) {
            PairingResult(false, PairingWizard.describe(e), AdbLink.lastError)
        } finally {
            _running.value = false
        }
    }

    private fun wrongCode(e: Throwable?): Boolean =
        (e as? AdbPairingException)?.reason == AdbPairingException.Reason.WRONG_CODE

    /** A toast where the app may show one (it is dropped while the app is in the background, which is fine). */
    private fun toast(context: Context, message: String) {
        val main = Handler(Looper.getMainLooper())
        main.post { runCatching { Toast.makeText(context, message, Toast.LENGTH_LONG).show() } }
    }
}
