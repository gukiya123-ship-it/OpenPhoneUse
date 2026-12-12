package com.phoneuse.model

import kotlinx.serialization.json.Json
import com.phoneuse.app.ModelProviders
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/** One page a search found: [title], [url] and the one or two lines the engine shows under it. */
data class SearchHit(val title: String, val url: String, val snippet: String)

/**
 * What one search came back with: [text] is the answer to read (grounded summary when the key allowed it, else the
 * engine's own lines), [hits] the pages behind it, [source] which route answered ("grounded" or "web").
 */
data class SearchResult(val text: String, val hits: List<SearchHit>, val source: String) {
    /** The result as one tool output, short enough to sit in a step's context. */
    fun render(max: Int = MAX_CHARS): String {
        val sb = StringBuilder()
        if (text.isNotBlank()) sb.append(text.trim().take(max))
        if (hits.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            hits.forEachIndexed { i, h ->
                sb.append(i + 1).append(". ").append(h.title).append('\n')
                if (h.snippet.isNotBlank()) sb.append("   ").append(h.snippet.trim().take(SNIPPET)).append('\n')
                sb.append("   ").append(h.url).append('\n')
            }
        }
        return sb.toString().trimEnd().ifEmpty { NO_RESULT }
    }

    companion object {
        const val MAX_CHARS = 2400
        const val SNIPPET = 220
        const val NO_RESULT = "No results came back. Try different words, or read a page directly with web_read."
    }
}

/**
 * Search the web for the agent without opening a browser: one request, 1–2 seconds, and no tabs.
 *
 * The fast route is Gemini's Google Search grounding with the key the app already keeps for the live call
 * ([com.phoneuse.app.SettingsStore.liveApiKey], seeded from `GEMINI_LIVE_KEY` in a personal build): the answer comes
 * back as a few sentences with the sources it used. When that key is missing or the request is refused, the same call
 * falls back to DuckDuckGo's plain HTML page, which needs no key at all. Either way the result is text in the step,
 * so the model never drives Chrome to look something up.
 *
 * [WebSearch] holds the request shape of the grounded call and this holds the transport, so the hosted-search tool
 * and this one describe the same search one way.
 */
object FastSearch {
    /** The grounding model, newest first; the next one is tried when the first is not offered to this key. */
    val MODELS = listOf(ModelProviders.SEARCH_MODEL, "gemini-flash-latest", "gemini-2.0-flash")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Runs [query]. [http] is unused when a plain connection does (the app's OkHttp client is shared, but neither route
     * needs its cookies); [key] is the Gemini key or blank. Never throws: a failure comes back as the engine's own
     * lines, and a total failure as [SearchResult.NO_RESULT].
     */
    suspend fun search(query: String, key: String, lang: String = "ko", limit: Int = 5): SearchResult {
        val q = query.trim()
        if (q.isEmpty()) return SearchResult(SearchResult.NO_RESULT, emptyList(), "none")
        if (key.isNotBlank()) {
            grounded(q, key, lang, limit)?.let { return it }
        }
        duckDuckGo(q, limit)?.let { return it }
        return SearchResult(SearchResult.NO_RESULT, emptyList(), "none")
    }

    /** Google Search grounding through the Gemini API; null when there is no key, a refusal, or no usable text. */
    private suspend fun grounded(query: String, key: String, lang: String, limit: Int): SearchResult? {
        for (model in MODELS) {
            val body = WebSearch.groundedRequest(query, lang).toString()
            val answer = post(WebSearch.groundedUrl(model, key), body, READ_MS) ?: continue
            val root = runCatching { json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: continue
            val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
            val parts = ((candidate["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            val text = parts.mapNotNull { (it as? JsonObject)?.string("text") }
                .joinToString("").let(WebSearch::stripMarks).trim()
            val hits = groundingHits(candidate).take(limit)
            if (text.isBlank() && hits.isEmpty()) continue
            return SearchResult(text.ifBlank { hits.joinToString("\n") { it.title } }, hits, "grounded")
        }
        return null
    }

    /** The `groundingChunks` of a grounded answer as pages, first occurrence of each URL. */
    fun groundingHits(candidate: JsonObject): List<SearchHit> {
        val meta = candidate["groundingMetadata"] as? JsonObject ?: return emptyList()
        val chunks = meta["groundingChunks"] as? JsonArray ?: return emptyList()
        val seen = LinkedHashMap<String, SearchHit>()
        for (chunk in chunks) {
            val web = ((chunk as? JsonObject)?.get("web") as? JsonObject) ?: continue
            val url = web.string("uri")?.trim()?.takeIf { it.startsWith("http") } ?: continue
            if (url in seen) continue
            val title = web.string("title")?.trim()?.takeIf { it.isNotEmpty() } ?: WebSearch.site(url) ?: url
            seen[url] = SearchHit(title, url, "")
        }
        return seen.values.toList()
    }

    /** DuckDuckGo's HTML page, read as results. Null when the request fails or nothing parsed out of it. */
    suspend fun duckDuckGo(query: String, limit: Int): SearchResult? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val html = get("$DUCK_URL?q=$encoded&kl=kr-kr", READ_MS) ?: return null
        val hits = parseDuckDuckGo(html, limit)
        if (hits.isEmpty()) return null
        val text = hits.joinToString("\n") { h -> h.title + if (h.snippet.isNotBlank()) ": " + h.snippet else "" }
        return SearchResult(text, hits, "web")
    }

    /**
     * The results in a DuckDuckGo HTML page: the title links (`result__a`, whose `uddg=` redirect holds the real
     * address) and the snippet under each. A page with no results (a captcha or a plain answer) parses to nothing.
     */
    fun parseDuckDuckGo(html: String, limit: Int = 5): List<SearchHit> {
        val titles = LINK.findAll(html).toList()
        val snippets = SNIPPET.findAll(html).map { clean(it.groupValues[1]) }.toList()
        val hits = ArrayList<SearchHit>()
        titles.forEachIndexed { i, m ->
            val href = realUrl(decode(m.groupValues[1]))
            if (href == null || hits.any { it.url == href }) return@forEachIndexed
            val title = clean(m.groupValues[2]).ifBlank { WebSearch.site(href) ?: href }
            hits += SearchHit(title, href, snippets.getOrElse(i) { "" })
        }
        return hits.take(limit)
    }

    /** The address behind a DuckDuckGo redirect (`//duckduckgo.com/l/?uddg=<encoded>`), or the link itself. */
    fun realUrl(link: String): String? {
        val url = link.trim().let { if (it.startsWith("//")) "https:$it" else it }
        val uddg = Regex("""[?&]uddg=([^&]+)""").find(url)?.groupValues?.get(1)
        val real = if (uddg != null) runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrNull() ?: url else url
        return real.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    private fun clean(raw: String): String = raw
        .replace(TAG, " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun decode(raw: String): String = raw
        .replace("&amp;", "&").replace("&#x2F;", "/").replace("&quot;", "\"")

    private fun get(url: String, readMs: Int): String? = request(url, null, readMs)

    private fun post(url: String, body: String, readMs: Int): String? = request(url, body, readMs)

    /** One short-lived request; null on any failure (the caller has a fallback and a last resort). */
    private fun request(url: String, body: String?, readMs: Int): String? {
        var c: HttpURLConnection? = null
        return try {
            c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_MS
                readTimeout = readMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126 Mobile Safari/537.36")
                setRequestProperty("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.8")
                if (body != null) {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299) return null
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (total < MAX_BYTES) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            out.toString("UTF-8")
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }

    private const val DUCK_URL = "https://html.duckduckgo.com/html/"
    private const val CONNECT_MS = 3_000
    private const val READ_MS = 5_000
    private const val MAX_BYTES = 600_000

    private val LINK = Regex("""<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val SNIPPET = Regex("""<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
    private val TAG = Regex("<[^>]+>")

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
