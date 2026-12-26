package com.phoneuse.agent

import android.content.Context
import com.phoneuse.cards.MediaCard
import com.phoneuse.files.GeneratedMedia
import com.phoneuse.i18n.tr
import com.phoneuse.media.GenOutcome
import com.phoneuse.media.ImageModels
import com.phoneuse.media.MediaGen
import com.phoneuse.media.MediaGenerator
import com.phoneuse.media.VideoModels
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

/**
 * Making pictures and videos (v0.0.96): `create_image` and `create_video`.
 *
 * What the user says ("고양이 그려줘", "영상 만들어줘") goes to the model chosen in Settings › 그림·영상 만들기 —
 * by default the free, keyless Pollinations Sana (one picture per 45 seconds per network, up to 768 px, a small
 * watermark), with the Gemini image models (the existing Gemini Live keys, rotating), Gemini's gemini-omni for
 * video and APIMaster's paid Nano Banana / Seedance / Veo models behind it. The bytes are saved in
 * `files/generated` ([GeneratedMedia]) and the reply carries a [MediaCard]: the picture drawn right in the chat,
 * a tap for the large view, and 갤러리 저장 / 공유 buttons.
 *
 * No free video route exists with the keys on this phone (measured 2026-12-26: Gemini has no Veo → 404,
 * gemini-omni → 429 free-tier limit 0, APIMaster token → 403), so `create_video` with the default "auto" answers
 * that honestly instead of pretending. Nothing here ever spends money by itself: a paid model runs only after
 * the user picks it in Settings.
 */
internal class MediaGenModule(
    /** The app context to save into files/generated; null in a unit test that only checks the tool list. */
    private val context: Context?,
    http: OkHttpClient? = null,
    liveKeys: suspend () -> List<String> = { emptyList() },
    apiMasterKey: suspend () -> String = { "" },
    /** The image model chosen in Settings › 그림·영상 만들기 (its id in [ImageModels]). */
    private val imageModel: suspend () -> String = { ImageModels.FREE },
    /** The video model chosen in Settings › 그림·영상 만들기 (its id in [VideoModels]). */
    private val videoModel: suspend () -> String = { VideoModels.AUTO },
    /** A test's own generator; null builds the real one from [http] and the key sources. */
    generator: MediaGenerator? = null,
) : ToolModule {
    private val generator: MediaGenerator = generator ?: MediaGenerator(
        http = http ?: OkHttpClient(),
        liveKeys = liveKeys,
        apiMasterKey = apiMasterKey,
    )

    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "create_image",
            "Make a picture from a text prompt and show it in the chat as an image card: the picture itself, a tap " +
                "for the large view, and save-to-gallery / share buttons. Use it whenever the user asks to draw, " +
                "make, generate or imagine a picture, photo, illustration or logo (e.g. \"고양이 그려줘\", \"이거 " +
                "이미지로 만들어줘\"). Write the prompt as a detailed visual description (subject, scene, light, " +
                "style); words the picture must show go in quotes. It uses the image model chosen in Settings › " +
                "Image & video — by default the free Pollinations Sana, which makes one picture per 45 seconds " +
                "and reports how long to wait when it is hit. If the result starts with ERROR, tell the user the " +
                "reason from it in one or two sentences as it is.",
            schema(
                required = listOf("prompt"),
                props = mapOf(
                    "prompt" to prop("string", "Detailed description of the picture to make."),
                    "aspect_ratio" to enumProp("Shape of the picture (default 1:1).", MediaGen.ASPECTS),
                ),
            ),
        ),
        ToolSpec(
            "create_video",
            "Make a short video clip from a text prompt and show it in the chat as a video card the user can save " +
                "to the gallery or share. Use it when the user asks to make a video, clip or motion picture (e.g. " +
                "\"영상 만들어줘\", \"움직이는 영상\"). The video model is chosen in Settings › Image & video; with " +
                "the default (auto) no free route exists with the keys on this phone, and the result then starts " +
                "with ERROR explaining why — tell the user that reason honestly in one or two sentences and never " +
                "pretend a video was made.",
            schema(
                required = listOf("prompt"),
                props = mapOf(
                    "prompt" to prop("string", "Detailed description of the video: subject, motion, scene, camera."),
                    "seconds" to prop("integer", "Length in seconds (${MediaGen.VIDEO_MIN_SECONDS}–${MediaGen.VIDEO_MAX_SECONDS}, default ${MediaGen.VIDEO_DEFAULT_SECONDS})."),
                    "aspect_ratio" to enumProp("Shape of the video (default 16:9).", MediaGen.ASPECTS),
                ),
            ),
        ),
    )

    /** Making something new from the user's own request is the app's own work, not third-party text. */
    override val userText: Set<String> get() = setOf("create_image", "create_video")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "create_image" -> createImage(args)
        "create_video" -> createVideo(args)
        else -> fail(tr("unknown tool $name", "알 수 없는 도구 $name"))
    }

    private suspend fun createImage(args: JsonObject): ToolResult {
        val prompt = args.requireStr("prompt").trim()
        if (prompt.isEmpty()) return fail(tr("prompt is empty", "그림 설명(prompt)이 비었어요"))
        val aspect = MediaGen.aspect(args.str("aspect_ratio"))
        val model = ImageModels.of(runCatching { imageModel() }.getOrDefault(ImageModels.FREE))
        return when (val outcome = generator.image(prompt, aspect, model.id)) {
            is GenOutcome.Failed -> ToolResult(outcome.message, null, null, null)
            is GenOutcome.Ok -> save(outcome, kind = "image", prompt = prompt)
        }
    }

    private suspend fun createVideo(args: JsonObject): ToolResult {
        val prompt = args.requireStr("prompt").trim()
        if (prompt.isEmpty()) return fail(tr("prompt is empty", "영상 설명(prompt)이 비었어요"))
        val aspect = MediaGen.aspect(args.str("aspect_ratio"), MediaGen.DEFAULT_VIDEO_ASPECT)
        val seconds = MediaGen.seconds(args.int("seconds"))
        val model = VideoModels.of(runCatching { videoModel() }.getOrDefault(VideoModels.AUTO))
        return when (val outcome = generator.video(prompt, aspect, seconds, model.id)) {
            is GenOutcome.Failed -> ToolResult(outcome.message, null, null, null)
            is GenOutcome.Ok -> save(outcome, kind = "video", prompt = prompt)
        }
    }

    /** Saves the bytes into files/generated and puts the [MediaCard] the chat draws into the tool result. */
    private suspend fun save(outcome: GenOutcome.Ok, kind: String, prompt: String): ToolResult {
        val ctx = context ?: return fail(tr("this build cannot save files", "이 빌드에서는 파일을 저장할 수 없어요"))
        val name = withContext(Dispatchers.IO) { GeneratedMedia.save(ctx, outcome.bytes, outcome.mime, kind) }
        val size = withContext(Dispatchers.IO) { GeneratedMedia.dimensions(ctx, name) }
        val w = size?.first ?: 0
        val h = size?.second ?: 0
        val card = MediaCard(
            file = name,
            mime = outcome.mime,
            video = kind == "video",
            width = w,
            height = h,
            title = prompt.take(120),
            source = outcome.model.label,
            seconds = Math.round(outcome.seconds * 10) / 10.0,
        )
        val secs = "%.1f".format(outcome.seconds)
        val dims = if (w > 0 && h > 0) " · ${w}×${h}" else ""
        val output = if (kind == "video") {
            tr(
                "OK: made a video ($name$dims, ${outcome.model.label}, ${secs}s) and the chat shows it as a video card " +
                    "the user can save to the gallery or share. Say in one or two sentences what it shows; do not " +
                    "rewrite the prompt.",
                "OK: 영상을 만들었어요 ($name$dims, ${outcome.model.label}, ${secs}초). 채팅에 영상 카드로 보여요 — " +
                    "갤러리 저장·공유가 돼요. 한두 문장으로 무엇을 만들었는지 말하고 프롬프트를 다시 길게 쓰지 마세요.",
            )
        } else {
            tr(
                "OK: made a picture ($name$dims, ${outcome.model.label}, ${secs}s) and the chat shows it as an image " +
                    "card the user can tap to view large, save to the gallery or share. Say in one or two sentences " +
                    "what it shows; do not rewrite the prompt.",
                "OK: 그림을 만들었어요 ($name$dims, ${outcome.model.label}, ${secs}초). 채팅에 그림 카드로 보여요 — " +
                    "탭하면 크게 보고 갤러리 저장·공유를 할 수 있어요. 한두 문장으로 무엇을 그렸는지 말하고 프롬프트를 " +
                    "다시 길게 쓰지 마세요.",
            )
        }
        return ToolResult(output, null, null, null, card = card)
    }

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)
}
