package com.phoneuse.agent

import com.phoneuse.app.AuthMode
import com.phoneuse.app.ControlSpeed
import com.phoneuse.app.ModelProviders
import com.phoneuse.app.ReasoningEffort
import com.phoneuse.app.SettingsStore
import com.phoneuse.app.VoiceLanguage
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The settings the assistant may change itself: what the Settings screen's main switches hold, reachable from a turn
 * of the conversation (or a call) without the user walking through screens.
 *
 * [key] is the name in the tool, spelled the way the switch is labelled in English, and [values] are the words it
 * takes (empty = a free value such as a model id). Since v0.0.52 everything the owner cares about is here, the
 * confirmation switch included ("그냥 너가 앞으로 바꾸지말고 내가 내 채팅으로 데이지 바꿀수 잇게 해줘"): he can change Daisy's
 * model, reasoning, supervisor level, cards, tone, answer length and his own standing rules from the chat, without a
 * new build. The vault's contents and the API keys stay out (they are secrets, not behaviour).
 */
internal enum class AppSetting(val key: String, val hint: String, val values: List<String> = emptyList()) {
    MODEL("model", "the main model id, or auto", listOf("auto")),
    REASONING_EFFORT("reasoning_effort", "how hard the model thinks per step", listOf("none", "low", "medium", "high", "xhigh", "max")),
    VOICE_POLISH("voice_polish", "clean up dictated words with a fast model", listOf("true", "false")),
    SCREENSHOT_MODE("screenshot_mode", "what screen picture the model gets", listOf("auto", "always", "off")),
    HARNESS("harness", "the supervisor that plans and checks a run", listOf("true", "false")),
    AUTO_UPDATE("auto_update", "offer new versions of this app", listOf("true", "false")),
    CONTROL_SPEED("control_speed", "how long a step waits for the screen", listOf("turbo", "fast", "normal", "slow")),
    WEB_SEARCH("web_search", "hosted web search for answers", listOf("true", "false")),
    FAST_MODE("fast_mode", "the provider's priority tier where it has one", listOf("true", "false")),
    READ_ALOUD("read_aloud", "read replies aloud when a run ends", listOf("true", "false")),
    MEMORY("memory", "remember the user between conversations", listOf("true", "false")),
    AUTO_REMEMBER("auto_remember", "save new facts about the user by itself", listOf("true", "false")),
    LEARN_LIVE("learn_live", "use what a run learns right away", listOf("true", "false")),
    VOICE_LANGUAGE("voice_language", "the language of dictation and the call", listOf("korean", "english", "system")),
    SUPERVISOR_EFFORT("supervisor_effort", "the commander's level while the harness is on", listOf("high", "xhigh", "max")),
    CONFIRM_RISK("confirm_risk", "ask before a send, payment, password or delete (false = never ask)", listOf("true", "false")),
    TONE("tone", "polite, or casual 반말", listOf("polite", "casual")),
    ANSWER_LENGTH("answer_length", "short, normal or detailed replies", listOf("short", "normal", "long")),
    CUSTOM_RULES("custom_rules", "his own standing rules for Daisy, in his words (replaces the old text)");

    /**
     * The value as it is stored: lower case, so "Low" and "low" are one word. A model id keeps its own spelling, since
     * a server's id is its own (Ollama and some compatible servers are case sensitive).
     */
    fun normalize(value: String): String =
        if (key == MODEL.key || key == CUSTOM_RULES.key) value.trim() else value.trim().lowercase()

    /** True when [value] (already normalized) is one this setting takes. */
    fun accepts(value: String): Boolean = when {
        // A model id is any id the provider runs (checked against its own list in the tool); "auto" follows the newest.
        key == MODEL.key -> value == "auto" || ModelName.plausible(value)
        else -> values.isEmpty() || value in values
    }

    companion object {
        /** The setting named [name] as the model wrote it ("VOICE_POLISH", "voice polish", "voice-polish"), or null. */
        fun of(name: String): AppSetting? {
            val wanted = name.trim().lowercase().replace(' ', '_').replace('-', '_')
            return entries.firstOrNull { it.key == wanted }
        }

        /** Every setting, in the order the tool describes them. */
        val all: List<AppSetting> get() = entries.toList()
    }
}

/** Whether a word looks like a model id at all: letters, digits and the marks model ids use, not a sentence. */
internal object ModelName {
    private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:\\-]{1,63}$")
    private val FAMILIES = listOf("gpt-", "chatgpt-", "o1", "o3", "o4", "claude-", "grok-", "gemini-", "muse-")

    fun plausible(id: String): Boolean = ID.matches(id)

    /** The id belongs to a family this app knows, even before the provider's own list has been fetched. */
    fun knownFamily(id: String): Boolean {
        val lower = id.lowercase()
        return FAMILIES.any { lower.startsWith(it) }
    }
}

/**
 * self_setting / get_app_settings: the app's own settings read and changed from inside a turn.
 *
 * A request like "모델 바꿔", "추론 강도 낮음으로 해", "음성 보정 꺼", "스크린샷 항상 켜", "하네스 켜" is answered here
 * instead of by opening Settings and tapping through it, and a run that notices it is fighting a setting (a slow
 * model, screenshots it never needs) can fix it and carry on. The change is saved through [SettingsStore], so every
 * screen and the next run see it at once; a model or reasoning change applies from the next message, since the model
 * of a running turn is already chosen.
 */
internal class SettingsModule(private val settings: SettingsStore?) : ToolModule {
    override val specs: List<ToolSpec> get() = SPECS

    override val offered: Set<String> = if (settings != null) specs.mapTo(HashSet()) { it.name } else emptySet()

    /** The app's own settings are the user's own data, not third-party text. */
    override val userText: Set<String> = setOf(GET, SET)

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        val store = settings ?: return fail("settings are unavailable in this run")
        return when (name) {
            GET -> ToolResult("OK:\n" + current(store), null, null, null)
            SET -> set(store, args)
            else -> fail("unknown tool $name")
        }
    }

    private suspend fun set(store: SettingsStore, args: JsonObject): ToolResult {
        val rawName = args.text("setting") ?: args.text("name") ?: return fail("setting is required")
        val setting = AppSetting.of(rawName)
            ?: return fail("unknown setting '$rawName'; one of: " + AppSetting.all.joinToString(", ") { it.key })
        val raw = args.value("value") ?: return fail("value is required for ${setting.key}")
        val value = setting.normalize(raw)
        if (!setting.accepts(value)) {
            return fail("${setting.key} takes " + setting.values.joinToString("/") + ", not '$raw'")
        }
        val line = when (setting) {
            AppSetting.MODEL -> setModel(store, value) ?: return fail(modelRefusal(store, value))
            AppSetting.REASONING_EFFORT -> {
                val level = ReasoningEffort.entries.firstOrNull { it.wire == value }
                    ?: return fail("reasoning_effort takes none/low/medium/high/xhigh/max")
                store.setReasoningEffort(level)
                "reasoning_effort=${level.wire}" + fromNextMessage()
            }
            AppSetting.VOICE_POLISH -> {
                store.setVoicePolish(value.toSwitch()); "voice_polish=$value"
            }
            AppSetting.SCREENSHOT_MODE -> {
                store.setScreenshotMode(
                    when (value) {
                        "always" -> ScreenshotMode.ALWAYS
                        "off" -> ScreenshotMode.OFF
                        else -> ScreenshotMode.AUTO
                    },
                )
                "screenshot_mode=$value"
            }
            AppSetting.HARNESS -> {
                store.setHarnessOn(value.toSwitch()); "harness=$value"
            }
            AppSetting.AUTO_UPDATE -> {
                store.setAutoUpdate(value.toSwitch()); "auto_update=$value"
            }
            AppSetting.CONTROL_SPEED -> {
                val speed = ControlSpeed.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                    ?: return fail("control_speed takes turbo/fast/normal/slow")
                store.setControlSpeed(speed)
                "control_speed=${speed.name.lowercase()}"
            }
            AppSetting.WEB_SEARCH -> {
                store.setWebSearch(value.toSwitch()); "web_search=$value"
            }
            AppSetting.FAST_MODE -> {
                store.setFastMode(value.toSwitch()); "fast_mode=$value"
            }
            AppSetting.READ_ALOUD -> {
                store.setReadAloud(value.toSwitch()); "read_aloud=$value"
            }
            AppSetting.MEMORY -> {
                store.setMemoryEnabled(value.toSwitch()); "memory=$value"
            }
            AppSetting.AUTO_REMEMBER -> {
                store.setAutoRemember(value.toSwitch()); "auto_remember=$value"
            }
            AppSetting.LEARN_LIVE -> {
                store.setLearnLive(value.toSwitch()); "learn_live=$value"
            }
            AppSetting.SUPERVISOR_EFFORT -> {
                val level = ReasoningEffort.entries.firstOrNull { it.wire == value }
                    ?: return fail("supervisor_effort takes high/xhigh/max")
                store.setSupervisorEffort(level)
                "supervisor_effort=${level.wire}"
            }
            AppSetting.CONFIRM_RISK -> {
                store.setConfirmSend(value.toSwitch())
                "confirm_risk=$value" + if (value.toSwitch()) " (a card asks again before a send, payment or delete)" else " (nothing asks)"
            }
            AppSetting.TONE -> {
                val now = store.personalization.first()
                store.setPersonalization(now.copy(polite = value != "casual"))
                "tone=$value"
            }
            AppSetting.ANSWER_LENGTH -> {
                val length = when (value) {
                    "short" -> AnswerLength.SHORT
                    "long" -> AnswerLength.LONG
                    else -> AnswerLength.NORMAL
                }
                store.setPersonalization(store.personalization.first().copy(length = length))
                "answer_length=$value"
            }
            AppSetting.CUSTOM_RULES -> {
                // The text as he said it, not lower-cased: it is his own wording and goes into every prompt.
                if (raw.isBlank()) return fail("custom_rules needs the rules text")
                store.setCustomRules(raw)
                "custom_rules set (${raw.trim().take(SettingsStore.CUSTOM_RULES_MAX).length} chars)"
            }
            AppSetting.VOICE_LANGUAGE -> {
                val language = when (value) {
                    "korean" -> VoiceLanguage.KOREAN
                    "english" -> VoiceLanguage.ENGLISH
                    else -> VoiceLanguage.SYSTEM
                }
                store.setVoiceLanguage(language)
                "voice_language=$value"
            }
        }
        return ToolResult(
            "OK: $line. " + tr("Saved; the Settings screen shows it too.", "저장했어요. 설정 화면에도 그대로 보여요."),
            null, null, null,
        )
    }

    /**
     * The model switch, or null when the id is not a model this provider can run. "auto" follows the provider's newest
     * model again; a real id from the provider's own list (or its family) is kept; a made-up name is refused, so the
     * app is never left pointing at a model that does not exist.
     */
    private suspend fun setModel(store: SettingsStore, value: String): String? {
        if (value == "auto") {
            store.setModelAuto()
            return "model=auto (${store.model.first()})"
        }
        if (modelRefusal(store, value) != null) return null
        store.setModel(value)
        return "model=$value" + fromNextMessage()
    }

    /** Why [id] cannot be the main model, or null when it can. */
    private suspend fun modelRefusal(store: SettingsStore, id: String): String {
        val mode = store.authMode.first()
        val base = if (mode == AuthMode.COMPATIBLE) store.compatibleBaseUrl.first() else ""
        // An OpenAI-compatible server names its own models: a sane id is the user's call there.
        val fits = ModelName.plausible(id) &&
            (mode == AuthMode.COMPATIBLE || ModelName.knownFamily(id) || id == store.model.first() ||
                id in ModelProviders.presets(mode, base))
        if (fits) return ""
        val choices = (ModelProviders.presets(mode, base) + store.model.first())
            .filter { it.isNotBlank() }.distinct().take(8).joinToString(", ")
        return "'$id' is not a model " + mode.name.lowercase() + " can run" +
            (if (choices.isEmpty()) "" else "; use one of: $choices") + ", or model=auto"
    }

    /** A switch a running turn has already read only takes effect from the next message. */
    private fun fromNextMessage(): String = tr(" (applies from the next message)", " (다음 메시지부터 적용돼요)")

    /** Every setting and its value, one per line, as the tool reports them. */
    private suspend fun current(store: SettingsStore): String = buildString {
        append("model=").append(store.model.first()).append('\n')
        append("reasoning_effort=").append(store.reasoningEffort.first().wire).append('\n')
        append("voice_polish=").append(store.voicePolish.first()).append('\n')
        append("screenshot_mode=").append(store.screenshotMode.first().name.lowercase()).append('\n')
        append("harness=").append(store.harnessOn.first()).append('\n')
        append("auto_update=").append(store.autoUpdate.first()).append('\n')
        append("control_speed=").append(store.controlSpeed.first().name.lowercase()).append('\n')
        append("web_search=").append(store.webSearch.first()).append('\n')
        append("fast_mode=").append(store.fastMode.first()).append('\n')
        append("read_aloud=").append(store.readAloud.first()).append('\n')
        append("memory=").append(store.memoryEnabled.first()).append('\n')
        append("auto_remember=").append(store.autoRemember.first()).append('\n')
        append("learn_live=").append(store.learnLive.first()).append('\n')
        append("supervisor_effort=").append(store.supervisorEffort.first().wire).append('\n')
        append("confirm_risk=").append(store.confirmSend.first()).append('\n')
        append("tone=").append(if (store.personalization.first().polite) "polite" else "casual").append('\n')
        append("answer_length=").append(store.personalization.first().length.name.lowercase()).append('\n')
        append("custom_rules=").append(store.customRules.first().ifBlank { "(none)" }).append('\n')
        append("voice_language=").append(
            when (store.voiceLanguage.first()) {
                VoiceLanguage.KOREAN -> "korean"
                VoiceLanguage.ENGLISH -> "english"
                VoiceLanguage.SYSTEM -> "system"
            },
        )
    }

    private fun JsonObject.text(key: String): String? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.contentOrNull
        else -> null
    }

    /** The value as text: a JSON boolean or number arrives as the word it is. */
    private fun JsonObject.value(key: String): String? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.booleanOrNull?.toString() ?: v.contentOrNull
        else -> null
    }

    private fun String.toSwitch(): Boolean = equals("true", ignoreCase = true) || equals("on", ignoreCase = true) ||
        equals("1") || equals("yes", ignoreCase = true)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    companion object {
        const val GET = "get_app_settings"
        const val SET = "set_app_setting"

        val SPECS: List<ToolSpec> = listOf(
            ToolSpec(
                GET,
                "This app's own settings and their current values (model, reasoning_effort, voice_polish, " +
                    "screenshot_mode, harness, auto_update, control_speed, web_search, fast_mode, read_aloud, memory, " +
                    "auto_remember, learn_live, voice_language). Call it before changing one, and to answer a question " +
                    "about them; no need to open the Settings screen.",
                schema(),
            ),
            ToolSpec(
                SET,
                "Change one of this app's own settings without opening the Settings screen: when the user asks " +
                    "(\"모델 바꿔\", \"추론 강도 낮음으로 해\", \"음성 보정 꺼\", \"스크린샷 항상 켜\", \"하네스 켜\") or when a setting is in " +
                    "the way of the task. setting: " +
                    AppSetting.all.joinToString(", ") {
                        it.key + " (" + it.hint + (if (it.values.isEmpty()) "" else ": " + it.values.joinToString("/")) + ")"
                    } +
                    ". A model or reasoning change applies from the next message.",
                schema(
                    required = listOf("setting", "value"),
                    props = mapOf(
                        "setting" to enumProp("Which setting to change.", AppSetting.all.map { it.key }),
                        "value" to prop("string", "The new value; true/false for a switch."),
                    ),
                ),
            ),
        )
    }
}
