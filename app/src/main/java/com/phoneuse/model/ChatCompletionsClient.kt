package com.phoneuse.model

import com.phoneuse.agent.EffortPolicy
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * An OpenAI-compatible Chat Completions backend: xAI (Grok), Google AI Studio (Gemini) and any server the user
 * enters ([com.phoneuse.app.AuthMode.COMPATIBLE]); a blank API key sends no Authorization header (local servers).
 * Streams text, function tools and images; no hosted web search ([ModelOptions.webSearch] and [ModelOptions.fast]
 * are ignored). Gemini's thought signatures ride on each call's [InputItem.FunctionCall.extra].
 */
class ChatCompletionsClient(
    private val endpoint: Endpoint,
    apiKey: String,
    private val options: ModelOptions,
    private val http: OkHttpClient,
    /** v0.0.78: how long the server may stay silent before its first streamed event; see [ModelTimeouts]. */
    private val ttftMs: Long = ModelTimeouts.ttftMs(options.effort),
) : ModelClient {

    /**
     * Streaming itself: no total call timeout (a long tool turn may stream for a while) and the shorter idle read
     * timeout of [ModelTimeouts.READ_SECONDS]. The first-token wait is the TTFT watchdog in [cancellable].
     */
    private val streamHttp: OkHttpClient =
        http.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).readTimeout(ModelTimeouts.READ_SECONDS, TimeUnit.SECONDS).build()

    /**
     * The key has no line break or space by the time it is a header (v0.0.56, see [com.phoneuse.app.KeyText]): a value
     * pasted with a trailing newline used to reach the server as `Bearer <key>\n` and be refused with `Unexpected char
     * 0x0a ... in Authorization value`, which read as a broken app rather than a copy.
     */
    private val apiKey: String = com.phoneuse.app.KeyText.key(apiKey)

    /** [baseUrl] ends with a slash; `chat/completions` and `models` are relative to it. */
    data class Endpoint(val baseUrl: String, val unauthorizedMessage: String)

    /** The model id every call of this client asks for — the one lane this client is, readable when a run says which. */
    val model: String get() = options.model

    private val json = Json { ignoreUnknownKeys = true }

    /** Which response each call came from, so a turn's calls go back as one assistant message. */
    private val callTurn = ConcurrentHashMap<String, Int>()
    private val turns = AtomicInteger()

    /**
     * v0.1.02: the output-token budget sent with each request (see [outputBudget]) and the request field it goes in;
     * a server that refuses the field or the amount lowers it for the session (the companion maps below).
     */
    private var outputTokens: Int = tokenCap[effortKey()] ?: outputBudget(options.effort)
    private var tokenField: String = if (effortKey() in COMPLETION_TOKENS_KEYS) "max_completion_tokens" else "max_tokens"
    private var tokensOff: Boolean = effortKey() in noTokenLimit
    private var parallelOn: Boolean = effortKey() !in noParallel

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        var effort = options.effort.takeIf { it != EffortPolicy.NONE && effortKey() !in noEffort }?.let { wanted ->
            effortCap[effortKey()]?.let { cap -> EffortPolicy.atMost(wanted, cap) } ?: wanted
        }
        // v0.1.02 ("어디서든 추론선택가능하게해"): the chosen level is sent as it is to every server and model — no host
        // whitelist lowers it any more (v0.0.97 mapped max→xhigh, low/minimal→low on four hosts). A server that does
        // not take that level answers 400, and the level then steps down below (max→xhigh→high→…→dropped).
        val names = tools.map { it.name }
        while (true) {
            try {
                return send(
                    body(instructions, input, tools, effort, if (tokensOff) null else outputTokens, tokenField, parallelOn),
                    names, onTextDelta,
                )
            } catch (e: ModelException) {
                if (e.status == 400) {
                    val message = e.message
                    // A server that took high but refused xhigh or max keeps thinking at the step it did take; one
                    // that takes no reasoning_effort at all loses it for the rest of the session.
                    if (effort != null && rejectsEffort(message)) {
                        val lower = EffortPolicy.down(effort)
                        if (lower != null) {
                            effortCap[effortKey()] = lower
                            effort = lower
                            continue
                        }
                        noEffort += effortKey()
                        effort = null
                        continue
                    }
                    // v0.1.02: the output limit. OpenAI's newest models refuse max_tokens and want
                    // max_completion_tokens; a model with a smaller ceiling refuses a big budget — switch the field,
                    // then step the budget down by half, and drop the field when even the floor is refused.
                    if (!tokensOff && rejectsTokenField(message)) {
                        if (tokenField == "max_tokens" && COMPLETION_TOKENS_HINT.containsMatchIn(message.orEmpty())) {
                            tokenField = "max_completion_tokens"
                            COMPLETION_TOKENS_KEYS += effortKey()
                            continue
                        }
                        val lower = outputTokens / 2
                        if (lower >= MIN_OUTPUT_TOKENS) {
                            outputTokens = lower
                            tokenCap[effortKey()] = lower
                            continue
                        }
                        tokensOff = true
                        noTokenLimit += effortKey()
                        continue
                    }
                    // A plain OpenAI-compatible server may not know parallel_tool_calls: ask without it.
                    if (parallelOn && rejectsParallel(message)) {
                        parallelOn = false
                        noParallel += effortKey()
                        continue
                    }
                    // A plain OpenAI-compatible server may not know stream_options either; ask without it.
                    if (effortKey() !in noStreamOptions && rejectsStreamOptions(message)) {
                        noStreamOptions += effortKey()
                        continue
                    }
                }
                throw e
            }
        }
    }

    internal fun body(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        effort: String?,
        outputTokens: Int? = null,
        tokenField: String = "max_tokens",
        parallel: Boolean = true,
    ): String =
        buildJsonObject {
            put("model", options.model)
            put("messages", messages(instructions, input))
            if (tools.isNotEmpty()) put("tools", buildJsonArray { tools.forEach { add(it.toJson()) } })
            put("stream", true)
            if (effortKey() !in noStreamOptions) {
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }
            // v0.1.02: let a capable model call data tools and update_plan beside its action in one turn (the loop
            // still runs at most one phone action per turn). A server that refuses the field answers 400 and it is
            // left out from then on.
            if (parallel) put("parallel_tool_calls", true)
            effort?.takeIf { it != EffortPolicy.NONE }.let { if (it != null) put("reasoning_effort", it) }
            // Venice preset (2026-12-27): Venice attaches ~1,500 tokens of its own system prompt to every request
            // unless asked not to (include_venice_system_prompt: false), and its reasoning models count reasoning
            // tokens toward max_tokens — turn the default prompt off and leave generous room. Other servers get neither.
            if (com.phoneuse.app.CompatibleEndpoints.isVenice(endpoint.baseUrl)) {
                put("venice_parameters", buildJsonObject { put("include_venice_system_prompt", false) })
                put("max_tokens", maxOf(com.phoneuse.app.CompatibleEndpoints.VENICE_MAX_TOKENS, outputTokens ?: 0))
            } else if (outputTokens != null) {
                put(tokenField, outputTokens)
            }
        }.toString()

    private fun messages(instructions: String, input: List<InputItem>): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("role", "system")
            put("content", instructions)
        })
        val grouped = Conversation.group(input, keepReasoning = { false }) { turn, call ->
            val id = turn.calls.last().callId
            callTurn[id] != null && callTurn[id] == callTurn[call.callId]
        }
        for (message in grouped) {
            when (message) {
                is Conversation.Assistant -> add(assistant(message))
                is Conversation.User -> {
                    // Tool messages answer the calls first; images cannot go in them, so they follow as a user message.
                    for (r in message.results) {
                        add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", r.callId)
                            put("content", r.output)
                        })
                    }
                    if (message.parts.isNotEmpty()) add(user(message.parts))
                }
            }
        }
    }

    private fun assistant(message: Conversation.Assistant) = buildJsonObject {
        put("role", "assistant")
        val text = message.texts.joinToString("\n\n")
        if (text.isEmpty()) put("content", null as String?) else put("content", text)
        if (message.calls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                for (call in message.calls) {
                    add(buildJsonObject {
                        put("id", call.callId)
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", call.name)
                            put("arguments", call.argumentsJson)
                        })
                        // Only Gemini's own data; another provider's (a Responses namespace) means nothing here.
                        call.extra?.takeIf { "google" in it }?.let { put("extra_content", it) }
                    })
                }
            })
        }
    }

    private fun user(parts: List<Conversation.Part>) = buildJsonObject {
        put("role", "user")
        put("content", buildJsonArray {
            for (part in parts) {
                add(when (part) {
                    is Conversation.Part.Text -> textPart(part.text)
                    is Conversation.Part.Context -> textPart(Conversation.context(part.text))
                    is Conversation.Part.Image -> buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", "data:${part.image.mime};base64,${part.image.base64}") })
                    }
                })
            }
        })
    }

    private fun textPart(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun ToolSpec.toJson() = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        })
    }

    private fun effortKey() = endpoint.baseUrl + "|" + options.model

    private fun rejectsEffort(message: String?): Boolean =
        message != null && (message.contains("reasoning_effort", ignoreCase = true) ||
            message.contains("reasoning effort", ignoreCase = true) || message.contains("reasoningEffort", ignoreCase = true))


    private fun rejectsStreamOptions(message: String?): Boolean =
        message != null && (message.contains("stream_options", ignoreCase = true) ||
            message.contains("include_usage", ignoreCase = true))

    /** A 400 that names the output-token limit (the field or the amount). */
    private fun rejectsTokenField(message: String?): Boolean {
        if (message == null) return false
        val m = message.lowercase()
        return "max_tokens" in m || "max_completion_tokens" in m || "max tokens" in m || "max_output_tokens" in m ||
            "maximum number of tokens" in m || "output token" in m
    }

    private fun rejectsParallel(message: String?): Boolean =
        message?.contains("parallel_tool_calls", ignoreCase = true) == true

    private suspend fun send(body: String, tools: List<String>, onTextDelta: (String) -> Unit): ModelTurn {
        val url = endpoint.baseUrl + "chat/completions"
        val request = Request.Builder()
            .url(url)
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            return withContext(Dispatchers.IO) { cancellable(request, tools, onTextDelta) }
        } catch (e: ModelException) {
            if (e.status == 401 || e.status == 403) {
                throw ModelException(e.status, unauthorizedDetail(endpoint, apiKey, url, e.status, e.message))
            }
            throw e
        }
    }

    private suspend fun cancellable(request: Request, tools: List<String>, onTextDelta: (String) -> Unit): ModelTurn = coroutineScope {
        val call = streamHttp.newCall(request)
        val acc = Accumulator(tools, onTextDelta)
        val timedOut = AtomicBoolean(false)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        // v0.0.78: a server that accepted the call and never sent a first event is dropped at [ttftMs] instead of
        // sitting on OkHttp's 120 s read timeout / 180 s call timeout (the "screen keeps freezing" wait).
        val ttft = launch {
            val deadline = System.nanoTime() + ttftMs * 1_000_000L
            while (acc.firstEventNs == 0L) {
                val left = (deadline - System.nanoTime()) / 1_000_000L
                if (left <= 0) break
                delay(minOf(left, 50L))
            }
            if (acc.firstEventNs == 0L) {
                timedOut.set(true)
                call.cancel()
            }
        }
        try {
            stream(call, acc, timedOut)
        } finally {
            watcher.cancel()
            ttft.cancel()
        }
    }

    /** Blocking; run on an IO dispatcher. Cancelling the coroutine cancels the HTTP call. */
    private suspend fun stream(call: Call, acc: Accumulator, timedOut: AtomicBoolean): ModelTurn {
        try {
            call.execute().use { response ->
                acc.firstByteNs = System.nanoTime()
                if (!response.isSuccessful) {
                    val text = try { response.body?.string().orEmpty() } catch (e: IOException) { "" }
                    // A rejected key keeps the server's own body too: it is what names the reason.
                    val auth = response.code == 401 || response.code == 403
                    throw ModelException(response.code, errorMessage(text, keepRaw = auth))
                }
                val source = response.body?.source() ?: throw ModelException(null, "stream ended early", failure = ModelFailure.STREAM_ENDED)
                val parser = SseParser()
                var done = false
                while (!done) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line()
                    val event = if (line == null) parser.feed("") else parser.feed(line)
                    if (event != null) done = acc.chunk(event.data)
                    if (line == null) break
                }
                if (!acc.finished) throw ModelException(null, "stream ended early", failure = ModelFailure.STREAM_ENDED)
                return acc.turn()
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // a cancelled call surfaces as IOException
            if (timedOut.get()) throw ModelException(null, "The model did not start answering in time", failure = ModelFailure.TIMEOUT)
            throw ModelException(null, "Network error: ${e.message}", failure = ModelFailure.NETWORK)
        }
    }

    private fun errorMessage(body: String, keepRaw: Boolean = false): String {
        val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull()
        // Google answers with a list of errors, xAI and OpenAI with one object.
        val root = (parsed as? JsonArray)?.firstOrNull() as? JsonObject ?: parsed as? JsonObject
        val error = root?.get("error")
        val message = (error as? JsonObject)?.string("message") ?: (error as? JsonPrimitive)?.contentOrNull
        val text = (message ?: body).take(ERROR_BODY_LIMIT)
        val raw = body.take(ERROR_BODY_LIMIT)
        return if (keepRaw && raw.isNotBlank() && raw != text) "$text | $raw" else text
    }

    /** One streamed response: text, calls accumulated by index, usage, timings. */
    private inner class Accumulator(private val tools: List<String>, private val onTextDelta: (String) -> Unit) {
        private val text = StringBuilder()
        private var hasText = false
        private val calls = sortedMapOf<Int, PartialCall>()
        private var usage: Usage? = null
        val startedNs = System.nanoTime()
        var firstByteNs = 0L
        /** First SSE data of this call (read by the TTFT watchdog on another coroutine). */
        @Volatile var firstEventNs = 0L
        private var firstOutputNs = 0L
        var finished = false
            private set

        /** Returns true on `[DONE]`. */
        fun chunk(data: String): Boolean {
            if (data.isNotBlank() && firstEventNs == 0L) firstEventNs = System.nanoTime()
            if (data.trim() == "[DONE]") {
                finished = true
                return true
            }
            val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return false
            (obj["error"] as? JsonObject)?.let { throw ModelException(null, it.string("message") ?: data.take(ERROR_BODY_LIMIT)) }
            (obj["usage"] as? JsonObject)?.let { u ->
                val inTok = u.int("prompt_tokens")
                val outTok = u.int("completion_tokens")
                val cached = (u["prompt_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: 0
                if (inTok != null && outTok != null) usage = Usage(inTok, outTok, cached)
            }
            val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
            val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject
            if (delta != null) {
                delta.string("content")?.takeIf { it.isNotEmpty() }?.let {
                    output()
                    text.append(it)
                    hasText = true
                    onTextDelta(it)
                }
                (delta["tool_calls"] as? JsonArray)?.forEachIndexed { position, element ->
                    output()
                    toolCall(element as? JsonObject ?: return@forEachIndexed, position)
                }
            }
            // Some backends end with finish_reason and usage but no [DONE].
            if (choice.string("finish_reason") != null) finished = true
            return false
        }

        private fun toolCall(c: JsonObject, position: Int) {
            val id = c.string("id")?.takeIf { it.isNotEmpty() }
            // Gemini may send whole calls without an index; a new id then starts a new call.
            val index = c.int("index") ?: when {
                id != null -> calls.entries.firstOrNull { it.value.id == id }?.key ?: (calls.keys.maxOrNull()?.plus(1) ?: position)
                else -> calls.keys.maxOrNull() ?: position
            }
            val partial = calls.getOrPut(index) { PartialCall() }
            if (id != null) partial.id = id
            (c["function"] as? JsonObject)?.let { f ->
                f.string("name")?.takeIf { it.isNotEmpty() }?.let { partial.name = it }
                f.string("arguments")?.let { partial.arguments.append(it) }
            }
            (c["extra_content"] as? JsonObject)?.let { partial.extra = it }
        }

        private fun output() {
            if (firstOutputNs == 0L) firstOutputNs = System.nanoTime()
        }

        private fun ms(ns: Long): Long? = if (ns == 0L) null else (ns - startedNs) / 1_000_000

        fun turn(): ModelTurn {
            val turn = turns.incrementAndGet()
            val streamed = calls.values.filter { it.name != null }.map { p ->
                val id = p.id ?: "call_" + UUID.randomUUID().toString().replace("-", "").take(24)
                callTurn[id] = turn
                InputItem.FunctionCall(id, p.name!!, p.arguments.toString().ifBlank { "{}" }, p.extra)
            }
            // A model that ignores the tools list and prints the call as text: read it, so the step still happens.
            if (streamed.isEmpty() && hasText) {
                val written = TextToolCalls.parse(text.toString(), tools)
                if (written.isNotEmpty()) {
                    val out = written.map {
                        val id = "call_" + UUID.randomUUID().toString().replace("-", "").take(24)
                        callTurn[id] = turn
                        InputItem.FunctionCall(id, it.name, it.argumentsJson)
                    }
                    return ModelTurn(null, out, usage, firstByteMs = ms(firstByteNs), firstOutputMs = ms(firstOutputNs))
                }
            }
            return ModelTurn(
                if (hasText) text.toString() else null, streamed, usage,
                firstByteMs = ms(firstByteNs), firstOutputMs = ms(firstOutputNs),
            )
        }
    }

    private class PartialCall {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()
        var extra: JsonObject? = null
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val ERROR_BODY_LIMIT = 500

        /**
         * v0.1.02: the reasoning step is sent as the user chose it, to every server and model. (v0.0.97 mapped
         * UnoRouter / APIMaster / KuaiAPI / OpenCheap levels in a host whitelist: max→xhigh, low/minimal→low.) A
         * server that refuses a level now answers 400 and [next] steps the level down by itself.
         */
        @Suppress("UNUSED_PARAMETER")
        fun effortForServer(baseUrl: String, effort: String?): String? = effort

        /**
         * v0.1.02: the output-token budget for one request. A reasoning model spends output tokens on thinking before
         * the answer or the tool call, so a small default (some OpenAI-compatible servers cap the field at 4,096 or
         * the model's own reply is cut after the thinking) left replies empty or half-written. The budget grows with
         * the chosen reasoning level; a server that refuses it answers 400 and [next] halves it (down to
         * [MIN_OUTPUT_TOKENS]) or drops the field.
         */
        fun outputBudget(effort: String?): Int = when (effort?.lowercase()) {
            "xhigh", "max" -> 32_768
            "high" -> 24_576
            "medium" -> 16_384
            "low", "minimal" -> 12_288
            else -> 8_192
        }

        /** The least budget a refused request is lowered to before the field itself is dropped. */
        const val MIN_OUTPUT_TOKENS = 1_024

        /** 400 messages that mean "use max_completion_tokens instead of max_tokens" (OpenAI's newest models). */
        private val COMPLETION_TOKENS_HINT = Regex("(?i)max_completion_tokens|max_completion|completion_tokens")

        /** baseUrl|model pairs whose output budget was lowered after a refusal. */
        private val tokenCap: MutableMap<String, Int> = ConcurrentHashMap()

        /** baseUrl|model pairs that take max_completion_tokens. */
        private val COMPLETION_TOKENS_KEYS: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that refused any output-token field. */
        private val noTokenLimit: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that refused parallel_tool_calls. */
        private val noParallel: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that rejected reasoning_effort; it is not sent to them again this session. */
        private val noEffort: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that refused a higher step: the step they did take, asked for from then on. */
        private val effortCap: MutableMap<String, String> = ConcurrentHashMap()

        /** baseUrl|model pairs that rejected stream_options; it is left out for them from then on. */
        private val noStreamOptions: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** The ids a [Endpoint] lists at `GET models`, "models/" prefix removed. Blocking. */
        fun listModels(endpoint: Endpoint, rawKey: String, http: OkHttpClient): List<String> {
            val apiKey = com.phoneuse.app.KeyText.key(rawKey)
            val request = Request.Builder()
                .url(endpoint.baseUrl + "models")
                .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                .get()
                .build()
            try {
                http.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        if (response.code == 401 || response.code == 403) {
                            val raw = body.take(ERROR_BODY_LIMIT)
                            throw ModelException(response.code, unauthorizedDetail(endpoint, apiKey, request.url.toString(), response.code, raw))
                        }
                        throw ModelException(response.code, body.take(ERROR_BODY_LIMIT))
                    }
                    val data = Json.parseToJsonElement(body).jsonObject["data"] as? JsonArray ?: return emptyList()
                    return data.mapNotNull { (it as? JsonObject)?.get("id") as? JsonPrimitive }
                        .mapNotNull { it.contentOrNull?.removePrefix("models/")?.takeIf(String::isNotBlank) }
                        .distinct()
                }
            } catch (e: IOException) {
                throw ModelException(null, "Network error: ${e.message}", failure = ModelFailure.NETWORK)
            }
        }
    }
}

/**
 * What a rejected key is reported with: the provider's own line, then the HTTP status, the URL that was called, whether
 * an Authorization header went with it (and the key's first 4 characters and length, never more) and the server's own
 * error body as it came. The old one-line text hid all of that, so a key that never left the phone and a key the
 * server refused looked the same.
 */
private fun unauthorizedDetail(
    endpoint: ChatCompletionsClient.Endpoint,
    apiKey: String,
    url: String,
    status: Int?,
    server: String?,
): String = buildString {
    append(endpoint.unauthorizedMessage)
    append(" (HTTP ").append(status?.toString() ?: "?").append(")\n")
    append(tr("URL", "주소")).append(": ").append(url).append('\n')
    append(tr("Authorization header", "Authorization 헤더")).append(": ")
    if (apiKey.isBlank()) {
        append(tr("not sent (no key saved in the app)", "보내지 않음(앱에 저장된 키가 없음)"))
    } else {
        append("Bearer ").append(apiKey.take(4)).append("… (len=").append(apiKey.length).append(")")
    }
    append('\n')
    append(tr("Server said", "서버 응답")).append(": ")
    append(server?.takeIf { it.isNotBlank() } ?: tr("(empty)", "(비어 있음)"))
}
