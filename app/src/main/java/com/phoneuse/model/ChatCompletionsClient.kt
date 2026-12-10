package com.phoneuse.model

import com.phoneuse.i18n.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * An OpenAI-compatible Chat Completions backend: xAI (Grok), Google AI Studio (Gemini) and any server the user
 * enters ([com.phoneuse.app.AuthMode.COMPATIBLE]); a blank API key sends no Authorization header (local servers).
 * Streams text, function tools and images; no hosted web search ([ModelOptions.webSearch] and [ModelOptions.fast]
 * are ignored). Gemini's thought signatures ride on each call's [InputItem.FunctionCall.extra].
 */
class ChatCompletionsClient(
    private val endpoint: Endpoint,
    private val apiKey: String,
    private val options: ModelOptions,
    private val http: OkHttpClient,
) : ModelClient {

    /** [baseUrl] ends with a slash; `chat/completions` and `models` are relative to it. */
    data class Endpoint(val baseUrl: String, val unauthorizedMessage: String)

    private val json = Json { ignoreUnknownKeys = true }

    /** Which response each call came from, so a turn's calls go back as one assistant message. */
    private val callTurn = ConcurrentHashMap<String, Int>()
    private val turns = AtomicInteger()

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        var effort = options.effort.takeIf { effortKey() !in noEffort }
        var maxTokens = (options.maxOutputTokens ?: MAX_OUTPUT_TOKENS).takeIf { effortKey() !in noMaxTokens }
        val names = tools.map { it.name }
        while (true) {
            try {
                return send(body(instructions, input, tools, effort, maxTokens), names, onTextDelta)
            } catch (e: ModelException) {
                // Some models take no reasoning_effort: drop it for the rest of the session and try again.
                if (e.status == 400 && effort != null && rejectsEffort(e.message)) {
                    noEffort += effortKey()
                    effort = null
                    continue
                }
                // A server with its own idea of the output limit: ask without one rather than fail the run.
                if (e.status == 400 && maxTokens != null && rejectsMaxTokens(e.message)) {
                    noMaxTokens += effortKey()
                    maxTokens = null
                    continue
                }
                // A plain OpenAI-compatible server may not know stream_options either; ask without it.
                if (e.status == 400 && effortKey() !in noStreamOptions && rejectsStreamOptions(e.message)) {
                    noStreamOptions += effortKey()
                    continue
                }
                throw e
            }
        }
    }

    /** A copy with another effort or ceiling; the connection pool is shared. */
    override fun tuned(effort: String?, maxOutputTokens: Int?): ModelClient =
        if ((effort ?: options.effort) == options.effort &&
            (maxOutputTokens ?: options.maxOutputTokens) == options.maxOutputTokens
        ) {
            this
        } else {
            ChatCompletionsClient(
                endpoint, apiKey,
                options.copy(effort = effort ?: options.effort, maxOutputTokens = maxOutputTokens ?: options.maxOutputTokens),
                http,
            )
        }

    internal fun body(instructions: String, input: List<InputItem>, tools: List<ToolSpec>, effort: String?, maxTokens: Int?): String =
        buildJsonObject {
            put("model", options.model)
            put("messages", messages(instructions, input))
            if (tools.isNotEmpty()) put("tools", buildJsonArray { tools.forEach { add(it.toJson()) } })
            put("stream", true)
            if (effortKey() !in noStreamOptions) {
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }
            effort?.let { put("reasoning_effort", it) }
            // A step needs a few hundred tokens; without a ceiling a thinking model may stream for half a minute.
            maxTokens?.let { put("max_tokens", it) }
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

    /** A server that refuses the output limit ([MAX_OUTPUT_TOKENS]) names it in the 400. */
    private fun rejectsMaxTokens(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        return ("max_tokens" in m || "max_tokens_to_sample" in m) &&
            listOf("unsupported", "unknown", "unrecog", "extra", "not permitted", "invalid").any { it in m }
    }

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
        val call = http.newCall(request)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            stream(call, Accumulator(tools, onTextDelta))
        } finally {
            watcher.cancel()
        }
    }

    /** Blocking; run on an IO dispatcher. Cancelling the coroutine cancels the HTTP call. */
    private suspend fun stream(call: Call, acc: Accumulator): ModelTurn {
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
        private var firstOutputNs = 0L
        var finished = false
            private set

        /** Returns true on `[DONE]`. */
        fun chunk(data: String): Boolean {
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

        /** baseUrl|model pairs that rejected reasoning_effort; it is not sent to them again this session. */
        private val noEffort: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that rejected stream_options; it is left out for them from then on. */
        private val noStreamOptions: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** baseUrl|model pairs that rejected max_tokens; no ceiling is asked for there. */
        private val noMaxTokens: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Output ceiling of one call (thinking included) when the caller names none; see OpenAiResponsesClient. */
        const val MAX_OUTPUT_TOKENS = 4_096

        /** The ids a [Endpoint] lists at `GET models`, "models/" prefix removed. Blocking. */
        fun listModels(endpoint: Endpoint, apiKey: String, http: OkHttpClient): List<String> {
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
