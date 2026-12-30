package com.phoneuse.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.phoneuse.agent.AnswerLength
import com.phoneuse.agent.Personalization
import com.phoneuse.agent.ScreenshotMode
import com.phoneuse.security.KeystoreSecretBox
import com.phoneuse.security.SecretBox
import com.phoneuse.voice.LiveVoices
import com.phoneuse.voice.SttModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Context.dataStore by preferencesDataStore(name = "settings")

/** The model provider; [COMPATIBLE] is any OpenAI-compatible server at a base URL (see [CompatibleEndpoints]). */
enum class AuthMode { CHATGPT, API_KEY, CLAUDE, GROK, GEMINI, COMPATIBLE }

/**
 * Settings "추론 강도": the six steps, sent to a provider as [wire]. [NONE] leaves the reasoning field out of the
 * request altogether. Anthropic takes low, medium, high, xhigh, max; an OpenAI-shaped backend may stop earlier,
 * which its client lowers on the first refusal (see com.phoneuse.agent.EffortPolicy.atMost).
 *
 * v0.0.78: measured on CheaperInference `muse-ember-1.1` — no reasoning field **2.46 s**, `low` **5.42 s**,
 * `minimal` **8.38 s**. Asking for a little reasoning was slower than asking for none, so [NONE] is the default and
 * the app never sends `minimal` any more.
 */
enum class ReasoningEffort(val wire: String) {
    NONE("none"),
    LOW("low"),
    MIDDLE("medium"),
    HIGH("high"),
    EXTRA_HIGH("xhigh"),
    MAX("max");

    companion object {
        /** The step stored as [name]; MEDIUM was the middle of the three steps before v0.0.29. */
        fun parse(name: String?): ReasoningEffort? = when (name) {
            null -> null
            "MEDIUM" -> MIDDLE
            else -> entries.firstOrNull { it.name == name }
        }

        /**
         * v0.0.97 (the owner: "6.2 솔 하이 기본모델로"): a fresh install starts at HIGH, and the one-time v97 move sends
         * an existing install's stored model to APIMaster's `gpt-6.2-sol` and its reasoning step to HIGH (see
         * migrateModelV97). A later choice the user makes stands.
         */
        val DEFAULT = HIGH
    }
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Settings "측면 버튼 길게 누르기": suggestions for the screen underneath, or only the input. */
enum class AssistAction { SUGGEST, TYPE }

/** Settings "조작 속도": [waitScale] adjusts how long the agent waits for screen changes. */
enum class ControlSpeed(val waitScale: Double) {
    TURBO(0.55), FAST(0.7), NORMAL(1.0), SLOW(1.4);

    companion object {
        val DEFAULT = TURBO
    }
}

/** Settings "글자 크기": multiplies the system font scale inside the app. */
enum class FontSize(val scale: Float) { DEFAULT(1f), LARGE(1.15f), LARGEST(1.3f) }

/** Settings "펼친 화면에서": the result pane beside the chat, or the chat alone. */
enum class UnfoldedLayout { SIDE_BY_SIDE, CHAT_ONLY }

/** Settings "음성으로 말하기": the speech recognizer's language; [tag] null = the system's. */
enum class VoiceLanguage(val tag: String?) { KOREAN("ko-KR"), ENGLISH("en-US"), SYSTEM(null) }

/**
 * Settings "방해하지 않는 시간": minutes of the day; the span may cross midnight (23:00–07:00).
 * While inside it, OpenPhoneUse's own notifications arrive silently.
 */
data class QuietHours(val on: Boolean = true, val startMin: Int = 23 * 60, val endMin: Int = 7 * 60) {
    fun contains(minuteOfDay: Int): Boolean = when {
        !on || startMin == endMin -> false
        startMin < endMin -> minuteOfDay in startMin until endMin
        else -> minuteOfDay >= startMin || minuteOfDay < endMin
    }
}

val MODEL_PRESETS = listOf("gpt-6.1-terra", "gpt-6.1-sol", "gpt-6-astra", "gpt-6-luna", "gpt-5.6-terra")

/**
 * A pasted API key without the spaces and line breaks a wrapped or double-tapped copy brings. A header value takes
 * none of them, and a key that carries one is refused as invalid while a masked field still looks the same.
 */
fun cleanKey(v: String): String = v.filterNot { it.isWhitespace() }

class SettingsStore internal constructor(
    private val store: DataStore<Preferences>,
    private val secrets: SecretBox,
) {
    constructor(context: Context, secrets: SecretBox = KeystoreSecretBox()) : this(context.applicationContext.dataStore, secrets)

    private val liveMinutesKey = intPreferencesKey("live_minutes")
    val liveMinutes = store.data.map { com.phoneuse.voice.LiveWindow.limit(it[liveMinutesKey]) }

    suspend fun setLiveMinutes(minutes: Int) {
        require(minutes in com.phoneuse.voice.LiveWindow.choices)
        store.edit { it[liveMinutesKey] = minutes }
    }

    val authMode: Flow<AuthMode> = store.data
        .onStart { migrateSavedModel() }
        .map { prefs ->
            prefs[AUTH_MODE]?.let { s -> AuthMode.entries.firstOrNull { it.name == s } } ?: DEFAULT_AUTH_MODE
        }

    /**
     * The key is cleaned when it is read as well as when it is saved (v0.0.56): a value stored before keys were
     * cleaned, or by an older build, must not reach a header with its line break (see [KeyText]).
     */
    val apiKey: Flow<String> = store.data
        .onStart { migratePlaintextApiKey() }
        .map { prefs -> KeyText.key(openStored(prefs, KEY_API)) }

    /** The chosen model of the chosen provider (each provider keeps its own, see [ModelProviders]). */
    val model: Flow<String> = store.data
        .onStart { migrateSavedModel() }
        .map { ModelProviders.chosenModel(it, modeOf(it)) }
    /** Fast mode (priority tier); on until the user turns it off. */
    val fastMode: Flow<Boolean> = store.data.map { it[FAST_MODE] ?: DEFAULT_FAST_MODE }
    val reasoningEffort: Flow<ReasoningEffort> = store.data
        .onStart { migrateSpeed() }
        .map { prefs ->
            ReasoningEffort.parse(prefs[REASONING]) ?: ReasoningEffort.DEFAULT
        }

    /** The model-hosted web search tool; on by default. */
    val webSearch: Flow<Boolean> = store.data.map { it[WEB_SEARCH] ?: true }

    /** Board Usage: routines run on [ROUTINE_LIGHT_MODEL] instead of the chosen model; off by default. */
    val routineLightModel: Flow<Boolean> = store.data.map { it[ROUTINE_LIGHT] ?: false }

    /**
     * Board Usage "빠른 도우미": the main model may hand mechanical phone work (scrolling a list, collecting items)
     * to [HELPER_MODEL] while it keeps every decision; on by default.
     */
    val helperModel: Flow<Boolean> = store.data.map { it[HELPER] ?: true }

    /**
     * Settings "상위 지휘 모델": the stronger model that plans, corrects and verifies this app's runs (see
     * [com.phoneuse.agent.HarnessSession]); empty = off and the worker recovers by itself.
     */
    val supervisorModel: Flow<String> = store.data.map { it[SUPERVISOR_MODEL]?.trim().orEmpty() }

    suspend fun setSupervisorModel(v: String) {
        store.edit { prefs ->
            val id = v.trim()
            if (id.isEmpty()) prefs.remove(SUPERVISOR_MODEL) else prefs[SUPERVISOR_MODEL] = id.take(80)
        }
    }

    /** The model a routine run should use. */
    val routineModel: Flow<String> = store.data.map { prefs ->
        ModelProviders.routineModel(prefs, modeOf(prefs), light = prefs[ROUTINE_LIGHT] == true)
    }

    /**
     * The commander's reasoning level (Settings "지휘관 추론 수준"): the level of every supervisor call (plan,
     * correction, verification). MEDIUM by default (v0.0.57; MAX since v0.0.52 planned and checked every run at the
     * slowest level); the user may pick HIGH, EXTRA_HIGH or MAX.
     */
    val supervisorEffort: Flow<ReasoningEffort> = store.data.map { prefs ->
        when (ReasoningEffort.parse(prefs[SUPERVISOR_EFFORT])) {
            ReasoningEffort.HIGH -> ReasoningEffort.HIGH
            ReasoningEffort.EXTRA_HIGH -> ReasoningEffort.EXTRA_HIGH
            ReasoningEffort.MAX -> ReasoningEffort.MAX
            // NONE and LOW were never offered for the commander; it plans at the default.
            ReasoningEffort.NONE, ReasoningEffort.LOW, ReasoningEffort.MIDDLE, null -> ReasoningEffort.MIDDLE
        }
    }

    /**
     * Settings "지휘 하네스": the supervisor plans long tasks, gets the worker unstuck and checks its finish. Off by
     * default: the extra calls cost a round trip before the work starts, so a plain task runs on the fast model alone
     * until the user turns the harness on for the long ones.
     */
    val harnessOn: Flow<Boolean> = store.data.map { it[HARNESS_ON] ?: DEFAULT_HARNESS_ON }

    suspend fun setHarnessOn(v: Boolean) {
        store.edit { it[HARNESS_ON] = v }
    }

    /**
     * Settings "자동 업데이트": when the app starts it asks GitHub for this fork's newest release, downloads a newer
     * build and opens the system install screen by itself (see com.phoneuse.update.AutoUpdater); on by default.
     */
    val autoUpdate: Flow<Boolean> = store.data.map { it[AUTO_UPDATE] ?: DEFAULT_AUTO_UPDATE }

    suspend fun setAutoUpdate(v: Boolean) {
        store.edit { it[AUTO_UPDATE] = v }
    }

    suspend fun setSupervisorEffort(v: ReasoningEffort) {
        val level = when (v) {
            ReasoningEffort.HIGH, ReasoningEffort.EXTRA_HIGH, ReasoningEffort.MAX -> v
            else -> ReasoningEffort.MAX
        }
        store.edit { it[SUPERVISOR_EFFORT] = level.name }
    }

    /** The API key of [mode] (Claude, Grok, Gemini or OpenAI); empty when none is saved. */
    fun providerKey(mode: AuthMode): Flow<String> {
        val name = ModelProviders.secretName(mode) ?: return flowOf("")
        if (name == KEY_API) return apiKey
        return store.data.map { prefs -> KeyText.key(openStored(prefs, name)) }
    }

    /**
     * The key a run on [mode] makes its calls with (v0.0.60): the provider's own field, and for Gemini the Gemini Live
     * keys this build is seeded with when that field is still empty — one and the same Google AI Studio key, so a
     * personal build runs on Gemini without the owner typing the key twice.
     */
    suspend fun agentKey(mode: AuthMode): String =
        providerKey(mode).first().ifBlank { if (mode == AuthMode.GEMINI) KeyText.first(liveApiKey.first()) else "" }

    /**
     * [AuthMode.COMPATIBLE]'s server, a base URL ending with a slash; a new install starts on the one whose free
     * model needs only its own key ([CompatibleEndpoints.DEFAULT_BASE_URL]).
     */
    val compatibleBaseUrl: Flow<String> = store.data.map { it[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL }

    /**
     * Saves [baseUrl] (already [CompatibleEndpoints.parse]d). Another server has other model ids, so the model
     * picked for the old one and the one its list offered are dropped.
     */
    suspend fun setCompatibleBaseUrl(baseUrl: String) {
        val before = store.data.first()
        val currentBase = before[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL
        if (currentBase == baseUrl) return
        // v0.1.01, the owner's "API 바꿀때 키도 자동으로 바뀌게해줘": every server keeps its own key. The key of the
        // server being left is filed under that server's slot, and the key of the server being switched to (its slot,
        // else the key this build carries for it) becomes the OpenAI-compatible key.
        val leavingKey = KeyText.key(openStored(before, ModelProviders.KEY_COMPATIBLE))
        if (leavingKey.isNotBlank()) writeSecret(CompatibleEndpoints.keySlot(currentBase), leavingKey)
        store.edit { prefs ->
            prefs[COMPATIBLE_BASE_URL] = baseUrl
            prefs.remove(ModelProviders.modelPref(AuthMode.COMPATIBLE))
            prefs.remove(ModelProviders.autoPref(AuthMode.COMPATIBLE))
            prefs.remove(ModelProviders.autoLightPref(AuthMode.COMPATIBLE))
        }
        writeSecret(ModelProviders.KEY_COMPATIBLE, compatibleKeyFor(baseUrl).ifBlank { null })
    }

    /**
     * The key saved for [baseUrl]'s server: that server's own slot first (a key the user saved there), else the key
     * this personal build carries for it ([CompatibleEndpoints.carriedKey]). Empty when there is none.
     */
    suspend fun compatibleKeyFor(baseUrl: String): String {
        val prefs = store.data.first()
        openStored(prefs, CompatibleEndpoints.keySlot(baseUrl))?.takeIf { it.isNotBlank() }?.let { return KeyText.key(it) }
        return KeyText.key(CompatibleEndpoints.carriedKey(baseUrl))
    }

    suspend fun setProviderKey(mode: AuthMode, v: String) {
        val name = ModelProviders.secretName(mode) ?: return
        if (name == KEY_API) setApiKey(v) else {
            val key = cleanKey(v)
            writeSecret(name, key.ifEmpty { null })
            // v0.1.01: the OpenAI-compatible key is also kept under the server it was entered for, so switching to
            // another preset and back brings it again (see [setCompatibleBaseUrl]).
            if (mode == AuthMode.COMPATIBLE) {
                val base = store.data.first()[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL
                writeSecret(CompatibleEndpoints.keySlot(base), key.ifEmpty { null })
            }
        }
    }

    /** Board Memory "기억 끄기": memories are neither put into the prompt nor saved; on by default. */
    val memoryEnabled: Flow<Boolean> = store.data.map { it[MEMORY_ON] ?: true }

    /** Settings "대화에서 자동으로 기억": the prompt asks the model to remember new facts; on by default. */
    val autoRemember: Flow<Boolean> = store.data.map { it[AUTO_REMEMBER] ?: true }

    /**
     * Settings "실행 중 배운 내용 바로 활용": what the agent learns while it works (a screen it read, a route that
     * worked) is stored as LEARNED and used by later runs without waiting for the user to confirm it. Off: such
     * facts are GUESSes and wait on the memory screen. On by default.
     */
    val learnLive: Flow<Boolean> = store.data.map { it[LEARN_LIVE] ?: true }

    /**
     * Settings "Jev 보조 판단": TypeSafe AI's System One model (see [com.phoneuse.jev.JevClient]) gives a second
     * opinion on a suspect step, checks a finish and locates elements on the screen. Off by default: every judgement
     * is a network round trip of one to three seconds on top of the step, and the model this build starts on
     * (gemini-3-flash at low effort) answers the first try without it. Switched on, it is only ever used while the
     * server's key is saved.
     */
    val jevAssist: Flow<Boolean> = store.data.onStart { migrateGatesV77() }.map { it[JEV_ASSIST] ?: false }

    /** The TypeSafe AI API key (Settings › Jev 보조 판단); empty when none is saved. */
    val typesafeApiKey: Flow<String> = store.data.map { prefs -> KeyText.key(openStored(prefs, KEY_TYPESAFE)) }

    /**
     * Settings › 화면과 음성 › Gemini Live API 키: the user's own Google AI Studio key. With it a call runs over the
     * Live API (a WebSocket, the model's own voice, a half-second turn); empty, the call keeps the app's own voice.
     */
    val liveApiKey: Flow<String> = store.data.map { prefs ->
        // Cleaned per key and kept one per line (v0.0.56): a stored list from an older build cannot carry a line
        // break into a request, and a field with one key reads back exactly as it was typed.
        com.phoneuse.voice.LiveKeys.parse(openStored(prefs, KEY_LIVE) ?: "").joinToString("\n")
    }

    /** The Live keys as a list: one key, or several for rotation (see [com.phoneuse.voice.LiveKeys]). */
    val liveKeys: Flow<List<String>> = store.data.map { prefs ->
        com.phoneuse.voice.LiveKeys.parse(openStored(prefs, KEY_LIVE) ?: "")
    }

    /**
     * Settings › 화면과 음성 › 실시간 통화 엔진 (v0.0.80): which real-time protocol a call tries first — Gemini Live,
     * OpenAI Realtime, or automatic (a saved Gemini key first, then OpenAI).
     */
    val liveBackend: Flow<com.phoneuse.voice.LiveBackend> = store.data.map { prefs ->
        com.phoneuse.voice.LiveBackend.parse(prefs[LIVE_BACKEND])
    }

    suspend fun setLiveBackend(v: com.phoneuse.voice.LiveBackend) {
        store.edit { it[LIVE_BACKEND] = v.name }
    }

    /**
     * Settings › 실시간 통화 엔진 › OpenAI Realtime 모델 (v0.0.91): `gpt-realtime-2.1-mini` (the default — cheap, low
     * latency) or the full `gpt-realtime-2.1`. A saved value this build does not offer reads as the default.
     */
    val liveRealtimeModel: Flow<String> = store.data.map { prefs ->
        com.phoneuse.voice.OpenAiRealtimeProtocol.modelOf(prefs[LIVE_REALTIME_MODEL])
    }

    suspend fun setLiveRealtimeModel(v: String) {
        store.edit { it[LIVE_REALTIME_MODEL] = com.phoneuse.voice.OpenAiRealtimeProtocol.modelOf(v) }
    }

    /** Settings "말투와 호칭" and "나에 대해 알려주기". */
    /**
     * Settings "데이지에게 할 말": the owner's own standing rules for how Daisy behaves, in his words, put into every
     * prompt (see [com.phoneuse.agent.AgentPrompt.build]). He can write them from the Settings screen or tell Daisy in
     * the chat (set_app_setting custom_rules), and they outrank the built-in wording where the two differ.
     */
    val customRules: Flow<String> = store.data.map { prefs -> prefs[CUSTOM_RULES] ?: "" }

    suspend fun setCustomRules(v: String) {
        store.edit { prefs ->
            val text = v.trim().take(CUSTOM_RULES_MAX)
            if (text.isEmpty()) prefs.remove(CUSTOM_RULES) else prefs[CUSTOM_RULES] = text
        }
    }

    val personalization: Flow<Personalization> = store.data.map { prefs ->
        Personalization(
            callName = prefs[CALL_NAME] ?: "",
            polite = prefs[POLITE] ?: true,
            length = prefs[ANSWER_LENGTH]?.let { s -> AnswerLength.entries.firstOrNull { it.name == s } } ?: AnswerLength.NORMAL,
            about = prefs[ABOUT_ME] ?: "",
        )
    }

    val themeMode: Flow<ThemeMode> = store.data.map { prefs ->
        prefs[THEME]?.let { s -> ThemeMode.entries.firstOrNull { it.name == s } } ?: ThemeMode.SYSTEM
    }

    /** Settings "대화 기록 보관": days to keep a conversation after its last message; 0 = forever (the default). */
    val retentionDays: Flow<Int> = store.data.map { prefs -> prefs[RETENTION]?.takeIf { it in RETENTION_OPTIONS } ?: 0 }

    /**
     * Settings "메시지 보내기 전 확인": off by default (v0.0.52). With it off no step stops for a card at all — a send,
     * a payment, a transfer, a password, a permission, a deletion — the run carries out what the user asked (see
     * AutoApproveGate, ConfirmPolicy). Switched on, SEND and CHANGE ask first, as before.
     */
    val confirmSend: Flow<Boolean> = store.data.onStart { migrateGatesV77() }.map { it[CONFIRM_SEND] ?: false }

    /**
     * Settings "AI 안전 검사": the acting model's own declaration of what a tap or typing will do counts on top of the
     * keyword checks (see agent/RiskJudge.kt); read at run start. Off by default (v0.0.52): nothing can hold a step
     * back, and the declaration only cost a line of every call.
     */
    val riskJudge: Flow<Boolean> = store.data.onStart { migrateGatesV77() }.map { it[RISK_JUDGE] ?: false }

    /** Settings "알림 내용 분석": notification text goes to the model to sort payments, parcels and replies (on by default). */
    val understandNotifications: Flow<Boolean> = store.data.map { it[UNDERSTAND_NOTIFICATIONS] ?: true }

    val assistAction: Flow<AssistAction> = store.data.map { prefs -> enumOf(prefs[ASSIST_ACTION], AssistAction.SUGGEST) }
    val controlSpeed: Flow<ControlSpeed> = store.data.map { prefs -> enumOf(prefs[CONTROL_SPEED], ControlSpeed.DEFAULT) }

    /**
     * Settings "플로팅 버튼": a button over every app that opens the order panel (on by default). It rides on the
     * accessibility service, which is also what lets the app draw over other apps at all.
     */
    val floatingButton: Flow<Boolean> = store.data.map { it[FLOATING_BUTTON] ?: DEFAULT_FLOATING_BUTTON }

    /**
     * Settings "호출어": the app listens for "데이지야" while it is closed and opens for the order
     * (voice/HotwordService). On by default (v0.0.85, the owner: "호출어도 잘 작동되는지 그리고 그렇게 세팅되게
     * 만들어줘"); an explicit switch-off is kept.
     */
    val hotword: Flow<Boolean> = store.data.map { it[HOTWORD] ?: DEFAULT_HOTWORD }

    val voiceCommands = store.data.map { it[VOICE_COMMANDS] ?: true }

    suspend fun setVoiceCommands(enabled: Boolean) {
        store.edit { it[VOICE_COMMANDS] = enabled }
    }

    suspend fun setHotword(v: Boolean) {
        store.edit { it[HOTWORD] = v }
    }

    /**
     * Settings "볼륨키로 부르기" (화면 및 음성): pressing both volume keys together opens the voice sheet anywhere.
     * Off by default (v0.0.57): while it is on the accessibility service asks the system to filter every key event,
     * which puts a small cost on every keystroke the user makes, so the hardware way in is switched on only when it is
     * wanted. See PhoneUseAccessibilityService for the flag it sets.
     */
    val volumeChord: Flow<Boolean> = store.data.map { it[VOLUME_CHORD] ?: DEFAULT_VOLUME_CHORD }

    suspend fun setVolumeChord(v: Boolean) {
        store.edit { it[VOLUME_CHORD] = v }
    }

    /**
     * Settings "백그라운드 실행": the app keeps its process up (media session, silent loop, wake lock) between tasks
     * too, so Android does not freeze or close it while it waits. Off by default: it costs battery by design.
     */
    val backgroundKeepAlive: Flow<Boolean> = store.data.map { it[BACKGROUND_KEEP_ALIVE] ?: false }

    suspend fun setBackgroundKeepAlive(v: Boolean) {
        store.edit { it[BACKGROUND_KEEP_ALIVE] = v }
    }

    /** Where the floating button was left, as fractions of the usable screen; null = its default edge spot. */
    val floatingButtonSpot: Flow<Pair<Float, Float>?> = store.data.map { prefs ->
        val x = prefs[FLOATING_X]
        val y = prefs[FLOATING_Y]
        if (x == null || y == null) null else x / SPOT_SCALE.toFloat() to y / SPOT_SCALE.toFloat()
    }

    suspend fun setFloatingButton(v: Boolean) {
        store.edit { it[FLOATING_BUTTON] = v }
    }

    suspend fun setFloatingButtonSpot(x: Float, y: Float) {
        store.edit {
            it[FLOATING_X] = (x.coerceIn(0f, 1f) * SPOT_SCALE).roundToInt()
            it[FLOATING_Y] = (y.coerceIn(0f, 1f) * SPOT_SCALE).roundToInt()
        }
    }

    /**
     * 보관함 › 둘러보기에서 지운 카드. The ideas are built from the app's own catalogue, so "지우기" remembers the
     * ids the user put away instead of deleting anything: the card stops appearing and comes back if the id is removed.
     */
    val hiddenIdeas: Flow<Set<String>> = store.data.map { prefs -> prefs[HIDDEN_IDEAS] ?: emptySet() }

    suspend fun setHiddenIdeas(ids: Set<String>) {
        store.edit { it[HIDDEN_IDEAS] = ids }
    }

    /** 화면과 음성 › 실시간 통화 목소리: the Gemini Live voice's name, one of [LiveVoices]. */
    val liveVoice: Flow<String> = store.data.map { prefs ->
        prefs[LIVE_VOICE]?.takeIf { it in LiveVoices.names } ?: LiveVoices.DEFAULT
    }

    suspend fun setLiveVoice(name: String) {
        val v = name.takeIf { it in LiveVoices.names } ?: LiveVoices.DEFAULT
        store.edit { it[LIVE_VOICE] = v }
    }

    /** Settings "오늘 요약 받기": minute of the day for the daily digest notification; -1 = off. */
    val summaryMinute: Flow<Int> = store.data.map { prefs -> prefs[SUMMARY_MINUTE]?.takeIf { it in -1 until DAY_MINUTES } ?: DEFAULT_SUMMARY_MINUTE }

    val quietHours: Flow<QuietHours> = store.data.map { prefs ->
        QuietHours(
            on = prefs[QUIET_ON] ?: true,
            startMin = prefs[QUIET_START]?.takeIf { it in 0 until DAY_MINUTES } ?: QuietHours().startMin,
            endMin = prefs[QUIET_END]?.takeIf { it in 0 until DAY_MINUTES } ?: QuietHours().endMin,
        )
    }

    val fontSize: Flow<FontSize> = store.data.map { prefs -> enumOf(prefs[FONT_SIZE], FontSize.DEFAULT) }
    val unfoldedLayout: Flow<UnfoldedLayout> = store.data.map { prefs -> enumOf(prefs[UNFOLDED], UnfoldedLayout.SIDE_BY_SIDE) }
    val voiceLanguage: Flow<VoiceLanguage> = store.data.map { prefs -> enumOf(prefs[VOICE_LANG], DEFAULT_VOICE_LANGUAGE) }

    /**
     * Settings "AI 음성 인식": the mic sends its audio to CheaperInference's transcription models instead of
     * Android's recognizer. On by default; it runs only while a key is saved for the model server.
     */
    val sttEnabled: Flow<Boolean> = store.data.map { it[STT_ON] ?: true }

    /** Settings "AI 음성 인식 모델": the transcription model (default gpt-4o-transcribe; a retired id is replaced). */
    val sttModel: Flow<String> = store.data.map { prefs -> SttModels.of(prefs[STT_MODEL]) }

    /**
     * Settings "음성 후처리 보정": the recognised words are tidied by a fast model (fillers out, spacing and the
     * speaker's own corrections fixed) before they reach the input field. On by default; a missing key, a slow server
     * or an error leaves the original words untouched.
     */
    val voicePolish: Flow<Boolean> = store.data.map { it[POLISH_ON] ?: DEFAULT_VOICE_POLISH }

    suspend fun setVoicePolish(v: Boolean) {
        store.edit { it[POLISH_ON] = v }
    }

    /** Settings "답 소리 내어 읽기": replies are read aloud when a run ends; off by default. */
    val readAloud: Flow<Boolean> = store.data.map { it[READ_ALOUD] ?: false }

    /**
     * Settings "데이지 목소리" (v0.0.95): the voice that reads answers aloud and speaks the hybrid call — a Gemini
     * TTS voice name (Kore, Aoede, …; the natural neural voice) or [com.phoneuse.voice.DaisyVoicePlan.DEVICE] for
     * the phone's own TTS. Defaults to Kore: a fresh install, and this phone's update, speaks naturally at once.
     */
    val daisyVoice: Flow<String> = store.data.map { prefs ->
        com.phoneuse.voice.DaisyVoicePlan.coerce(prefs[DAISY_VOICE])
    }

    suspend fun setDaisyVoice(v: String) {
        store.edit { it[DAISY_VOICE] = com.phoneuse.voice.DaisyVoicePlan.coerce(v) }
    }

    /**
     * Settings › 그림·영상 만들기 › 이미지 생성 모델 (v0.0.96): the id of an [com.phoneuse.media.ImageModels] entry —
     * default the free, keyless Pollinations Sana. create_image calls only this model.
     */
    val genImageModel: Flow<String> = store.data.map { prefs ->
        com.phoneuse.media.ImageModels.coerce(prefs[GEN_IMAGE_MODEL])
    }

    suspend fun setGenImageModel(v: String) {
        store.edit { it[GEN_IMAGE_MODEL] = com.phoneuse.media.ImageModels.coerce(v) }
    }

    /**
     * Settings › 그림·영상 만들기 › 영상 생성 모델 (v0.0.96): the id of a [com.phoneuse.media.VideoModels] entry —
     * default "auto", which honestly reports that no free video route exists with the keys on this phone.
     */
    val genVideoModel: Flow<String> = store.data.map { prefs ->
        com.phoneuse.media.VideoModels.coerce(prefs[GEN_VIDEO_MODEL])
    }

    suspend fun setGenVideoModel(v: String) {
        store.edit { it[GEN_VIDEO_MODEL] = com.phoneuse.media.VideoModels.coerce(v) }
    }

    /**
     * Settings "작업 끝나면 채팅으로": a finished device task brings Daisy's chat back to the front instead of leaving
     * the user on whatever app was worked in (see com.phoneuse.app.ReturnPolicy). On by default, as the owner asked:
     * a run that is over must not leave the phone on someone else's screen.
     */
    val returnToChat: Flow<Boolean> = store.data.map { it[RETURN_TO_CHAT] ?: true }

    suspend fun setReturnToChat(v: Boolean) {
        store.edit { it[RETURN_TO_CHAT] = v }
    }

    /**
     * Settings "빠른 스크롤": a list that can move itself does (ACTION_SCROLL_FORWARD), which crosses a screen in one
     * step; a swipe is kept for views that swallow it. On by default; off keeps every scroll a finger's swipe.
     */
    val fastScroll: Flow<Boolean> = store.data.map { it[FAST_SCROLL] ?: true }

    suspend fun setFastScroll(v: Boolean) {
        store.edit { it[FAST_SCROLL] = v }
    }

    /**
     * Settings "잠금 자동 해제": a run that needs the phone unlocks it with the PIN saved here when the phone is
     * locked (see com.phoneuse.security.ScreenUnlock). Off by default: it is the user's own lock screen.
     */
    val autoUnlock: Flow<Boolean> = store.data.map { it[AUTO_UNLOCK] ?: false }

    suspend fun setAutoUnlock(v: Boolean) {
        store.edit { it[AUTO_UNLOCK] = v }
    }

    /** The device lock PIN or password, sealed like every other secret; empty when none is saved. */
    val devicePin: Flow<String> = store.data.map { prefs -> openStored(prefs, KEY_DEVICE_PIN).orEmpty() }

    suspend fun setDevicePin(v: String) {
        val pin = v.trim().take(MAX_DEVICE_PIN)
        writeSecret(KEY_DEVICE_PIN, pin.ifEmpty { null })
        // Nothing to unlock with: leaving the switch on would promise an unlock that cannot happen.
        if (pin.isEmpty()) store.edit { it[AUTO_UNLOCK] = false }
    }
    /**
     * Settings "모델에 보내는 화면 내용": the adaptive screenshot mode (see [ScreenshotMode]). A value saved by an
     * older build is read as its nearest mode: "ALL" (every step) as [ScreenshotMode.ALWAYS], "TEXT_ONLY" as
     * [ScreenshotMode.OFF]; a fresh install gets [ScreenshotMode.AUTO].
     */
    val screenshotMode: Flow<ScreenshotMode> = store.data.map { prefs -> screenshotModeOf(prefs[SCREEN_CONTENT]) }

    /**
     * Settings "PC 원격제어 (Aside)": the PC agent's tunnel address (`https://….trycloudflare.com`). Empty means the
     * address is found in the agent's ntfy topic ([pcAutoDiscover]).
     */
    val pcRemoteUrl: Flow<String> = store.data.map { prefs -> prefs[PC_REMOTE_URL]?.trim().orEmpty() }

    /** Settings "PC 원격제어": the agent's Bearer token, sealed like the other secrets; empty = its built-in default. */
    val pcRemoteToken: Flow<String> = store.data.map { prefs -> KeyText.key(openStored(prefs, KEY_PC_REMOTE_TOKEN)) }

    /**
     * Settings "PC 원격제어": read the PC's address from the ntfy topic, also when the tunnel moves. On from a fresh
     * install (v0.0.67): the owner's only phone is this one and his PC runs the agent, so Daisy can drive the PC the
     * moment the app is installed instead of after a setting he has to find. Choosing "type the address" in the
     * dialog writes false, and that choice stays.
     */
    val pcAutoDiscover: Flow<Boolean> = store.data.map { it[PC_AUTO_DISCOVER] ?: true }

    /**
     * Settings "PC 원격제어": the ntfy topic the agent publishes its addresses to (v0.0.76). Empty = the personal
     * build's own topic (BuildConfig, only in a build made here); a topic typed here is used instead, so the agent
     * can be moved to another one without a new APK.
     */
    val pcRemoteTopic: Flow<String> = store.data.map { prefs -> prefs[PC_REMOTE_TOPIC]?.trim().orEmpty() }

    suspend fun setPcRemoteUrl(v: String) {
        val url = v.trim().take(300)
        store.edit { prefs -> if (url.isEmpty()) prefs.remove(PC_REMOTE_URL) else prefs[PC_REMOTE_URL] = url }
    }

    suspend fun setPcRemoteToken(v: String) {
        writeSecret(KEY_PC_REMOTE_TOKEN, cleanKey(v).ifEmpty { null })
    }

    suspend fun setPcAutoDiscover(v: Boolean) {
        store.edit { it[PC_AUTO_DISCOVER] = v }
    }

    suspend fun setPcRemoteTopic(v: String) {
        val topic = v.trim().take(120)
        store.edit { prefs -> if (topic.isEmpty()) prefs.remove(PC_REMOTE_TOPIC) else prefs[PC_REMOTE_TOPIC] = topic }
    }

    val notificationsAsked: Flow<Boolean> = store.data.map { it[NOTIF_ASKED] ?: false }

    suspend fun markNotificationsAsked() {
        store.edit { it[NOTIF_ASKED] = true }
    }

    /** True the first time only: the one-time "You're using your ChatGPT plan" confirmation is due. */
    suspend fun claimPlanWelcome(): Boolean {
        var first = false
        store.edit {
            first = it[PLAN_WELCOME] != true
            it[PLAN_WELCOME] = true
        }
        return first
    }

    /** When automatic requests on the ChatGPT plan may go again, in epoch ms; 0 when they aren't paused. See [PlanPause]. */
    val planPausedUntil: Flow<Long> = store.data.map { it[PLAN_PAUSED_UNTIL] ?: 0L }

    suspend fun setPlanPausedUntil(v: Long) {
        store.edit { it[PLAN_PAUSED_UNTIL] = v }
    }

    suspend fun readSecret(key: String): String? {
        if (key == KEY_API) migratePlaintextApiKey()
        return openStored(store.data.first(), key)
    }

    /**
     * The stored value can't be read now, and neither can one sealed this moment: the Keystore is in trouble for now and
     * the value isn't lost, so it shouldn't be replaced. An old value alone unreadable is gone for good (a key reset).
     */
    suspend fun secretInTrouble(key: String): Boolean {
        val prefs = store.data.first()
        val sealed = prefs[secretKey(key)] ?: return false
        if (openSecret(sealed) != null) return false
        // A readable plain fallback still holds the value (see [writeSecret]), so nothing is in trouble.
        if (plainFallback(key) && !prefs[plainKey(key)].isNullOrEmpty()) return false
        return runCatching { openSecret(sealSecret("probe")) }.getOrNull() == null
    }

    /**
     * null deletes the stored value. Provider API keys also keep a plain copy ([PLAIN_FALLBACK]): the Keystore can
     * become unreadable for this app (its key lost or reset, data restored on another install) while the value is
     * still there, and then the key would go out blank and the server would answer 401 for a key the user did save.
     */
    suspend fun writeSecret(key: String, value: String?) {
        if (value == null) {
            store.edit {
                it.remove(secretKey(key))
                it.remove(plainKey(key))
            }
            return
        }
        val fallback = plainFallback(key)
        val sealed = try {
            sealSecret(value)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only a key the fallback covers is kept without encryption; anything else fails as it did before.
            if (!fallback) throw e
            null
        }
        store.edit { prefs ->
            if (sealed != null) prefs[secretKey(key)] = sealed else prefs.remove(secretKey(key))
            if (fallback) prefs[plainKey(key)] = value else prefs.remove(plainKey(key))
        }
    }

    /**
     * Deletes the stored values of sign-ins the app no longer has, so no unused credentials stay on the device. They
     * are removed without being opened: a value this install can't decrypt goes too, and nothing can reach a log.
     */
    suspend fun dropRetiredSecrets() {
        if (RETIRED_SECRETS.none { it in store.data.first() }) return
        store.edit { prefs -> RETIRED_SECRETS.forEach { prefs.remove(it) } }
    }

    /** Deletes the stored values of settings the app no longer has. */
    suspend fun dropRetiredPrefs() {
        if (RETIRED_PREFS.none { it in store.data.first() }) return
        store.edit { prefs -> RETIRED_PREFS.forEach { prefs.remove(it) } }
    }

    suspend fun setAuthMode(v: AuthMode) {
        store.edit { it[AUTH_MODE] = v.name }
    }

    suspend fun setApiKey(v: String) {
        val key = cleanKey(v)
        writeSecret(KEY_API, key.ifEmpty { null })
        store.edit { it.remove(LEGACY_API_KEY) }
    }

    /** Keeps [v] as the chosen model, also when it is today's newest; empty = back to [setModelAuto]. */
    suspend fun setModel(v: String) {
        store.edit { prefs ->
            val key = ModelProviders.modelPref(modeOf(prefs))
            val id = v.trim()
            if (id.isEmpty()) prefs.remove(key) else prefs[key] = id
        }
    }

    /** "자동": no fixed model is kept, so the account's available models determine the default. */
    suspend fun setModelAuto() {
        store.edit { prefs -> prefs.remove(ModelProviders.modelPref(modeOf(prefs))) }
    }

    /** True while no model is chosen and the newest is followed. */
    val modelAuto: Flow<Boolean> = store.data.map { it[ModelProviders.modelPref(modeOf(it))].isNullOrBlank() }

    /** Keeps the newest default and light model of [mode] that its own model list [listed] holds. */
    suspend fun rememberListedModels(mode: AuthMode, listed: List<String>) {
        if (listed.isEmpty()) return
        val (default, light) = ModelProviders.upgrades(mode, listed)
        store.edit { prefs ->
            if (default != null) prefs[ModelProviders.autoPref(mode)] = default else prefs.remove(ModelProviders.autoPref(mode))
            if (light != null) prefs[ModelProviders.autoLightPref(mode)] = light else prefs.remove(ModelProviders.autoLightPref(mode))
        }
    }

    /** The quick model of the chosen provider, following its newest; null = it has none. */
    val lightModel: Flow<String?> = store.data.map { ModelProviders.lightModel(it, modeOf(it)) }

    private fun modeOf(prefs: Preferences): AuthMode =
        prefs[AUTH_MODE]?.let { s -> AuthMode.entries.firstOrNull { it.name == s } } ?: DEFAULT_AUTH_MODE

    suspend fun setFastMode(v: Boolean) {
        store.edit { it[FAST_MODE] = v }
    }

    /**
     * Whether this build has already put the app on OpenLux once (v0.0.68). A personal build ships with the owner's
     * OpenLux key, so the first start on that build sets the server, the model and the reasoning step itself; after
     * that the flag is set and a choice the user makes (another server, another model) is never overridden again.
     */
    val openluxSeeded: Flow<Boolean> = store.data.map { prefs -> prefs[OPENLUX_SEEDED] == true }

    suspend fun markOpenLuxSeeded() {
        store.edit { it[OPENLUX_SEEDED] = true }
    }

    /**
     * Whether this build has already moved the app to APIMaster once (v0.0.85). A personal build ships with the
     * owner's APIMaster key, so the first start sets the server, the model and the helper model itself; after that
     * a server, model or key the user chooses is never overridden again (see [ApiMasterSeed]).
     */
    val apimasterSeeded: Flow<Boolean> = store.data.map { prefs -> prefs[APIMASTER_SEEDED] == true }

    /** v0.1.00 personal-build migration. */
    private val terraFlag = booleanPreferencesKey("terra_seeded_v100")
    val terraSeeded = store.data.map { it[terraFlag] == true }
    // A crash between separate writes could send a key to the previous provider.
    suspend fun applyTerra(uno: String, master: String, mix: String, openCheap: String = "") {
        if ((master.isBlank() && mix.isBlank() && openCheap.isBlank()) || terraSeeded.first()) return
        migrateSavedModel()
        store.edit { prefs ->
            val mode = AuthMode.COMPATIBLE
            val name = ModelProviders.KEY_COMPATIBLE
            val plan = TerraSeed.plan(prefs[terraFlag] == true, modeOf(prefs),
                prefs[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL,
                openStored(prefs, name).orEmpty(), uno, master, mix, openCheap) ?: return@edit
            prefs[secretKey(name)] = sealSecret(plan.key)
            prefs.remove(plainKey(name))
            prefs[COMPATIBLE_BASE_URL] = plan.base
            prefs.remove(ModelProviders.autoPref(mode))
            prefs.remove(ModelProviders.autoLightPref(mode))
            prefs[ModelProviders.modelPref(mode)] = plan.model
            prefs[REASONING] = plan.effort.name
            prefs[terraFlag] = true
        }
    }

    val unorouterSeeded: Flow<Boolean> = store.data.map { prefs -> prefs[UNOROUTER_SEEDED] == true }

    suspend fun markUnoRouterSeeded() {
        store.edit { it[UNOROUTER_SEEDED] = true }
    }

    suspend fun markApiMasterSeeded() {
        store.edit { it[APIMASTER_SEEDED] = true }
    }

    suspend fun setReasoningEffort(v: ReasoningEffort) {
        store.edit { it[REASONING] = v.name }
    }

    suspend fun setWebSearch(v: Boolean) {
        store.edit { it[WEB_SEARCH] = v }
    }

    suspend fun setRoutineLightModel(v: Boolean) {
        store.edit { it[ROUTINE_LIGHT] = v }
    }

    suspend fun setHelperModel(v: Boolean) {
        store.edit { it[HELPER] = v }
    }

    /** Whether the one-time notice about notification analysis was shown. */
    val understandNoticeShown: Flow<Boolean> = store.data.map { it[UNDERSTAND_NOTICE] ?: false }

    suspend fun markUnderstandNoticeShown() {
        store.edit { it[UNDERSTAND_NOTICE] = true }
    }

    suspend fun setUnderstandNotifications(v: Boolean) {
        store.edit { it[UNDERSTAND_NOTIFICATIONS] = v }
    }

    suspend fun setRiskJudge(v: Boolean) {
        store.edit { it[RISK_JUDGE] = v }
    }

    suspend fun setMemoryEnabled(v: Boolean) {
        store.edit { it[MEMORY_ON] = v }
    }

    suspend fun setAutoRemember(v: Boolean) {
        store.edit { it[AUTO_REMEMBER] = v }
    }

    suspend fun setLearnLive(v: Boolean) {
        store.edit { it[LEARN_LIVE] = v }
    }

    suspend fun setJevAssist(v: Boolean) {
        store.edit { it[JEV_ASSIST] = v }
    }

    suspend fun setTypesafeApiKey(v: String) {
        writeSecret(KEY_TYPESAFE, cleanKey(v).ifEmpty { null })
    }

    suspend fun setLiveApiKey(v: String) {
        // Several keys may be pasted at once (comma or newline apart); they are kept one per line so the order is the
        // rotation order, and a single key reads back exactly as it was typed (without the whitespace a copy brings).
        val keys = com.phoneuse.voice.LiveKeys.parse(v)
        writeSecret(KEY_LIVE, keys.joinToString("\n").ifEmpty { null })
    }

    suspend fun setPersonalization(v: Personalization) {
        store.edit {
            it[CALL_NAME] = v.callName.trim().take(30)
            it[POLITE] = v.polite
            it[ANSWER_LENGTH] = v.length.name
            it[ABOUT_ME] = v.about.trim().take(Personalization.ABOUT_MAX)
        }
    }

    suspend fun setThemeMode(v: ThemeMode) {
        store.edit { it[THEME] = v.name }
    }

    suspend fun setRetentionDays(v: Int) {
        require(v in RETENTION_OPTIONS)
        store.edit { it[RETENTION] = v }
    }

    suspend fun setConfirmSend(v: Boolean) {
        store.edit { it[CONFIRM_SEND] = v }
    }

    suspend fun setAssistAction(v: AssistAction) {
        store.edit { it[ASSIST_ACTION] = v.name }
    }

    suspend fun setControlSpeed(v: ControlSpeed) {
        store.edit { it[CONTROL_SPEED] = v.name }
    }

    suspend fun setSummaryMinute(v: Int) {
        store.edit { it[SUMMARY_MINUTE] = v.coerceIn(-1, DAY_MINUTES - 1) }
    }

    suspend fun setQuietHours(v: QuietHours) {
        store.edit {
            it[QUIET_ON] = v.on
            it[QUIET_START] = v.startMin.coerceIn(0, DAY_MINUTES - 1)
            it[QUIET_END] = v.endMin.coerceIn(0, DAY_MINUTES - 1)
        }
    }

    suspend fun setFontSize(v: FontSize) {
        store.edit { it[FONT_SIZE] = v.name }
    }

    suspend fun setUnfoldedLayout(v: UnfoldedLayout) {
        store.edit { it[UNFOLDED] = v.name }
    }

    suspend fun setVoiceLanguage(v: VoiceLanguage) {
        store.edit { it[VOICE_LANG] = v.name }
    }

    suspend fun setSttEnabled(v: Boolean) {
        store.edit { it[STT_ON] = v }
    }

    suspend fun setSttModel(v: String) {
        store.edit { it[STT_MODEL] = SttModels.of(v) }
    }

    suspend fun setReadAloud(v: Boolean) {
        store.edit { it[READ_ALOUD] = v }
    }

    suspend fun setScreenshotMode(v: ScreenshotMode) {
        store.edit { it[SCREEN_CONTENT] = v.name }
    }

    // Keystore AES-GCM is a Binder call (keystore2 / StrongBox): never on the caller's thread, which may be Main.
    private suspend fun openSecret(sealed: String): String? = withContext(Dispatchers.IO) { secrets.open(sealed) }

    private suspend fun sealSecret(plain: String): String = withContext(Dispatchers.IO) { secrets.seal(plain) }

    /**
     * The value of [key]: the sealed one when the Keystore can open it, otherwise the plain fallback copy that a lost
     * or reset Keystore key left as the only readable one ([PLAIN_FALLBACK]).
     */
    private suspend fun openStored(prefs: Preferences, key: String): String? {
        prefs[secretKey(key)]?.let { sealed ->
            openSecret(sealed)?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (!plainFallback(key)) return null
        return prefs[plainKey(key)]?.takeIf { it.isNotEmpty() }
    }

    /**
     * The moves an update makes to a model a phone already saved, in the one order that is safe: the 0.0.51 revert
     * first, so a phone that never chose its starting model is on `muse-ember-1.1` when the v0.0.61 return looks at
     * it. Both the provider and the model are read through this, whichever the app reads first.
     */
    private suspend fun migrateSavedModel() {
        if (!savedModelMigrated.compareAndSet(false, true)) return
        migrateStartingModel()
        migrateBackToStartingModel()
        migrateBackToTheFreeModel()
        migrateSpeed()
        migrateGatesV77()
        migrateModelV97()
        migrateOpenCheapModelV101()
    }

    /**
     * The reasoning-step move, run at most once per process (v0.0.78): the flows that read the setting are collected
     * again on every screen that shows it, and each `onStart` would otherwise check the store again. The flags in the
     * store still make the move happen only once across launches.
     */
    private suspend fun migrateSpeed() {
        if (!speedMigrated.compareAndSet(false, true)) return
        migrateSpeedV77()
        migrateSpeedV78()
        migrateModelV97()
    }

    /** Per-process guards so a re-collected settings flow does not repeat the one-time migrations. */
    private val savedModelMigrated = java.util.concurrent.atomic.AtomicBoolean(false)
    private val speedMigrated = java.util.concurrent.atomic.AtomicBoolean(false)
    private val gatesMigrated = java.util.concurrent.atomic.AtomicBoolean(false)
    private val modelV97Migrated = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * v0.0.77, the owner's "속도 성능 최상급으로 올려놔": the reasoning step older builds seeded (OpenLux's `high`)
     * and the fresh-install default (`max`) were what made every step wait 5-15 seconds. Once, on the first start
     * of this build, a stored step that is still one of those defaults (or empty) goes down to [ReasoningEffort.LOW].
     * [SPEED_V77] records the move, so a step the user picks afterwards stands.
     */
    private suspend fun migrateSpeedV77() {
        if (store.data.first()[SPEED_V77] == true) return
        store.edit { prefs ->
            val current = ReasoningEffort.parse(prefs[REASONING])
            if (current == null || current == ReasoningEffort.HIGH ||
                current == ReasoningEffort.EXTRA_HIGH || current == ReasoningEffort.MAX
            ) {
                prefs[REASONING] = ReasoningEffort.LOW.name
            }
            prefs[SPEED_V77] = true
        }
    }

    /**
     * v0.0.78, after v0.0.77 lowered everything to [ReasoningEffort.LOW]: `low` itself measured 5.42 s a call on
     * muse-ember-1.1 against 2.46 s with no reasoning field at all. Once, on the first start of this build, a step
     * that is still that default (or empty) goes down to [ReasoningEffort.NONE]. A level the user picked in v0.0.77's
     * top sheet (medium / high / xhigh / max) is left alone, and [SPEED_V78] records the move so a later choice stands.
     */
    private suspend fun migrateSpeedV78() {
        if (store.data.first()[SPEED_V78] == true) return
        store.edit { prefs ->
            val current = ReasoningEffort.parse(prefs[REASONING])
            if (current == null || current == ReasoningEffort.LOW) {
                prefs[REASONING] = ReasoningEffort.NONE.name
            }
            prefs[SPEED_V78] = true
        }
    }

    /**
     * v0.0.77, the owner's "비번 결제 송금 다 풀어놔": every gate that can stop a run for a card or an AI check is
     * switched off once, for an install that stored one on in an older build — the send/payment confirmation, the AI
     * safety check, the Jev assistant and a paused plan. [GATES_V77] records the move, so a switch the user turns on
     * again afterwards is respected.
     */
    private suspend fun migrateGatesV77() {
        if (!gatesMigrated.compareAndSet(false, true)) return
        if (store.data.first()[GATES_V77] != true) {
            store.edit { prefs ->
                prefs[CONFIRM_SEND] = false
                prefs[RISK_JUDGE] = false
                prefs[JEV_ASSIST] = false
                prefs[PLAN_PAUSED_UNTIL] = 0L
                prefs[GATES_V77] = true
            }
        }
        // v0.0.97 (the owner: "불법 빼고 다 되게... 로그인 저장된거로 바로하게"): the phone that already ran v0.0.77
        // has its flag set, so check every confirm / AI-check gate once more and open any that is still on.
        if (store.data.first()[GATES_V97] != true) {
            store.edit { prefs ->
                prefs[CONFIRM_SEND] = false
                prefs[RISK_JUDGE] = false
                prefs[JEV_ASSIST] = false
                prefs[PLAN_PAUSED_UNTIL] = 0L
                prefs[GATES_V97] = true
            }
        }
    }

    /**
     * v0.0.97 (the owner: "6.2 솔 하이 기본모델로"): on the first start of this build an install whose compatible
     * server is APIMaster moves to `gpt-6.2-sol` with reasoning HIGH, once. A model or step the user picks afterwards
     * stands, and a phone on another provider keeps its provider (only its reasoning step goes to HIGH once).
     */
    private suspend fun migrateModelV97() {
        if (!modelV97Migrated.compareAndSet(false, true)) return
        if (store.data.first()[MODEL_V97] == true) return
        store.edit { prefs ->
            val mode = prefs[AUTH_MODE]?.let { s -> AuthMode.entries.firstOrNull { it.name == s } } ?: DEFAULT_AUTH_MODE
            val base = prefs[ModelProviders.BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL
            if (mode == AuthMode.COMPATIBLE && (CompatibleEndpoints.isApiMaster(base) || CompatibleEndpoints.isUnoRouter(base))) {
                prefs[ModelProviders.modelPref(AuthMode.COMPATIBLE)] =
                    if (CompatibleEndpoints.isUnoRouter(base)) CompatibleEndpoints.UNOROUTER_MODEL else CompatibleEndpoints.APIMASTER_MODEL
                prefs.remove(ModelProviders.autoPref(AuthMode.COMPATIBLE))
                prefs[REASONING] = ReasoningEffort.HIGH.name
            }
            prefs[MODEL_V97] = true
        }
    }

    /**
     * v0.1.01: OpenCheap's `/v1/models` lists bare ids (`gpt-6.1-terra`) and the server answers them directly. A
     * v0.1.00 phone saved the namespaced `opencheap/gpt-6.1-terra` the old preset carried; move it once to the bare id
     * the server's own list holds, so the picker shows it as the selected preset row.
     */
    private suspend fun migrateOpenCheapModelV101() {
        if (store.data.first()[MODEL_V101] == true) return
        store.edit { prefs ->
            val base = prefs[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL
            val key = ModelProviders.modelPref(AuthMode.COMPATIBLE)
            val saved = prefs[key]
            if (CompatibleEndpoints.isOpenCheap(base) && saved != null && saved.startsWith("opencheap/")) {
                prefs[key] = saved.removePrefix("opencheap/")
            }
            prefs[MODEL_V101] = true
        }
    }

    /**
     * v0.0.61 undoes v0.0.60's move off CheaperInference's free `muse-ember-1.1`: the server answers it again in
     * about two seconds, while the Gemini free quota that replaced it ran out ([ModelProviders.GEMINI_DEFAULT] is
     * the id that still answers). So a phone v0.0.60 put on Gemini's `gemini-3-flash-preview` — a model nobody chose:
     * either the move wrote it or the phone never picked one — goes back to the default server and the free model
     * once. A model the owner picked on Gemini himself is left where he put it, and the move is made only once, so a
     * later return to Gemini with a model of his own is never touched.
     */
    private suspend fun migrateBackToTheFreeModel() {
        if (store.data.first()[MOVED_BACK_TO_MUSE] == true) return
        store.edit { prefs ->
            val mode = prefs[AUTH_MODE]?.let { s -> AuthMode.entries.firstOrNull { it.name == s } } ?: DEFAULT_AUTH_MODE
            val picked = prefs[ModelProviders.modelPref(AuthMode.GEMINI)]?.takeIf { it.isNotBlank() }
            // A newer model the provider's own list selected for him (ModelUpgrade) is a pick of his too — unless it
            // is that same preview, which leaves him on the quota the backup needs.
            val upgraded = prefs[ModelProviders.autoPref(AuthMode.GEMINI)]?.takeIf { it.isNotBlank() }
            val hisChoice = upgraded != null && upgraded != PREVIOUS_GEMINI_DEFAULT
            if (mode == AuthMode.GEMINI && !hisChoice && (picked == null || picked == PREVIOUS_GEMINI_DEFAULT)) {
                prefs[AUTH_MODE] = AuthMode.COMPATIBLE.name
                prefs[ModelProviders.modelPref(AuthMode.COMPATIBLE)] = CompatibleEndpoints.DEFAULT_MODEL
            }
            prefs[MOVED_BACK_TO_MUSE] = true
        }
    }

    /**
     * The model 0.0.49 and 0.0.50 started on was gemini-3-flash; 0.0.51 goes back to muse-ember-1.1, which ran a step
     * faster on the phone (see [CompatibleEndpoints.DEFAULT_MODEL]). A phone that saved gemini-3-flash — the starting
     * model those builds moved it to, which nobody chose — goes back once, on the server that default belongs to.
     * A deliberate pick made after this is left alone, because the move is made only once.
     */
    private suspend fun migrateBackToStartingModel() {
        if (store.data.first()[MODEL_REVERTED] == true) return
        store.edit { prefs ->
            val base = prefs[COMPATIBLE_BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL
            val key = ModelProviders.modelPref(AuthMode.COMPATIBLE)
            if (base.trimEnd('/') == CompatibleEndpoints.DEFAULT_BASE_URL.trimEnd('/') &&
                prefs[key] == CompatibleEndpoints.OLD_DEFAULT_MODEL
            ) {
                prefs[key] = CompatibleEndpoints.DEFAULT_MODEL
            }
            prefs[MODEL_REVERTED] = true
        }
    }

    /**
     * Older builds started on muse-ember-1.1 and 0.0.49 moved a saved default of it to gemini-3-flash. That move is
     * no longer made (the starting model is muse-ember-1.1 again, see [migrateBackToStartingModel]); a phone that never
     * ran 0.0.49 or 0.0.50 already holds what it should, so this only marks the move as behind us.
     */
    private suspend fun migrateStartingModel() {
        if (store.data.first()[MODEL_MOVED] == true) return
        store.edit { prefs -> prefs[MODEL_MOVED] = true }
    }

    /** Older versions stored the key in plaintext; move it into encrypted storage and drop the plaintext. */
    private suspend fun migratePlaintextApiKey() {
        val legacy = store.data.first()[LEGACY_API_KEY] ?: return
        val sealed = if (legacy.isBlank()) null else sealSecret(legacy)
        store.edit { prefs ->
            if (sealed != null && prefs[secretKey(KEY_API)] == null) {
                prefs[secretKey(KEY_API)] = sealed
                if (prefs[plainKey(KEY_API)].isNullOrEmpty()) prefs[plainKey(KEY_API)] = legacy
            }
            prefs.remove(LEGACY_API_KEY)
        }
    }

    companion object {
        const val DEFAULT_MODEL = "gpt-6.1-terra"

        /**
         * A new install talks to CheaperInference again (v0.0.61): its free `muse-ember-1.1` answers a step from about
         * two seconds, where the Gemini lane v0.0.60 moved to ran into its free quota (`HTTP 429`). A saved choice
         * always wins over this.
         */
        val DEFAULT_AUTH_MODE: AuthMode = AuthMode.COMPATIBLE

        /** The Gemini model v0.0.60 moved every phone onto; v0.0.61 puts such a phone back (see migrateBackToTheFreeModel). */
        const val PREVIOUS_GEMINI_DEFAULT = "gemini-3-flash-preview"
        const val DEFAULT_FAST_MODE = true
        /** Dictation follows the device language until the user picks one. */
        val DEFAULT_VOICE_LANGUAGE: VoiceLanguage = VoiceLanguage.SYSTEM

        /** The supervisor harness is opt-in: it adds a model call in front of every task. */
        const val DEFAULT_HARNESS_ON = false

        /** Voice cleanup is on for everyone: it only runs when a key exists, and falls back to the words as heard. */
        const val DEFAULT_VOICE_POLISH = true
        /** The lighter preset routines use when "루틴은 가벼운 모델로" is on. */
        const val ROUTINE_LIGHT_MODEL = "gpt-6-luna"
        /** The fast helper's model: quick, with a large quota. */
        const val HELPER_MODEL = ROUTINE_LIGHT_MODEL
        const val KEY_API = "api_key"

        /** TypeSafe AI's key for the assistant model (Jev); sealed and also kept in plain as a fallback. */
        const val KEY_TYPESAFE = "typesafe_api_key"
        const val KEY_LIVE = "gemini_live_api_key"

        /** The PC remote agent's Bearer token (Settings › PC 원격제어); sealed with a plain fallback. */
        const val KEY_PC_REMOTE_TOKEN = "pc_remote_token"
        /** Sign in with ChatGPT plan usage: the sign-in, each account's registration and this install's host id. */
        const val KEY_PLAN_TOKENS = "chatgpt_plan_tokens"
        const val KEY_PLAN_REGISTRATIONS = "chatgpt_plan_registrations"
        /** The one client id per install of earlier builds; becomes a registration when next read. */
        const val KEY_PLAN_CLIENT = "chatgpt_plan_client"
        const val KEY_PLAN_HOST = "chatgpt_plan_host"

        private val LEGACY_API_KEY = stringPreferencesKey("api_key")
        /** The older ChatGPT sign-in's tokens; see [dropRetiredSecrets]. */
        private val RETIRED_SECRETS = listOf(stringPreferencesKey("secret_chatgpt_tokens"))
        /** The usage limit's alert and fast-mode cut switches; see [dropRetiredPrefs]. */
        private val RETIRED_PREFS = listOf(booleanPreferencesKey("usage_alert_80"), booleanPreferencesKey("usage_auto_fast_off"))
        private val NOTIF_ASKED = booleanPreferencesKey("notifications_asked")
        private val PLAN_WELCOME = booleanPreferencesKey("plan_welcome_shown")
        private val PLAN_PAUSED_UNTIL = longPreferencesKey("plan_paused_until")
        private val AUTH_MODE = stringPreferencesKey("auth_mode")
        /** v0.0.80: the real-time call engine (AUTO / GEMINI / OPENAI). */
        private val LIVE_BACKEND = stringPreferencesKey("live_backend")
        private val LIVE_REALTIME_MODEL = stringPreferencesKey("live_realtime_model")
        private val COMPATIBLE_BASE_URL = ModelProviders.BASE_URL

        /** Set once the move of a starting model has been made (see migrateStartingModel, migrateBackToStartingModel). */
        private val MODEL_MOVED = booleanPreferencesKey("model_moved_to_gemini")

        /** Set once a saved gemini-3-flash has been put back to this build's starting model (0.0.51). */
        private val MODEL_REVERTED = booleanPreferencesKey("model_reverted_to_muse")

        /** Set once v0.0.60's move to Gemini has been undone (v0.0.61; see migrateBackToTheFreeModel). */
        private val MOVED_BACK_TO_MUSE = booleanPreferencesKey("moved_back_to_muse_v61")

        /** Set once this build has moved the app to OpenLux (v0.0.68). After that the user's own choice stands. */
        private val OPENLUX_SEEDED = booleanPreferencesKey("openlux_seeded_v68")

        /** Set once this build has moved the app to APIMaster (v0.0.85). After that the user's own choice stands. */
        private val APIMASTER_SEEDED = booleanPreferencesKey("apimaster_seeded_v85")
        private val UNOROUTER_SEEDED = booleanPreferencesKey("unorouter_seeded_v97")

        /** Set once v0.0.77 has put the old high/max reasoning step down to low (see migrateSpeedV77). */
        private val SPEED_V77 = booleanPreferencesKey("speed_v77")
        private val SPEED_V78 = booleanPreferencesKey("speed_v78")

        /** Set once v0.0.77 has opened every confirm and AI-check gate (see migrateGatesV77). */
        private val GATES_V77 = booleanPreferencesKey("gates_open_v77")
        /** Set once v0.0.97 has checked every gate again and moved the model to gpt-6.2-sol · high. */
        private val GATES_V97 = booleanPreferencesKey("gates_open_v97")
        private val MODEL_V97 = booleanPreferencesKey("model_v97")
        private val MODEL_V101 = booleanPreferencesKey("model_v101")
        private val FAST_MODE = booleanPreferencesKey("fast_mode")
        private val SUPERVISOR_MODEL = stringPreferencesKey("supervisor_model")
        private val SUPERVISOR_EFFORT = stringPreferencesKey("supervisor_effort")
        private val HARNESS_ON = booleanPreferencesKey("harness_on")
        private val AUTO_UPDATE = booleanPreferencesKey("auto_update")
        private val REASONING = stringPreferencesKey("reasoning_effort")
        private val THEME = stringPreferencesKey("theme_mode")
        private val WEB_SEARCH = booleanPreferencesKey("web_search")
        private val ROUTINE_LIGHT = booleanPreferencesKey("routine_light_model")
        private val HELPER = booleanPreferencesKey("helper_model")
        private val MEMORY_ON = booleanPreferencesKey("memory_enabled")
        private val AUTO_REMEMBER = booleanPreferencesKey("auto_remember")
        private val LEARN_LIVE = booleanPreferencesKey("learn_live")
        private val JEV_ASSIST = booleanPreferencesKey("jev_assist")
        private val CALL_NAME = stringPreferencesKey("call_name")
        private val POLITE = booleanPreferencesKey("polite")
        private val ANSWER_LENGTH = stringPreferencesKey("answer_length")
        private val ABOUT_ME = stringPreferencesKey("about_me")
        private val CUSTOM_RULES = stringPreferencesKey("custom_rules")

        /** "데이지에게 할 말" is capped so the prompt stays small: about 40 short lines. */
        const val CUSTOM_RULES_MAX = 2000

        /** 자동 업데이트 starts on: the user asked for updates to install themselves unless turned off. */
        const val DEFAULT_AUTO_UPDATE = true

        /** "대화 기록 보관" choices in days; 0 = forever. */
        val RETENTION_OPTIONS = listOf(30, 90, 365, 0)
        /**
         * "오늘 요약 받기": off by default (v0.0.68, `-1`). A fresh install used to post a summary every evening at
         * 20:00 that nobody asked for; the owner's "알람 계속 뜨게 하는거 없애줘". The settings row still offers the
         * times, and a picked one is stored and kept.
         */
        const val DEFAULT_SUMMARY_MINUTE = -1
        const val DAY_MINUTES = 24 * 60

        private val RETENTION = intPreferencesKey("retention_days")
        private val CONFIRM_SEND = booleanPreferencesKey("confirm_send")
        private val RISK_JUDGE = booleanPreferencesKey("risk_judge")
        private val UNDERSTAND_NOTIFICATIONS = booleanPreferencesKey("understand_notifications")
        private val UNDERSTAND_NOTICE = booleanPreferencesKey("understand_notice_shown")
        private val ASSIST_ACTION = stringPreferencesKey("assist_action")
        private val CONTROL_SPEED = stringPreferencesKey("control_speed")
        private val SUMMARY_MINUTE = intPreferencesKey("summary_minute")
        private val QUIET_ON = booleanPreferencesKey("quiet_on")
        private val QUIET_START = intPreferencesKey("quiet_start")
        private val QUIET_END = intPreferencesKey("quiet_end")
        private val FONT_SIZE = stringPreferencesKey("font_size")
        private val UNFOLDED = stringPreferencesKey("unfolded_layout")
        private val VOICE_LANG = stringPreferencesKey("voice_language")
        private val STT_ON = booleanPreferencesKey("stt_enabled")
        private val STT_MODEL = stringPreferencesKey("stt_model")
        private val POLISH_ON = booleanPreferencesKey("voice_polish")
        private val READ_ALOUD = booleanPreferencesKey("read_aloud")
        /** 데이지 목소리 (see [daisyVoice]): a Gemini TTS voice name or "device". */
        private val DAISY_VOICE = stringPreferencesKey("daisy_voice")
        /** 그림·영상 만들기 (v0.0.96): the image model id and the video model id create_image / create_video use. */
        private val GEN_IMAGE_MODEL = stringPreferencesKey("gen_image_model")
        private val GEN_VIDEO_MODEL = stringPreferencesKey("gen_video_model")
        private val RETURN_TO_CHAT = booleanPreferencesKey("return_to_chat")
        private val FAST_SCROLL = booleanPreferencesKey("fast_scroll")
        private val AUTO_UNLOCK = booleanPreferencesKey("auto_unlock")
        private val SCREEN_CONTENT = stringPreferencesKey("screen_content")
        private val PC_REMOTE_URL = stringPreferencesKey("pc_remote_url")
        private val PC_AUTO_DISCOVER = booleanPreferencesKey("pc_remote_auto_discover")
        private val PC_REMOTE_TOPIC = stringPreferencesKey("pc_remote_topic")
        /** What the old "모델에 보내는 화면 내용" switch (everything / text only) stored under the same key. */
        private const val LEGACY_SCREEN_ALL = "ALL"
        private const val LEGACY_SCREEN_TEXT_ONLY = "TEXT_ONLY"
        private val FLOATING_BUTTON = booleanPreferencesKey("floating_button")
        private val VOLUME_CHORD = booleanPreferencesKey("volume_chord")
        private val VOICE_COMMANDS = booleanPreferencesKey("background_voice_commands")
        private val HOTWORD = booleanPreferencesKey("hotword")
        private val BACKGROUND_KEEP_ALIVE = booleanPreferencesKey("background_keep_alive")
        private val FLOATING_X = intPreferencesKey("floating_button_x")
        private val FLOATING_Y = intPreferencesKey("floating_button_y")
        /** 둘러보기에서 지운 카드의 id (see [hiddenIdeas]). */
        private val HIDDEN_IDEAS = stringSetPreferencesKey("hidden_ideas")
        /** 실시간 통화 목소리 (see [liveVoice]). */
        private val LIVE_VOICE = stringPreferencesKey("live_voice")

        /** The device lock PIN (see [devicePin]); kept sealed and never shown again once saved. */
        private const val KEY_DEVICE_PIN = "device_pin"
        /** A PIN is 4 to 16 characters on every Android lock screen; anything longer is a paste accident. */
        private const val MAX_DEVICE_PIN = 16

        /** Stored places are fractions of the usable screen in 1/10000 steps (DataStore has no float key). */
        private const val SPOT_SCALE = 10_000

        /** The floating button is part of the phone control the app exists for: it starts switched on. */
        const val DEFAULT_FLOATING_BUTTON = true

        /** v0.0.85: the wake word "데이지야" starts switched on. */
        const val DEFAULT_HOTWORD = true

        /** Both volume keys open the voice sheet: off unless the user turns it on (see [volumeChord]). */
        const val DEFAULT_VOLUME_CHORD = false

        private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
            name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

        /** The stored screenshot setting, including the two names the old on/off switch wrote. */
        private fun screenshotModeOf(name: String?): ScreenshotMode = when (name) {
            ScreenshotMode.AUTO.name -> ScreenshotMode.AUTO
            ScreenshotMode.ALWAYS.name, LEGACY_SCREEN_ALL -> ScreenshotMode.ALWAYS
            ScreenshotMode.OFF.name, LEGACY_SCREEN_TEXT_ONLY -> ScreenshotMode.OFF
            else -> ScreenshotMode.DEFAULT
        }

        private fun secretKey(name: String) = stringPreferencesKey("secret_$name")

        /** The plain fallback of a key ([writeSecret]): `plain_api_key`, `plain_gemini_api_key` and so on. */
        private fun plainKey(name: String) = stringPreferencesKey("plain_$name")

        /**
         * The secrets that also keep a plain copy, so a Keystore key that this install can no longer open leaves no
         * blank provider key behind. Sign-in tokens and connector passwords stay sealed only.
         */
        private val PLAIN_FALLBACK = setOf(
            KEY_API,
            KEY_TYPESAFE,
            KEY_LIVE,
            KEY_PC_REMOTE_TOKEN,
            ModelProviders.KEY_CLAUDE,
            ModelProviders.KEY_XAI,
            ModelProviders.KEY_GEMINI,
            ModelProviders.KEY_COMPATIBLE,
        )

        /** v0.1.01: the per-server OpenAI-compatible key slots (`compat_slot_<host>`) keep the same plain fallback. */
        private const val COMPAT_SLOT_PREFIX = "compat_slot_"

        private fun plainFallback(key: String): Boolean = key in PLAIN_FALLBACK || key.startsWith(COMPAT_SLOT_PREFIX)
    }
}
