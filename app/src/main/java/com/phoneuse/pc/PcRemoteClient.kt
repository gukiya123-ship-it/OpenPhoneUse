package com.phoneuse.pc

import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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

/** What `/health` says: the PC's name, the agent version and whether Aside is installed there. */
data class PcHealth(
    val host: String,
    val agentVersion: String,
    val asideAvailable: Boolean,
    val asidePath: String,
) {
    /** e.g. "BOOK-87ES0N5KKA · 에이전트 3.4.4 · 어사이드 준비됨" (the settings row's one line). */
    fun summary(): String = listOfNotNull(
        host.ifBlank { null },
        agentVersion.takeIf { it.isNotBlank() }?.let { tr("agent $it", "에이전트 $it") },
        if (asideAvailable) tr("Aside ready", "어사이드 준비됨") else tr("Aside not installed", "어사이드 없음"),
    ).joinToString(" · ")
}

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
                PcHealth(
                    host = json["host"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    agentVersion = (json["agent_version"] ?: json["version"])?.jsonPrimitive?.contentOrNull.orEmpty(),
                    asideAvailable = aside?.get("available")?.jsonPrimitive?.booleanOrNull == true,
                    asidePath = aside?.get("path")?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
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
