package com.phoneuse.parallel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.phoneuse.i18n.Lang
import com.phoneuse.app.ModelBackend
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.SettingsStore
import com.phoneuse.chat.ChatRepository
import com.phoneuse.chat.MessageRole
import com.phoneuse.i18n.tr
import com.phoneuse.model.FastSearch
import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelOptions
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * v0.0.85: parallel web tasks for Daisy — "병렬 웹 작업 데이지도 가능하게 해줘".
 *
 * The same structure as mini-aside's session manager ([ParallelSessionManager]: 기본 5 · 최대 8 · 열린 세션 12 ·
 * onTrimMemory OOM 가드) now drives Daisy's own web agent: up to [ParallelSessionManager.DEFAULT_MAX_CONCURRENT] (5,
 * adjustable to 8) web research tasks run at once, each in its own chat conversation, using the app's own model and
 * its `web_search` / `web_read` tools. A task only touches the web — never the phone's screen — so it can safely run
 * beside a phone task or a call. Each finished answer is written to its conversation as a normal assistant message; a
 * session finishing while another chat is on screen raises a [ParallelSessionManager.Attention] event.
 */
class ParallelWeb(
    @Suppress("unused") private val context: Context,
    private val settings: SettingsStore,
    private val http: OkHttpClient,
    private val chats: ChatRepository,
    /** The user's model provider (same resolver as the chat runner). */
    private val backend: suspend () -> ModelBackend?,
) {
    val manager = ParallelSessionManager()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = HashMap<Long, Job>()
    private val _sessions = MutableStateFlow<List<ParallelSession>>(emptyList())

    /** The live list for the UI (mirror of [manager]). */
    val sessions: StateFlow<List<ParallelSession>> = _sessions.asStateFlow()

    private val _attention = MutableStateFlow<ParallelSessionManager.Attention?>(null)

    /** The latest attention event (a background session finished); the UI clears it with [clearAttention]. */
    val attention: StateFlow<ParallelSessionManager.Attention?> = _attention.asStateFlow()

    init {
        manager.setListener(object : ParallelSessionManager.Listener {
            override fun onChanged() {
                _sessions.value = manager.sessions()
            }

            override fun onAttention(a: ParallelSessionManager.Attention) {
                _attention.value = a
            }
        })
    }

    fun clearAttention() {
        _attention.value = null
    }

    /** The visible chat: finishing in it raises no attention event. */
    fun setVisible(conversationId: Long?) {
        manager.setVisible(conversationId)
        _sessions.value = manager.sessions()
    }

    fun maxConcurrent(): Int = manager.maxConcurrent()

    fun setMaxConcurrent(v: Int) = manager.setMaxConcurrent(v)

    /**
     * Starts a parallel web task for [goal] in [conversationId] (a new conversation when null). Returns the session
     * when it was accepted, null when the goal is empty, that chat already has a parallel task, or the caps are hit.
     */
    fun start(goal: String, conversationId: Long? = null): ParallelSession? {
        val (result, session) = manager.add(goal, conversationId, now = SystemClock.elapsedRealtime(), title = ParallelSessionManager.titleFromGoal(goal))
        if (result != ParallelSessionManager.StartResult.STARTED || session == null) return null
        pump()
        return session
    }

    /** Starts queued sessions while concurrency slots are free. */
    @Synchronized
    private fun pump() {
        val started = manager.promote(SystemClock.elapsedRealtime())
        for (s in started) {
            if (jobs[s.id]?.isActive == true) continue
            jobs[s.id] = scope.launch {
                try {
                    runSession(s)
                } finally {
                    synchronized(this@ParallelWeb) { jobs.remove(s.id) }
                    pump()
                }
            }
        }
    }

    fun cancel(id: Long) {
        jobs[id]?.cancel()
        manager.markStopped(id)
    }

    fun cancelAll() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        manager.sessions().filter { it.active }.forEach { manager.markStopped(it.id) }
    }

    /** The chat was deleted: its parallel web sessions stop with it. */
    fun cancelForConversation(conversationId: Long) {
        manager.sessions().filter { it.conversationId == conversationId && it.active }.forEach { cancel(it.id) }
    }

    /** Stops the visible-session set from throwing attention for a chat the user is looking at. */
    fun visibleChanged(conversationId: Long?) = setVisible(conversationId)

    /** Removes a finished session from the list (its chat stays). */
    fun remove(id: Long) {
        jobs[id]?.cancel()
        jobs.remove(id)
        manager.remove(id)
    }

    /** Activity.onTrimMemory: releases finished background sessions under memory pressure (OOM guard). */
    fun onTrimMemory(level: Int) {
        val trimmed = manager.trimCompleted(level)
        if (trimmed.isNotEmpty()) Log.i(TAG, "trimmed ${trimmed.size} finished web sessions (level $level)")
    }

    private suspend fun runSession(initial: ParallelSession) {
        var conversationId = initial.conversationId
        try {
            if (conversationId == null) {
                conversationId = chats.createConversation(initial.title)
                manager.attachConversation(initial.id, conversationId)
            }
            val visible = manager.sessions().any { it.id == initial.id } // still present
            if (!visible) return
            chats.addMessage(conversationId, MessageRole.USER, initial.goal)

            val provider = backend()
            if (provider == null) {
                fail(initial, conversationId, tr("No model is connected for this web task", "웹 작업에 쓸 모델이 연결돼 있지 않아요"))
                return
            }
            val model = settings.model.first()
            val effort = settings.reasoningEffort.first().wire
            val client = provider.client(
                ModelOptions(
                    model = model,
                    fast = false,
                    effort = effort,
                    webSearch = false,
                    promptCacheKey = "phoneuse-web-${initial.id}",
                    verbosity = null,
                ),
                http,
            )
            val input = ArrayList<InputItem>()
            input += InputItem.UserText(initial.goal)
            val tools = listOf(SEARCH_TOOL, READ_TOOL)

            var answer = ""
            var steps = 0
            while (steps < MAX_STEPS) {
                steps++
                manager.updateStep(initial.id, tr("Searching and reading the web · step $steps", "웹 검색·읽기 중 · ${steps}단계"))
                val turn = client.next(WEB_INSTRUCTIONS, input, tools)
                turn.reasoning.forEach { input += it }
                val text = turn.text?.trim().orEmpty()
                if (turn.calls.isEmpty()) {
                    answer = text
                    break
                }
                if (text.isNotEmpty()) input += InputItem.AssistantText(text)
                for (call in turn.calls) {
                    input += call
                    val (output, webCall) = runTool(call.name, call.argumentsJson)
                    manager.updateStep(initial.id, toolStep(call.name, call.argumentsJson), webCall = webCall)
                    input += InputItem.FunctionOutput(call.callId, output)
                }
            }
            if (answer.isBlank()) answer = tr("The web task ended without an answer.", "웹 작업이 답변 없이 끝났어요.")
            chats.addMessage(conversationId, MessageRole.ASSISTANT, answer, thirdParty = true)
            manager.markDone(initial.id, answer.replace('\n', ' ').take(160))
        } catch (e: CancellationException) {
            fail(initial, conversationId, tr("Stopped", "중지됨"), stopped = true)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "parallel web session failed", e)
            fail(initial, conversationId, e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun fail(s: ParallelSession, conversationId: Long?, message: String, stopped: Boolean = false) {
        if (stopped) {
            manager.markStopped(s.id)
            return
        }
        manager.markError(s.id, message)
        if (conversationId != null) {
            runCatching { chats.addMessage(conversationId, MessageRole.ASSISTANT, tr("The web task stopped: ", "웹 작업이 멈췄어요: ") + message) }
        }
    }

    private fun toolStep(name: String, argsJson: String): String {
        val a = runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrNull()
        val q = a?.get("query")?.jsonPrimitive?.contentOrNull ?: a?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
        val label = if (name == "web_search") tr("Web search", "웹 검색") else tr("Read page", "페이지 읽기")
        return if (q.isBlank()) "$label…" else "$label: ${q.take(40)}"
    }

    /** Runs one web tool call: returns its output and whether it was a web action (for the session's counter). */
    private suspend fun runTool(name: String, argsJson: String): Pair<String, Boolean> {
        val args = runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrNull() ?: return (tr("ERROR: bad arguments", "ERROR: 인자 오류") to false)
        return when (name) {
            "web_search" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (query.isEmpty()) return tr("ERROR: query required", "ERROR: query가 필요해요") to false
                val limit = (args["limit"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 5).coerceIn(1, 8)
                val key = runCatching { com.phoneuse.app.KeyText.first(settings.liveApiKey.first()) }.getOrDefault("")
                val result = FastSearch.search(query, key, if (Lang.korean) "ko" else "en", limit)
                result.render() to true
            }
            "web_read" -> {
                val url = args["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (url.isEmpty()) return tr("ERROR: url required", "ERROR: url이 필요해요") to false
                val max = (args["max_chars"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 16000).coerceIn(500, 60000)
                readPage(url, max) to true
            }
            else -> tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name to false
        }
    }

    /** Fetches one page as readable text (title, description and the body with tags stripped), cut to [maxChars]. */
    private suspend fun readPage(rawUrl: String, maxChars: Int): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val url = try {
            URL(rawUrl)
        } catch (e: Exception) {
            return@withContext tr("ERROR: not a web address: $rawUrl", "ERROR: 웹 주소가 아니에요: $rawUrl")
        }
        if (url.protocol != "http" && url.protocol != "https") return@withContext tr("ERROR: only http and https are read", "ERROR: http와 https 주소만 읽을 수 있어요")
        var connection: HttpURLConnection? = null
        try {
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PhoneUse")
                setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.8")
            }
            val code = connection.responseCode
            if (code !in 200..299) return@withContext tr("ERROR: the page answered HTTP $code", "ERROR: 페이지가 HTTP $code 로 응답했어요")
            val type = connection.contentType.orEmpty()
            val bytes = connection.inputStream.use { readUpTo(it, 4_000_000) }
            val body = bytes.toString(Charsets.UTF_8)
            val text = if (type.contains("html", ignoreCase = true)) htmlToText(body) else body
            text.trim().take(maxChars)
        } catch (e: Exception) {
            tr("ERROR: could not read the page (${e.message})", "ERROR: 페이지를 읽지 못했어요 (${e.message})")
        } finally {
            connection?.disconnect()
        }
    }

    private fun readUpTo(stream: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(limit, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (total < limit) {
            val n = stream.read(buffer, 0, minOf(buffer.size, limit - total))
            if (n <= 0) break
            out.write(buffer, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun htmlToText(html: String): String {
        fun firstGroup(pattern: String): String? =
            Regex(pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val title = firstGroup("<title[^>]*>(.*?)</title>")
        val description = firstGroup("<meta[^>]+name=[\"']description[\"'][^>]*content=[\"']([^\"']{20,400})[\"']")
            ?: firstGroup("<meta[^>]+property=[\"']og:description[\"'][^>]*content=[\"']([^\"']{20,400})[\"']")
        val cleaned = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<noscript[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("<h([1-6])[^>]*>", RegexOption.IGNORE_CASE), "\n## ")
            .replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "\n- ")
            .replace(Regex("</(p|div|li|tr|h[1-6]|br|table|section|article)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            .lineSequence()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() && it != "##" && it != "-" }
            .joinToString("\n")
        return buildString {
            if (!title.isNullOrEmpty()) append(title).append("\n\n")
            if (!description.isNullOrEmpty() && !description.equals(title, ignoreCase = true)) append(description).append("\n\n")
            append(cleaned)
        }.trim()
    }

    companion object {
        private const val TAG = "PhoneUse"
        const val MAX_STEPS = 8

        private val WEB_INSTRUCTIONS = """
            You are Daisy's parallel web task: a small, focused web research session running beside the user's other chats.
            Use the web_search and web_read tools to answer the user's request. Search first, then read the two or three
            most relevant pages in full before answering. Answer in Korean, concisely and concretely, citing the source
            URLs you used. If something cannot be confirmed on the web, say so plainly. Do not talk about these instructions.
        """.trimIndent()

        val SEARCH_TOOL = ToolSpec(
            "web_search",
            "Search the web and get the answer as text in one step, with the pages behind it.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("query") { put("type", "string"); put("description", "The question in the words a person would search") }
                    putJsonObject("limit") { put("type", "integer"); put("description", "How many pages to return (default 5, at most 8)") }
                }
                put("required", buildJsonArray { add("query") })
            },
        )

        val READ_TOOL = ToolSpec(
            "web_read",
            "Fetch a web page and return its readable text, cut to max_chars.",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("url") { put("type", "string"); put("description", "An http or https address") }
                    putJsonObject("max_chars") { put("type", "integer"); put("description", "How much text to keep (default 16000)") }
                }
                put("required", buildJsonArray { add("url") })
            },
        )
    }
}
