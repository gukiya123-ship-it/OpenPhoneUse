package com.phoneuse.pc

import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * The user's own PC, reached through the PC remote agent (`pc-agent.py`, https://github.com/gukiya123-ship-it/pc-remote).
 *
 * The agent opens a `trycloudflare.com` tunnel and publishes its address to a private ntfy.sh topic; the app either
 * uses an address the user typed or finds the newest one in that topic. Every request carries the agent's Bearer
 * token (`Authorization: Bearer <token>`), and `/health` also answers only with it.
 *
 * Aside rides on the same agent: `/aside/run` starts the PC's `aside.exe` with a prompt and returns a job id,
 * `/aside/status` returns new output lines since an offset, `/aside/stop` ends the process tree. Nothing here
 * touches the phone's screen.
 */
data class PcRemoteConfig(
    /** The address the user typed; empty = find one in the ntfy topic. */
    val url: String = "",
    /** The agent's Bearer token; empty = the personal build's own default (see [PcRemote.defaultToken]). */
    val token: String = "",
    /** Look the address up in the ntfy topic when none is typed (and again when the tunnel moved). */
    val autoDiscover: Boolean = true,
    /**
     * The ntfy topic the agent publishes its addresses to; empty = the personal build's own (see
     * [PcRemote.defaultTopic]). A topic typed in Settings wins, so the owner can move the agent to another one.
     */
    val topic: String = "",
) {
    /** True when this config can reach a PC at all: an address, the lookup switched on, or a topic to look in. */
    val usable: Boolean get() = url.isNotBlank() || autoDiscover || topic.isNotBlank()
}

/**
 * The addresses one agent published (v0.0.76): `lan` is the PC's own address on the local network
 * (`http://192.168.x.x:8765`, no tunnel, about a millisecond away on the same Wi-Fi) and `tunnel` is its
 * cloudflared address for anywhere else. A message from an older agent carries only the tunnel, so `lan` is empty
 * then and nothing changes for it.
 */
data class PcEndpoints(
    val lan: String = "",
    val tunnel: String = "",
    val host: String = "",
) {
    /** The addresses to try, in the order they should be tried: the LAN one first. */
    val addresses: List<String> get() = listOf(lan, tunnel).filter { it.isNotBlank() }.distinct()

    val empty: Boolean get() = addresses.isEmpty()

    companion object {
        /** Only a private IPv4 address of the owner's own network is a LAN address; anything else is not tried. */
        private val LAN = Regex(
            """^http://(10\.\d{1,3}|192\.168|172\.(1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}:\d{2,5}(/.*)?$""",
        )

        fun isLan(url: String): Boolean = LAN.matches(url.trim().trimEnd('/'))
    }
}

/** What `/health` says: the PC's name, the agent version, whether Aside is installed there and the screen size. */
data class PcHealth(
    val host: String,
    val agentVersion: String,
    val asideAvailable: Boolean,
    val asidePath: String,
    /** The primary screen's pixels, so a coordinate read off the picture can be turned back into one. */
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
) {
    /** e.g. "BOOK-87ES0N5KKA · 에이전트 3.4.4 · 어사이드 준비됨" (the settings row's one line). */
    fun summary(): String = listOfNotNull(
        host.ifBlank { null },
        agentVersion.takeIf { it.isNotBlank() }?.let { tr("agent $it", "에이전트 $it") },
        if (asideAvailable) tr("Aside ready", "어사이드 준비됨") else tr("Aside not installed", "어사이드 없음"),
    ).joinToString(" · ")
}

/** `/screenshot`'s answer: the PC's screen as a JPEG, or only a hash when it did not change since `since`. */
data class PcScreen(
    /** The picture; null when the agent said the screen is unchanged (the `since` hash matched). */
    val jpeg: ByteArray?,
    /** The picture's own pixels (not the monitor's), which is the frame a tap's fractions are read off. */
    val width: Int,
    val height: Int,
    val hash: String,
    val mode: String,
    val bytes: Int,
    val ms: Int,
)

/**
 * One direct control action's answer: where the pointer ended up, and the screen the agent sent back with it
 * (a click, scroll, key or window action carries a fresh picture unless it was asked not to).
 */
data class PcAction(
    /** click, scroll, drag, type, hotkey, window, url, clipboard or file. */
    val kind: String,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val hash: String = "",
    /** True when the screen is identical to the hash the request named: the picture is left out. */
    val unchanged: Boolean = false,
    val jpeg: ByteArray? = null,
    /** What the PC said it did, when that says more than the coordinates (a window title, the method, a URL). */
    val detail: String = "",
)

/** One open window of `/windows`. */
data class PcWindow(
    val id: Long,
    val title: String,
    val process: String,
    val minimized: Boolean,
    val foreground: Boolean,
)

/** `/windows`'s answer: the visible windows, the active one first. */
data class PcWindows(
    val windows: List<PcWindow>,
    val count: Int,
    val foreground: Long,
    val truncated: Boolean,
)

/** One entry of `/files/search`. */
data class PcFile(
    val name: String,
    /** The path below the root the search started in (`Download\x`, `Documents\보고서.docx`). */
    val rel: String,
    val directory: Boolean,
    val size: Long,
    val modified: String,
)

/** `/files/search`'s answer. */
data class PcFiles(
    val entries: List<PcFile>,
    val count: Int,
    val scanned: Int,
    val truncated: Boolean,
)

/** `/clipboard`'s answer: the PC's clipboard text. */
data class PcClipboard(val text: String, val length: Int, val truncated: Boolean)

/** A scalar as text, whatever JSON type it came as (`512`, `"512"` and `true` all read); null when absent. */
private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

/** A base64 JPEG of the answer, decoded; null when the PC left the picture out (unchanged) or it is empty. */
private fun JsonObject.picture(key: String): ByteArray? =
    text(key)?.takeIf { it.isNotEmpty() }?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

/** `/shell`'s answer: what the command printed and its exit code. */
data class PcShell(val stdout: String, val stderr: String, val exitCode: Int?)

/** `/aside/run`'s answer: the job to poll. */
data class PcJob(val jobId: String, val state: String)

/** `/aside/status`'s answer: the state and the output lines from [offset] on. */
data class PcJobState(
    val jobId: String,
    val state: String,
    val running: Boolean,
    val exitCode: Int?,
    val sessionId: String,
    val elapsed: Double,
    val lines: List<String>,
    val next: Int,
    val total: Int,
    val error: String,
)

/** A failure the PC agent answered with, or a failure to reach it at all ([unreachable]). */
class PcRemoteException(message: String, val unreachable: Boolean = false) : Exception(message)

/** The PC agent as this app uses it; [HttpPcRemote] for real, a fake in tests. */
interface PcRemote {
    /** The address a call would use now: the typed one, or the last one found. */
    val endpoint: String

    suspend fun health(): Result<PcHealth>

    /** The PC's screen as a JPEG (`/screenshot`); [since] leaves the picture out when the screen is unchanged. */
    suspend fun screenshot(mode: String = "turbo", since: String = ""): Result<PcScreen>

    /** A click at [x]·[y], fractions of the screen (0..1). [button] is left, right or double. */
    suspend fun click(x: Double, y: Double, button: String = "left", shot: Boolean = true): Result<PcAction>

    /** The wheel by [dy] notches (positive = up); [x]·[y] move the pointer there first. */
    suspend fun scroll(dy: Int, x: Double? = null, y: Double? = null, shot: Boolean = true): Result<PcAction>

    /** Left-button drag from one point to another, both fractions of the screen. */
    suspend fun drag(fromX: Double, fromY: Double, toX: Double, toY: Double, shot: Boolean = true): Result<PcAction>

    /** Types [text] into the focused field (pasted, so anything non-ASCII works); [enter] presses Enter after it. */
    suspend fun typeText(text: String, enter: Boolean = false, shot: Boolean = true): Result<PcAction>

    /** v0.0.84 pc-remote 3.7.0: typing through POST /input/type (ASCII via SendInput, Korean etc. via clipboard). */
    suspend fun inputType(text: String, enter: Boolean = false, shot: Boolean = true): Result<PcAction> = typeText(text, enter, shot)

    /** v0.0.84 pc-remote 3.7.0: POST /input/mouse — click, double_click, right_click, move, scroll or drag. */
    suspend fun mouse(
        action: String,
        x: Double? = null,
        y: Double? = null,
        coordMode: String = "norm",
        delta: Int? = null,
        toX: Double? = null,
        toY: Double? = null,
    ): Result<String> = Result.failure(PcRemoteException("mouse input is not available on this PC agent"))

    /** v0.0.84 pc-remote 3.7.0: POST /input/key — a key combo such as ctrl+f, enter, alt+tab, win+r. */
    suspend fun inputKey(keys: String, count: Int = 1): Result<String> =
        Result.failure(PcRemoteException("key input is not available on this PC agent"))

    /** v0.0.84 pc-remote 3.7.0: POST /app/launch — starts an app by its Start-menu name or app id. */
    suspend fun launchApp(name: String = "", appId: String = ""): Result<String> =
        Result.failure(PcRemoteException("app launch is not available on this PC agent"))

    /** Presses [keys] together, e.g. ["ctrl", "s"]; one key is a plain press. */
    suspend fun hotkey(keys: List<String>, shot: Boolean = true): Result<PcAction>

    /** The visible windows of the PC, the active one first. */
    suspend fun windows(limit: Int = 80): Result<PcWindows>

    /** focus, minimize, maximize, restore or close the window [id]. */
    suspend fun windowAction(id: Long, action: String, shot: Boolean = true): Result<PcAction>

    /** Opens [url] in the PC's browser; anything that is not an address is searched with [engine]. */
    suspend fun openUrl(url: String, engine: String = "naver"): Result<PcAction>

    /** One command on the PC ([shell] = cmd or powershell), at most [timeout] seconds (1..8). */
    suspend fun shell(cmd: String, shell: String = "cmd", timeout: Int = 8): Result<PcShell>

    /** The PC's clipboard text. */
    suspend fun clipboardGet(): Result<PcClipboard>

    /** Puts [text] on the PC's clipboard; [paste] also presses Ctrl+V where the cursor is. */
    suspend fun clipboardSet(text: String, paste: Boolean = false): Result<PcAction>

    /** Finds files by name under [root] (desktop, downloads, documents, home, pickleremote). */
    suspend fun searchFiles(root: String = "desktop", query: String, max: Int = 40, depth: Int = 4): Result<PcFiles>

    /** Opens a file or folder with the PC's own program for it. */
    suspend fun openFile(root: String, path: String): Result<PcAction>

    suspend fun runAside(
        prompt: String,
        model: String = "",
        permission: String = "guard",
        resumeId: String = "",
        effort: String = "",
    ): Result<PcJob>
    suspend fun status(jobId: String = "", offset: Int = 0, limit: Int = 600): Result<PcJobState>
    suspend fun stop(jobId: String = ""): Result<String>

    companion object {
        const val NTFY_BASE = "https://ntfy.sh"

        /**
         * How long an address of the PC's own network is waited for (v0.0.76): it either answers at once or the
         * phone is on another network, and the tunnel takes over.
         */
        const val LAN_CONNECT_MS = 900

        /**
         * The topic the agent publishes its addresses to (pc-agent.py: SYNC_TOPIC), and the agent's built-in token
         * (`DEFAULT_TOKEN` there). Neither is in this repository (v0.0.76): both come from local.properties into
         * BuildConfig, so a personal build knows them and a public build ships with both empty, reading them from
         * Settings instead.
         */
        fun defaultTopic(): String = runCatching { com.phoneuse.BuildConfig.PC_SYNC_TOPIC.ifBlank { com.phoneuse.app.PersonalSeed.get("pc.syncTopic") } }.getOrDefault("")

        fun defaultToken(): String = runCatching { com.phoneuse.BuildConfig.PC_TOKEN.ifBlank { com.phoneuse.app.PersonalSeed.get("pc.token") } }.getOrDefault("")

        /** v0.0.84: the PC's own tailnet address (personal.properties `pc.url`), used when Settings has no address. */
        fun defaultUrl(): String = runCatching {
            com.phoneuse.BuildConfig.PC_URL.ifBlank { com.phoneuse.app.PersonalSeed.get("pc.url") }
        }.getOrDefault("").trim().trimEnd('/')

        /** The topic to read: the one typed in Settings, else the personal build's own. */
        fun topicOf(typed: String = ""): String = typed.trim().ifBlank { defaultTopic() }

        /** The address the PWA ignores: cloudflared's API host, never the tunnel. */
        private const val NOT_A_TUNNEL = "https://api.trycloudflare.com"
        private val TUNNEL = Regex("""https://[a-z0-9][a-z0-9-]*\.trycloudflare\.com""")

        /** The newest tunnel address in the ntfy topic; a [PcRemoteException] when there is none. */
        suspend fun discover(token: String = "", topic: String = ""): String = discoverAll(token, topic).tunnel

        /**
         * Both addresses the newest message in the topic carries (v0.0.76): the PC's LAN address and its tunnel,
         * so a phone on the same Wi-Fi goes straight to the PC and only a phone elsewhere pays for the tunnel. A
         * message from an agent older than this build has no LAN field: its tunnel is used, as before.
         */
        suspend fun discoverAll(token: String = "", topic: String = ""): PcEndpoints = withContext(Dispatchers.IO) {
            val room = topicOf(topic)
            if (room.isBlank()) {
                throw PcRemoteException(
                    tr(
                        "No PC address store is set. Enter the topic or the address in Settings › PC remote.",
                        "PC 주소 저장소(ntfy 토픽)가 없어요. 설정 › PC 원격제어에서 토픽이나 주소를 넣어 주세요.",
                    ),
                )
            }
            val url = "${NTFY_BASE}/${room}/json?poll=1&since=all"
            val body = try {
                request(url, token = null, body = null, timeoutMs = 12_000)
            } catch (e: Exception) {
                throw PcRemoteException(
                    tr("Couldn't read the PC address store (ntfy): ${e.message}", "PC 주소 저장소(ntfy)를 읽지 못했어요: ${e.message}"),
                    unreachable = true,
                )
            }
            val best = endpointsFrom(body)
            if (best.empty) {
                throw PcRemoteException(
                    tr(
                        "The PC hasn't published its address yet. Check that the PC is on and pc-agent.py is running.",
                        "PC가 아직 주소를 올리지 않았어요. PC 전원과 pc-agent.py 실행을 확인해 주세요.",
                    ),
                )
            }
            best
        }

        /**
         * The newest message of an ntfy poll as addresses (v0.0.76): `url` is the tunnel and `local_url` the PC's
         * own address on its network, so a phone beside the PC can go straight to it. A message from an agent older
         * than this build has no LAN field and reads exactly as before, and the cloudflared API host is never a
         * tunnel. Kept pure so a test can read the exact payload the agent sends.
         */
        internal fun endpointsFrom(body: String): PcEndpoints {
            var bestTime = -1L
            var best = PcEndpoints()
            body.lineSequence().forEach { line ->
                if (line.isBlank()) return@forEach
                val event = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEach
                if (event["event"]?.jsonPrimitive?.contentOrNull != "message") return@forEach
                val message = runCatching { Json.parseToJsonElement(event["message"]?.jsonPrimitive?.contentOrNull.orEmpty()).jsonObject }.getOrNull()
                    ?: return@forEach
                val found = message["url"]?.jsonPrimitive?.contentOrNull?.trim()?.trimEnd('/').orEmpty()
                // The PC's own address on its network, sent beside the tunnel (pc-agent.py `local_url`).
                val lan = listOf("local_url", "lan_url", "local")
                    .firstNotNullOfOrNull { key -> message[key]?.jsonPrimitive?.contentOrNull?.trim()?.trimEnd('/') }
                    ?.takeIf { PcEndpoints.isLan(it) }
                    .orEmpty()
                val tunnel = found.takeIf { it.isNotEmpty() && it != NOT_A_TUNNEL && TUNNEL.matches(it) }.orEmpty()
                if (tunnel.isEmpty() && lan.isEmpty()) return@forEach
                val time = event["time"]?.jsonPrimitive?.longOrNull ?: 0L
                if (time > bestTime) {
                    bestTime = time
                    best = PcEndpoints(lan = lan, tunnel = tunnel, host = message["host"]?.jsonPrimitive?.contentOrNull.orEmpty())
                }
            }
            return best
        }

        /**
         * One HTTP call. A non-2xx answer becomes a [PcRemoteException] carrying the agent's own `error` line; a
         * connection failure is marked [PcRemoteException.unreachable] so the caller can look the tunnel up again.
         */
        internal fun request(
            url: String,
            token: String?,
            body: String?,
            timeoutMs: Int = 20_000,
            /** How long to wait for the connection itself: short for a LAN address that is not there. */
            connectMs: Int? = null,
        ): String {
            var connection: HttpURLConnection? = null
            try {
                // v0.0.76: a LAN address either answers at once or is not reachable from here (the phone is on
                // another network), so it never holds a call up for the six seconds a tunnel may need.
                val connect = connectMs ?: if (PcEndpoints.isLan(url)) LAN_CONNECT_MS else 6_000
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = connect.coerceIn(200, 60_000)
                    readTimeout = timeoutMs
                    if (token != null) setRequestProperty("Authorization", "Bearer " + com.phoneuse.app.KeyText.key(token))
                    if (body != null) {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    setRequestProperty("Accept", "application/json")
                }
                if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                val said = runCatching {
                    Json.parseToJsonElement(text).jsonObject
                }.getOrNull()
                if (code !in 200..299) {
                    throw PcRemoteException(
                        said?.get("error")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                            ?: "PC agent answered HTTP $code",
                        unreachable = code == 401 || code >= 500,
                    )
                }
                // A refusal the agent sent with 200 anyway is still a refusal, not an empty answer.
                if (said?.get("ok")?.jsonPrimitive?.booleanOrNull == false) {
                    throw PcRemoteException(
                        said["error"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "the PC refused the request",
                    )
                }
                return text
            } catch (e: PcRemoteException) {
                throw e
            } catch (e: Exception) {
                throw PcRemoteException(
                    tr("Couldn't reach the PC: ${e.message}", "PC에 닿지 못했어요: ${e.message}"),
                    unreachable = true,
                )
            } finally {
                connection?.disconnect()
            }
        }
    }
}

/** [PcRemote] over HTTP: a typed address, else the PC's LAN address first and its tunnel after it. */
class HttpPcRemote(
    private val config: PcRemoteConfig,
    /** How the addresses are looked up; a test hands its own. Null: the ntfy topic. */
    private val lookup: (suspend () -> PcEndpoints)? = null,
) : PcRemote {
    @Volatile private var found: PcEndpoints = PcEndpoints()
    @Volatile private var foundAt: Long = 0L

    /** The address that answered last (the LAN one on the same Wi-Fi), so the next call skips the search. */
    @Volatile private var active: String = ""
    @Volatile private var activeAt: Long = 0L

    /** True when the last call was answered by the PC's own LAN address rather than the tunnel. */
    val onLan: Boolean get() = active.isNotEmpty() && PcEndpoints.isLan(active)

    override val endpoint: String get() = config.url.trim().trimEnd('/').ifBlank { PcRemote.defaultUrl() }.ifBlank { active.ifBlank { found.tunnel.ifBlank { found.lan } } }

    private fun typedUrl(): String = config.url.trim().trimEnd('/').ifBlank { PcRemote.defaultUrl() }

    private fun token(): String = config.token.trim().ifBlank { PcRemote.defaultToken() }

    /**
     * The addresses to try, in order (v0.0.76). An address the user typed goes first and is never skipped: it is
     * what they told the app to use. With nothing typed, the PC's own LAN address comes before its tunnel, so the
     * same Wi-Fi makes every call one round trip on the local network instead of a cloudflared hop, and a phone
     * anywhere else falls back to the tunnel without the user noticing.
     *
     * The topic is read only when it has to be (nothing typed), so a typed address costs no lookup and a call
     * answered a moment ago costs neither.
     */
    private suspend fun addresses(fresh: Boolean = false): List<String> {
        val typed = typedUrl()
        val order = ArrayList<String>()
        if (typed.isNotEmpty()) order += typed
        if (!fresh) {
            // The address that answered a moment ago first, whichever it was (LAN or tunnel).
            active.takeIf { it.isNotEmpty() && System.currentTimeMillis() - activeAt < ACTIVE_MS }?.let { order += it }
        }
        if (typed.isEmpty()) {
            order += (knownAt(fresh) ?: discoverNow()).addresses
        } else if (order.isEmpty()) {
            order += discoverNow().addresses
        }
        return order.filter { it.isNotBlank() }.distinct()
    }

    /** The discovery made less than [FOUND_MS] ago, or null when it is missing or stale. */
    private fun knownAt(fresh: Boolean): PcEndpoints? {
        if (fresh) return null
        val known = found
        if (known.empty) return null
        if (System.currentTimeMillis() - foundAt >= FOUND_MS) return null
        return known
    }

    /** Reads the published addresses; with the lookup off and no topic named, only a typed address may be used. */
    private suspend fun discoverNow(): PcEndpoints {
        val typed = typedUrl()
        if (!looksUp()) {
            if (typed.isNotEmpty()) return PcEndpoints()
            throw PcRemoteException(
                tr("No PC address is set. Enter the tunnel address in Settings › PC remote.", "PC 주소가 없어요. 설정 › PC 원격제어에서 터널 주소를 넣어 주세요."),
            )
        }
        val foundNow = try {
            lookup?.invoke() ?: PcRemote.discoverAll(token(), PcRemote.topicOf(config.topic))
        } catch (e: PcRemoteException) {
            // The topic could not be read: an address the user typed may still work, so it is the last resort.
            if (typed.isNotEmpty()) return PcEndpoints()
            throw e
        }
        found = foundNow
        foundAt = System.currentTimeMillis()
        return foundNow
    }

    /**
     * Whether the topic may be read at all: 자동 찾기 is on, or the owner named a topic. A topic typed in Settings
     * is a lookup of its own, because it says where to look.
     */
    private fun looksUp(): Boolean = config.autoDiscover || config.topic.trim().isNotEmpty()

    /**
     * Runs [call] against the first address that answers. A LAN address that does not answer (the phone left the
     * house, the PC is off, the address changed) costs only [PcRemote.LAN_CONNECT_MS] before the tunnel is tried, so
     * a call that would have worked through the tunnel is never held up by a stale local address. When nothing
     * answers at all the topic is read once more, for a tunnel that has moved.
     */
    private suspend fun <T> withPc(call: suspend (String, String) -> T): T {
        val tried = addresses()
        var last: PcRemoteException? = null
        for (candidate in tried) {
            try {
                return answered(candidate, call)
            } catch (e: PcRemoteException) {
                if (!e.unreachable) throw e
                last = e
            }
        }
        if (looksUp()) {
            val moved = try {
                addresses(fresh = true)
            } catch (e: PcRemoteException) {
                if (tried.isNotEmpty()) emptyList() else throw e
            }
            for (candidate in moved) {
                if (candidate in tried) continue
                try {
                    return answered(candidate, call)
                } catch (e: PcRemoteException) {
                    if (!e.unreachable) throw e
                    last = e
                }
            }
        }
        throw last ?: PcRemoteException(
            tr("No PC address is set. Enter the address in Settings › PC remote.", "PC 주소가 없어요. 설정 › PC 원격제어에서 주소를 넣어 주세요."),
        )
    }

    /** One address's answer, remembered as the one to use next time. */
    private suspend fun <T> answered(candidate: String, call: suspend (String, String) -> T): T {
        val result = call(candidate, token())
        active = candidate
        activeAt = System.currentTimeMillis()
        return result
    }

    private companion object {
        private const val FOUND_MS = 10 * 60_000L
        private const val ACTIVE_MS = 5 * 60_000L
    }

    override suspend fun health(): Result<PcHealth> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val json = Json.parseToJsonElement(PcRemote.request("$url/health", t, null, 8_000)).jsonObject
                val aside = json["aside"] as? JsonObject
                val screen = json["screen"] as? JsonObject
                PcHealth(
                    host = json["host"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    agentVersion = (json["agent_version"] ?: json["version"])?.jsonPrimitive?.contentOrNull.orEmpty(),
                    asideAvailable = aside?.get("available")?.jsonPrimitive?.booleanOrNull == true,
                    asidePath = aside?.get("path")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    screenWidth = (screen?.get("w"))?.jsonPrimitive?.intOrNull ?: 0,
                    screenHeight = (screen?.get("h"))?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
        }
    }

    // ---------------------------------------------------------------- the screen and the pointer

    override suspend fun screenshot(mode: String, since: String): Result<PcScreen> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val query = buildString {
                    append("?mode=").append(URLEncoder.encode(mode.ifBlank { "turbo" }, "UTF-8"))
                    if (since.isNotBlank()) append("&since=").append(URLEncoder.encode(since, "UTF-8"))
                }
                val json = Json.parseToJsonElement(PcRemote.request("$url/screenshot$query", t, null, 20_000)).jsonObject
                PcScreen(
                    jpeg = json.picture("image_b64"),
                    width = json.text("w")?.toIntOrNull() ?: 0,
                    height = json.text("h")?.toIntOrNull() ?: 0,
                    hash = json.text("hash").orEmpty(),
                    mode = json.text("mode").orEmpty(),
                    bytes = json.text("bytes")?.toIntOrNull() ?: 0,
                    ms = json.text("ms")?.toIntOrNull() ?: 0,
                )
            }
        }
    }

    override suspend fun click(x: Double, y: Double, button: String, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("rx", x)
                    put("ry", y)
                    put("button", button.ifBlank { "left" })
                    put("shot", shot)
                }
                action("click", PcRemote.request("$url/click", t, body.toString()))
            }
        }
    }

    override suspend fun scroll(dy: Int, x: Double?, y: Double?, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("dy", dy)
                    if (x != null && y != null) {
                        put("rx", x)
                        put("ry", y)
                    }
                    put("shot", shot)
                }
                action("scroll", PcRemote.request("$url/scroll", t, body.toString()))
            }
        }
    }

    override suspend fun drag(fromX: Double, fromY: Double, toX: Double, toY: Double, shot: Boolean): Result<PcAction> =
        withContext(Dispatchers.IO) {
            runCatching {
                withPc { url, t ->
                    val body = buildJsonObject {
                        put("rx1", fromX)
                        put("ry1", fromY)
                        put("rx2", toX)
                        put("ry2", toY)
                        put("shot", shot)
                    }
                    action("drag", PcRemote.request("$url/drag", t, body.toString()))
                }
            }
        }

    override suspend fun typeText(text: String, enter: Boolean, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("text", text)
                    put("enter", enter)
                    put("shot", shot)
                }
                action("type", PcRemote.request("$url/type", t, body.toString()))
            }
        }
    }

    // ---------------------------------------------------------------- pc-remote 3.7.0 direct input bridge

    override suspend fun inputType(text: String, enter: Boolean, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("text", text)
                    put("enter", enter)
                }
                val said = PcRemote.request("$url/input/type", t, body.toString(), 20_000)
                val typed = action("type", said)
                if (!shot) typed else {
                    val after = screenshot("turbo", "").getOrNull()
                    typed.copy(
                        jpeg = after?.jpeg ?: typed.jpeg,
                        width = after?.width ?: typed.width,
                        height = after?.height ?: typed.height,
                        hash = after?.hash ?: typed.hash,
                    )
                }
            }
        }
    }

    override suspend fun mouse(
        action: String,
        x: Double?,
        y: Double?,
        coordMode: String,
        delta: Int?,
        toX: Double?,
        toY: Double?,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("action", action)
                    put("coord_mode", coordMode)
                    if (x != null && y != null) {
                        put("x", x)
                        put("y", y)
                    }
                    if (delta != null) put("delta", delta)
                    if (toX != null && toY != null) {
                        put("to_x", toX)
                        put("to_y", toY)
                    }
                }
                PcRemote.request("$url/input/mouse", t, body.toString(), 15_000)
            }
        }
    }

    override suspend fun inputKey(keys: String, count: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("keys", keys)
                    put("count", count)
                }
                PcRemote.request("$url/input/key", t, body.toString(), 15_000)
            }
        }
    }

    override suspend fun launchApp(name: String, appId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    if (appId.isNotBlank()) put("app_id", appId) else put("name", name)
                }
                PcRemote.request("$url/app/launch", t, body.toString(), 20_000)
            }
        }
    }

    override suspend fun hotkey(keys: List<String>, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("keys", kotlinx.serialization.json.JsonArray(keys.map { JsonPrimitive(it) }))
                    put("shot", shot)
                }
                action("hotkey", PcRemote.request("$url/hotkey", t, body.toString()))
            }
        }
    }

    // ---------------------------------------------------------------- windows, files, shell, clipboard

    override suspend fun windows(limit: Int): Result<PcWindows> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val json = Json.parseToJsonElement(
                    PcRemote.request("$url/windows?limit=${limit.coerceIn(1, 150)}", t, null),
                ).jsonObject
                val items = json["windows"] as? kotlinx.serialization.json.JsonArray
                PcWindows(
                    windows = items?.mapNotNull { item ->
                        val w = item as? JsonObject ?: return@mapNotNull null
                        PcWindow(
                            id = w.text("id")?.toLongOrNull() ?: return@mapNotNull null,
                            title = w.text("title").orEmpty(),
                            process = w.text("proc").orEmpty(),
                            minimized = w.text("min") == "true",
                            foreground = w.text("fore") == "true",
                        )
                    }.orEmpty(),
                    count = json.text("count")?.toIntOrNull() ?: 0,
                    foreground = json.text("foreground")?.toLongOrNull() ?: 0,
                    truncated = json.text("truncated") == "true",
                )
            }
        }
    }

    override suspend fun windowAction(id: Long, action: String, shot: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("id", id)
                    put("action", action)
                    put("shot", shot)
                }
                action("window", PcRemote.request("$url/window_action", t, body.toString()))
            }
        }
    }

    override suspend fun openUrl(url: String, engine: String): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { base2, t ->
                val body = buildJsonObject {
                    put("url", url)
                    put("engine", engine.ifBlank { "naver" })
                }
                action("url", PcRemote.request("$base2/open_url", t, body.toString()))
            }
        }
    }

    override suspend fun shell(cmd: String, shell: String, timeout: Int): Result<PcShell> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("cmd", cmd)
                    put("shell", shell.ifBlank { "cmd" })
                    put("timeout", timeout.coerceIn(1, 8))
                }
                val json = Json.parseToJsonElement(PcRemote.request("$url/shell", t, body.toString(), 20_000)).jsonObject
                PcShell(
                    stdout = json.text("stdout").orEmpty(),
                    stderr = json.text("stderr").orEmpty(),
                    exitCode = json.text("exit_code")?.toIntOrNull(),
                )
            }
        }
    }

    override suspend fun clipboardGet(): Result<PcClipboard> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val json = Json.parseToJsonElement(PcRemote.request("$url/clipboard", t, null)).jsonObject
                PcClipboard(
                    text = json.text("text").orEmpty(),
                    length = json.text("length")?.toIntOrNull() ?: 0,
                    truncated = json.text("truncated") == "true",
                )
            }
        }
    }

    override suspend fun clipboardSet(text: String, paste: Boolean): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("text", text)
                    put("paste", paste)
                }
                action("clipboard", PcRemote.request("$url/clipboard", t, body.toString()))
            }
        }
    }

    override suspend fun searchFiles(root: String, query: String, max: Int, depth: Int): Result<PcFiles> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val q = buildString {
                    append("?root=").append(URLEncoder.encode(root.ifBlank { "desktop" }, "UTF-8"))
                    append("&q=").append(URLEncoder.encode(query, "UTF-8"))
                    append("&max=").append(max.coerceIn(1, 200))
                    append("&depth=").append(depth.coerceIn(1, 8))
                }
                val json = Json.parseToJsonElement(PcRemote.request("$url/files/search$q", t, null)).jsonObject
                val items = json["entries"] as? kotlinx.serialization.json.JsonArray
                PcFiles(
                    entries = items?.mapNotNull { item ->
                        val e = item as? JsonObject ?: return@mapNotNull null
                        PcFile(
                            name = e.text("name").orEmpty(),
                            rel = e.text("rel").orEmpty(),
                            directory = e.text("dir") == "true",
                            size = e.text("size")?.toLongOrNull() ?: 0L,
                            modified = e.text("mtime").orEmpty(),
                        )
                    }.orEmpty(),
                    count = json.text("count")?.toIntOrNull() ?: 0,
                    scanned = json.text("scanned")?.toIntOrNull() ?: 0,
                    truncated = json.text("truncated") == "true",
                )
            }
        }
    }

    override suspend fun openFile(root: String, path: String): Result<PcAction> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = buildJsonObject {
                    put("root", root.ifBlank { "downloads" })
                    put("path", path)
                }
                action("file", PcRemote.request("$url/files/open", t, body.toString()))
            }
        }
    }

    override suspend fun runAside(prompt: String, model: String, permission: String, resumeId: String, effort: String): Result<PcJob> =
        withContext(Dispatchers.IO) {
            runCatching {
                withPc { url, t ->
                    val body = buildString {
                        append("{\"prompt\":").append(quote(prompt))
                        if (model.isNotBlank()) append(",\"model\":").append(quote(model))
                        append(",\"permission\":").append(quote(permission))
                        if (resumeId.isNotBlank()) append(",\"resume_id\":").append(quote(resumeId))
                        if (effort.isNotBlank()) append(",\"effort\":").append(quote(effort))
                        append("}")
                    }
                    val json = Json.parseToJsonElement(PcRemote.request("$url/aside/run", t, body)).jsonObject
                    PcJob(
                        jobId = json["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        state = json["state"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }
        }

    override suspend fun status(jobId: String, offset: Int, limit: Int): Result<PcJobState> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val query = buildString {
                    append("?offset=").append(offset.coerceAtLeast(0))
                    append("&limit=").append(limit.coerceIn(1, 2000))
                    if (jobId.isNotBlank()) append("&job_id=").append(URLEncoder.encode(jobId, "UTF-8"))
                }
                val json = Json.parseToJsonElement(PcRemote.request("$url/aside/status$query", t, null)).jsonObject
                PcJobState(
                    jobId = json["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    state = json["state"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    running = json["running"]?.jsonPrimitive?.booleanOrNull == true,
                    exitCode = json["exit_code"]?.jsonPrimitive?.intOrNull,
                    sessionId = json["session_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    elapsed = json["elapsed"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    lines = (json["lines"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() } ?: emptyList(),
                    next = json["next"]?.jsonPrimitive?.intOrNull ?: 0,
                    total = json["total"]?.jsonPrimitive?.intOrNull ?: 0,
                    error = json["error"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
        }
    }

    override suspend fun stop(jobId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withPc { url, t ->
                val body = if (jobId.isBlank()) "{}" else "{\"job_id\":${quote(jobId)}}"
                val json = Json.parseToJsonElement(PcRemote.request("$url/aside/stop", t, body)).jsonObject
                when {
                    json["stopped"]?.jsonPrimitive?.booleanOrNull == true -> json["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    else -> ""
                }
            }
        }
    }

    /** One control action's answer, read the way `/click`, `/scroll`, `/type` and the rest write it. */
    private fun action(kind: String, text: String): PcAction {
        val json = Json.parseToJsonElement(text).jsonObject
        // What the PC says it did, when the answer carries a line of its own (a window title, a URL, the method).
        val detail = when (kind) {
            "window" -> listOfNotNull(json.text("action"), json.text("title")?.takeIf { it.isNotBlank() })
                .joinToString(" · ")
            "url" -> listOfNotNull(json.text("url"), json.text("kind")?.takeIf { it == "search" })
                .joinToString(" · ")
            "clipboard" -> listOfNotNull(
                json.text("chars")?.let { "$it characters" },
                json.text("method"),
                if (json.text("pasted") == "true") "pasted" else null,
            ).joinToString(" · ")
            "type" -> listOfNotNull(json.text("chars")?.let { "$it characters" }, json.text("method"))
                .joinToString(" · ")
            "hotkey" -> (json["keys"] as? kotlinx.serialization.json.JsonArray)
                ?.joinToString("+") { it.jsonPrimitive.contentOrNull.orEmpty() }.orEmpty()
            "file" -> json.text("path").orEmpty()
            "scroll" -> json.text("dy")?.let { "$it notches" }.orEmpty()
            else -> ""
        }
        return PcAction(
            kind = kind,
            x = json.text("x")?.toIntOrNull() ?: 0,
            y = json.text("y")?.toIntOrNull() ?: 0,
            width = json.text("w")?.toIntOrNull() ?: 0,
            height = json.text("h")?.toIntOrNull() ?: 0,
            hash = json.text("hash").orEmpty(),
            unchanged = json.text("unchanged") == "true",
            jpeg = json.picture("image_b64"),
            detail = detail,
        )
    }

    private fun quote(v: String): String = buildString {
        append('"')
        for (ch in v) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append(String.format("\\u%04x", ch.code)) else append(ch)
        }
        append('"')
    }
}
