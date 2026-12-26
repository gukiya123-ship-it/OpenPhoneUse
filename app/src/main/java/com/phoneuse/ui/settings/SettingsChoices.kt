package com.phoneuse.ui.settings

import com.phoneuse.agent.ScreenshotMode
import com.phoneuse.i18n.tr
import com.phoneuse.app.AssistAction
import com.phoneuse.app.AuthMode
import com.phoneuse.app.ControlSpeed
import com.phoneuse.app.FontSize
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.QuietHours
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.UnfoldedLayout
import com.phoneuse.app.VoiceLanguage

/** The settings that open a choice dialog. */
enum class Choice { RETENTION, ASSIST, SPEED, SUMMARY, QUIET, FONT, UNFOLDED, VOICE, STT_MODEL, SCREEN, SUPERVISOR, SUPERVISOR_EFFORT, LIVE_VOICE, LIVE_BACKEND, LIVE_MODEL, DAISY_VOICE, GEN_IMAGE_MODEL, GEN_VIDEO_MODEL }

val RETENTION_LABELS get() = listOf(30 to tr("30 days", "30일"), 90 to tr("90 days", "90일"), 365 to tr("1 year", "1년"), 0 to tr("Forever", "무기한"))
val ASSIST_LABELS get() = listOf(AssistAction.SUGGEST to tr("Ideas for this screen", "이 화면으로 할 일"), AssistAction.TYPE to tr("Talk right away", "바로 말하기"))
val SPEED_LABELS get() = listOf(
    ControlSpeed.TURBO to tr("Fastest", "아주 빠르게"),
    ControlSpeed.FAST to tr("Fast", "빠르게"),
    ControlSpeed.NORMAL to tr("Normal", "보통"),
    ControlSpeed.SLOW to tr("Slow", "천천히"),
)
val FONT_LABELS get() = listOf(FontSize.DEFAULT to tr("Default", "기본"), FontSize.LARGE to tr("Large", "크게"), FontSize.LARGEST to tr("Largest", "아주 크게"))
val UNFOLDED_LABELS get() = listOf(UnfoldedLayout.SIDE_BY_SIDE to tr("Chat + result side by side", "대화 + 결과 나란히"), UnfoldedLayout.CHAT_ONLY to tr("Chat only", "대화만"))
val VOICE_LABELS get() = listOf(VoiceLanguage.KOREAN to "한국어", VoiceLanguage.ENGLISH to "English", VoiceLanguage.SYSTEM to tr("Device language", "기기 언어"))

/**
 * "실시간 통화 엔진" (v0.0.80; v0.0.91 the three engines of SkyLive): which real-time engine a call tries first. AUTO
 * follows CallEngines.ORDER — the APIMaster hybrid first (no extra key), then OpenAI Realtime, then Gemini Live.
 */
val LIVE_BACKEND_LABELS get() = listOf(
    com.phoneuse.voice.LiveBackend.AUTO to tr("Auto · APIMaster hybrid first", "자동 · APIMaster 하이브리드 먼저"),
    com.phoneuse.voice.LiveBackend.COMPAT to tr("APIMaster hybrid · ultra-fast", "APIMaster 초고속 하이브리드"),
    com.phoneuse.voice.LiveBackend.OPENAI to tr("OpenAI Realtime", "OpenAI 리얼타임"),
    com.phoneuse.voice.LiveBackend.GEMINI to "Gemini Live",
)

/** "OpenAI 리얼타임 모델" (v0.0.91): the mini model (default, about 3x cheaper, ~0.3 s barge-in) or the full one. */
val LIVE_MODEL_LABELS get() = listOf(
    com.phoneuse.voice.OpenAiRealtimeProtocol.MODEL_MINI to tr("gpt-realtime-2.1-mini · cheap, lowest latency", "gpt-realtime-2.1-mini · 가성비·초저지연"),
    com.phoneuse.voice.OpenAiRealtimeProtocol.MODEL_FULL to tr("gpt-realtime-2.1 · full model", "gpt-realtime-2.1 · 고성능"),
)

/** "실시간 통화 목소리": the Gemini Live voices, each with a word about how it sounds. */
val LIVE_VOICE_LABELS get() = com.phoneuse.voice.LiveVoices.all.map { it.name to com.phoneuse.voice.LiveVoices.label(it.name) }

/**
 * "데이지 목소리" (v0.0.95): the natural Gemini TTS voices (each with how it sounds), then the phone's own TTS.
 * Picking one speaks the preview sentence at once, so the choice is made by ear.
 */
val DAISY_VOICE_LABELS get() = com.phoneuse.voice.DaisyVoicePlan.options.map {
    it to com.phoneuse.voice.DaisyVoicePlan.optionLabel(it)
}

/**
 * "이미지 생성 모델" (v0.0.96): the free Pollinations Sana first, then the Gemini image models (need a paid key —
 * the free tier answers 429 limit 0) and APIMaster's per-image models (need a key allowed for the model).
 */
val GEN_IMAGE_LABELS get() = com.phoneuse.media.ImageModels.all.map { it.id to it.label }

/** "영상 생성 모델" (v0.0.96): auto (no free route — said honestly), then APIMaster's Seedance / Veo and gemini-omni. */
val GEN_VIDEO_LABELS get() = com.phoneuse.media.VideoModels.all.map { it.id to it.label }

/** "AI 음성 인식 모델": the models of the transcription endpoint, the default first. */
val STT_LABELS get() = com.phoneuse.voice.SttModels.ALL.map { it to com.phoneuse.voice.SttModels.label(it) }
val SCREEN_LABELS get() = listOf(
    ScreenshotMode.AUTO to tr("Auto", "자동"),
    ScreenshotMode.ALWAYS to tr("Always on", "항상 켜짐"),
    ScreenshotMode.OFF to tr("Off", "끄기"),
)

/**
 * Settings "상위 지휘 모델": the same model at a higher reasoning level (the default, ""), or another model of the
 * provider. Asking the worker's own model for more reasoning keeps the harness free of a second subscription.
 */
fun supervisorOptions(mode: AuthMode, current: String, baseUrl: String = ""): List<Pair<String, String>> {
    val ids = (ModelProviders.presets(mode, baseUrl) + listOfNotNull(ModelProviders.defaultModel(mode).takeIf { it.isNotBlank() }))
        .filter { it.isNotBlank() }
        .distinct()
    return listOf("" to tr("Same model, higher reasoning", "같은 모델 · 추론만 높임")) + ids.map { it to it }
}

/** Settings "지휘관 추론 수준": the offered levels, cheapest first (see CommanderEffort). */
val SUPERVISOR_EFFORT_LABELS get() = listOf(
    ReasoningEffort.MIDDLE to tr("Medium · the default", "보통 · 기본"),
    ReasoningEffort.HIGH to tr("High · plan and check", "높음 · 계획과 검증"),
    ReasoningEffort.EXTRA_HIGH to tr("Extra high · also unstick", "아주 높음 · 구출까지"),
    ReasoningEffort.MAX to tr("Max · deepest thinking", "최대 · 가장 깊게"),
)

/** "오늘 요약 받기" times (minutes of the day); -1 = off. */
val SUMMARY_OPTIONS = listOf(-1, 7 * 60, 8 * 60, 12 * 60, 18 * 60, 20 * 60, 21 * 60, 22 * 60)

/** "방해하지 않는 시간" spans; the first is off. */
val QUIET_OPTIONS = listOf(
    QuietHours(on = false),
    QuietHours(true, 22 * 60, 7 * 60),
    QuietHours(true, 23 * 60, 7 * 60),
    QuietHours(true, 23 * 60, 6 * 60),
    QuietHours(true, 0, 8 * 60),
)

fun <T> label(options: List<Pair<T, String>>, value: T): String = options.firstOrNull { it.first == value }?.second.orEmpty()

private fun hhmm(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

fun summaryLabel(minute: Int): String = if (minute < 0) tr("Off", "끄기") else hhmm(minute)

/** "23:00–07:00", or "끄기". */
fun quietLabel(q: QuietHours): String = if (!q.on) tr("Off", "끄기") else "${hhmm(q.startMin)}–${hhmm(q.endMin)}"
