package com.phoneuse.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reading JSON as models actually write it, so a model that is not tuned for tool calling still gets its call
 * through: wrapped in a ```json fence, with "arguments:" in front, with a trailing comma, with full-width quotes,
 * or with the arguments as a string that holds the object itself.
 */
internal object LenientJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** A fenced block's body, when the text is mostly one block. */
    private val FENCE = Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```")
    /** A label before the value: "arguments:", "tool_call:", "json =". */
    private val LABEL = Regex("^[A-Za-z_][A-Za-z0-9_ .-]{0,30}[:=]\\s*(?=[\\[{])")
    private val TRAILING_COMMA = Regex(",\\s*([}\\]])")

    /** [raw] as valid JSON text, or null when no reasonable repair makes it parse. */
    fun repair(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        for (candidate in candidates(text)) {
            if (parses(candidate)) return candidate
        }
        return null
    }

    /** Parsed JSON of any shape, repaired when needed; null when it cannot be read. */
    fun parse(raw: String): kotlinx.serialization.json.JsonElement? {
        val text = repair(raw) ?: return null
        return runCatching { json.parseToJsonElement(text) }.getOrNull()
    }

    private fun candidates(text: String): List<String> {
        val out = ArrayList<String>(4)
        fun add(s: String) {
            val t = s.trim()
            if (t.isNotEmpty() && t !in out) out += t
        }
        add(text)
        FENCE.find(text)?.groupValues?.get(1)?.let(::add)
        // A sentence before the object ("I'll do this: {...}"): from the first bracket.
        val start = text.indexOfFirst { it == '{' || it == '[' }
        if (start > 0) add(text.substring(start))
        // Some models close a fence and add a comment after the value.
        val end = maxOf(text.lastIndexOf('}'), text.lastIndexOf(']'))
        if (start >= 0 && end > start) add(text.substring(start, end + 1))
        return out.map { clean(it) }
    }

    private fun clean(s: String): String = s
        .replace('\u201C', '"').replace('\u201D', '"').replace('\uFF02', '"')
        .replace('\u2018', '\'').replace('\u2019', '\'')
        .replace('\uFF0C', ',')
        .replace(LABEL, "")
        .replace(TRAILING_COMMA, "$1")

    private fun parses(s: String): Boolean =
        runCatching { json.parseToJsonElement(s) }.isSuccess
}

/**
 * A tool call a model wrote as text instead of as a tool call, which some OpenAI-compatible models do (they ignore
 * the tools list and print the call). Only a reply that is *entirely* one call is read this way: an ordinary answer
 * that happens to quote JSON is left as an answer.
 */
internal object TextToolCalls {
    data class Parsed(val name: String, val argumentsJson: String)

    private val NAME_KEYS = listOf("name", "tool", "tool_name", "function")
    private val ARG_KEYS = listOf("arguments", "parameters", "args", "input", "arguments_json")
    private val FENCE = Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```")

    /**
     * The calls in [text] whose name is one of [tools]; empty when the reply is not exactly such a call. Arguments
     * keep whatever shape the model used (an object, or a string holding one) so the usual argument reader sees it.
     */
    fun parse(text: String, tools: Collection<String>): List<Parsed> {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || tools.isEmpty()) return emptyList()
        // The whole reply has to be the call (or one fenced block holding it), never a sentence around it.
        val whole = when {
            trimmed.startsWith("{") || trimmed.startsWith("[") -> trimmed
            else -> FENCE.matchEntire(trimmed)?.groupValues?.get(1)?.trim() ?: return emptyList()
        }
        val element = LenientJson.parse(whole) ?: return emptyList()
        val objects = when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> return emptyList()
        }
        if (objects.isEmpty()) return emptyList()
        val calls = objects.mapNotNull { call(it, tools) }
        // Every object has to be a call: a mixed array is prose with a JSON example in it.
        return if (calls.size == objects.size) calls else emptyList()
    }

    private fun call(obj: JsonObject, tools: Collection<String>): Parsed? {
        // {"function": {"name": …, "arguments": …}} as OpenAI wraps it, or the call's own object.
        val inner = (obj["function"] as? JsonObject) ?: obj
        val name = NAME_KEYS.asSequence()
            .mapNotNull { key -> (inner[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } }
            .firstOrNull { it in tools }
            ?: return null
        val arguments = ARG_KEYS.asSequence().mapNotNull { inner[it] }.firstOrNull()
        return Parsed(name, argumentsJson(arguments))
    }

    private fun argumentsJson(value: kotlinx.serialization.json.JsonElement?): String = when (value) {
        null -> "{}"
        is JsonPrimitive -> {
            val text = value.contentOrNull.orEmpty().trim()
            if (text.isEmpty()) "{}" else LenientJson.repair(text) ?: "{}"
        }
        is JsonObject -> value.toString()
        else -> "{}"
    }

    /** The tool names a wrapped call object names, for a client that only wants to know whether one is there. */
    fun names(element: kotlinx.serialization.json.JsonElement): List<String> {
        val objects = when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
        return objects.mapNotNull { obj ->
            val inner = (obj["function"] as? JsonObject) ?: obj
            NAME_KEYS.asSequence().mapNotNull { (inner[it] as? JsonPrimitive)?.contentOrNull }.firstOrNull()
        }
    }
}
