package com.phoneuse.agent

import android.content.Context
import com.phoneuse.i18n.Lang
import com.phoneuse.i18n.tr
import com.phoneuse.model.FastSearch
import com.phoneuse.model.ModelCatalog
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.WebSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Help for work that is not a screen: searching the web, reading a web page as text, and running a short local script.
 *
 * - `web_search` asks the web in one step (see [FastSearch]) and returns the answer and the pages behind it, so a
 *   lookup never opens a search app or Chrome.
 * - `web_read` fetches one page and returns its readable text, so a lookup does not need a browser and its tabs. It
 *   is the fetch half of the built-in browser assist; opening a page for the user is still `open_uri`.
 * - `model_prices` reads the model server this app is connected to for that server's own rates, so a model or API
 *   price is never taken from a marketplace, an aggregator or the maker's page and blended with them (see
 *   [ModelCatalog]).
 * - `run_script` runs a short `sh` script in the app's own files directory and returns what it printed. It is the
 *   local mini-app/automation hook: the phone's own tools (curl, awk, date) without a tap on the screen.
 *
 * Both stay on this phone: nothing is uploaded, and a script runs as the app's own user, not as root.
 */
internal class WebModule(
    private val context: Context,
    /** The Gemini key the app keeps for the live call; blank when there is none (the keyless route is then used). */
    private val searchKey: suspend () -> String = { "" },
    /** The model server this app is connected to (`…/v1/`) and its key: its own catalog holds the rates it bills. */
    private val serverBase: suspend () -> String = { "" },
    private val serverKey: suspend () -> String = { "" },
) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "web_search",
            "Search the web and get the answer as text in one step (about a second), with the pages behind it. This " +
                "is the first thing to do for anything that changes — prices, opening hours, news, a place, a product, " +
                "a comparison — instead of opening a search app or Chrome. Read the two or three best of the returned " +
                "links in full with web_read before answering, and when you compare things show them with show_card " +
                "(kind results) so each one is one tap away.",
            schema(
                required = listOf("query"),
                props = mapOf(
                    "query" to prop("string", "The question, in the words a person would search (e.g. \"흑석동 삼겹살 맛집\")."),
                    "limit" to prop("integer", "How many pages to return (default 5, at most 8)."),
                ),
            ),
        ),
        ToolSpec(
            "web_read",
            "Fetch a web page and return its readable text (title, summary, headings, paragraphs, list items), cut to " +
                "max_chars. This is the first way to read anything on the web: it comes back as text in one step, with " +
                "no browser tab and no taps. Read the two or three best sources of a search in full before answering.",
            schema(
                required = listOf("url"),
                props = mapOf(
                    "url" to prop("string", "An http or https address."),
                    "max_chars" to prop("integer", "How much text to keep (default 16000, at most 60000). The whole article usually fits in the default."),
                ),
            ),
        ),
        ToolSpec(
            "model_prices",
            "The models of the server this app is connected to right now, with that server's own rates: input and " +
                "output price per 1M tokens, its discount, the maker's list price beside it, context and features. " +
                "This is the first thing to call before quoting, choosing or comparing a model or an API price, " +
                "because this server's own rate is the only one that applies to this app's calls. Prices from a " +
                "marketplace, an aggregator or the maker's page are other sources: name them as such and never put " +
                "their numbers in the same figure or the same table column as this server's.",
            schema(
                required = listOf("model"),
                props = mapOf(
                    "model" to prop("string", "Model ids, comma separated (\"glm-5.4\" or \"glm-5.4,gpt-6.3-astra\"); \"all\" lists what the server has."),
                    "limit" to prop("integer", "How many models to show (default 6, at most 20)."),
                ),
            ),
        ),
        ToolSpec(
            "run_script",
            "Run a short sh script on this phone, in the app's own files directory, and return what it printed " +
                "(stdout and stderr). For local automation the screen cannot do, e.g. renaming files by date or " +
                "reading a downloaded page. It runs as the app's user, not as root.",
            schema(
                required = listOf("script"),
                props = mapOf(
                    "script" to prop("string", "The shell script, at most 4000 characters."),
                    "timeout_ms" to prop("integer", "Give up after this long (default 10000, at most 30000)."),
                ),
            ),
        ),
        ToolSpec(
            "run_shell",
            "The same local shell as run_script (sh, in the app's own files directory), under the name the phone " +
                "tools use. Returns the exit code and what the command printed.",
            schema(
                required = listOf("command"),
                props = mapOf(
                    "command" to prop("string", "The command line, e.g. \"ls -la && du -sh .\""),
                    "timeout_ms" to prop("integer", "Give up after this long (default 10000, at most 30000)."),
                ),
            ),
        ),
        ToolSpec(
            "sandbox_info",
            "What the local Linux sandbox has: which interpreters and tools are installed (sh, python3, node, busybox, " +
                "curl, unzip, git), and where its working directory is.",
            schema(),
        ),
    )

    /** The user's own page and their own script. */
    override val userText: Set<String> = setOf("web_read", "web_search", "run_script", "run_shell", "sandbox_info")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "web_search" -> {
            val query = args.str("query") ?: throw ArgException("query required")
            val limit = (args.int("limit") ?: 5).coerceIn(1, 8)
            val key = runCatching { searchKey() }.getOrDefault("")
            val result = FastSearch.search(query, key, if (Lang.korean) "ko" else "en", limit)
            ToolResult(result.render(), null, null, null)
        }
        "model_prices" -> {
            val model = args.str("model").orEmpty()
            val limit = (args.int("limit") ?: 6).coerceIn(1, 20)
            ToolResult(catalog(model, limit), null, null, null)
        }
        "web_read" -> {
            val url = args.str("url") ?: throw ArgException("url required")
            val max = (args.int("max_chars") ?: 16000).coerceIn(500, 60000)
            ToolResult(readPage(url, max), null, null, null)
        }
        "run_script" -> {
            val script = args.str("script") ?: throw ArgException("script required")
            val timeout = (args.int("timeout_ms") ?: 10_000).coerceIn(500, 30_000)
            ToolResult(runScript(script, timeout.toLong()), null, null, null)
        }
        "run_shell" -> {
            val command = args.str("command") ?: throw ArgException("command required")
            val timeout = (args.int("timeout_ms") ?: 10_000).coerceIn(500, 30_000)
            ToolResult(runScript(command, timeout.toLong()), null, null, null)
        }
        "sandbox_info" -> ToolResult(sandboxInfo(), null, null, null)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    /**
     * The connected server's own catalog, asked with the app's own key: the exact rates this app is billed, one
     * source. The catalog is one long JSON (several megabytes), so it gets a larger cap than a page and only the
     * models asked for are parsed (see [ModelCatalog]).
     */
    private suspend fun catalog(query: String, limit: Int): String = withContext(Dispatchers.IO) {
        val base = runCatching { serverBase() }.getOrDefault("").trim().trimEnd('/')
        if (base.isEmpty()) {
            return@withContext tr(
                "ERROR: no model server is set, so there is no catalog to read",
                "ERROR: 모델 서버가 설정돼 있지 않아 읽을 카탈로그가 없어요",
            )
        }
        val key = runCatching { serverKey() }.getOrDefault("").trim()
        val url = "$base/models"
        val page = fetch(url, key, CATALOG_BYTES)
        val body = page.text
            ?: return@withContext tr(
                "ERROR: the catalog could not be read (${page.error})",
                "ERROR: 카탈로그를 읽지 못했어요 (${page.error})",
            )
        ModelCatalog.rates(body, query, limit, WebSearch.linkLabel(url))
    }

    /** One GET with JSON in mind: the body, or null and [Page.error] saying what the server answered. */
    private fun fetch(rawUrl: String, bearer: String, maxBytes: Int): Page {
        val connection = try {
            (URL(rawUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 25_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PhoneUse")
                setRequestProperty("Accept", "application/json")
                if (bearer.isNotBlank()) setRequestProperty("Authorization", "Bearer $bearer")
            }
        } catch (e: Exception) {
            return Page(null, e.message ?: "bad address")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) {
                Page(null, "HTTP $code")
            } else {
                Page(connection.inputStream.use { readUpTo(it, maxBytes) }.toString(Charsets.UTF_8), "")
            }
        } catch (e: Exception) {
            Page(null, e.message ?: "connection failed")
        } finally {
            connection.disconnect()
        }
    }

    /** What one fetch brought back: the body, or the reason there is none. */
    private class Page(val text: String?, val error: String)

    private suspend fun readPage(rawUrl: String, maxChars: Int): String = withContext(Dispatchers.IO) {
        val url = try {
            URL(rawUrl)
        } catch (e: Exception) {
            return@withContext tr("ERROR: not a web address: $rawUrl", "ERROR: 웹 주소가 아니에요: $rawUrl")
        }
        if (url.protocol != "http" && url.protocol != "https") {
            return@withContext tr("ERROR: only http and https are read", "ERROR: http와 https 주소만 읽을 수 있어요")
        }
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
            if (code !in 200..299) {
                return@withContext tr("ERROR: the page answered HTTP $code", "ERROR: 페이지가 HTTP $code 로 응답했어요")
            }
            val type = connection.contentType.orEmpty()
            val stream = connection.inputStream
            val bytes = stream.use { readUpTo(it, MAX_BYTES) }
            val charset = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1) ?: "UTF-8"
            val body = try {
                bytes.toString(charset(charset))
            } catch (e: Exception) {
                bytes.toString(Charsets.UTF_8)
            }
            val text = if (type.contains("html", ignoreCase = true)) htmlToText(body) else body
            text.trim().take(maxChars)
        } catch (e: Exception) {
            tr("ERROR: could not read the page (${e.message})", "ERROR: 페이지를 읽지 못했어요 (${e.message})")
        } finally {
            connection?.disconnect()
        }
    }

    private fun charset(name: String): java.nio.charset.Charset = try {
        java.nio.charset.Charset.forName(name)
    } catch (e: Exception) {
        Charsets.UTF_8
    }

    /** At most [limit] bytes, read in one pass (InputStream.readNBytes needs a newer Android than minSdk). */
    private fun readUpTo(stream: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(limit, 64 * 1024))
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

    /**
     * The page as text: scripts, styles and tags removed, whitespace squeezed, with what makes the body readable kept
     * — the title, the page's own description, headings marked as headings and list items with a dash, so a long
     * article comes back as a page someone can read instead of one wall of words.
     */
    private fun htmlToText(html: String): String {
        fun firstGroup(pattern: String): String? =
            Regex(pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() }

        val title = firstGroup("<title[^>]*>(.*?)</title>")
        // The page's own summary: what the search result (and the reader) is sold on.
        val description = firstGroup("<meta[^>]+name=[\"']description[\"'][^>]*content=[\"']([^\"']{20,400})[\"']")
            ?: firstGroup("<meta[^>]+property=[\"']og:description[\"'][^>]*content=[\"']([^\"']{20,400})[\"']")
        val withoutNoise = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<noscript[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("<h([1-6])[^>]*>", RegexOption.IGNORE_CASE), "\n## ")
            .replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "\n- ")
            .replace(Regex("<t[dh][^>]*>", RegexOption.IGNORE_CASE), " | ")
            .replace(Regex("</(p|div|li|tr|h[1-6]|br|table|section|article)>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        val text = unescape(withoutNoise.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("#{3,}"), "##")
            .lineSequence()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            // A heading marker left alone on its line (an empty <h2>) carries nothing.
            .filter { it.isNotEmpty() && it != "##" && it != "-" && it != "|" }
            .joinToString("\n")
        return buildString {
            if (!title.isNullOrEmpty()) append(title).append("\n\n")
            if (!description.isNullOrEmpty() && !description.equals(title, ignoreCase = true)) {
                append(description).append("\n\n")
            }
            append(text)
        }.trim()
    }

    private fun unescape(text: String): String = text
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace(Regex("&#x([0-9a-fA-F]{1,6});")) { m -> codePoint(m.groupValues[1].toInt(16)) }
        .replace(Regex("&#(\\d{1,7});")) { m -> codePoint(m.groupValues[1].toIntOrNull() ?: return@replace m.value) }

    /** One numeric character reference as its character; the reference itself when it is not a valid code point. */
    private fun codePoint(value: Int): String = runCatching { String(Character.toChars(value)) }.getOrNull() ?: ""

    /** Which interpreters the phone's own userland offers, and where the sandbox keeps its files. */
    private suspend fun sandboxInfo(): String = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "scripts").apply { mkdirs() }
        val probe = runScript(
            "for t in sh bash python3 python node busybox curl wget unzip git awk sed grep; do " +
                "if command -v \$t >/dev/null 2>&1; then echo \"\$t \$(command -v \$t)\"; fi; done",
            8_000,
        )
        "dir: ${dir.absolutePath}\n$probe"
    }

    private suspend fun runScript(script: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        if (script.length > MAX_SCRIPT) {
            return@withContext tr("ERROR: the script is too long", "ERROR: 스크립트가 너무 길어요")
        }
        val dir = File(context.filesDir, "scripts").apply { mkdirs() }
        val process = try {
            ProcessBuilder("sh", "-c", script)
                .directory(dir)
                .redirectErrorStream(true)
                .apply {
                    environment()["HOME"] = dir.absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                }
                .start()
        } catch (e: Exception) {
            return@withContext tr("ERROR: the shell could not start (${e.message})", "ERROR: 셸을 시작하지 못했어요 (${e.message})")
        }
        try {
            process.outputStream.close()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return@withContext tr("ERROR: the script ran longer than ${timeoutMs}ms and was stopped", "ERROR: 스크립트가 ${timeoutMs}ms를 넘어 중지했어요")
            }
            val output = process.inputStream.use { readUpTo(it, MAX_OUTPUT) }.toString(Charsets.UTF_8)
            val code = process.exitValue()
            if (output.isBlank()) {
                tr("OK: exit $code, no output", "OK: 종료 코드 $code, 출력 없음")
            } else {
                "exit $code\n$output".take(MAX_OUTPUT)
            }
        } catch (e: Exception) {
            tr("ERROR: the script failed (${e.message})", "ERROR: 스크립트가 실패했어요 (${e.message})")
        } finally {
            process.destroy()
        }
    }

    private companion object {
        const val MAX_BYTES = 4_000_000
        // A model catalog is one long JSON (4.5 MB when written in December 2026); it has to fit whole.
        const val CATALOG_BYTES = 16_000_000
        const val MAX_OUTPUT = 8000
        const val MAX_SCRIPT = 4000
    }
}
