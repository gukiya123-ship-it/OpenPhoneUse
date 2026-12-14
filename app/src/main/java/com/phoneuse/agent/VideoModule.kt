package com.phoneuse.agent

import android.content.Context
import android.net.Uri
import com.phoneuse.i18n.Lang
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.VideoNotes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * `video_notes`: a video on the phone, watched and answered about — what happens, the scenes with their times, the
 * spoken lines and the on-screen text.
 *
 * The phone has no decoder worth shipping, so the file is handed to Gemini's Files API whole ([VideoNotes] holds the
 * request shapes): a resumable upload, a wait until it is ACTIVE, one generateContent call, then the file is deleted
 * from Google's side. Nothing is trimmed or re-encoded, so a spoken line and the scene it belongs to stay together.
 *
 * The bytes are streamed from the phone rather than read into memory ([HttpURLConnection.setFixedLengthStreamingMode]),
 * because a camera video can be a hundred megabytes. The key is the Gemini key the app already keeps for live calls;
 * without it the tool says so instead of guessing at the video's content from its name.
 */
internal class VideoModule(
    private val context: Context,
    /** The Gemini key the app keeps ([com.phoneuse.app.ModelProviders.searchKey]); blank when there is none. */
    private val geminiKey: suspend () -> String = { "" },
) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "video_notes",
            "Watch a video on the phone and answer about it: what happens, the scenes with their [mm:ss] times, the lines " +
                "that are spoken verbatim, and the text shown on screen (price, sign, date). Use it for \"이 동영상 요약해\", " +
                "\"몇 분쯤에 그 장면 나와\", \"무슨 말 하는지 받아 적어\" — never answer about a video from its file name or " +
                "its thumbnail. " + VideoNotes.SOURCE_HELP,
            schema(
                required = listOf("source"),
                props = mapOf(
                    "source" to prop("string", "The video: " + VideoNotes.SOURCE_HELP),
                    "question" to prop("string", "What to find in it, e.g. \"가격이 나오는 장면\". Blank = a full summary."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "video_notes" -> ToolResult(watch(args.str("source").orEmpty(), args.str("question").orEmpty()), null, null, null)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    /** The whole errand: open, upload, wait, ask, delete. */
    private suspend fun watch(source: String, question: String): String = withContext(Dispatchers.IO) {
        val raw = source.trim()
        if (raw.isEmpty()) return@withContext tr("ERROR: source required", "ERROR: 동영상 주소가 필요해요")
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            return@withContext tr(
                "ERROR: only a video on this phone can be watched (a link first has to be downloaded)",
                "ERROR: 폰에 있는 동영상만 볼 수 있어요 (링크는 먼저 내려받아야 해요)",
            )
        }
        val key = runCatching { geminiKey() }.getOrDefault("").trim()
        if (key.isEmpty()) {
            return@withContext tr(
                "ERROR: no Gemini key is set, so the video cannot be watched",
                "ERROR: Gemini 키가 없어 동영상을 볼 수 없어요",
            )
        }
        val video = open(raw) ?: return@withContext tr("ERROR: no video at $raw", "ERROR: $raw 에 동영상이 없어요")
        // A provider that will not say how big a content:// video is gets a copy in the cache, so the upload still has
        // a length and nothing has to be held in memory.
        var temp: File? = null
        val settled: Video? = if (video.size > 0) video else copyToCache(video).let { copy ->
            temp = copy.first
            copy.second
        }
        if (settled == null) {
            temp?.delete()
            return@withContext tr("ERROR: the video could not be read", "ERROR: 동영상을 읽지 못했어요")
        }
        if (VideoNotes.tooBig(settled.size)) {
            temp?.delete()
            return@withContext tr(
                "ERROR: the video is ${settled.size / (1024 * 1024)} MB; ${VideoNotes.MAX_BYTES / (1024 * 1024)} MB is the most that can be watched",
                "ERROR: 동영상이 ${settled.size / (1024 * 1024)}MB예요. 한 번에 볼 수 있는 건 ${VideoNotes.MAX_BYTES / (1024 * 1024)}MB까지예요",
            )
        }
        val started = upload(settled, key)
        if (started is Upload.Failed) {
            temp?.delete()
            return@withContext started.text
        }
        val file = (started as Upload.Done)
        try {
            val ready = awaitActive(file.name, key)
            if (ready != null) return@withContext ready
            val answer = ask(file.uri, file.mime, question, key)
            answer ?: tr(
                "ERROR: the model gave no answer for this video",
                "ERROR: 모델이 이 동영상에 답을 주지 않았어요",
            )
        } finally {
            temp?.delete()
            forget(file.name, key)
        }
    }

    /** A copy of a video whose size the provider would not give: `(the file, the copy)`; the copy may be null. */
    private fun copyToCache(video: Video): Pair<File?, Video?> {
        val name = video.name.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "video.mp4"
        val out = File(context.cacheDir, "watch-" + System.currentTimeMillis() + "-" + name)
        val copied = runCatching {
            val input = video.stream() ?: return@runCatching null
            input.use { i -> out.outputStream().use { o ->
                var total = 0L
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buffer)
                    if (n <= 0) break
                    total += n
                    if (VideoNotes.tooBig(total)) return@runCatching null
                    o.write(buffer, 0, n)
                }
                total
            } }
        }.getOrNull()
        if (copied == null || copied <= 0) {
            out.delete()
            return null to null
        }
        val mime = VideoNotes.mimeOf(out.name) ?: video.mime
        return out to Video(out.length(), mime, name, { runCatching { out.inputStream() }.getOrNull() })
    }

    /** A video opened on the phone: its size, type and a fresh stream, so nothing large sits in memory. */
    private class Video(
        val size: Long,
        val mime: String,
        val name: String,
        val stream: () -> InputStream?,
    )

    private fun open(source: String): Video? {
        if (source.startsWith("content://")) {
            val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return null
            val name = queryName(uri) ?: "video"
            val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("video/") }
                ?: VideoNotes.mimeOf(name) ?: "video/mp4"
            val size = querySize(uri) ?: 0L
            return Video(size, mime, name, { runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() })
        }
        val path = if (source.startsWith("file://")) source.removePrefix("file://") else source
        val file = File(path)
        if (!file.isFile) return null
        val mime = VideoNotes.mimeOf(file.name) ?: return null
        return Video(file.length(), mime, file.name, { runCatching { file.inputStream() }.getOrNull() })
    }

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    private fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** What an upload attempt left: the file Gemini now holds, or the report to give the user. */
    private sealed interface Upload {
        class Done(val name: String, val uri: String, val mime: String) : Upload
        class Failed(val text: String) : Upload
    }

    /** Resumable upload in two steps: start (a session URL), then the bytes, then the file's own resource name. */
    private fun upload(video: Video, key: String): Upload {
        val startUrl = UPLOAD + "?key=" + URLEncoder.encode(key, "UTF-8")
        val body = VideoNotes.uploadStartBody(video.name).toString().toByteArray(Charsets.UTF_8)
        val session = try {
            val c = (URL(startUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-Goog-Upload-Protocol", "resumable")
                setRequestProperty("X-Goog-Upload-Command", "start")
                setRequestProperty("X-Goog-Upload-Header-Content-Length", video.size.toString())
                setRequestProperty("X-Goog-Upload-Header-Content-Type", video.mime)
            }
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val sessionUrl = c.getHeaderField("X-Goog-Upload-URL") ?: c.getHeaderField("x-goog-upload-url")
            val text = if (code in 200..299) c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8) else ""
            c.disconnect()
            if (code !in 200..299) return Upload.Failed(failure(code, text, "업로드를 시작하지 못했어요", "the upload could not start"))
            sessionUrl?.takeIf { it.isNotBlank() } ?: return Upload.Failed(failure(0, text, "업로드 주소를 받지 못했어요", "no upload address came back"))
        } catch (e: Exception) {
            return Upload.Failed(failure(0, "", "업로드를 시작하지 못했어요", "the upload could not start") + " (${e.message})")
        }
        return try {
            val c = (URL(session).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 180_000
                setFixedLengthStreamingMode(video.size)
                setRequestProperty("Content-Type", video.mime)
                setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
                setRequestProperty("X-Goog-Upload-Offset", "0")
            }
            val sent = video.stream() ?: return Upload.Failed(tr("ERROR: the video could not be opened", "ERROR: 동영상을 열지 못했어요"))
            sent.use { input -> c.outputStream.use { out -> input.copyTo(out, 64 * 1024) } }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }
                ?.toString(Charsets.UTF_8).orEmpty()
            c.disconnect()
            if (code !in 200..299) return Upload.Failed(failure(code, text, "동영상을 올리지 못했어요", "the video could not be uploaded"))
            val file = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(text) }.getOrNull()
                ?.let { (it as? JsonObject)?.get("file") as? JsonObject }
            val name = file?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
            val uri = file?.get("uri")?.let { (it as? JsonPrimitive)?.contentOrNull }
            if (name.isNullOrBlank() || uri.isNullOrBlank()) {
                Upload.Failed(failure(0, text, "동영상을 올리지 못했어요", "the video could not be uploaded"))
            } else {
                Upload.Done(name, uri, video.mime)
            }
        } catch (e: Exception) {
            Upload.Failed(failure(0, "", "동영상을 올리지 못했어요", "the video could not be uploaded") + " (${e.message})")
        }
    }

    /** Gemini answers PROCESSING until it has looked at the file: wait for ACTIVE, give up after two minutes. */
    private suspend fun awaitActive(name: String, key: String): String? {
        val url = "$FILES/" + name + "?key=" + URLEncoder.encode(key, "UTF-8")
        repeat(60) {
            val state = get(url)?.let(VideoNotes::state)
            when (state) {
                "ACTIVE" -> return null
                "FAILED" -> return tr("ERROR: Gemini could not read this video", "ERROR: Gemini가 이 동영상을 읽지 못했어요")
                else -> delay(2_000)
            }
        }
        return tr("ERROR: the video took too long to process", "ERROR: 동영상 처리 시간이 너무 오래 걸렸어요")
    }

    /** The one question about the uploaded file; null when no model offered an answer. */
    private fun ask(fileUri: String, mime: String, question: String, key: String): String? {
        val body = VideoNotes.request(fileUri, mime, question, if (Lang.korean) "ko" else "en").toString()
        for (model in MODELS) {
            val url = "$MODELS_ENDPOINT/" + model + ":generateContent?key=" + URLEncoder.encode(key, "UTF-8")
            val answer = post(url, body) ?: continue
            VideoNotes.blocked(answer)?.let { reason ->
                return tr(
                    "ERROR: the video was blocked by the model's safety filter ($reason)",
                    "ERROR: 이 동영상은 안전 필터에 걸렸어요 ($reason)",
                )
            }
            VideoNotes.answer(answer)?.let { return it }
        }
        return null
    }

    /** The file is Google's only until the answer is in: delete it so nothing of his stays on their side. */
    private fun forget(name: String, key: String) {
        runCatching {
            val url = "$FILES/" + name + "?key=" + URLEncoder.encode(key, "UTF-8")
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                connectTimeout = 8_000
                readTimeout = 8_000
            }.run { runCatching { responseCode }; disconnect() }
        }
    }

    private fun get(url: String): String? = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }
            ?.toString(Charsets.UTF_8)
        c.disconnect()
        text
    }.getOrNull()

    private fun post(url: String, body: String): String? = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "application/json")
        }
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes() }
            ?.toString(Charsets.UTF_8)
        c.disconnect()
        text
    }.getOrNull()

    /** "동영상을 올리지 못했어요 (HTTP 413 · reason)" — the server's own reason, so the report can be specific. */
    private fun failure(code: Int, body: String, ko: String, en: String): String {
        val reason = runCatching { VideoNotes.error(body) }.getOrNull().orEmpty()
        val head = tr("ERROR: $en", "ERROR: $ko")
        return buildString {
            append(head)
            if (code != 0) append(" (HTTP ").append(code).append(')')
            if (reason.isNotBlank()) append(" · ").append(reason)
        }
    }

    private companion object {
        const val UPLOAD = "https://generativelanguage.googleapis.com/upload/v1beta/files"
        const val FILES = "https://generativelanguage.googleapis.com/v1beta/"
        const val MODELS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models"

        /** Video understanding needs a model that takes video; the newest first, the next when refused. */
        val MODELS = listOf("gemini-2.5-flash", "gemini-flash-latest")
    }
}
