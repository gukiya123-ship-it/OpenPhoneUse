package com.phoneuse.app

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Opens the model server's connection before the first step needs it: a DNS lookup and a TLS + HTTP/2 handshake take
 * 200-600 ms on a phone, and paying it while the user waits for the first word is the slowest part of a run that
 * otherwise starts fast.
 *
 * A warmed connection sits in OkHttp's pool; the first real call then only sends a request. Warm-up is one request per
 * host per process, a HEAD of the endpoint's base path (cheap, and refused by most servers is fine — the handshake is
 * what was wanted), and a failure is never shown or retried.
 */
object HttpPrewarm {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmed = ConcurrentHashMap.newKeySet<String>()

    /**
     * The hosts of the providers this build can be configured with. v0.0.77: OpenLux (the router this build starts
     * on) first — a run's first model call goes there, so its connection is the one worth opening at launch.
     */
    private val HOSTS = listOf(
        "https://api.openlux.ai/",
        "https://generativelanguage.googleapis.com/",
        "https://api.openai.com/",
        "https://api.anthropic.com/",
        "https://api.x.ai/",
    )

    /** Warms the known providers and the user's own compatible server; safe to call on every run start. */
    fun warm(client: OkHttpClient) {
        scope.launch {
            val urls = ArrayList<String>(HOSTS.size + 1)
            // The user's own server first: it is the endpoint the next call will actually use.
            runCatching {
                val own = AppGraph.settings.compatibleBaseUrl.first()
                if (own.isNotBlank()) urls.add(own)
            }
            urls.addAll(HOSTS)
            warm(client, urls)
        }
    }

    /**
     * Warms the model server's connection again when it may have lapsed (v0.0.77): OkHttp keeps an idle connection
     * for five minutes, so a phone that sat in a pocket for a while pays the DNS + TLS handshake again on the first
     * message unless it is re-warmed as the app comes to the front. The warmed set is cleared for hosts whose
     * connection is not live any more.
     */
    fun warmAgain(client: OkHttpClient) {
        warmed.clear()
        warm(client)
    }

    /** Warms one URL's host (once per process). */
    fun warm(client: OkHttpClient, url: String) {
        if (url.isBlank()) return
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return
        if (!warmed.add(host)) return
        val request = Request.Builder().url(url).head().build()
        runCatching {
            client.newCall(request).enqueue(
                object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                        // A server that refuses HEAD still answered: the connection is warm either way.
                        Log.d("HttpPrewarm", "warm $host: ${e.message}")
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        response.close()
                    }
                },
            )
        }
    }

    private fun warm(client: OkHttpClient, urls: List<String>) {
        for (url in urls) warm(client, url)
    }
}
