package com.phoneuse.app

import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Venice preset (2026-12-27): `https://api.venice.ai/api/v1` is a server the user can pick in Settings, its starting
 * model is `deepseek-v4-1-flash-1214-unrestricted` (vision + tool calls) with three open-weight alternatives, and
 * adding it leaves the default (UnoRouter · gpt-6.2-sol · high) and every user's own arrangement untouched.
 */
class VenicePresetTest {
    private val venice = CompatibleEndpoints.VENICE_BASE_URL

    @Test fun veniceIsAPresetWithItsOwnModelChips() {
        assertEquals("https://api.venice.ai/api/v1/", venice)
        assertEquals("deepseek-v4-1-flash-1214-unrestricted", CompatibleEndpoints.VENICE_MODEL)
        assertEquals(
            listOf(
                "deepseek-v4-1-flash-1214-unrestricted",
                "obliteratus-kimi-k3-1-pro",
                "glm-5-3-flash-uncensored",
                "abliteration-abliterated-model-large-v2",
            ),
            CompatibleEndpoints.VENICE_MODELS,
        )
        // Settings' preset picker offers it and saving the preset parses back to itself.
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "Venice" && it.baseUrl == venice })
        assertEquals(CompatibleEndpoints.Parsed.Ok(venice), CompatibleEndpoints.parse("https://api.venice.ai/api/v1"))
        // Its model ids are the chips offered for that host, before the server's own list.
        assertEquals(CompatibleEndpoints.VENICE_MODELS, CompatibleEndpoints.modelPresets(venice))
        assertEquals(CompatibleEndpoints.VENICE_MODELS, ModelProviders.presets(AuthMode.COMPATIBLE, venice))
        // The host is recognised with or without the trailing slash, and only on its own host.
        assertTrue(CompatibleEndpoints.isVenice("https://api.venice.ai/api/v1"))
        assertTrue(CompatibleEndpoints.isVenice(venice))
        assertFalse(CompatibleEndpoints.isVenice("https://api.venice.ai/api/v1/chat/completions"))
        assertFalse(CompatibleEndpoints.isVenice(CompatibleEndpoints.UNOROUTER_BASE_URL))
        // Venice has no transcription model, so dictation uses the phone's own recognizer.
        assertTrue(CompatibleEndpoints.hasNoTranscription(venice))
    }

    @Test fun choosingVeniceStartsOnItsOwnDefaultModelAndKeepsTheUsersPick() {
        val prefs = mutablePreferencesOf(ModelProviders.BASE_URL to venice)
        assertEquals("deepseek-v4-1-flash-1214-unrestricted", ModelProviders.chosenModel(prefs, AuthMode.COMPATIBLE))
        // No separate light helper: routines and side calls use the chosen model.
        assertNull(ModelProviders.lightModel(prefs, AuthMode.COMPATIBLE))
        // A model the user picked afterwards stands.
        prefs[ModelProviders.modelPref(AuthMode.COMPATIBLE)] = "glm-5-3-flash-uncensored"
        assertEquals("glm-5-3-flash-uncensored", ModelProviders.chosenModel(prefs, AuthMode.COMPATIBLE))
        // The request goes to Venice's own OpenAI-style chat/completions endpoint.
        assertEquals(venice + "chat/completions", ModelProviders.compatibleEndpoint(venice).baseUrl + "chat/completions")
        // No effort remapping: only UnoRouter has its own reasoning_effort levels.
        assertEquals("high", com.phoneuse.model.ChatCompletionsClient.effortForServer(venice, "high"))
    }

    @Test fun veniceRequestsTurnOffItsDefaultSystemPromptAndLeaveRoomForReasoning() {
        fun bodyFor(baseUrl: String, model: String): kotlinx.serialization.json.JsonObject {
            val client = com.phoneuse.model.ChatCompletionsClient(
                com.phoneuse.model.ChatCompletionsClient.Endpoint(baseUrl, "check the key"),
                "test-key",
                com.phoneuse.model.ModelOptions(model, fast = false, effort = "high"),
                okhttp3.OkHttpClient(),
            )
            val raw = client.body("be helpful", listOf(com.phoneuse.model.InputItem.UserText("hello")), emptyList(), "high")
            return kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject
        }

        val veniceBody = bodyFor(venice, CompatibleEndpoints.VENICE_MODEL)
        assertEquals("deepseek-v4-1-flash-1214-unrestricted", veniceBody["model"]!!.jsonPrimitive.content)
        // Venice 기본 시스템 프롬프트(약 1,500토큰) 끄기
        val params = veniceBody["venice_parameters"]!!.jsonObject
        assertEquals("false", params["include_venice_system_prompt"]!!.jsonPrimitive.content)
        // 추론 토큰을 포함해도 넉넉한 max_tokens
        assertEquals("16384", veniceBody["max_tokens"]!!.jsonPrimitive.content)
        assertEquals("high", veniceBody["reasoning_effort"]!!.jsonPrimitive.content)
        // 2순위 추천 모델도 같은 요청 옵션
        val obliteratus = bodyFor(venice, "obliteratus-kimi-k3-1-pro")
        assertEquals("obliteratus-kimi-k3-1-pro", obliteratus["model"]!!.jsonPrimitive.content)
        assertEquals("false", obliteratus["venice_parameters"]!!.jsonObject["include_venice_system_prompt"]!!.jsonPrimitive.content)

        // 다른 서버(UnoRouter)에는 venice_parameters·max_tokens를 붙이지 않는다
        val uno = bodyFor(CompatibleEndpoints.UNOROUTER_BASE_URL, CompatibleEndpoints.UNOROUTER_MODEL)
        assertNull(uno["venice_parameters"])
        assertNull(uno["max_tokens"])
    }

    @Test fun theDefaultAndTheV097MoveAreUntouched() {
        // The starting server, model and effort stay UnoRouter · gpt-6.2-sol · high.
        assertEquals("https://api.unorouter.com/v1/", CompatibleEndpoints.DEFAULT_BASE_URL)
        assertEquals("gpt-6.2-sol", CompatibleEndpoints.DEFAULT_MODEL)
        assertEquals("high", CompatibleEndpoints.UNOROUTER_EFFORT)
        val fresh = mutablePreferencesOf()
        assertEquals("gpt-6.2-sol", ModelProviders.chosenModel(fresh, AuthMode.COMPATIBLE))
        assertFalse(CompatibleEndpoints.isVenice(CompatibleEndpoints.DEFAULT_BASE_URL))

        // A phone already sitting on Venice is the user's own choice: the v0.0.97 UnoRouter seed leaves it alone,
        // even on a personal build that carries a UnoRouter key.
        assertNull(
            UnoRouterSeed.plan(
                seeded = false,
                baseUrl = venice,
                storedKey = "venice-user-key",
                buildKeys = setOf("uno-build-key", "venice-user-key"),
                unorouterKey = "uno-build-key",
            ),
        )
        // Nothing seeds Venice automatically: a public build carries no key and nothing moves to it.
        assertNull(
            UnoRouterSeed.plan(
                seeded = false,
                baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
                storedKey = "",
                buildKeys = emptySet(),
                unorouterKey = "",
            ),
        )
    }
}
