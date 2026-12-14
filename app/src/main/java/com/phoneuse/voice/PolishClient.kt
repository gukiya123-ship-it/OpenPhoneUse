package com.phoneuse.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * `POST {base}/chat/completions` on the server the microphone already uses, asking its fast model for [text] cleaned
 * up (see [VoicePolish]). Returns null on anything that is not an answer — no key, an unreachable server, a refusal,
 * a timeout — because the caller's rule is that the words as heard are used in that case.
 *
 * The call is bounded by [timeoutMs] from end to end: it sits between the stop button and the text arriving, so a
 * server that takes longer than that is not waited for.
 */
class PolishClient(
    private val http: OkHttpClient,
    private val timeoutMs: Long = VoicePolish.TIMEOUT_MS,
) {
    suspend fun polish(config: PolishConfig, text: String): String? {
        if (!config.usable) return null
        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(VoicePolish.url(config.baseUrl))
                .header("Authorization", "Bearer ${com.phoneuse.app.KeyText.key(config.key)}")
                .post(VoicePolish.requestBody(config, text).toRequestBody(JSON))
                .build()
            val call = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            try {
                call.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    VoicePolish.responseText(response.body.string())
                }
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
