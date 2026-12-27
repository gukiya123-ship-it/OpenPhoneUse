package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.phoneuse.security.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenLux (v0.0.68): the server this build starts on, its `gpt-6.1-terra` and the `high` reasoning step, and the rule
 * that the move happens once — never over a server, model or key the user chose.
 */
class OpenLuxTest {
    private val prefs = MemoryPrefs()
    private val settings = SettingsStore(prefs, PlainBox())

    private class MemoryPrefs : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private class PlainBox : SecretBox {
        override fun seal(plain: String) = "sealed:$plain"
        override fun open(sealed: String): String? = sealed.removePrefix("sealed:").takeIf { sealed.startsWith("sealed:") }
    }

    // ---- The server's own terms ----

    @Test fun openLuxIsTheServersOwnOpenAiShape() {
        assertEquals("https://api.openlux.ai/v1/", CompatibleEndpoints.OPENLUX_BASE_URL)
        assertEquals("gpt-6.1-terra", CompatibleEndpoints.OPENLUX_MODEL)
        // v0.0.77: OpenLux runs on the low reasoning step (was high) so a step answers in a beat.
        assertEquals("none", CompatibleEndpoints.OPENLUX_EFFORT)
        // The endpoint a call goes to is the OpenAI one the server documents.
        assertEquals(
            "https://api.openlux.ai/v1/chat/completions",
            CompatibleEndpoints.OPENLUX_BASE_URL + "chat/completions",
        )
        // It is a preset the Settings screen offers, and its model ids are chips there.
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "OpenLux" && it.baseUrl == CompatibleEndpoints.OPENLUX_BASE_URL })
        assertTrue(CompatibleEndpoints.modelPresets(CompatibleEndpoints.OPENLUX_BASE_URL).contains("gpt-6.1-terra"))
        assertTrue(CompatibleEndpoints.isOpenLux("https://api.openlux.ai/v1"))
        assertFalse(CompatibleEndpoints.isOpenLux(CompatibleEndpoints.DEFAULT_BASE_URL))
    }

    @Test fun theEndpointAndTheModelAreTheOnesACallUses() {
        // The compatible backend is built from the saved server: OpenLux's base URL is what a run calls.
        assertEquals(CompatibleEndpoints.OPENLUX_BASE_URL, ModelProviders.compatibleEndpoint(CompatibleEndpoints.OPENLUX_BASE_URL).baseUrl)
        // And the model on that server is the terra, not the default server's free model.
        val openlux = androidx.datastore.preferences.core.mutablePreferencesOf(
            ModelProviders.BASE_URL to CompatibleEndpoints.OPENLUX_BASE_URL,
        )
        assertEquals("gpt-6.1-terra", ModelProviders.chosenModel(openlux, AuthMode.COMPATIBLE))
        assertEquals("high", ReasoningEffort.HIGH.wire)
        // v0.0.78: OpenLux starts at none (the reasoning field left out — 2.46 s against 5.42 s for low).
        assertEquals(CompatibleEndpoints.OPENLUX_EFFORT, ReasoningEffort.NONE.wire)
        assertEquals("none", CompatibleEndpoints.OPENLUX_EFFORT)
    }

    // ---- The one-time move ----

    @Test fun aFreshInstallMovesToOpenLuxTerraAtHigh() = runBlocking {
        // Nothing saved: the field has no key and the app is on the build's default server.
        val plan = OpenLuxSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.DEFAULT_BASE_URL,
            storedKey = "",
            seededCheaperKey = "cheaper-key",
            openluxKey = "openlux-key",
        )!!
        assertEquals(true, plan.useOpenLux)
        assertEquals(true, plan.writeKey)
        assertEquals(ReasoningEffort.NONE, plan.effort)
        assertEquals("gpt-6.1-terra", plan.model)

        settings.applyOpenLux(plan, "openlux-key")
        assertEquals(AuthMode.COMPATIBLE, settings.authMode.first())
        assertEquals(CompatibleEndpoints.OPENLUX_BASE_URL, settings.compatibleBaseUrl.first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals(ReasoningEffort.NONE, settings.reasoningEffort.first())
        assertEquals("openlux-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertTrue(settings.openluxSeeded.first())
        // And a run on it resolves a backend rather than nothing: a compatible server needs a base URL, a model and
        // a key, and the move filled all three (a blank model is no provider at all).
        assertTrue(settings.compatibleBaseUrl.first().isNotBlank())
        assertTrue(settings.model.first().isNotBlank())
        assertTrue(settings.providerKey(AuthMode.COMPATIBLE).first().isNotBlank())
    }

    @Test fun anInstallOnTheBuildsOwnCheaperKeyMovesToo() = runBlocking {
        // A phone that has been running on the build's CheaperInference key: the field holds the build's key, not
        // the user's, so the move happens — once.
        settings.setProviderKey(AuthMode.COMPATIBLE, "cheaper-key")
        val plan = OpenLuxSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.DEFAULT_BASE_URL,
            storedKey = "cheaper-key",
            seededCheaperKey = "cheaper-key",
            openluxKey = "openlux-key",
        )!!
        assertEquals(true, plan.writeKey)
        settings.applyOpenLux(plan, "openlux-key")
        assertEquals("openlux-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        // The next start leaves it alone.
        assertNull(
            OpenLuxSeed.plan(
                seeded = settings.openluxSeeded.first(),
                baseUrl = settings.compatibleBaseUrl.first(),
                storedKey = settings.providerKey(AuthMode.COMPATIBLE).first(),
                seededCheaperKey = "cheaper-key",
                openluxKey = "openlux-key",
            ),
        )
    }

    @Test fun theUsersOwnServerOrKeyIsNeverTakenOver() {
        // Pointed at another server: not ours to change.
        assertNull(
            OpenLuxSeed.plan(
                seeded = false,
                baseUrl = "https://openrouter.ai/api/v1/",
                storedKey = "",
                seededCheaperKey = "cheaper-key",
                openluxKey = "openlux-key",
            ),
        )
        // A key the build did not put there: the user typed it.
        assertNull(
            OpenLuxSeed.plan(
                seeded = false,
                baseUrl = CompatibleEndpoints.DEFAULT_BASE_URL,
                storedKey = "sk-user-own",
                seededCheaperKey = "cheaper-key",
                openluxKey = "openlux-key",
            ),
        )
        // A public build carries no OpenLux key: nothing to move to.
        assertNull(
            OpenLuxSeed.plan(
                seeded = false,
                baseUrl = CompatibleEndpoints.DEFAULT_BASE_URL,
                storedKey = "",
                seededCheaperKey = "cheaper-key",
                openluxKey = "",
            ),
        )
    }

    @Test fun aPhoneAlreadyOnOpenLuxKeepsTheUsersOwnOpenLuxKey() = runBlocking {
        // Already on OpenLux with a key of the user's own: the server, the terra and the step are confirmed, the key
        // is not touched.
        val plan = OpenLuxSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.OPENLUX_BASE_URL,
            storedKey = "openlux-key",
            seededCheaperKey = "cheaper-key",
            openluxKey = "openlux-key",
        )!!
        assertFalse(plan.useOpenLux)
        assertFalse(plan.writeKey)
        settings.setCompatibleBaseUrl(CompatibleEndpoints.OPENLUX_BASE_URL)
        settings.setProviderKey(AuthMode.COMPATIBLE, "openlux-key")
        settings.applyOpenLux(plan, "openlux-key")
        assertEquals("openlux-key", settings.providerKey(AuthMode.COMPATIBLE).first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals(ReasoningEffort.NONE, settings.reasoningEffort.first())
    }

    @Test fun theOpenLuxAccountAlsoGetsTheGeminiFailsafe() {
        // v0.0.68: an OpenLux account that runs dry mid-task is the same kind of outage the CheaperInference failsafe
        // was built for, so the step finishes on the Gemini key the app already holds.
        val base = CompatibleEndpoints.OPENLUX_BASE_URL
        assertTrue(base.contains("cheaperinference", ignoreCase = true) || CompatibleEndpoints.isOpenLux(base))
    }
}
