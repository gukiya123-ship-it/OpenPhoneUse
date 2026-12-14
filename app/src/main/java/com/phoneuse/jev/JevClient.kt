package com.phoneuse.jev

import com.phoneuse.risk.RiskCategory
import com.phoneuse.screen.CompressedScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * TypeSafe AI's System One model Jev (`POST https://api.typesafe.ai/v1/systemone`): typed questions against a state
 * (text, and a screenshot) answered with typed values, in one fast call. It is an assistant to the main model, never
 * a replacement: every call here may fail, and every failure is a null the caller goes on without.
 *
 * Request/response shapes are from https://docs.typesafe.ai/api/system-one and /primitives/{noul,choice,box}:
 * - header `Authorization: Bearer <key>`, `Content-Type: application/json`, and `TypeSafe-Danger-Zone-Images: true`
 *   whenever the request carries an image or a Box question;
 * - `model` (`jev-latest`), `state`, `assets` (image `data_base64` + `format`, referenced by a placeholder such as
 *   `` `photo` `` inside `state` or an instruction), `questions` (name -> {type, instructions, criteria});
 * - answers under the same names: `noul` 0..1, `choice` + `probabilities` + `confidence`, `box`
 *   {top, bottom, left, right} as fractions of the image plus `confidence`.
 */
class JevClient(
    private val http: OkHttpClient,
    private val apiKey: String,
    /** Which of the two shapes this key speaks (see [JevProtocol]); the model id follows it. */
    val protocol: JevProtocol = JevProtocol.TYPESAFE,
    baseUrl: String = protocol.baseUrl,
    /** An explicit id overrides the protocol's default. */
    model: String? = null,
    /** How long one call may take before the run goes on without it. */
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    val baseUrl: String = baseUrl
    val model: String = model ?: protocol.model

    /** Whether this endpoint can answer Box questions (TypeSafe can; CheaperInference's decisions cannot). */
    val supportsBox: Boolean get() = protocol == JevProtocol.TYPESAFE
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** What the app knows of the assistant: settings shows it, and a run only calls out when this is non-blank. */
    val configured: Boolean get() = apiKey.isNotBlank()

    /**
     * Asks [questions] about [state]; [image] (a JPEG screenshot) goes as the asset `photo`, so an instruction may
     * say "the button in `photo`". Null on any failure: no key, timeout, a bad response, a question left unanswered.
     */
    suspend fun ask(
        state: String,
        questions: Map<String, JevQuestion>,
        image: ByteArray? = null,
    ): Map<String, JevAnswer>? {
        if (!configured || questions.isEmpty()) return null
        // A Box question needs an image and an endpoint that takes one; elsewhere it is left out (the caller
        // falls back to the main model, which reads the screen itself).
        val sent = questions.filterValues { q -> !(q is JevQuestion.Box && (!supportsBox || image == null)) }
        if (sent.isEmpty()) return null
        val withImage = image != null && supportsBox
        val body = when (protocol) {
            JevProtocol.TYPESAFE -> buildJsonObject {
                put("model", model)
                put("state", if (withImage) state + "\n`photo`" else state)
                putJsonObject("questions") {
                    for ((name, q) in sent) put(name, q.toJson())
                }
                if (withImage) {
                    putJsonObject("assets") {
                        putJsonObject(PHOTO) {
                            put("type", "image")
                            put("format", "jpeg")
                            put("data_base64", Base64.getEncoder().encodeToString(image))
                        }
                    }
                }
            }
            JevProtocol.CHEAPER -> buildJsonObject {
                put("model", model)
                put("input", state)
                putJsonArray("questions") {
                    for ((name, q) in sent) add(q.toDecisionJson(name))
                }
            }
        }
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + protocol.path)
            .header("Authorization", "Bearer ${com.phoneuse.app.KeyText.key(apiKey)}")
            .header("Content-Type", "application/json")
            .apply { if (withImage) header(IMAGES_HEADER, "true") }
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        // The client keeps the connection pool; only this call's ceiling is short.
        val call = http.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val text = withTimeoutOrNull(timeoutMs + GRACE_MS) {
            withContext(Dispatchers.IO) {
                runCatching {
                    call.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        response.body?.string()
                    }
                }.getOrNull()
            }
        } ?: return null
        return parse(text, sent.keys)
    }

    /** Reads a response body; null when it is not one this call can use. Missing questions are simply absent. */
    fun parse(body: String, asked: Set<String>): Map<String, JevAnswer>? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        // TypeSafe: answers as an object keyed by question name. CheaperInference: an array in request order, each
        // carrying its own name (a refusal answer has none of the values, so it is simply skipped).
        when (val answers = root["answers"]) {
            is JsonObject -> return parseNamed(answers, asked)
            is JsonArray -> {
                val out = HashMap<String, JevAnswer>()
                for (item in answers) {
                    val obj = item as? JsonObject ?: continue
                    val name = (obj["name"] as? JsonPrimitive)?.content ?: continue
                    if (name !in asked) continue
                    answerOf(obj)?.let { out[name] = it }
                }
                return out.takeIf { it.isNotEmpty() }
            }
            else -> return null
        }
    }

    private fun parseNamed(answers: JsonObject, asked: Set<String>): Map<String, JevAnswer>? {
        val out = HashMap<String, JevAnswer>()
        for (name in asked) {
            val obj = answers[name] as? JsonObject ?: continue
            answerOf(obj)?.let { out[name] = it }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /** One answer object in either shape (TypeSafe `noul`, CheaperInference `predicate`/`probability`). */
    private fun answerOf(obj: JsonObject): JevAnswer? = when ((obj["type"] as? JsonPrimitive)?.content) {
        "noul", "predicate" -> (obj.double("noul") ?: obj.double("probability"))?.let { JevAnswer.Noul(it.coerceIn(0.0, 1.0)) }
        "choice" -> {
            val choice = (obj["choice"] as? JsonPrimitive)?.content
            if (choice == null) null else JevAnswer.Choice(choice, obj.double("confidence") ?: 0.0)
        }
        "box" -> {
            val box = obj["box"] as? JsonObject
            if (box == null) null else {
                val coords = JevAnswer.Box(
                    top = box.double("top") ?: return null,
                    bottom = box.double("bottom") ?: return null,
                    left = box.double("left") ?: return null,
                    right = box.double("right") ?: return null,
                    confidence = obj.double("confidence") ?: 0.0,
                )
                coords.takeIf { it.valid }
            }
        }
        else -> null
    }

    private fun JsonObject.double(key: String): Double? = runCatching { (this[key] as? JsonPrimitive)?.doubleOrNull }.getOrNull()

    companion object {
        const val BASE_URL = "https://api.typesafe.ai"
        const val PATH = "/v1/systemone"
        const val DEFAULT_MODEL = "jev-latest"
        const val IMAGES_HEADER = "TypeSafe-Danger-Zone-Images"
        const val PHOTO = "photo"

        /** Short by design: the main model must never wait long for an assistant's opinion. */
        const val TIMEOUT_MS = 3_500L
        private const val GRACE_MS = 500L

        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * Where Jev is reached, and in which request shape. TypeSafe's own API answers typed questions keyed by name (with
 * images and boxes); CheaperInference serves the same model as an OpenAI-style Decisions endpoint (predicate and
 * choice questions over text, no images), billed per input token. A user with only a CheaperInference key still gets
 * the assistant; a separate TypeSafe key, when saved, is used directly instead (it can also locate elements).
 */
enum class JevProtocol(val baseUrl: String, val path: String, val model: String) {
    TYPESAFE("https://api.typesafe.ai", "/v1/systemone", "jev-latest"),
    CHEAPER("https://api.cheaperinference.com/v1", "/decisions", "jev-1.14.0"),
}

/** One typed question. [instructions] is what to decide; criteria/options narrow it. */
sealed interface JevQuestion {
    /** Yes/no (or true/false) as a probability. */
    data class Noul(val instructions: String, val criteria: Pair<String, String>? = null) : JevQuestion

    /** One of [options] (name -> what it covers; null when the name says it). */
    data class Choice(val instructions: String, val options: Map<String, String?>) : JevQuestion

    /** Where something is in the image, as four edges of a fraction of the image. */
    data class Box(val instructions: String) : JevQuestion

    /** The CheaperInference Decisions shape of this question: `predicate` or `choice` with a choices array. */
    fun toDecisionJson(name: String): JsonObject = when (this) {
        is Noul -> buildJsonObject {
            put("type", "predicate")
            put("name", name)
            put("instructions", instructions)
        }
        is Choice -> buildJsonObject {
            put("type", "choice")
            put("name", name)
            put("instructions", instructions)
            putJsonArray("choices") {
                for ((value, description) in options) {
                    add(buildJsonObject {
                        put("value", value)
                        put("description", description ?: value)
                    })
                }
            }
        }
        is Box -> buildJsonObject {
            // Decisions has no box questions; the caller leaves it out (see JevClient.ask).
            put("type", "predicate")
            put("name", name)
            put("instructions", instructions)
        }
    }

    fun toJson(): JsonObject = when (this) {
        is Noul -> buildJsonObject {
            put("type", "noul")
            put("instructions", instructions)
            criteria?.let { (yes, no) ->
                putJsonObject("criteria") {
                    put("true", yes)
                    put("false", no)
                }
            }
        }
        is Choice -> buildJsonObject {
            put("type", "choice")
            put("instructions", instructions)
            putJsonObject("criteria") {
                for ((name, what) in options) put(name, what)
            }
        }
        is Box -> buildJsonObject {
            put("type", "box")
            put("instructions", instructions)
        }
    }
}

sealed interface JevAnswer {
    data class Noul(val yes: Double) : JevAnswer

    data class Choice(val choice: String, val confidence: Double) : JevAnswer

    /** The four edges as fractions of the image, measured from its top-left corner. */
    data class Box(val top: Double, val bottom: Double, val left: Double, val right: Double, val confidence: Double) : JevAnswer {
        /** Whether the four edges make a box on the image (the API promises this; a malformed one is dropped). */
        val valid: Boolean
            get() = left in 0.0..1.0 && right in 0.0..1.0 && top in 0.0..1.0 && bottom in 0.0..1.0 &&
                left < right && top < bottom && (right - left) > 0.001 && (bottom - top) > 0.001
    }
}

/**
 * Turns Jev's answers into what the phone does with them, as pure logic (no Android types) so it is tested:
 * the risk of a step, and where an element is on the screen.
 */
object JevAssist {
    /** A step's risk was asked as a choice; a clear answer raises the confirmation, never clears one. */
    const val RISK_CONFIDENCE = 0.6

    /** Below this the assistant is guessing; a box off by more than this is not used for a tap. */
    const val BOX_CONFIDENCE = 0.55

    /** How close an element's centre may be to the box's centre to be "the element it found" (fraction of height). */
    const val NEAR = 0.12

    val RISK_OPTIONS: Map<String, String?> = linkedMapOf(
        "none" to "Opening, reading, navigating, searching, selecting or typing an unsent draft",
        "money" to "Pays, buys, orders, subscribes, tops up, transfers or confirms an amount",
        "security" to "Password, sign-in, verification, account deletion, granting access or permissions, installing",
        "delete" to "Removes the user's data",
        "send" to "Sends, posts, shares or submits to someone else",
        "change" to "Changes a setting or saved state",
    )

    /** The category of a risk answer; null for none, an unclear answer, or a category the gate never asks on. */
    fun risk(answer: JevAnswer?): RiskCategory? {
        val choice = answer as? JevAnswer.Choice ?: return null
        if (choice.confidence < RISK_CONFIDENCE) return null
        return when (choice.choice) {
            "money" -> RiskCategory.MONEY
            "security" -> RiskCategory.SECURITY
            "delete" -> RiskCategory.DELETE
            "send" -> RiskCategory.SEND
            else -> null
        }
    }

    /** A box converted to pixels on a screen [width] x [height]. */
    fun pixels(box: JevAnswer.Box, width: Int, height: Int): JevRect = JevRect(
        left = (box.left * width).toInt().coerceIn(0, width - 1),
        top = (box.top * height).toInt().coerceIn(0, height - 1),
        right = (box.right * width).toInt().coerceIn(0, width - 1),
        bottom = (box.bottom * height).toInt().coerceIn(0, height - 1),
    )

    /**
     * The element of [screen] a [box] points at: the smallest element whose bounds hold the box's centre, or the
     * element whose centre is nearest it within [NEAR] of the screen height. Null when nothing is that close (the
     * box is then only a point, and the caller may still tap its centre).
     */
    fun element(box: JevAnswer.Box, screen: CompressedScreen): Int? {
        val rect = pixels(box, screen.displayWidth, screen.displayHeight)
        val cx = (rect.left + rect.right) / 2
        val cy = (rect.top + rect.bottom) / 2
        val inside = screen.elements.entries
            .filter { (_, n) -> cx >= n.bounds.left && cx < n.bounds.right && cy >= n.bounds.top && cy < n.bounds.bottom }
            .minByOrNull { (_, n) -> (n.bounds.right - n.bounds.left).toLong() * (n.bounds.bottom - n.bounds.top) }
        if (inside != null) return inside.key
        val limit = NEAR * screen.displayHeight
        return screen.elements.entries
            .minByOrNull { (_, n) ->
                val dx = (n.bounds.left + n.bounds.right) / 2 - cx
                val dy = (n.bounds.top + n.bounds.bottom) / 2 - cy
                (dx * dx + dy * dy).toLong()
            }
            ?.takeIf { (_, n) ->
                val dx = (n.bounds.left + n.bounds.right) / 2 - cx
                val dy = (n.bounds.top + n.bounds.bottom) / 2 - cy
                kotlin.math.hypot(dx.toDouble(), dy.toDouble()) <= limit
            }
            ?.key
    }

    /**
     * Labels that say nothing about what the control does: generic affirmatives, in either language, and a control
     * with no label at all. A step on one of these is what a second opinion is worth paying for.
     */
    private val GENERIC = setOf(
        "확인", "예", "네", "예아니오", "ok", "okay", "continue", "다음", "계속", "yes", "allow", "허용", "동의",
        "buy", "구매", "보내기", "전송", "삭제", "send", "delete", "pay", "결제", "confirm", "적용", "완료",
    )

    /** Whether a label is one the keywords cannot judge. */
    fun ambiguous(label: String?): Boolean {
        val l = label?.trim()?.lowercase() ?: return true
        return l.isEmpty() || l in GENERIC
    }

    /** The state text Jev reads for a screen: the app, then its labelled lines (bounded). */
    fun stateOf(screen: CompressedScreen?, extra: String? = null, maxChars: Int = 4_000): String {
        val head = buildString {
            screen?.packageName?.let { append("앱: ").append(it).append('\n') }
            append(screen?.text?.take(maxChars - 200) ?: "")
            extra?.takeIf { it.isNotBlank() }?.let { append('\n').append(it.take(300)) }
        }.trim()
        return head.ifEmpty { "(빈 화면)" }
    }
}

/** A rectangle in screen pixels. */
data class JevRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}
