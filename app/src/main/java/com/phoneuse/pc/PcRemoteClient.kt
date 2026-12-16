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
    /** The tunnel address the user typed; empty = find it in the ntfy topic. */
    val url: String = "",
    /** The agent's Bearer token; empty = [PcRemote.DEFAULT_TOKEN]. */
    val token: String = "",
    /** Look the address up in the ntfy topic when none is typed (and again when the tunnel moved). */
    val autoDiscover: Boolean = true,
) {
    /** True when this config can reach a PC at all: an address, or the lookup switched on. */
    val usable: Boolean get() = url.isNotBlank() || autoDiscover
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
        /** The topic the agent publishes its tunnel address to (see pc-agent.py: SYNC_TOPIC). */
        const val NTFY_BASE = "https://ntfy.sh"
        const val SYNC_TOPIC = "picklepc-12d8482474ea5078d2ced3191557ec316d06"

        /** The agent's built-in token (`DEFAULT_TOKEN` in pc-agent.py, and the PWA's default). */
        const val DEFAULT_TOKEN = "3EvSGuDhlG1AumjiIjE2_O1Jbkao-4oBM0rI9fIewFc"

        /** The address the PWA ignores: cloudflared's API host, never the tunnel. */
        private const val NOT_A_TUNNEL = "https://api.trycloudflare.com"
        private val TUNNEL = Regex("""https://[a-z0-9][a-z0-9-]*\.trycloudflare\.com""")

        /** The newest tunnel address in the ntfy topic; a [PcRemoteException] when there is none. */
        suspend fun discover(token: String = ""): String = withContext(Dispatchers.IO) {
            val url = "${NTFY_BASE}/${SYNC_TOPIC}/json?poll=1&since=all"
            val body = try {
                request(url, token = null, body = null, timeoutMs = 12_000)
            } catch (e: Exception) {
                throw PcRemoteException(
                    tr("Couldn't read the PC address store (ntfy): ${e.message}", "PC 주소 저장소(ntfy)를 읽지 못했어요: ${e.message}"),
                    unreachable = true,
                )
            }
            var bestTime = -1L
            var best = ""
            body.lineSequence().forEach { line ->
                if (line.isBlank()) return@forEach
                val event = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEach
                if (event["event"]?.jsonPrimitive?.contentOrNull != "message") return@forEach
                val message = runCatching { Json.parseToJsonElement(event["message"]?.jsonPrimitive?.contentOrNull.orEmpty()).jsonObject }.getOrNull()
                    ?: return@forEach
                val found = message["url"]?.jsonPrimitive?.contentOrNull?.trim()?.trimEnd('/').orEmpty()
                if (found.isEmpty() || found == NOT_A_TUNNEL) return@forEach
                val time = event["time"]?.jsonPrimitive?.longOrNull ?: 0L
                if (time > bestTime) {
                    bestTime = time
                    best = found
                }
            }
            if (best.isEmpty() || !TUNNEL.matches(best)) {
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
         * One HTTP call. A non-2xx answer becomes a [PcRemoteException] carrying the agent's own `error` line; a
         * connection failure is marked [PcRemoteException.unreachable] so the caller can look the tunnel up again.
         */
        internal fun request(url: String, token: String?, body: String?, timeoutMs: Int = 20_000): String {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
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

/** [PcRemote] over HTTP: the typed address, or the newest one in the ntfy topic. */
class HttpPcRemote(private val config: PcRemoteConfig) : PcRemote {
    @Volatile private var found: String = ""
    @Volatile private var foundAt: Long = 0L

    override val endpoint: String get() = config.url.trim().trimEnd('/').ifBlank { found }

    private fun token(): String = config.token.trim().ifBlank { PcRemote.DEFAULT_TOKEN }

    /** The address to use now; [fresh] re-reads the ntfy topic even when one was found recently. */
    private suspend fun base(fresh: Boolean = false): String {
        val typed = config.url.trim().trimEnd('/')
        if (!fresh && typed.isNotEmpty()) return typed
        val known = found
        if (!fresh && known.isNotEmpty() && System.currentTimeMillis() - foundAt < 10 * 60_000L) return known
        if (!config.autoDiscover) {
            if (typed.isNotEmpty()) return typed
            throw PcRemoteException(
                tr("No PC address is set. Enter the tunnel address in Settings › PC remote.", "PC 주소가 없어요. 설정 › PC 원격제어에서 터널 주소를 넣어 주세요."),
            )
        }
        val discovered = try {
            PcRemote.discover()
        } catch (e: PcRemoteException) {
            // The topic could not be read: an address the user typed may still work, so it is the last resort.
            if (typed.isNotEmpty()) return typed
            throw e
        }
        found = discovered
        foundAt = System.currentTimeMillis()
        return discovered
    }

    /**
     * Runs [call] against the current address. An unreachable address with no typed one is one the tunnel may have
     * left behind: the topic is read once more, and the call retried if the address moved.
     */
    private suspend fun <T> withPc(call: suspend (String, String) -> T): T {
        val first = base()
        try {
            return call(first, token())
        } catch (e: PcRemoteException) {
            // The typed address may be a tunnel that has since moved; with the lookup on, it is read again.
            if (!e.unreachable || !config.autoDiscover) throw e
            val moved = base(fresh = true)
            if (moved == first) throw e
            return call(moved, token())
        }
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
