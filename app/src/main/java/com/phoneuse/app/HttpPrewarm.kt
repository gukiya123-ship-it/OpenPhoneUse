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

    /** The hosts of the providers this build can be configured with. */
    private val HOSTS = listOf(
        "https://generativelanguage.googleapis.com/",
        "https://api.openai.com/",
        "https://api.anthropic.com/",
        "https://api.x.ai/",
    )

    /** Warms the known providers and the user's own compatible server; safe to call on every run start. */
    fun warm(client: OkHttpClient) {
        val urls = ArrayList(HOSTS)
        scope.launch {
            runCatching {
                val own = AppGraph.settings.compatibleBaseUrl.first()
                if (own.isNotBlank()) urls.add(own)
            }
            warm(client, urls)
        }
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
