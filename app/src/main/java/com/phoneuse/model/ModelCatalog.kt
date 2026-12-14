package com.phoneuse.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/**
 * The model catalog of the server this app is connected to, read for the rates it actually bills.
 *
 * The problem it settles: a model's price exists in many places — the maker's list price, a marketplace's copy of it,
 * an aggregator's average, this server's discount — and numbers from different places must never be blended into one
 * figure. So one call here returns one source: this server's own `/v1/models`, its own input/output rate per million
 * tokens, its own discount, printed with the address it came from and the moment the server checked its prices.
 *
 * Pure (no Android, no network): [rates] takes the catalog's JSON text and returns the lines for one step's context.
 * [com.phoneuse.agent.WebModule] holds the transport and the key. A catalog is several megabytes of one line of JSON,
 * so the whole tree is never built: the body is scanned, and only the objects of the models asked for are parsed.
 */
object ModelCatalog {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** One call shows at most this many models, however many ids were asked for. */
    private const val MAX_LINES = 20

    /**
     * The catalog as text for the model: a header naming the source, one line per matched model, and, when nothing
     * matched, the closest ids so the next call can hit. [query] is model ids or makers separated by commas; blank
     * lists what the server offers. [source] is the address the catalog came from (host plus path).
     */
    fun rates(body: String, query: String = "", limit: Int = 6, source: String = ""): String {
        val text = body.trim()
        if (text.isEmpty()) return NO_BODY
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return NOT_JSON
        val models = (root["data"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val ids = models.mapNotNull { it.string("id") }
        if (ids.isEmpty()) return NO_MODELS + if (source.isBlank()) "" else " ($source)"
        val header = header(root, source)
        val terms = query.split(',', '\n').map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
        if (terms.isEmpty()) {
            val free = models.filter { it.bool("is_free") == true }.mapNotNull { it.string("id") }
            return buildString {
                append(header).append('\n')
                append(ids.size).append(" models")
                if (free.isNotEmpty()) append(" · free: ").append(free.take(8).joinToString(", "))
                append('\n').append("Sample: ").append(ids.take(12).joinToString(", "))
                append("\nAsk with a model id for its exact rate: model=").append(ids.first())
            }
        }
        val wanted = terms.filter { it != "*" && it != "all" }
        val picked = LinkedHashMap<String, JsonObject>()
        val cap = limit.coerceIn(1, MAX_LINES)
        for (term in wanted) {
            val id = ids.firstOrNull { it.lowercase(Locale.US) == term }
                ?: ids.firstOrNull { it.lowercase(Locale.US).contains(term) }
                ?: continue
            if (id in picked) continue
            objectOf(text, id)?.let { picked[id] = it }
            if (picked.size >= cap) break
        }
        if (picked.isEmpty()) {
            val close = wanted.flatMap { term ->
                ids.filter { it.lowercase(Locale.US).contains(term.take(4)) && it.lowercase(Locale.US) != term }
            }.distinct().take(6)
            return buildString {
                append("No model matches '").append(wanted.joinToString(", ")).append("' in ")
                append(if (source.isBlank()) "the catalog" else source)
                append(" (").append(ids.size).append(" models).")
                if (close.isNotEmpty()) append("\nClose: ").append(close.joinToString(", "))
                append("\nCall again with one of these ids.")
            }
        }
        return buildString {
            append(header)
            for (model in picked.values) append('\n').append(line(model))
            append('\n').append(ONE_SOURCE)
        }
    }

    /** The one line a model gets: maker, the server's own rates, the list price it is discounted from, its limits. */
    fun line(model: JsonObject): String = buildString {
        append(model.string("id") ?: "?")
        model.string("owned_by")?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
        val pricing = model["pricing"] as? JsonObject
        val ownIn = money(pricing?.string("input_per_million"))
        val ownOut = money(pricing?.string("output_per_million"))
        if (model.bool("is_free") == true) {
            append(" · \$0 (free)")
        } else if (pricing == null || (ownIn == null && ownOut == null)) {
            append(" · no rate published in this catalog")
        } else {
            append(" · ").append(ownIn ?: "?").append(" in / ").append(ownOut ?: "?").append(" out per 1M")
            val listIn = money(pricing.string("list_input_per_million"))
            val listOut = money(pricing.string("list_output_per_million"))
            if (listIn != null && listOut != null && (listIn != ownIn || listOut != ownOut)) {
                append(" (list ").append(listIn).append(" / ").append(listOut)
                amount(pricing.string("discount_percent"))?.let { append(", ").append(Amount(it).short()).append("% off list") }
                append(')')
            }
            val above = pricing["above_threshold"] as? JsonObject
            val over = above?.long("input_token_price_threshold")
            val aboveIn = money(above?.string("input_per_million"))
            val aboveOut = money(above?.string("output_per_million"))
            if (over != null && (aboveIn != null || aboveOut != null) && (aboveIn != ownIn || aboveOut != ownOut)) {
                append(" · over ").append(Amount(over.toDouble()).short()).append(" tokens: ")
                    .append(aboveIn ?: "?").append(" in / ").append(aboveOut ?: "?").append(" out")
            }
            money(pricing.string("cache_read_input_per_million"))?.let { append(" · cache read ").append(it) }
        }
        model.long("context_length")?.let { append(" · ctx ").append(Amount(it.toDouble()).short()) }
        model.long("max_output_tokens")?.let { append(" · max out ").append(Amount(it.toDouble()).short()) }
        features(model).takeIf { it.isNotEmpty() }?.let { append(" · ").append(it.joinToString(", ")) }
        endpoints(model).takeIf { it.isNotEmpty() }?.let { append(" · ").append(it) }
    }

    /** The header line: which source this came from and when that source checked its own prices. */
    private fun header(root: JsonObject, source: String): String = buildString {
        append("Source: ").append(if (source.isBlank()) "the connected server's catalog" else source)
        append(" (this server's own rates, USD per 1M tokens")
        root.string("pricing_checked_at")?.take(16)?.let { append(", checked ").append(it).append('Z') }
        append(')')
    }

    /** What the model can do, in the makers' short words rather than the catalog's raw flags. */
    private fun features(model: JsonObject): List<String> = buildList {
        val caps = model["capabilities"] as? JsonObject
        val flags = (model["features"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (caps?.bool("vision") == true || "image-input" in flags) add("vision")
        if ("video-input" in flags) add("video")
        if ("audio-input" in flags) add("audio")
        if (caps?.bool("reasoning") == true || "reasoning" in flags) add("reasoning")
        if ("tool-use" in flags) add("tools")
        if ("structured-output" in flags) add("structured")
        if ("explicit-caching" in flags) add("caching")
    }

    /** The endpoints this server takes for the model: the default one, then how many others exist. */
    private fun endpoints(model: JsonObject): String {
        val all = (model["supported_endpoints"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            .map { it.removePrefix("/v1") }
        if (all.isEmpty()) return ""
        val first = model.string("endpoint")?.removePrefix("/v1")?.takeIf { it.isNotEmpty() } ?: return all.joinToString(" ")
        val others = all.filter { it != first }
        return first + if (others.isEmpty()) "" else " +" + others.size
    }

    /** The one object of [id] out of the catalog text, parsed alone, without building the whole tree. */
    fun objectOf(body: String, id: String): JsonObject? {
        val start = body.indexOf("\"data\"").takeIf { it >= 0 }?.let { body.indexOf('[', it) } ?: 0
        var at = start
        val needle = "\"id\":\""
        while (true) {
            val found = body.indexOf(needle, at)
            if (found < 0) return null
            at = found + needle.length
            val end = body.indexOf('"', at)
            if (end < 0) return null
            if (end - at != id.length || !body.regionMatches(at, id, 0, id.length)) continue
            val open = body.lastIndexOf("{\"id\":", found)
            if (open < 0) continue
            val slice = objectAt(body, open) ?: continue
            return runCatching { json.parseToJsonElement(slice).jsonObject }.getOrNull()
        }
    }

    /** One JSON object from its opening brace, counting braces outside strings. */
    private fun objectAt(body: String, start: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        var i = start
        while (i < body.length) {
            val c = body[i]
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return body.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    /** A rate as a price page writes it: $0.91, $1.40, $0.026 — never a rounded $0.03 for a real fraction of a cent. */
    fun money(raw: String?): String? {
        val value = raw?.trim()?.toDoubleOrNull() ?: return null
        val text = when {
            value == 0.0 -> "0"
            value >= 1 -> String.format(Locale.US, "%.2f", value)
            else -> {
                val four = String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
                if (four != "0" && four.isNotEmpty()) four
                else String.format(Locale.US, "%.8f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }
            }
        }
        return "$" + text
    }

    private fun amount(raw: String?): Double? = raw?.trim()?.toDoubleOrNull()

    /** A limit or a count someone can read at a glance: 1048576 as 1.05M, 1000000 as 1M, 262,144 as 262,144. */
    private class Amount(private val value: Double) {
        fun short(): String {
            if (value >= 1_000_000) {
                val millions = String.format(Locale.US, "%.2fM", value / 1_000_000.0)
                    .replace(Regex("0+M$"), "M").replace(Regex("\\.M$"), "M")
                return if (millions.length <= 7) millions else String.format(Locale.US, "%,d", value.toLong())
            }
            return if (value == value.toLong().toDouble()) String.format(Locale.US, "%,d", value.toLong())
            else String.format(Locale.US, "%.2f", value)
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    const val ONE_SOURCE =
        "These are this server's own rates, the only price that applies to this app's calls. A maker's list price or a " +
            "marketplace's figure is a different source: label it as such, and never swap it in or average the two."

    const val NO_BODY = "The catalog came back empty."
    const val NOT_JSON = "The catalog could not be read (not JSON)."
    const val NO_MODELS = "The catalog lists no model."
}
