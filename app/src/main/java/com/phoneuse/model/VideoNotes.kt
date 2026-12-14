package com.phoneuse.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * A video the phone holds, read by the one model that can watch it: Gemini's Files API takes the file, and one
 * generateContent call answers with what happens in it, where, and what is said.
 *
 * The phone has no video decoder worth shipping, so nothing here cuts frames or decodes audio: the file goes up whole
 * (resumable upload, deleted again afterwards) and the model reads picture and sound together, which is the only way
 * to get a spoken line that matches the scene it was said over.
 *
 * Pure (no Android): the request bodies, the upload's steps and the answer's text, so the shapes can be tested. The
 * bytes, the key and the connection live in [com.phoneuse.agent.VideoModule].
 */
object VideoNotes {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Where a video may come from, in the words the model reads. */
    const val SOURCE_HELP =
        "An http(s) URL, a content:// uri from the phone (Gallery, KakaoTalk), or a path under /storage/emulated/0 " +
            "(DCIM/Camera, Movies, Download — find them with search_files \"*.mp4\")."

    /** One video the model may upload, or the reason it may not. */
    const val MAX_BYTES = 120L * 1024 * 1024

    /** Gemini's own limits are above this; a phone video that needs more is trimmed by the user first. */
    fun tooBig(bytes: Long): Boolean = bytes > MAX_BYTES

    /** The mime type of a video file name; null when the name is not one of the shapes this phone records. */
    fun mimeOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "avi" -> "video/x-msvideo"
        else -> null
    }

    /** What to ask of the video: his question when he asked one, else the standing summary. */
    fun prompt(question: String, lang: String = "ko"): String {
        val asked = question.trim().ifEmpty {
            if (lang == "ko") "이 동영상의 내용을 정리해 줘." else "Summarise this video."
        }
        return if (lang == "ko") {
            "$asked\n\n" +
                "동영상 전체를 보고 사실만 답해 줘. ① 무슨 일이 일어나는지 3~5줄, ② 장면마다 [mm:ss] 시각과 한 줄 설명, " +
                "③ 들리는 말이 있으면 중요한 대사·자막을 따옴표로 그대로 3~6개, ④ 화면에 보이는 글자(간판·가격·날짜)가 있으면 " +
                "그 숫자 그대로. 보이지 않는 것은 추측하지 말고 '안 보임'이라고 해 줘."
        } else {
            "$asked\n\n" +
                "Watch the whole video and answer with facts only: (1) what happens in 3-5 lines, (2) one [mm:ss] line per " +
                "scene, (3) the important spoken lines quoted verbatim (3-6), (4) any on-screen text (signs, prices, dates) " +
                "as written. Never guess what is not visible — say 'not visible'."
        }
    }

    /** The body that starts a resumable upload; its size is the whole file. */
    fun uploadStartBody(displayName: String): JsonObject = buildJsonObject {
        put("file", buildJsonObject { put("display_name", displayName.take(120)) })
    }

    /** The generateContent body: the uploaded file first, then the question about it. */
    fun request(fileUri: String, mimeType: String, question: String, lang: String = "ko"): JsonObject = buildJsonObject {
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
                                            "file_data",
                                            buildJsonObject {
                                                put("mime_type", mimeType)
                                                put("file_uri", fileUri)
                                            },
                                        )
                                    },
                                )
                                add(buildJsonObject { put("text", prompt(question, lang)) })
                            },
                        )
                    },
                )
            },
        )
        put("generationConfig", buildJsonObject { put("temperature", JsonPrimitive(0.2)) })
    }

    /** The uploaded file's resource name (`files/abc123`), for polling and deleting it. */
    fun fileName(upload: String): String? =
        runCatching { json.parseToJsonElement(upload).jsonObject }.getOrNull()
            ?.let { (it["file"] as? JsonObject)?.string("name") }

    /** ACTIVE once Gemini has processed the upload; PROCESSING until then, FAILED when it could not. */
    fun state(status: String): String? =
        runCatching { json.parseToJsonElement(status).jsonObject }.getOrNull()?.string("state")

    /** Why the model refused to look at the video (SAFETY, PROHIBITED_CONTENT, …); null when it did not refuse. */
    fun blocked(response: String): String? =
        runCatching { json.parseToJsonElement(response).jsonObject }.getOrNull()
            ?.let { (it["promptFeedback"] as? JsonObject)?.string("blockReason") }

    /** The answer's text, from however many parts carry one. */
    fun answer(response: String): String? {
        val root = runCatching { json.parseToJsonElement(response).jsonObject }.getOrNull() ?: return null
        val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val parts = ((candidate["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val text = parts.mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("").trim()
        return text.ifEmpty { null }
    }

    /** Gemini's own error message, so the report can say why the video could not be read. */
    fun error(response: String): String? {
        val root = runCatching { json.parseToJsonElement(response).jsonObject }.getOrNull() ?: return null
        val error = root["error"] as? JsonObject ?: return null
        val message = error.string("message")?.trim().orEmpty()
        return message.ifEmpty { error.string("status") }.orEmpty().takeIf { it.isNotEmpty() }?.take(200)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
