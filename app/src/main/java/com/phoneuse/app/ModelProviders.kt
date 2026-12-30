package com.phoneuse.app

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.phoneuse.i18n.tr
import com.phoneuse.model.ChatCompletionsClient
import com.phoneuse.model.ClaudeClient

/** What each [AuthMode] (the model provider) brings: where its key and chosen model are kept, its model ids. */
object ModelProviders {
    const val KEY_CLAUDE = "claude_api_key"
    const val KEY_XAI = "xai_api_key"
    const val KEY_GEMINI = "gemini_api_key"
    const val KEY_COMPATIBLE = "compatible_api_key"

    /** Fallbacks until the user picks from the provider's own list. */
    const val GROK_DEFAULT = "grok-4"
    /**
     * Gemini's model and the failsafe's model (see [com.phoneuse.app.HybridModel]). v0.0.61: `gemini-3-flash-preview`
     * (v0.0.60's default) came back `HTTP 429` on the free quota, where `gemini-3.5-flash-lite` answered the owner's
     * key in 0.53 s; the backup asks for this one, because a backup on a spent quota is no backup.
     */
    const val GEMINI_DEFAULT = "gemini-3.5-flash-lite"

    const val XAI_BASE_URL = "https://api.x.ai/v1/"
    const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai/"

    /** The grounding model the built-in search asks for (see [com.phoneuse.model.FastSearch]). */
    const val SEARCH_MODEL = "gemini-2.5-flash"
    private const val ASTRA = "gpt-6-astra"

    /** The Chat Completions backend of Grok and Gemini; null for the others. */
    fun endpoint(mode: AuthMode): ChatCompletionsClient.Endpoint? = when (mode) {
        AuthMode.GROK -> ChatCompletionsClient.Endpoint(XAI_BASE_URL, tr("Check your xAI API key", "xAI API 키를 확인해 주세요"))
        AuthMode.GEMINI -> ChatCompletionsClient.Endpoint(GEMINI_BASE_URL, tr("Check your Gemini API key", "Gemini API 키를 확인해 주세요"))
        else -> null
    }

    /** The Chat Completions backend of [AuthMode.COMPATIBLE] at the base URL the user saved. */
    fun compatibleEndpoint(baseUrl: String): ChatCompletionsClient.Endpoint =
        ChatCompletionsClient.Endpoint(baseUrl, tr("Check the API key for this server", "이 서버의 API 키를 확인해 주세요"))

    /** The encrypted secret that holds this provider's API key; null for the ChatGPT sign-in. */
    fun secretName(mode: AuthMode): String? = when (mode) {
        AuthMode.CHATGPT -> null
        AuthMode.API_KEY -> SettingsStore.KEY_API
        AuthMode.CLAUDE -> KEY_CLAUDE
        AuthMode.GROK -> KEY_XAI
        AuthMode.GEMINI -> KEY_GEMINI
        AuthMode.COMPATIBLE -> KEY_COMPATIBLE
    }

    /** Both OpenAI modes share one chosen model; each other provider keeps its own. */
    fun modelPref(mode: AuthMode): Preferences.Key<String> = when (mode) {
        AuthMode.CHATGPT, AuthMode.API_KEY -> MODEL_OPENAI
        AuthMode.CLAUDE -> MODEL_CLAUDE
        AuthMode.GROK -> MODEL_GROK
        AuthMode.GEMINI -> MODEL_GEMINI
        AuthMode.COMPATIBLE -> MODEL_COMPATIBLE
    }

    fun defaultModel(mode: AuthMode): String = when (mode) {
        AuthMode.CHATGPT, AuthMode.API_KEY -> SettingsStore.DEFAULT_MODEL
        AuthMode.CLAUDE -> ClaudeClient.DEFAULT_MODEL
        AuthMode.GROK -> GROK_DEFAULT
        AuthMode.GEMINI -> GEMINI_DEFAULT
        // No id fits every server: the one model a server lists, or the one the user picks (see [upgrades]).
        AuthMode.COMPATIBLE -> ""
    }

    /** [defaultModel], or the newer one of its family the provider's own list showed last (see [ModelUpgrade]). */
    fun defaultModel(prefs: Preferences, mode: AuthMode): String {
        prefs[autoPref(mode)]?.takeIf { it.isNotBlank() }?.let { return it }
        if (mode == AuthMode.COMPATIBLE) {
            // The default server's own model; another server keeps its list (blank = pick from what it lists).
            val base = (prefs[BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL).lowercase()
            // UnoRouter (v0.0.97): its starting model is gpt-6.2-sol; the legacy servers keep their own so a phone on them still reads one.
            if (CompatibleEndpoints.isUnoRouter(base)) return CompatibleEndpoints.UNOROUTER_MODEL
            if (CompatibleEndpoints.isOpenCheap(base)) return CompatibleEndpoints.OPENCHEAP_MODEL
            if (CompatibleEndpoints.isApiMaster(base) || CompatibleEndpoints.isKuaiApi(base)) return CompatibleEndpoints.APIMASTER_MODEL
            // OpenLux has its own starting model (v0.0.68): the terra that thinks, sees and calls tools.
            if (CompatibleEndpoints.isOpenLux(base)) return CompatibleEndpoints.OPENLUX_MODEL
            // Venice (2026-12-27 preset): deepseek-v4-1-flash-1214-unrestricted — sees images and calls tools.
            if (CompatibleEndpoints.isVenice(base)) return CompatibleEndpoints.VENICE_MODEL
            return if (CompatibleEndpoints.DEFAULT_BASE_URL.trimEnd('/').lowercase() == base.trimEnd('/')) {
                CompatibleEndpoints.DEFAULT_MODEL
            } else {
                ""
            }
        }
        return defaultModel(mode)
    }

    /** The quick model for the helper, routines and side calls; null = the chosen model (no reliable light id). */
    fun lightModel(mode: AuthMode): String? = when (mode) {
        AuthMode.CHATGPT, AuthMode.API_KEY -> SettingsStore.ROUTINE_LIGHT_MODEL
        AuthMode.CLAUDE -> ClaudeClient.LIGHT_MODEL
        AuthMode.GROK, AuthMode.GEMINI, AuthMode.COMPATIBLE -> null
    }

    /** [lightModel], or the newer one of its family the provider's own list showed last. */
    fun lightModel(prefs: Preferences, mode: AuthMode): String? {
        // v0.0.85: APIMaster's cheap helper — gpt-6-luna — for the helper, routines and side calls.
        // v0.0.97: UnoRouter runs the same pair (gpt-6.2-sol / gpt-6-luna).
        if (mode == AuthMode.COMPATIBLE) {
            val base = (prefs[BASE_URL] ?: CompatibleEndpoints.DEFAULT_BASE_URL).lowercase()
            if (CompatibleEndpoints.isUnoRouter(base)) {
                return prefs[autoLightPref(mode)]?.takeIf { id -> id.isNotBlank() } ?: CompatibleEndpoints.UNOROUTER_LIGHT_MODEL
            }
            // KuaiAPI Mix returns model_not_found for Luna. Let it use the selected model.
            if (CompatibleEndpoints.isApiMaster(base)) {
                return prefs[autoLightPref(mode)]?.takeIf { id -> id.isNotBlank() } ?: CompatibleEndpoints.APIMASTER_LIGHT_MODEL
            }
        }
        return lightModel(mode)?.let { prefs[autoLightPref(mode)]?.takeIf { id -> id.isNotBlank() } ?: it }
    }

    /** Preferred automatic and light models, selected from [mode]'s own catalog. */
    fun upgrades(mode: AuthMode, listed: List<String>): Pair<String?, String?> {
        // A server listing a single model (a local Ollama or LM Studio with one loaded) needs no picking.
        if (mode == AuthMode.COMPATIBLE) return listed.singleOrNull() to null
        val astra = when (mode) {
            AuthMode.CHATGPT, AuthMode.API_KEY -> ModelUpgrade.newest(ASTRA, listed) ?: ASTRA.takeIf { it in listed }
            else -> null
        }
        val preferred = astra ?: ModelUpgrade.newest(defaultModel(mode), listed)
        return preferred to lightModel(mode)?.let { ModelUpgrade.newest(it, listed) }
    }

    /**
     * Ids offered before (and beside) the provider's own list. For an OpenAI-compatible server, [baseUrl] decides:
     * a known host (CheaperInference) offers its two models as chips, anything else offers none.
     */
    fun presets(mode: AuthMode, baseUrl: String = ""): List<String> = when (mode) {
        AuthMode.CHATGPT, AuthMode.API_KEY -> MODEL_PRESETS
        AuthMode.CLAUDE -> ClaudeClient.MODELS
        AuthMode.COMPATIBLE -> CompatibleEndpoints.modelPresets(baseUrl)
        AuthMode.GROK, AuthMode.GEMINI -> emptyList()
    }

    /** Fast mode is OpenAI's priority tier: the ChatGPT plan and an API key can ask for it, other providers have none. */
    fun supportsFast(mode: AuthMode): Boolean = mode == AuthMode.CHATGPT || mode == AuthMode.API_KEY

    /**
     * The highest reasoning level this provider's API takes, so a request never carries a level it would reject:
     * Claude has all five (low, medium, high, xhigh, max), and the OpenAI plan and API key publish `high` as their
     * ceiling. A compatible server (Cheaper Inference) keeps all five: the settings offer them, and a client that is
     * refused a level lowers it by itself (see EffortPolicy.atMost). Null = no ceiling.
     */
    fun effortCap(mode: AuthMode): String? = when (mode) {
        AuthMode.CHATGPT, AuthMode.API_KEY -> "high"
        AuthMode.CLAUDE, AuthMode.GROK, AuthMode.GEMINI, AuthMode.COMPATIBLE -> null
    }

    /** Hosted web search is OpenAI's and Claude's. */
    fun supportsWebSearch(mode: AuthMode): Boolean = mode == AuthMode.CHATGPT || mode == AuthMode.API_KEY || mode == AuthMode.CLAUDE

    /**
     * The built-in `web_search` tool, offered to every provider: it does not depend on the chosen model. A provider
     * that hosts search ([supportsWebSearch]) also gets it inside the model's own turn; a `muse-ember-1.1` run (the
     * compatible server) reaches it through [com.phoneuse.model.FastSearch], which uses the Gemini key the app already
     * keeps for the live call ([searchKey]) and falls back to a plain web page that needs no key.
     */
    fun supportsBuiltInSearch(): Boolean = true

    /**
     * The key a keyless-model search runs on: the Gemini live key this build already holds. A blank key sends nothing
     * to Google and leaves the keyless route (DuckDuckGo) as the only one.
     */
    /**
     * The key a keyless-model search runs on: the first of the Gemini live keys this build already holds, cleaned (a
     * field of several keys for rotation must not be sent whole — see [KeyText]). A blank key sends nothing to Google
     * and leaves the keyless route (DuckDuckGo) as the only one.
     */
    fun searchKey(liveGeminiKey: String): String = KeyText.first(liveGeminiKey)

    fun chosenModel(prefs: Preferences, mode: AuthMode): String =
        prefs[modelPref(mode)]?.takeIf { it.isNotBlank() } ?: defaultModel(prefs, mode)

    fun routineModel(prefs: Preferences, mode: AuthMode, light: Boolean): String =
        if (light) lightModel(prefs, mode) ?: chosenModel(prefs, mode) else chosenModel(prefs, mode)

    /** What the key field shows while empty: the start every key of that provider has. */
    fun keyHint(mode: AuthMode): String = when (mode) {
        AuthMode.CLAUDE -> "sk-ant-…"
        AuthMode.GROK -> "xai-…"
        AuthMode.GEMINI -> "AIza… 또는 AQ.…"
        else -> "sk-…"
    }

    fun label(mode: AuthMode): String = when (mode) {
        AuthMode.CHATGPT -> tr("ChatGPT subscription", "ChatGPT 구독")
        AuthMode.API_KEY -> tr("OpenAI API key", "OpenAI API 키")
        AuthMode.CLAUDE -> "Claude"
        AuthMode.GROK -> "Grok"
        AuthMode.GEMINI -> "Gemini"
        AuthMode.COMPATIBLE -> tr("OpenAI-compatible", "OpenAI 호환")
    }

    /**
     * The model ids [mode]'s own models endpoint lists for [apiKey], chat models only; empty for OpenAI (its
     * presets are the list). [baseUrl] is [AuthMode.COMPATIBLE]'s server. Throws [com.phoneuse.model.ModelException]
     * on a bad key or a network error.
     */
    suspend fun listModels(mode: AuthMode, apiKey: String, http: okhttp3.OkHttpClient, baseUrl: String = ""): List<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when (mode) {
                AuthMode.CLAUDE -> ClaudeClient.listModels(ClaudeClient.sdkClient(apiKey))
                AuthMode.GROK, AuthMode.GEMINI -> ChatCompletionsClient.listModels(endpoint(mode)!!, apiKey, http).filter(::chatCapable)
                AuthMode.COMPATIBLE -> {
                    val listed = ChatCompletionsClient.listModels(compatibleEndpoint(baseUrl), apiKey, http)
                    // v0.1.01, the owner's "오픈 칩에서 연결가능한 모델 다 연결해줘": OpenCheap's own `/v1/models` list
                    // (753 ids on 2026-12-30) is the whole catalog the key can reach, so every id it returns is
                    // offered and searchable. Other servers keep the chat-only filter.
                    if (CompatibleEndpoints.isOpenCheap(baseUrl)) listed else listed.filter(::chatCapable)
                }
                // [apiKey] is the plan sign-in's access token: the account's own catalog, in the server's order.
                AuthMode.CHATGPT -> com.phoneuse.auth.PlanModels.list(http, apiKey)
                AuthMode.API_KEY -> com.phoneuse.auth.PlanModels.list(http, apiKey).filter(::openAiChatModel).sorted()
            }
        }

    /** Model ids a provider's list holds that cannot drive the agent (embeddings, image and speech models). */
    fun chatCapable(id: String): Boolean {
        val lower = id.lowercase()
        return NOT_CHAT.none { it in lower }
    }

    /** An OpenAI API model that can drive the agent: the gpt, chatgpt and o families, without speech or search ones. */
    fun openAiChatModel(id: String): Boolean {
        val lower = id.lowercase()
        val family = lower.startsWith("gpt-") || lower.startsWith("chatgpt-") || OPENAI_O.containsMatchIn(lower)
        return family && chatCapable(lower) && OPENAI_NOT_CHAT.none { it in lower }
    }

    private val OPENAI_O = Regex("""^o\d""")
    private val OPENAI_NOT_CHAT = listOf("transcribe", "search", "realtime", "moderation", "instruct")

    private val NOT_CHAT = listOf("embedding", "imagen", "imagine", "-image", "veo", "tts", "aqa", "audio", "live", "lyria", "robotics")

    /** [AuthMode.COMPATIBLE]'s saved server (SettingsStore keeps it here so the default model can follow it). */
    val BASE_URL = stringPreferencesKey("compatible_base_url")

    private val MODEL_OPENAI = stringPreferencesKey("model")
    private val MODEL_CLAUDE = stringPreferencesKey("model_claude")
    private val MODEL_GROK = stringPreferencesKey("model_grok")
    private val MODEL_GEMINI = stringPreferencesKey("model_gemini")
    private val MODEL_COMPATIBLE = stringPreferencesKey("model_compatible")

    /** Where the newer default and light model found in [mode]'s own list are kept. */
    fun autoPref(mode: AuthMode): Preferences.Key<String> = stringPreferencesKey("auto_model_" + mode.name.lowercase())
    fun autoLightPref(mode: AuthMode): Preferences.Key<String> = stringPreferencesKey("auto_light_model_" + mode.name.lowercase())
}
