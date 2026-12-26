package com.phoneuse.media

import com.phoneuse.i18n.tr
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What one generation call left: the finished bytes, or the sentence to report (starting with "ERROR: "). */
sealed interface GenOutcome {
    class Ok(val bytes: ByteArray, val mime: String, val model: GenModel, val seconds: Double) : GenOutcome
    class Failed(val message: String) : GenOutcome
}

/**
 * Calls the provider a [GenModel] belongs to (v0.0.96):
 *
 * - **Pollinations** (`pollinations-sana`, free, no key): GET the prompt URL, the answer is the picture itself.
 *   One picture per 45 seconds per network; a 402 FREE_LIMIT says how many seconds to wait.
 * - **Gemini** (image models, and gemini-omni for video): generateContent with the key in the `x-goog-api-key`
 *   header, rotating through the Gemini Live keys on 429/403/5xx; a free-tier "limit: 0" 429 is reported as
 *   exactly that (the keys on this phone are free tier, so image models answer that).
 * - **APIMaster** (OpenAI-style `/images/generations`, `/videos/generations` + polling): Bearer key; a 403 means
 *   the token has no access to that model; video is a task that is polled until done and then downloaded.
 *
 * Every network call happens here; the tool module only parses arguments and saves what comes back.
 */
class MediaGenerator(
    private val http: OkHttpClient,
    private val liveKeys: suspend () -> List<String> = { emptyList() },
    private val apiMasterKey: suspend () -> String = { "" },
    private val geminiBase: String = MediaGen.GEMINI_BASE,
    private val pollinationsBase: String = MediaGen.POLLINATIONS_BASE,
    private val apiMasterBase: String = MediaGen.APIMASTER_BASE,
    private val pollSeconds: Int = 3,
    private val pollAttempts: Int = 60,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val seed: () -> Int = { Random.nextInt(1, 1_000_000) },
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** A picture with the model [modelId] of Settings › 그림·영상 만들기. */
    suspend fun image(prompt: String, aspect: String, modelId: String): GenOutcome = withContext(Dispatchers.IO) {
        val model = ImageModels.of(modelId)
        val started = now()
        when (model.provider) {
            GenProvider.POLLINATIONS -> pollinations(prompt, aspect, model, started)
            GenProvider.GEMINI -> gemini(prompt, aspect, model, started, video = false)
            GenProvider.APIMASTER -> apiMasterImage(prompt, aspect, model, started)
        }
    }

    /** A video with the model [modelId]; [VideoModels.AUTO] answers honestly that no free route exists. */
    suspend fun video(prompt: String, aspect: String, seconds: Int, modelId: String): GenOutcome = withContext(Dispatchers.IO) {
        val model = VideoModels.of(modelId)
        val started = now()
        when {
            model.id == VideoModels.AUTO -> GenOutcome.Failed(MediaGen.noFreeVideoMessage())
            model.provider == GenProvider.GEMINI -> gemini(prompt, aspect, model, started, video = true)
            model.provider == GenProvider.APIMASTER -> apiMasterVideo(prompt, aspect, seconds, model, started)
            else -> GenOutcome.Failed(MediaGen.noFreeVideoMessage())
        }
    }

    // ------------------------------------------------------------------ Pollinations (free, keyless)

    private fun pollinations(prompt: String, aspect: String, model: GenModel, started: Long): GenOutcome {
        val url = MediaGen.pollinationsUrl(pollinationsBase, prompt, aspect, seed())
        val request = Request.Builder().url(url).header("Accept", "image/*").get().build()
        return try {
            http.newCall(request).execute().use { r ->
                val code = r.code
                val type = r.header("Content-Type").orEmpty()
                val body = r.body?.bytes() ?: ByteArray(0)
                if (code in 200..299 && type.startsWith("image/") && body.isNotEmpty()) {
                    GenOutcome.Ok(body, type.substringBefore(';').trim(), model, elapsed(started))
                } else {
                    val text = String(body, Charsets.UTF_8)
                    val retry = MediaGen.retrySeconds(text) ?: r.header("Retry-After")?.toIntOrNull()
                    if (code == 402 || code == 429 || text.contains("FREE_LIMIT")) {
                        GenOutcome.Failed(MediaGen.pollinationsLimitMessage(retry))
                    } else {
                        GenOutcome.Failed(MediaGen.pollinationsFailure(code, MediaGen.errorMessage(text) ?: text.take(120)))
                    }
                }
            }
        } catch (e: Exception) {
            GenOutcome.Failed(MediaGen.networkFailure(e.message))
        }
    }

    // ------------------------------------------------------------------ Gemini (x-goog-api-key, keys rotate)

    private suspend fun gemini(prompt: String, aspect: String, model: GenModel, started: Long, video: Boolean): GenOutcome {
        val keys = runCatching { liveKeys() }.getOrDefault(emptyList()).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return GenOutcome.Failed(MediaGen.noGeminiKeyMessage())
        val url = MediaGen.geminiImageUrl(geminiBase, model.remote)
        val body = if (video) MediaGen.geminiVideoBody(prompt, aspect) else MediaGen.geminiImageBody(prompt, aspect)
        var last: String? = null
        for (key in keys) {
            val (code, text) = runCatching { postJson(url, mapOf("x-goog-api-key" to key), body) }
                .getOrElse { return GenOutcome.Failed(MediaGen.networkFailure(it.message)) }
            if (code in 200..299) {
                val inline = MediaGen.geminiInline(text)
                if (inline != null) {
                    val mime = if (video && inline.mime == "image/png") "video/mp4" else inline.mime
                    return GenOutcome.Ok(inline.bytes, mime, model, elapsed(started))
                }
                val said = MediaGen.geminiText(text)
                return GenOutcome.Failed(
                    if (video) {
                        tr(
                            "ERROR: Gemini answered without a video${if (said.isBlank()) "" else " ($said)"}",
                            "ERROR: Gemini가 영상 없이 답했어요${if (said.isBlank()) "" else " ($said)"}",
                        )
                    } else {
                        tr(
                            "ERROR: Gemini answered without an image${if (said.isBlank()) "" else " ($said)"}",
                            "ERROR: Gemini가 그림 없이 답했어요${if (said.isBlank()) "" else " ($said)"}",
                        )
                    },
                )
            }
            val message = MediaGen.geminiFailure(code, text, model, video)
            // A 400 is about the request itself, not the key: another key would be refused the same way.
            if (code == 400) return GenOutcome.Failed(message)
            last = message
        }
        val tried = tr(" (tried ${keys.size} key${if (keys.size == 1) "" else "s"})", " (키 ${keys.size}개 모두 확인)")
        return GenOutcome.Failed((last ?: MediaGen.networkFailure(null)) + tried)
    }

    // ------------------------------------------------------------------ APIMaster (Bearer key, paid)

    private suspend fun apiMasterImage(prompt: String, aspect: String, model: GenModel, started: Long): GenOutcome {
        val key = runCatching { apiMasterKey() }.getOrDefault("").trim()
        if (key.isEmpty()) return GenOutcome.Failed(MediaGen.noApiMasterKeyMessage())
        val url = apiMasterBase.trimEnd('/') + "/images/generations"
        val body = MediaGen.apiMasterImageBody(model.remote, prompt, aspect)
        val (code, text) = runCatching { postJson(url, mapOf("Authorization" to "Bearer $key"), body) }
            .getOrElse { return GenOutcome.Failed(MediaGen.networkFailure(it.message)) }
        if (code !in 200..299) return GenOutcome.Failed(MediaGen.apiMasterFailure(code, text, model, video = false))
        val ref = MediaGen.apiMasterImage(text)
            ?: return GenOutcome.Failed(tr("ERROR: APIMaster answered without an image", "ERROR: APIMaster가 그림 없이 답했어요"))
        val bytes = when {
            ref.b64 != null -> runCatching { Base64.getDecoder().decode(ref.b64) }.getOrNull()
            ref.url != null -> download(ref.url)
            else -> null
        } ?: return GenOutcome.Failed(tr("ERROR: the generated image could not be downloaded", "ERROR: 만든 그림을 내려받지 못했어요"))
        return GenOutcome.Ok(bytes, sniffMime(bytes, "image/png"), model, elapsed(started))
    }

    private suspend fun apiMasterVideo(prompt: String, aspect: String, seconds: Int, model: GenModel, started: Long): GenOutcome {
        val key = runCatching { apiMasterKey() }.getOrDefault("").trim()
        if (key.isEmpty()) return GenOutcome.Failed(MediaGen.noApiMasterKeyMessage())
        val base = apiMasterBase.trimEnd('/')
        val body = MediaGen.apiMasterVideoBody(model.remote, prompt, seconds, aspect)
        val (code, text) = runCatching { postJson(base + "/videos/generations", mapOf("Authorization" to "Bearer $key"), body) }
            .getOrElse { return GenOutcome.Failed(MediaGen.networkFailure(it.message)) }
        if (code !in 200..299) return GenOutcome.Failed(MediaGen.apiMasterFailure(code, text, model, video = true))
        val task = MediaGen.taskId(text)
            ?: return GenOutcome.Failed(tr("ERROR: APIMaster did not return a task id", "ERROR: APIMaster가 작업 번호를 주지 않았어요"))
        // Accepted (HTTP 200) only means the job is queued: poll the task until it finishes.
        repeat(pollAttempts) {
            delay(pollSeconds * 1000L)
            val (pollCode, pollText) = runCatching {
                getJson(base + "/videos/" + task, mapOf("Authorization" to "Bearer $key"))
            }.getOrElse { return GenOutcome.Failed(MediaGen.networkFailure(it.message)) }
            if (pollCode !in 200..299) {
                return GenOutcome.Failed(MediaGen.apiMasterFailure(pollCode, pollText, model, video = true))
            }
            when (MediaGen.videoState(pollText)) {
                "done" -> {
                    val link = MediaGen.videoUrl(pollText)
                        ?: return GenOutcome.Failed(tr("ERROR: the finished video has no download link", "ERROR: 끝난 영상의 내려받기 주소가 없어요"))
                    val url = if (link.startsWith("http", ignoreCase = true)) link else base + "/" + link.trimStart('/')
                    val bytes = download(url)
                        ?: return GenOutcome.Failed(tr("ERROR: the generated video could not be downloaded", "ERROR: 만든 영상을 내려받지 못했어요"))
                    return GenOutcome.Ok(bytes, sniffMime(bytes, "video/mp4"), model, elapsed(started))
                }
                "failed" -> return GenOutcome.Failed(MediaGen.apiMasterFailure(500, pollText, model, video = true))
            }
        }
        return GenOutcome.Failed(tr("ERROR: the video took too long to finish", "ERROR: 영상이 너무 오래 걸려요 (${task})"))
    }

    // ------------------------------------------------------------------ HTTP helpers

    /** POST [body] as JSON and return `(HTTP code, response text)`; both success and error bodies are read. */
    private fun postJson(url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        val builder = Request.Builder().url(url).post(body.toRequestBody(jsonType))
        for ((k, v) in headers) builder.header(k, v)
        return http.newCall(builder.build()).execute().use { r -> r.code to (r.body?.string() ?: "") }
    }

    private fun getJson(url: String, headers: Map<String, String>): Pair<Int, String> {
        val builder = Request.Builder().url(url).get()
        for ((k, v) in headers) builder.header(k, v)
        return http.newCall(builder.build()).execute().use { r -> r.code to (r.body?.string() ?: "") }
    }

    /** GET a finished picture or video; null on a non-2xx answer or an empty body. */
    private fun download(url: String): ByteArray? = runCatching {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            if (r.code !in 200..299) {
                null
            } else {
                val bytes = r.body?.bytes()
                if (bytes == null || bytes.isEmpty()) null else bytes
            }
        }
    }.getOrNull()

    /** The bytes' real type from their magic numbers (JPEG, PNG, WebP, MP4), else [fallback]. */
    private fun sniffMime(bytes: ByteArray, fallback: String): String {
        fun at(i: Int): Int = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0xFF && at(1) == 0xD8 -> "image/jpeg"
            at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47 -> "image/png"
            at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 && at(8) == 0x57 && at(9) == 0x45 -> "image/webp"
            at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70 -> "video/mp4"
            else -> fallback
        }
    }

    private fun elapsed(started: Long): Double = ((now() - started).coerceAtLeast(0)) / 1000.0
}
