package com.phoneuse.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI

/** One hosted web search the model ran. [queries] is empty while the call is still in progress. */
data class WebSearchCall(val id: String?, val queries: List<String>)

/** A source the answer cites (`url_citation` annotation). */
data class Citation(val title: String, val url: String)

/** The model-hosted web search tool and the parts of a response it adds. */
object WebSearch {
    /**
     * Where the built-in search runs when the chosen model does not host one itself (a `muse-ember-1.1` run on the
     * compatible server). [com.phoneuse.model.FastSearch] posts [groundedRequest] to [groundedUrl], so the same search
     * is described once for both routes.
     */
    fun groundedUrl(model: String, key: String): String =
        "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + key

    /**
     * The body of a grounded search: one question, the Google Search tool, and a note that the answer is read aloud
     * into a step rather than shown as an article. Low temperature and a short answer keep it to a second or two.
     */
    fun groundedRequest(query: String, lang: String = "ko"): JsonObject = buildJsonObject {
        put(
            "contents",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put(
                            "parts",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put(
                                            "text",
                                            if (lang == "ko") {
                                                "$query\n\n지금 웹에서 찾아 사실만 3~5문장으로 답해 줘. " +
                                                    "가격·날짜·영업시간은 숫자로 적고, 출처가 있으면 함께 알려 줘. " +
                                                    "가격·API 요금은 어느 제공업체(서버)의 값인지와 출처 주소를 그 숫자 옆에 붙이고, 출처가 다르면 한 숫자로 섞지 마."
                                            } else {
                                                "$query\n\nSearch the web now and answer in 3-5 sentences with the facts only. " +
                                                    "Give prices, dates and opening hours as numbers, with sources when there are any. " +
                                                    "For a price or an API rate, name the provider it belongs to and the source URL beside the number, and never blend figures from different sources into one."
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        put(
            "tools",
            buildJsonArray { add(buildJsonObject { put("google_search", buildJsonObject {}) }) },
        )
        put(
            "generationConfig",
            buildJsonObject {
                put("temperature", JsonPrimitive(0))
                put("maxOutputTokens", JsonPrimitive(700))
            },
        )
    }

    /** Added to the request's `tools` when web search is on. */
    val TOOL: JsonObject = buildJsonObject {
        put("type", "web_search")
        put("external_web_access", true)
        // The largest context the search can bring back: pages are read to the end rather than as a snippet, so a
        // lookup answers with the source's own numbers and conditions.
        put("search_context_size", "high")
    }

    /** A `web_search_call` output item, or null for any other item. Reads `action.queries`, else `action.query`. */
    fun parseCall(item: JsonObject): WebSearchCall? {
        if (item.string("type") != "web_search_call") return null
        val action = item["action"] as? JsonObject
        val many = (action?.get("queries") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()
        val queries = many.ifEmpty { listOfNotNull(action?.string("query")?.trim()?.takeIf(String::isNotEmpty)) }
        return WebSearchCall(item.string("id"), queries)
    }

    /** The `url_citation`s of the response's message items, first occurrence of each URL, http(s) only. */
    fun citations(output: JsonArray): List<Citation> {
        val seen = LinkedHashMap<String, Citation>()
        for (item in output) {
            val obj = item as? JsonObject ?: continue
            if (obj.string("type") != "message") continue
            for (part in obj["content"] as? JsonArray ?: continue) {
                for (a in (part as? JsonObject)?.get("annotations") as? JsonArray ?: continue) {
                    val ann = a as? JsonObject ?: continue
                    if (ann.string("type") != "url_citation") continue
                    val url = ann.string("url")?.trim() ?: continue
                    if (!url.startsWith("https://") && !url.startsWith("http://")) continue
                    if (url in seen) continue
                    val title = ann.string("title")?.trim()?.takeIf(String::isNotEmpty) ?: host(url)
                    seen[url] = Citation(title, url)
                }
            }
        }
        return seen.values.toList()
    }

    /**
     * The hosted search's inline citation marks removed from [text]: "\uE200cite\uE202turn0search1\uE201" and any
     * stray private-use character of that range. A mark still open at the end (mid-stream) is dropped too.
     */
    fun stripMarks(text: String): String {
        if (text.none { it in '\uE200'..'\uE2FF' }) return text
        return text.replace(MARK, "")
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trimEnd()
    }

    private val MARK = Regex("\uE200[^\uE200\uE201]*(?:\uE201|$)|[\uE200-\uE2FF]")

    /**
     * The site a link is on, for a log line: "naver.com" for "https://www.naver.com/x". Null when [url] has no
     * host to name (a bare string, a tel: or intent: link).
     */
    fun site(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
        ?.removePrefix("www.")?.takeIf { it.isNotBlank() }

    /**
     * A link as one short label for the work log: its site and a little of the path ("map.naver.com/p/search"),
     * or a non-web link without its fragment ("tel:010-1234-5678"). Long ends are cut so one line stays one line.
     */
    fun linkLabel(uri: String): String {
        val text = uri.trim()
        if (text.isEmpty()) return ""
        val scheme = runCatching { URI(text).scheme?.lowercase() }.getOrNull()
        if (scheme == "http" || scheme == "https") {
            val site = site(text) ?: return text.take(LABEL_CHARS)
            val path = runCatching { URI(text).path }.getOrNull()?.trimEnd('/').orEmpty()
            return (site + path).take(LABEL_CHARS)
        }
        return text.substringBefore('#').substringBefore(';').ifBlank { text }.take(LABEL_CHARS)
    }

    private const val LABEL_CHARS = 60

    private fun host(url: String): String = site(url) ?: url

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
