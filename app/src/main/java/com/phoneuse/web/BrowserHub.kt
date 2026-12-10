package com.phoneuse.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * The app's own browser: one WebView the agent drives while the user keeps their screen.
 *
 * It sits in a two-pixel, transparent window that cannot be touched or focused, so pages render and their scripts run
 * without covering anything. Logins and cookies persist across runs (CookieManager and DOM storage), which is what
 * makes a repeated lookup on the same site a single call.
 *
 * Nothing here is a browser tab the user sees: opening a page for them is still `open_uri`.
 */
@SuppressLint("SetJavaScriptEnabled")
object BrowserHub {
    private var web: WebView? = null
    private var window: View? = null
    private var loaded = CompletableDeferred<Unit>()

    /** The address the page has now, as the page reports it. */
    @Volatile
    var currentUrl: String? = null
        private set

    private fun main(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }

    /** The engine, created on first use in the app process. Must be called on the main thread. */
    private fun ensure(context: Context): WebView? {
        web?.let { return it }
        val view = try {
            WebView(context.applicationContext)
        } catch (e: Throwable) {
            return null
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = true
            userAgentString = userAgentString + " PhoneUse/1.0"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.setBackgroundColor(Color.TRANSPARENT)
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                currentUrl = url
                loaded.complete(Unit)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
        }
        // A window small enough to be invisible but real enough for the page to lay out and run.
        val params = WindowManager.LayoutParams(
            2, 2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = 0
            y = 0
            alpha = 0.01f
        }
        try {
            val manager = context.getSystemService(WindowManager::class.java)
            manager?.addView(view, params)
            window = view
        } catch (e: Throwable) {
            // No overlay permission: the WebView still loads and runs scripts unattached.
            window = null
        }
        web = view
        return view
    }

    /** Loads [url] and waits for the page to finish; returns false when it did not load in time. */
    suspend fun open(context: Context, url: String, timeoutMs: Long = 20_000): Boolean = withContext(Dispatchers.Main) {
        val view = ensure(context) ?: return@withContext false
        val target = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        loaded = CompletableDeferred()
        view.loadUrl(target)
        withTimeoutOrNull(timeoutMs) { loaded.await() } != null
    }

    /** The page as text: what a reader would see, whitespace squeezed. */
    suspend fun readText(context: Context, maxChars: Int): String = withContext(Dispatchers.Main) {
        ensure(context) ?: return@withContext ""
        val text = evaluate(
            "(() => { const t = document.title || ''; const b = document.body ? document.body.innerText : ''; " +
                "return (t ? t + '\\n\\n' : '') + b; })()",
        )
        text.take(maxChars)
    }

    suspend fun title(context: Context): String = withContext(Dispatchers.Main) {
        ensure(context) ?: return@withContext ""
        evaluate("document.title")
    }

    /** Taps an element by CSS selector, or the first element whose text contains [text]. */
    suspend fun click(context: Context, selector: String?, text: String?): Boolean = withContext(Dispatchers.Main) {
        ensure(context) ?: return@withContext false
        val script = when {
            !selector.isNullOrBlank() -> """
                (() => {
                  const el = document.querySelector(${quote(selector)});
                  if (!el) return 'notfound';
                  el.scrollIntoView({block:'center'});
                  el.click();
                  return 'ok';
                })()
            """.trimIndent()
            !text.isNullOrBlank() -> """
                (() => {
                  const want = ${quote(text)};
                  const all = Array.from(document.querySelectorAll('a,button,input,[role=button],[onclick]'));
                  const el = all.find(e => ((e.innerText || e.value || e.getAttribute('aria-label') || '')).includes(want));
                  if (!el) return 'notfound';
                  el.scrollIntoView({block:'center'});
                  el.click();
                  return 'ok';
                })()
            """.trimIndent()
            else -> return@withContext false
        }
        evaluate(script) == "ok"
    }

    /** Types into a field (by selector, or the first visible input when null), optionally pressing Enter. */
    suspend fun type(context: Context, selector: String?, value: String, submit: Boolean): Boolean =
        withContext(Dispatchers.Main) {
            ensure(context) ?: return@withContext false
            val script = """
                (() => {
                  const sel = ${quote(selector.orEmpty())};
                  const el = sel ? document.querySelector(sel) : document.querySelector('input:not([type=hidden]), textarea');
                  if (!el) return 'notfound';
                  el.focus();
                  el.value = ${quote(value)};
                  el.dispatchEvent(new Event('input', {bubbles: true}));
                  el.dispatchEvent(new Event('change', {bubbles: true}));
                  ${if (submit) "if (el.form) { el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit(); } else { el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', keyCode:13, bubbles:true})); }" else ""}
                  return 'ok';
                })()
            """.trimIndent()
            evaluate(script) == "ok"
        }

    /** Runs [script] in the page and returns what it evaluated to. */
    suspend fun evalJs(context: Context, script: String): String = withContext(Dispatchers.Main) {
        ensure(context) ?: return@withContext ""
        evaluate(script)
    }

    /** Where the page is now: address and title. */
    suspend fun state(context: Context): String = withContext(Dispatchers.Main) {
        val view = ensure(context) ?: return@withContext ""
        val url = view.url ?: currentUrl ?: ""
        "$url\n${evaluate("document.title")}"
    }

    /** Ends the session: clears the window; cookies stay, so a login survives. */
    suspend fun close() = withContext(Dispatchers.Main) {
        val view = web ?: return@withContext
        view.loadUrl("about:blank")
    }

    /** Frees the engine (called when the app closes a run that used it, or on low memory). */
    suspend fun destroy() = withContext(Dispatchers.Main) {
        web?.let { view ->
            try {
                (window?.context?.getSystemService(WindowManager::class.java))?.removeView(view)
            } catch (e: Throwable) {
            }
            try {
                view.destroy()
            } catch (e: Throwable) {
            }
        }
        web = null
        window = null
    }

    /** Runs JS and waits for its value; a page that never answers gives "". */
    private suspend fun evaluate(script: String): String = suspendCancellableCoroutine { cont ->
        val view = web
        if (view == null) {
            if (cont.isActive) cont.resume("")
            return@suspendCancellableCoroutine
        }
        view.evaluateJavascript(script) { value ->
            if (cont.isActive) cont.resume(decode(value))
        }
    }

    /** A JS string result arrives JSON-encoded: strip the quotes and undo the escapes. */
    private fun decode(value: String?): String {
        val raw = value ?: return ""
        if (raw == "null") return ""
        if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            return try {
                org.json.JSONTokener(raw).nextValue() as? String ?: raw
            } catch (e: Exception) {
                raw.substring(1, raw.length - 1)
            }
        }
        return raw
    }

    private fun quote(text: String): String = buildString {
        append('"')
        for (c in text) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(c)
        }
        append('"')
    }
}
