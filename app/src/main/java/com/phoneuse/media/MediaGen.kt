package com.phoneuse.media

import com.phoneuse.i18n.tr
import java.net.URLEncoder
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Who makes a picture or video: the keyless free service, Google's Gemini API, or APIMaster. */
enum class GenProvider { POLLINATIONS, GEMINI, APIMASTER }

/**
 * One model of Settings › 그림·영상 만들기 (v0.0.96): its stored [id], who serves it, the model name sent to that
 * provider ([remote]), whether it costs nothing with the keys this phone holds ([free]) and its two-line name.
 * The catalog lives here, apart from the chat models of [com.phoneuse.app.ModelProviders], because these models
 * never answer chat: only create_image / create_video call them.
 */
data class GenModel(
    val id: String,
    val provider: GenProvider,
    val remote: String,
    val free: Boolean,
    val korean: String,
    val english: String,
) {
    /** "무료 · Pollinations Sana (키 없음)" — in the picker and beside the setting. */
    val label: String get() = tr(english, korean)
}

/**
 * Image generation models, as measured on 2026-12-26 (work/daisy-v096/MODEL-TEST.md):
 * - Pollinations Sana: free, no key, one picture per 45 seconds per network, up to 768 px, small watermark — works.
 * - Gemini image models (Nano Banana 2 / 2 Lite / Pro / 3): listed in /v1beta/models, but with the free-tier keys
 *   each one answers HTTP 429 "limit: 0 ... Free Tier" — a key with billing on is needed.
 * - APIMaster Nano Banana / GPT Image: per-image prices from $0.0111; the current token answers HTTP 403
 *   "This token has no access to model ...".
 */
object ImageModels {
    /** The default and the only route that worked for free: Pollinations' keyless legacy image API. */
    const val FREE = "pollinations-sana"

    val all: List<GenModel> = listOf(
        GenModel(
            FREE, GenProvider.POLLINATIONS, "sana", true,
            "무료 · Pollinations Sana (키 없음)", "Free · Pollinations Sana (no key)",
        ),
        GenModel(
            "gemini-3.1-flash-image", GenProvider.GEMINI, "gemini-3.1-flash-image", false,
            "Gemini Nano Banana 2 · 유료 키 필요", "Gemini Nano Banana 2 · paid key needed",
        ),
        GenModel(
            "gemini-3.1-flash-lite-image", GenProvider.GEMINI, "gemini-3.1-flash-lite-image", false,
            "Gemini Nano Banana 2 Lite · 유료 키 필요", "Gemini Nano Banana 2 Lite · paid key needed",
        ),
        GenModel(
            "gemini-3-pro-image", GenProvider.GEMINI, "gemini-3-pro-image", false,
            "Gemini Nano Banana Pro · 유료 키 필요", "Gemini Nano Banana Pro · paid key needed",
        ),
        GenModel(
            "gemini-nano-banana-3", GenProvider.GEMINI, "gemini-nano-banana-3", false,
            "Gemini Nano Banana 3 · 유료 키 필요", "Gemini Nano Banana 3 · paid key needed",
        ),
        GenModel(
            "apimaster:gemini-nano-banana-3", GenProvider.APIMASTER, "gemini-nano-banana-3", false,
            "APIMaster Nano Banana 3 · 1K \$0.0111/장~", "APIMaster Nano Banana 3 · 1K from \$0.0111/image",
        ),
        GenModel(
            "apimaster:gemini-3.1-flash-image", GenProvider.APIMASTER, "gemini-3.1-flash-image", false,
            "APIMaster Nano Banana 2 · 1K \$0.0151/장~", "APIMaster Nano Banana 2 · 1K from \$0.0151/image",
        ),
        GenModel(
            "apimaster:gemini-3-pro-image", GenProvider.APIMASTER, "gemini-3-pro-image", false,
            "APIMaster Nano Banana Pro · 1K \$0.0188/장~", "APIMaster Nano Banana Pro · 1K from \$0.0188/image",
        ),
        GenModel(
            "apimaster:gpt-image-2", GenProvider.APIMASTER, "gpt-image-2", false,
            "APIMaster GPT Image 2 · 유료", "APIMaster GPT Image 2 · paid",
        ),
    )

    fun of(id: String?): GenModel = all.firstOrNull { it.id == id } ?: all.first()

    fun coerce(id: String?): String = of(id).id
}

/**
 * Video generation models. No free route was found with the keys on this phone (2026-12-26): the Gemini model
 * list has no Veo (HTTP 404), gemini-omni video answers 429 with free-tier limit 0, and the APIMaster token has
 * no access to Seedance or Veo (HTTP 403). [AUTO] therefore says so honestly; a paid model runs only when chosen.
 * Prices are APIMaster's lowest "from" route prices for 720p, no reference video (apimaster.ai/models/seedance-api).
 */
object VideoModels {
    const val AUTO = "auto"

    val all: List<GenModel> = listOf(
        GenModel(
            AUTO, GenProvider.POLLINATIONS, "", false,
            "자동 · 무료 경로 없음", "Auto · no free route",
        ),
        GenModel(
            "apimaster:seedance-2.0-mini", GenProvider.APIMASTER, "seedance-2.0-mini", false,
            "APIMaster Seedance 2.0 Mini · \$0.0378/초~", "APIMaster Seedance 2.0 Mini · from \$0.0378/s",
        ),
        GenModel(
            "apimaster:seedance-2.0-fast", GenProvider.APIMASTER, "seedance-2.0-fast", false,
            "APIMaster Seedance 2.0 Fast · \$0.0726/초~", "APIMaster Seedance 2.0 Fast · from \$0.0726/s",
        ),
        GenModel(
            "apimaster:seedance-2.0", GenProvider.APIMASTER, "seedance-2.0", false,
            "APIMaster Seedance 2.0 · \$0.1054/초~", "APIMaster Seedance 2.0 · from \$0.1054/s",
        ),
        GenModel(
            "apimaster:seedance-2.5", GenProvider.APIMASTER, "seedance-2.5", false,
            "APIMaster Seedance 2.5 · \$0.1611/초~", "APIMaster Seedance 2.5 · from \$0.1611/s",
        ),
        GenModel(
            "apimaster:veo-3.1-generate-preview", GenProvider.APIMASTER, "veo-3.1-generate-preview", false,
            "APIMaster Veo 3.1 · 유료", "APIMaster Veo 3.1 · paid",
        ),
        GenModel(
            "gemini:gemini-omni-1.2-flash", GenProvider.GEMINI, "gemini-omni-1.2-flash", false,
            "Gemini Omni 1.2 Flash · 무료 등급 한도 0", "Gemini Omni 1.2 Flash · free-tier limit 0",
        ),
    )

    fun of(id: String?): GenModel = all.firstOrNull { it.id == id } ?: all.first()

    fun coerce(id: String?): String = of(id).id
}

/**
 * The pure half of image and video generation: shapes of the three providers' requests and answers, and the
 * sentences a failure turns into. No Android or network calls here, so JVM unit tests check every one of them.
 */
object MediaGen {
    val JSON = Json { isLenient = true; ignoreUnknownKeys = true }

    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    const val POLLINATIONS_BASE = "https://image.pollinations.ai/prompt/"
    const val APIMASTER_BASE = "https://apimaster.ai/v1"

    /** Shapes the tool accepts: the free service fits them in a 768 px box, Gemini and APIMaster take them as is. */
    val ASPECTS = listOf("1:1", "16:9", "9:16", "4:3", "3:4", "3:2", "2:3")

    const val DEFAULT_IMAGE_ASPECT = "1:1"
    const val DEFAULT_VIDEO_ASPECT = "16:9"
    const val FREE_BOX = 768
    const val PROMPT_MAX = 700
    const val VIDEO_MIN_SECONDS = 4
    const val VIDEO_MAX_SECONDS = 15
    const val VIDEO_DEFAULT_SECONDS = 5

    /** A normalized aspect ratio; "square"/"landscape"/"portrait" and missing ones are understood. */
    fun aspect(raw: String?, fallback: String = DEFAULT_IMAGE_ASPECT): String {
        val v = raw?.trim()?.lowercase().orEmpty()
        if (v.isEmpty()) return fallback
        for (a in ASPECTS) if (a == v) return a
        return when (v) {
            "square", "정사각형", "1x1" -> "1:1"
            "landscape", "wide", "가로", "16x9" -> "16:9"
            "portrait", "vertical", "세로", "9x16" -> "9:16"
            "4x3" -> "4:3"
            "3x4" -> "3:4"
            "3x2" -> "3:2"
            "2x3" -> "2:3"
            else -> fallback
        }
    }

    /** Width and height in pixels: the largest size of [aspect] that fits the 768 px box of the free service. */
    fun dimensions(aspect: String): Pair<Int, Int> = when (aspect) {
        "16:9" -> FREE_BOX to 432
        "9:16" -> 432 to FREE_BOX
        "4:3" -> FREE_BOX to 576
        "3:4" -> 576 to FREE_BOX
        "3:2" -> FREE_BOX to 512
        "2:3" -> 512 to FREE_BOX
        else -> FREE_BOX to FREE_BOX
    }

    /** The free Pollinations image URL: the prompt in the path, size/seed in the query, model `sana`. */
    fun pollinationsUrl(base: String, prompt: String, aspect: String, seed: Int): String {
        val encoded = URLEncoder.encode(prompt.trim().take(PROMPT_MAX), "UTF-8").replace("+", "%20")
        val (w, h) = dimensions(aspect)
        val sep = if (base.endsWith("/")) "" else "/"
        return base + sep + encoded + "?width=$w&height=$h&seed=$seed&nologo=true&model=sana"
    }

    /** Gemini image request: text in, IMAGE modality out, the shape in imageConfig.aspectRatio. */
    fun geminiImageBody(prompt: String, aspect: String): String = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", prompt) } }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
            putJsonObject("imageConfig") { put("aspectRatio", aspect) }
        }
    }.toString()

    /** Gemini video request: the same call with the VIDEO modality (gemini-omni models; free tier answers 429). */
    fun geminiVideoBody(prompt: String, aspect: String): String = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") { addJsonObject { put("text", prompt) } }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("TEXT"); add("VIDEO") }
            putJsonObject("videoConfig") { put("aspectRatio", aspect) }
        }
    }.toString()

    fun geminiImageUrl(geminiBase: String, model: String): String =
        geminiBase.trimEnd('/') + "/" + model + ":generateContent"

    /** APIMaster OpenAI-style image request (POST /v1/images/generations). */
    fun apiMasterImageBody(model: String, prompt: String, aspect: String): String = buildJsonObject {
        put("model", model)
        put("prompt", prompt)
        put("n", 1)
        put("aspect_ratio", aspect)
    }.toString()

    /** APIMaster video request (POST /v1/videos/generations); `duration` is the output seconds. */
    fun apiMasterVideoBody(model: String, prompt: String, seconds: Int, aspect: String): String = buildJsonObject {
        put("model", model)
        put("prompt", prompt)
        put("duration", seconds)
        put("resolution", "720p")
        put("aspect_ratio", aspect)
    }.toString()

    fun seconds(raw: Int?): Int = (raw ?: VIDEO_DEFAULT_SECONDS).coerceIn(VIDEO_MIN_SECONDS, VIDEO_MAX_SECONDS)

    /** Media bytes that came back inline (base64) — a Gemini image or video part. */
    class Inline(val mime: String, val bytes: ByteArray)

    /** APIMaster's image answer: the picture inline (`b64_json`) or a temporary URL to download. */
    class ImageRef(val b64: String?, val url: String?)

    /** The first inline media part of a Gemini generateContent answer, or null when there is none. */
    fun geminiInline(json: String): Inline? {
        val parts = runCatching {
            JSON.parseToJsonElement(json).jsonObject["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
        }.getOrNull() ?: return null
        for (part in parts) {
            val o = runCatching { part.jsonObject }.getOrNull() ?: continue
            val data = (o["inlineData"] ?: o["inline_data"])?.let { runCatching { it.jsonObject }.getOrNull() } ?: continue
            val b64 = data["data"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() } ?: continue
            val mime = (data["mimeType"] ?: data["mime_type"])?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
                ?: "image/png"
            val bytes = runCatching { Base64.getDecoder().decode(b64) }.getOrNull() ?: continue
            if (bytes.isNotEmpty()) return Inline(mime, bytes)
        }
        return null
    }

    /** A Gemini answer that has only text (a refusal or a safety block): the text joined, or the finish reason. */
    fun geminiText(json: String): String {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return ""
        val texts = ArrayList<String>()
        val candidate = root["candidates"]?.jsonArray?.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }
        candidate?.get("content")?.jsonObject?.get("parts")?.jsonArray?.forEach { p ->
            val t = runCatching { p.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            if (!t.isNullOrBlank()) texts.add(t)
        }
        if (texts.isNotEmpty()) return texts.joinToString(" ").take(200)
        val block = root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
        val finish = candidate?.get("finishReason")?.jsonPrimitive?.contentOrNull
        return block ?: finish ?: ""
    }

    /** The `error.message` of an error body (Gemini or APIMaster), or null. */
    fun errorMessage(body: String): String? = runCatching {
        JSON.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** True when a 429 says the free tier gives this model no quota at all ("limit: 0", "Free Tier"). */
    fun isFreeTierZero(body: String): Boolean =
        body.contains("free_tier", ignoreCase = true) || body.contains("Free Tier", ignoreCase = true) ||
            body.contains("limit: 0")

    /** "Retry after 38s" in Pollinations' 402 body → 38. */
    fun retrySeconds(body: String): Int? =
        Regex("Retry after (\\d+)\\s*s", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.toIntOrNull()

    /** APIMaster's image answer → the inline base64 or the URL; null when it holds neither. */
    fun apiMasterImage(json: String): ImageRef? {
        val first = runCatching {
            JSON.parseToJsonElement(json).jsonObject["data"]?.jsonArray?.firstOrNull()?.jsonObject
        }.getOrNull() ?: return null
        val b64 = first["b64_json"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }
        val url = first["url"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }?.takeIf { it.isNotBlank() }
        if (b64 == null && url == null) return null
        return ImageRef(b64, url)
    }

    /** The task id of an accepted APIMaster video job (videos/generations answers task_id or data[0].task_id). */
    fun taskId(json: String): String? = runCatching {
        val root = JSON.parseToJsonElement(json).jsonObject
        val direct = root["task_id"]?.jsonPrimitive?.contentOrNull ?: root["id"]?.jsonPrimitive?.contentOrNull
        direct?.takeIf { it.isNotBlank() } ?: root["data"]?.jsonArray?.firstOrNull()?.jsonObject?.get("task_id")
            ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Where a polled video task stands: "done", "failed", or "waiting" (anything still running). */
    fun videoState(json: String): String {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return "waiting"
        val status = listOfNotNull(
            root["status"]?.jsonPrimitive?.contentOrNull,
            root["state"]?.jsonPrimitive?.contentOrNull,
            root["data"]?.let { d -> runCatching { d.jsonArray.firstOrNull()?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull }.getOrNull() },
        ).firstOrNull()?.lowercase().orEmpty()
        return when (status) {
            "completed", "complete", "succeeded", "success", "done", "finished" -> "done"
            "failed", "failure", "error", "cancelled", "canceled", "expired" -> "failed"
            else -> "waiting"
        }
    }

    /** The video URL (or path) of a finished APIMaster video task, or null. */
    fun videoUrl(json: String): String? = runCatching {
        val root = JSON.parseToJsonElement(json).jsonObject
        val data = root["data"]?.jsonArray?.firstOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }
        listOfNotNull(
            root["video_url"]?.jsonPrimitive?.contentOrNull,
            root["url"]?.jsonPrimitive?.contentOrNull,
            root["output"]?.let { runCatching { it.jsonObject["url"]?.jsonPrimitive?.contentOrNull }.getOrNull() },
            data?.get("url")?.jsonPrimitive?.contentOrNull,
            data?.get("video_url")?.jsonPrimitive?.contentOrNull,
            data?.get("output_url")?.jsonPrimitive?.contentOrNull,
            root["result"]?.let { runCatching { it.jsonObject["video_url"]?.jsonPrimitive?.contentOrNull }.getOrNull() },
        ).firstOrNull { !it.isNullOrBlank() }
    }.getOrNull()

    // ------------------------------------------------------------------ sentences for failures

    fun noFreeVideoMessage(): String = tr(
        "ERROR: no video model can run for free with the keys on this phone. Measured: Gemini's model list has no Veo (HTTP 404), gemini-omni video answers 429 with free-tier limit 0, and the APIMaster token has no access to Seedance or Veo (HTTP 403). Tell the user in one or two sentences that free video generation is not open and needs a paid key (an APIMaster key allowed for a video model, or a Gemini key with billing) picked in Settings › Image & video. Do not pretend a video was made.",
        "ERROR: 지금 이 폰에 있는 키로는 영상 생성이 무료로 열리지 않아요. 실측: Gemini 모델 목록에 Veo 없음(HTTP 404), gemini-omni 영상은 무료 등급 한도 0(HTTP 429), APIMaster 토큰은 Seedance·Veo 모두 권한 없음(HTTP 403). 사용자에게는 무료 영상 생성은 열려 있지 않아 유료 키(영상 모델 권한이 있는 APIMaster 키나 유료 결제를 켠 Gemini 키)를 설정 › 그림·영상 만들기에서 골라야 한다고 한두 문장으로 정직하게 알려 주세요. 만든 척하지 마세요.",
    )

    fun noGeminiKeyMessage(): String = tr(
        "ERROR: no Gemini key is saved. Put one in Settings › Display & voice › Gemini Live API key, or pick the free 'Pollinations Sana' image model in Settings › Image & video.",
        "ERROR: Gemini 키가 없어요. 설정 › 화면과 음성 › Gemini Live API 키에 넣거나, 설정 › 그림·영상 만들기에서 무료 'Pollinations Sana'를 고르세요.",
    )

    fun noApiMasterKeyMessage(): String = tr(
        "ERROR: no APIMaster key is set. Add an APIMaster key allowed for this model in Settings › AI (model server) and pick the model again.",
        "ERROR: APIMaster 키가 없어요. 설정 › AI의 모델 서버에 이 모델이 허용된 APIMaster 키를 넣고 다시 골라 주세요.",
    )

    fun pollinationsLimitMessage(retry: Int?): String = tr(
        "ERROR: the free image service allows one picture per 45 seconds on this network. Tell the user to ask again in ${retry ?: 45} seconds; calling create_image right now would be refused again.",
        "ERROR: 무료 이미지 생성은 이 네트워크에서 45초에 1장까지만 돼요. ${retry ?: 45}초 뒤에 다시 만들어 달라고 해 주세요.",
    )

    fun pollinationsFailure(code: Int, detail: String): String = tr(
        "ERROR: the free image service did not make the picture (HTTP $code) · ${detail.take(160)}",
        "ERROR: 무료 이미지 생성 서버가 그림을 만들지 못했어요 (HTTP $code) · ${detail.take(160)}",
    )

    fun networkFailure(detail: String?): String = tr(
        "ERROR: could not reach the generation server (${detail ?: "network error"})",
        "ERROR: 생성 서버에 연결하지 못했어요 (${detail ?: "네트워크 오류"})",
    )

    /** Gemini image or video failure, in the exact terms the API answered (free-tier limit 0, 403, 404 …). */
    fun geminiFailure(code: Int, body: String, model: GenModel, video: Boolean = false): String {
        val what = if (video) tr("video", "영상") else tr("image", "그림")
        val detail = errorMessage(body)?.take(160).orEmpty()
        return when {
            code == 429 && isFreeTierZero(body) -> tr(
                "ERROR: Gemini's free tier gives a limit of 0 for ${model.remote} $what generation (HTTP 429) — it needs a Google AI Studio key with billing turned on. " +
                    "For free pictures pick 'Free · Pollinations Sana (no key)' in Settings › Image & video.",
                "ERROR: Gemini 무료 등급에서는 ${model.remote} 모델의 ${what} 생성 한도가 0이에요(HTTP 429 · Free Tier limit 0). Google AI Studio에서 유료 결제를 켠 키가 필요해요. " +
                    "무료 그림은 설정 › 그림·영상 만들기에서 '무료 · Pollinations Sana (키 없음)'를 고르면 돼요.",
            )
            code == 429 -> tr(
                "ERROR: Gemini's $what rate limit was hit (HTTP 429). Wait a moment and try again.",
                "ERROR: Gemini ${what} 생성 한도를 넘었어요(HTTP 429). 잠시 뒤 다시 시도해 주세요.",
            )
            code == 403 -> tr(
                "ERROR: this Gemini key is not allowed to use ${model.remote} (HTTP 403). Detail: $detail",
                "ERROR: 이 Gemini 키로는 ${model.remote} 모델을 쓸 수 없어요(HTTP 403). · $detail",
            )
            code == 404 -> tr(
                "ERROR: Gemini has no model named ${model.remote} (HTTP 404).",
                "ERROR: Gemini에 ${model.remote} 모델이 없어요(HTTP 404).",
            )
            code == 400 -> tr(
                "ERROR: Gemini refused the request (HTTP 400) · $detail",
                "ERROR: Gemini가 요청을 거부했어요(HTTP 400) · $detail",
            )
            else -> tr(
                "ERROR: Gemini $what generation failed (HTTP $code) · $detail",
                "ERROR: Gemini ${what} 생성 실패(HTTP $code) · $detail",
            )
        }
    }

    /** APIMaster image or video failure: 403 no access to the model, 402/401 balance or key, else the raw reason. */
    fun apiMasterFailure(code: Int, body: String, model: GenModel, video: Boolean = false): String {
        val what = if (video) tr("video", "영상") else tr("image", "그림")
        val detail = errorMessage(body)?.take(160).orEmpty()
        return when (code) {
            403 -> tr(
                "ERROR: the APIMaster key has no access to ${model.remote} (HTTP 403 · This token has no access to model). A new APIMaster key allowed for this model is needed — the current token can use only a few chat models. Detail: $detail",
                "ERROR: APIMaster 키에는 ${model.remote} 사용 권한이 없어요(HTTP 403 · This token has no access). 지금 토큰으로는 이 모델을 쓸 수 없어요 — APIMaster에서 이 모델이 허용된 새 키를 발급해 설정 › AI의 모델 서버에 넣어야 해요. · $detail",
            )
            401, 402 -> tr(
                "ERROR: APIMaster refused the call for balance or key reasons (HTTP $code). Detail: $detail",
                "ERROR: APIMaster 잔액이 부족하거나 키가 거부됐어요(HTTP $code) · $detail",
            )
            else -> tr(
                "ERROR: APIMaster $what generation failed (HTTP $code) · $detail",
                "ERROR: APIMaster ${what} 생성 실패(HTTP $code) · $detail",
            )
        }
    }
}
