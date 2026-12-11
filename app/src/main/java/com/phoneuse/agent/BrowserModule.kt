package com.phoneuse.agent

import android.content.Context
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.web.BrowserHub
import kotlinx.serialization.json.JsonObject

/**
 * The built-in browser as tools: open a page, read it as text, click, type, run a script, and check where it is.
 *
 * The page lives in the app's own WebView (see [BrowserHub]), not on the user's screen, so a lookup, a price check or
 * a download goes on while they keep using the phone. Logins persist between runs through the browser's cookies.
 */
internal class BrowserModule(private val context: Context) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "browser_open",
            "Open a page in the app's own background browser (not the user's screen) and return its title and text. " +
                "Logins are kept for later calls.",
            schema(
                required = listOf("url"),
                props = mapOf(
                    "url" to prop("string", "Address, e.g. https://m.naver.com."),
                    "max_chars" to prop("integer", "How much of the page text to return (default 16000, at most 60000)."),
                ),
            ),
        ),
        ToolSpec(
            "browser_read_page",
            "Read the page the browser has open as text, without reloading it. The app's own browser needs no screen and no taps.",
            schema(props = mapOf("max_chars" to prop("integer", "How much text (default 16000, at most 60000)."))),
        ),
        ToolSpec(
            "browser_click",
            "Click in the open page: by CSS selector, or by the text on the link or button.",
            schema(
                props = mapOf(
                    "selector" to prop("string", "CSS selector, e.g. #login, a.more."),
                    "text" to prop("string", "Visible text of the link or button, when no selector is given."),
                ),
            ),
        ),
        ToolSpec(
            "browser_type",
            "Type into a field of the open page (by CSS selector, or the first input). submit presses Enter or " +
                "submits the form.",
            schema(
                required = listOf("text"),
                props = mapOf(
                    "text" to prop("string", "What to type."),
                    "selector" to prop("string", "CSS selector of the field (optional)."),
                    "submit" to prop("boolean", "Submit after typing."),
                ),
            ),
        ),
        ToolSpec(
            "browser_eval_js",
            "Run JavaScript in the open page and return what it evaluates to. Use it to read tables, prices or " +
                "attributes the text of the page does not show.",
            schema(required = listOf("script"), props = mapOf("script" to prop("string", "JavaScript, e.g. document.querySelectorAll('h2').length"))),
        ),
        ToolSpec(
            "browser_state",
            "The address and title of the open page.",
            schema(),
        ),
        ToolSpec(
            "browser_close",
            "Close the page (cookies and logins stay).",
            schema(),
        ),
    )

    /** What the user asked to look at, and what the page itself says, is not somebody else's message to them. */
    override val userText: Set<String> = setOf("browser_state", "browser_close")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "browser_open" -> {
            val url = args.str("url") ?: throw ArgException("url required")
            val max = (args.int("max_chars") ?: 16000).coerceIn(200, 60000)
            val loaded = BrowserHub.open(this.context, url)
            if (!loaded) {
                ToolResult(
                    tr("ERROR: the page did not load in time ($url)", "ERROR: 페이지가 시간 안에 열리지 않았어요 ($url)"),
                    null, null, null,
                )
            } else {
                val state = BrowserHub.state(this.context)
                val text = BrowserHub.readText(this.context, max)
                ToolResult("$state\n\n$text", null, null, null)
            }
        }
        "browser_read_page" -> {
            val max = (args.int("max_chars") ?: 16000).coerceIn(200, 60000)
            ToolResult(BrowserHub.readText(this.context, max), null, null, null)
        }
        "browser_click" -> {
            val selector = args.str("selector")
            val text = args.str("text")
            if (selector.isNullOrBlank() && text.isNullOrBlank()) throw ArgException("selector or text required")
            val clicked = BrowserHub.click(this.context, selector, text)
            ToolResult(
                if (clicked) tr("OK: clicked.", "OK: 눌렀어요.") else tr("ERROR: nothing on the page matched", "ERROR: 페이지에서 해당 요소를 찾지 못했어요"),
                null, null, null,
            )
        }
        "browser_type" -> {
            val value = args.str("text") ?: throw ArgException("text required")
            val typed = BrowserHub.type(this.context, args.str("selector"), value, args.bool("submit") == true)
            ToolResult(
                if (typed) tr("OK: typed.", "OK: 입력했어요.") else tr("ERROR: no field on the page matched", "ERROR: 입력할 칸을 찾지 못했어요"),
                null, null, null,
            )
        }
        "browser_eval_js" -> {
            val script = args.str("script") ?: throw ArgException("script required")
            ToolResult(BrowserHub.evalJs(this.context, script).take(MAX_JS_RESULT), null, null, null)
        }
        "browser_state" -> ToolResult(BrowserHub.state(this.context), null, null, null)
        "browser_close" -> {
            BrowserHub.close()
            ToolResult(tr("Closed the page.", "페이지를 닫았어요."), null, null, null)
        }
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    private companion object {
        const val MAX_JS_RESULT = 8000
    }
}
