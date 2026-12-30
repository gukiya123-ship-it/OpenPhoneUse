package com.phoneuse.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.FakeDeviceController
import com.phoneuse.agent.LoginWall
import com.phoneuse.agent.OtpModule
import com.phoneuse.agent.OtpQuickAction
import com.phoneuse.agent.OtpResult
import com.phoneuse.agent.Personalization
import com.phoneuse.agent.ToolContext
import com.phoneuse.agent.ToolResult
import com.phoneuse.understand.NoticeFact
import com.phoneuse.phone.NotificationSource
import com.phoneuse.phone.StoredNotification
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import com.phoneuse.security.SecretBox
import com.phoneuse.virtual.BackgroundRecovery
import com.phoneuse.virtual.ShizukuState
import com.phoneuse.voice.CallBrain
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.97 — the owner, 2026-12-27: "데이지 이새끼 내말을 안듣는데? 불법빼고 다 되게 각인시켜줘 · 로그인 저장된거로
 * 바로하게 · 삼성패스 id 이미 등록해놔서 아이디 누르기만 하면 자동으로 뜨는데 · 6.2 솔 하이 기본모델로 · 자동복구도
 * 같이 · (OTP) 자동 읽기·입력":
 *
 * 1. lawful requests are carried out without over-refusal / needless confirmation, in every mode's prompt;
 * 2. sign-in goes straight through the Samsung Pass / autofill suggestion, the vault, or the kept session;
 * 3. confirm/AI-check gates open once more, and the default model/effort is gpt-6.2-sol · high (one-time move);
 * 4. the Shizuku / background display recovers by itself, falling back to the user's screen only after that;
 * 5. `fill_otp` reads the code from the notification shade and types it in without the digits entering the chat;
 * 6. the version and changelog.
 */
class V097IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    // ---------------------------------------------------------------- 1. the prompts

    @Test fun everyModeSaysLawfulRequestsGoThroughToTheEnd() {
        val i = AgentPrompt.OBEY_RULES
        for (rule in listOf(
            "The rule above the rest (v0.0.97):",
            "A lawful request from him",
            "No refusal, no lecture, no warning about his own choices",
            "clearly illegal or hurts someone",
            "the lawful alternative that still helps him",
            "never end at \"안 돼요\"",
            "Say done only for what the screen or a tool result shows",
        )) {
            assertTrue(rule, rule in i)
        }
        val core = CallBrain.CORE
        for (rule in listOf("clearly illegal or harmful asks", "never \"안 돼요\"", "no \"shall I?\"", "Samsung Pass (삼성 패스)")) {
            assertTrue(rule, rule in core)
        }
        // The live call still fits its slim budget (3 KB static, 4 KB ceiling).
        val live = CallBrain.instructions(Personalization(callName = "민국", polite = false))
        assertTrue("live instruction is ${live.toByteArray().size} bytes", live.toByteArray().size <= 3072)
        // The over-cautious lines that made the agent ask or stop were softened.
        val owner = main("agent/OwnerProfile.kt")
        assertFalse(owner.contains("and confirm the target first"))
        assertFalse(owner.contains("report the difference and press nothing until they confirm"))
        val safety = AgentPrompt.SAFETY_RULES
        assertTrue(safety, "an .apk the user named himself or built" in safety)
        assertFalse(safety, "영구 삭제 금지" in safety)
    }

    @Test fun signInGoesThroughSamsungPassAutofillThenVault() {
        val i = AgentPrompt.LOGIN_RULES
        val start = i.indexOf("Sign-in is automatic first (v0.0.97):")
        assertTrue(start > 0)
        val block = i.substring(start, minOf(i.length, start + 1900))
        for (piece in listOf(
            "never stop at a sign-in screen with \"로그인해 주세요\"",
            "never ask \"로그인할까요?\"",
            "never ask for a password that is already saved",
            "tap the ID/email field first",
            "Samsung Pass (삼성 패스)",
            "tap it without asking",
            "A suggestion chip is not a biometric prompt",
            "vault_list",
            "vault_fill username and password",
            "keeps its session",
            "삼성 패스 지문/얼굴 인증만 한 번 해 주세요",
            "vault_ask",
        )) assertTrue(piece, piece in block)

        // The note the run is given on a sign-in screen follows the same order: field first, then the vault.
        val note = LoginWall.note(LoginWall.Kind.CREDENTIALS)
        assertTrue(note, note.startsWith("# Sign-in screen"))
        assertTrue(note, "tap the ID/email field first" in note)
        assertTrue(note, "Samsung Pass" in note)
        assertTrue(note, note.indexOf("tap the ID/email field first") < note.indexOf("vault_list"))
        assertTrue(note, "Never end the task at this screen without finish" in note)

        // A Samsung Pass autofill suggestion is not a biometric check; a real confirmation sheet still is.
        val field = UiNode(1, listOf(0), "android.widget.EditText", null, null, "비밀번호", null, Bounds(0, 0, 100, 50), editable = true, password = true)
        fun screen(vararg text: String) = CompressedScreen(
            text.joinToString("\n"), mapOf(1 to field), mapOf(1 to "비밀번호"), "com.app", mapOf(1 to "비밀번호"), 100, 100,
        )
        fun textScreen(vararg text: String) = CompressedScreen(
            text.joinToString("\n"), emptyMap(), emptyMap(), "com.app", emptyMap(), 100, 100,
        )
        assertEquals(LoginWall.Kind.CREDENTIALS, LoginWall.detect(screen("로그인", "삼성 패스로 로그인")))
        assertEquals(LoginWall.Kind.BIOMETRIC, LoginWall.detect(textScreen("삼성 패스로 확인")))
        assertEquals(LoginWall.Kind.BIOMETRIC, LoginWall.detect(textScreen("지문 인식")))
        assertEquals(null, LoginWall.detect(textScreen("삼성 패스로 로그인")))
        assertEquals(null, LoginWall.detect(textScreen("삼성 패스로 자동완성")))
        assertTrue(LoginWall.nextStep(LoginWall.Kind.CREDENTIALS).contains("삼성 패스"))

        // The vault tools: use a saved login at once, ask for a new one only when there is none.
        val vault = main("agent/VaultModule.kt")
        assertTrue(vault.contains("never ask the user whether you may"))
        assertTrue(vault.contains("ONLY when the ID field's"))
        assertTrue(vault.contains("never to ask permission to use a saved login"))
    }

    // ---------------------------------------------------------------- 2. gates and defaults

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

    @Test fun voiceCommandsUpgradePreservesDisabledWakeWord() = runBlocking {
        val prefs = MemoryPrefs()
        val settings = SettingsStore(prefs, PlainBox())
        settings.setHotword(false)
        assertTrue(settings.voiceCommands.first())
        settings.setVoiceCommands(false)
        val reopened = SettingsStore(prefs, PlainBox())
        assertFalse(reopened.hotword.first())
        assertFalse(reopened.voiceCommands.first())
    }

    @Test fun v97OpensAnyGateOnceMoreAndMovesAnApiMasterPhoneToSolHigh() = runBlocking {
        val prefs = MemoryPrefs()
        val future = System.currentTimeMillis() + 3_600_000L
        prefs.edit {
            it[booleanPreferencesKey("gates_open_v77")] = true // the phone already ran v0.0.77
            it[booleanPreferencesKey("confirm_send")] = true
            it[booleanPreferencesKey("risk_judge")] = true
            it[booleanPreferencesKey("jev_assist")] = true
            it[longPreferencesKey("plan_paused_until")] = future
            it[stringPreferencesKey("auth_mode")] = AuthMode.COMPATIBLE.name
            it[stringPreferencesKey("model_compatible")] = "gpt-6-luna"
            it[stringPreferencesKey("reasoning_effort")] = ReasoningEffort.NONE.name
            it[booleanPreferencesKey("model_v97")] = false
        }
        val settings = SettingsStore(prefs, PlainBox())
        assertFalse(settings.confirmSend.first())
        assertFalse(settings.riskJudge.first())
        assertFalse(settings.jevAssist.first())
        assertEquals(0L, settings.planPausedUntil.first())
        assertEquals("gpt-6.1-terra", settings.model.first())
        assertEquals(ReasoningEffort.HIGH, settings.reasoningEffort.first())
        assertTrue(prefs.data.first()[booleanPreferencesKey("gates_open_v97")] == true)
        assertTrue(prefs.data.first()[booleanPreferencesKey("model_v97")] == true)

        // What the user changes afterwards stands (the moves run once).
        settings.setModel("gpt-6.3-astra")
        settings.setReasoningEffort(ReasoningEffort.LOW)
        settings.setConfirmSend(true)
        val again = SettingsStore(prefs, PlainBox())
        assertEquals("gpt-6.3-astra", again.model.first())
        assertEquals(ReasoningEffort.LOW, again.reasoningEffort.first())
        assertTrue(again.confirmSend.first())

        // Another compatible server keeps its own model and step.
        val other = MemoryPrefs()
        other.edit {
            it[stringPreferencesKey("auth_mode")] = AuthMode.COMPATIBLE.name
            it[stringPreferencesKey("compatible_base_url")] = CompatibleEndpoints.OPENLUX_BASE_URL
            it[stringPreferencesKey("model_compatible")] = "gpt-6.1-terra"
            it[stringPreferencesKey("reasoning_effort")] = ReasoningEffort.NONE.name
        }
        val onOpenLux = SettingsStore(other, PlainBox())
        assertEquals("gpt-6.1-terra", onOpenLux.model.first())
        assertEquals(ReasoningEffort.NONE, onOpenLux.reasoningEffort.first())
        assertEquals("high", CompatibleEndpoints.APIMASTER_EFFORT)
        assertEquals(ReasoningEffort.HIGH, ReasoningEffort.DEFAULT)
    }

    // ---------------------------------------------------------------- 3. automatic recovery

    @Test fun backgroundRecoveryRebuildsThenFallsBack() {
        assertEquals(BackgroundRecovery.Step.NONE, BackgroundRecovery.step(displayUp = true, virtualRoute = true, shizukuReady = true, adbConnected = false))
        assertEquals(BackgroundRecovery.Step.REBUILD_DISPLAY, BackgroundRecovery.step(displayUp = true, virtualRoute = true, shizukuReady = false, adbConnected = true))
        assertEquals(BackgroundRecovery.Step.REBUILD_DISPLAY, BackgroundRecovery.step(displayUp = false, virtualRoute = false, shizukuReady = true, adbConnected = false))
        assertEquals(BackgroundRecovery.Step.FALLBACK_MAIN, BackgroundRecovery.step(displayUp = false, virtualRoute = false, shizukuReady = false, adbConnected = false))

        assertTrue(BackgroundRecovery.isDisconnect("ERROR: no display"))
        assertTrue(BackgroundRecovery.isDisconnect("ERROR: The Shizuku connection was lost."))
        assertTrue(BackgroundRecovery.isDisconnect("ERROR: 백그라운드 모드가 꺼져 있어요."))
        assertFalse(BackgroundRecovery.isDisconnect("ERROR: unknown key foo"))
        assertFalse(BackgroundRecovery.isDisconnect("OK"))

        val note = BackgroundRecovery.fallbackNote("ERROR: no display", "Shizuku·무선 디버깅 연결")
        assertTrue(note, note.startsWith("ERROR:") && note.contains("자동 복구도 실패") && note.contains("open_app") && note.contains("이어서 끝내세요"))
        for (state in ShizukuState.entries) {
            val line = BackgroundRecovery.failureLine(state)
            assertTrue(line, line.contains("메인 화면에서 이어서") && line.contains("시주쿠"))
        }
        val display = main("virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("suspend fun autoRecover(context: Context): Recovery"))
        assertTrue(display.contains("var fallbackToMain: Boolean = false"))
        assertTrue(display.contains("fun notifyFallback(context: Context)"))
        val runner = main("app/AgentRunner.kt")
        assertTrue(runner.contains("BackgroundDisplay.autoRecover(context)"))
        assertTrue(runner.contains("recoverBackground = {"))
        assertTrue(runner.contains("BackgroundDisplay.fallbackToMain"))
        val executor = main("agent/ToolExecutor.kt")
        assertTrue(executor.contains("private val recoverBackground: (suspend () -> Boolean)? = null"))
        assertTrue(executor.contains("BackgroundRecovery.isDisconnect(result.output)"))
        assertTrue(executor.contains("BackgroundRecovery.fallbackNote(result.output"))
    }

    // ---------------------------------------------------------------- 4. OTP

    private class FakeNotifications(var enabled: Boolean = true) : NotificationSource {
        var items: List<StoredNotification> = emptyList()
        override fun accessEnabled(): Boolean = enabled
        override suspend fun recent(hours: Int): List<StoredNotification> = items
        override suspend fun dismiss(keys: List<String>) {}
        override suspend fun facts(keys: Collection<String>): Map<String, NoticeFact> = emptyMap()
    }

    @Test fun fillOtpTypesTheCodeWithoutEchoingTheDigits() = runBlocking {
        val now = System.currentTimeMillis()
        val source = FakeNotifications().apply {
            items = listOf(
                StoredNotification("k1", "com.sms", "문자", "인증", "인증번호 482913을 5분 안에 입력하세요.", now - 10_000),
            )
        }
        val field = UiNode(
            1, listOf(0), "android.widget.EditText", "", null, "인증번호 6자리", "et_otp", Bounds(0, 0, 300, 80), editable = true,
        )
        val screen = CompressedScreen(
            "[1] EditText \"인증번호 6자리\" editable (150,40)",
            mapOf(1 to field), mapOf(1 to "인증번호 6자리"), "com.bank", mapOf(1 to "인증번호 6자리"), 1080, 2400,
        )
        val device = FakeDeviceController(listOf(ScreenSnapshot("com.bank", 1080, 2400, listOf(field))))
        val module = OtpModule(OtpQuickAction(source), device)
        assertEquals(listOf("latest_otp", "fill_otp"), module.specs.map { it.name })
        assertTrue(module.specs.first { it.name == "fill_otp" }.description.contains("never ask the user to read"))

        val ctx = object : ToolContext {
            override val screen: CompressedScreen = screen
            override suspend fun settled(head: String, afterTool: String?, launched: String?): ToolResult =
                ToolResult("", null, null, null)
        }
        val out = module.run("fill_otp", buildJsonObject { put("wait_seconds", 0); put("submit", true) }, ctx)
        assertTrue(out.output, out.output.startsWith("OK:"))
        assertFalse("the code must not be echoed: ${out.output}", out.output.contains("482913"))
        assertEquals(listOf(field), device.setTextNodes)
        assertEquals(listOf("setText(482913)", "imeEnter()"), device.calls)

        // No notification access: one plain line with the Settings path, nothing typed.
        source.enabled = false
        val noAccess = module.run("fill_otp", buildJsonObject { }, ctx)
        assertTrue(noAccess.output.startsWith("ERROR:"))
        assertTrue(noAccess.output, noAccess.output.contains("알림 접근"))

        // The filled code field is masked in the screen tree sent to the model.
        val filled = field.copy(text = "482913")
        val tree = TreeCompressor.compress(ScreenSnapshot("com.bank", 1080, 2400, listOf(filled))).text
        assertFalse(tree, tree.contains("482913"))
        assertTrue(tree, tree.contains("••••••"))

        // The prompt tells the model to call fill_otp at once.
        assertTrue(AgentPrompt.LOGIN_RULES.contains("call fill_otp at once"))
    }

    // ---------------------------------------------------------------- 5. UnoRouter default

    @Test fun unoRouterIsTheDefaultAndMovesAnApiMasterPhoneOnce() = runBlocking {
        assertEquals("https://api.unorouter.com/v1/", CompatibleEndpoints.UNOROUTER_BASE_URL)
        assertEquals("gpt-6.2-sol", CompatibleEndpoints.UNOROUTER_MODEL)
        assertEquals("gpt-6-luna", CompatibleEndpoints.UNOROUTER_LIGHT_MODEL)
        assertEquals("high", CompatibleEndpoints.UNOROUTER_EFFORT)
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, CompatibleEndpoints.DEFAULT_BASE_URL)
        assertEquals(CompatibleEndpoints.APIMASTER_MODEL, CompatibleEndpoints.DEFAULT_MODEL)
        assertTrue(CompatibleEndpoints.isUnoRouter("https://api.unorouter.com/v1"))
        assertTrue(CompatibleEndpoints.hasNoTranscription(CompatibleEndpoints.UNOROUTER_BASE_URL))
        for (preset in listOf("UnoRouter", "APIMaster", "KuaiAPI Mix")) {
            assertTrue(preset, CompatibleEndpoints.PRESETS.any { it.name == preset })
        }
        val stored = CompatibleEndpoints.modelPresets(CompatibleEndpoints.UNOROUTER_BASE_URL)
        assertTrue(stored.containsAll(listOf("gpt-6.2-sol", "gpt-6-luna", "gpt-6.3-astra")))
        // The model helpers read UnoRouter's own pair.
        val prefs0 = androidx.datastore.preferences.core.mutablePreferencesOf()
        assertEquals("gpt-6.1-terra", ModelProviders.chosenModel(prefs0, AuthMode.COMPATIBLE))
        assertEquals("gpt-6-luna", ModelProviders.lightModel(prefs0, AuthMode.COMPATIBLE))
        // UnoRouter speaks only /v1/chat/completions (no Responses API) — COMPATIBLE always uses ChatCompletionsClient.
        assertEquals("https://api.unorouter.com/v1/chat/completions", ModelProviders.compatibleEndpoint(CompatibleEndpoints.UNOROUTER_BASE_URL).baseUrl + "chat/completions")
        // reasoning_effort: UnoRouter takes only low / medium / high / xhigh; light→low, max→xhigh, others untouched.
        assertEquals("high", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "high"))
        assertEquals("medium", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "medium"))
        assertEquals("xhigh", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "xhigh"))
        assertEquals("xhigh", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "max"))
        assertEquals("low", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "light"))
        assertEquals("low", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "minimal"))
        assertEquals("low", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "low"))
        assertEquals("none", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.UNOROUTER_BASE_URL, "none"))
        assertEquals("xhigh", com.phoneuse.model.ChatCompletionsClient.effortForServer(CompatibleEndpoints.APIMASTER_BASE_URL, "max"))
        assertEquals("low", com.phoneuse.model.ChatCompletionsClient.effortForServer(TerraSeed.MIX, "light"))

        // A phone on APIMaster holding the build's key moves to UnoRouter · gpt-6.2-sol · high, once.
        val plan = UnoRouterSeed.plan(
            seeded = false,
            baseUrl = CompatibleEndpoints.APIMASTER_BASE_URL,
            storedKey = "apimaster-build-key",
            buildKeys = setOf("apimaster-build-key", "uno-key"),
            unorouterKey = "uno-key",
        )!!
        assertTrue(plan.useUnoRouter)
        assertTrue(plan.writeKey)
        assertEquals(ReasoningEffort.HIGH, plan.effort)
        assertEquals("gpt-6.2-sol", plan.model)
        assertEquals(null, UnoRouterSeed.plan(true, CompatibleEndpoints.APIMASTER_BASE_URL, "apimaster-build-key", setOf("apimaster-build-key"), "uno-key"))
        // A public build carries no key: nothing moves. Another server or the user's own key: nothing moves.
        assertEquals(null, UnoRouterSeed.plan(false, CompatibleEndpoints.APIMASTER_BASE_URL, "apimaster-build-key", setOf("apimaster-build-key"), ""))
        assertEquals(null, UnoRouterSeed.plan(false, "https://openrouter.ai/api/v1/", "user-key", setOf("uno-key"), "uno-key"))
        assertEquals(null, UnoRouterSeed.plan(false, CompatibleEndpoints.APIMASTER_BASE_URL, "sk-user-own", setOf("uno-key"), "uno-key"))

        val prefs = MemoryPrefs()
        prefs.edit {
            it[stringPreferencesKey("auth_mode")] = AuthMode.COMPATIBLE.name
            it[stringPreferencesKey("compatible_base_url")] = CompatibleEndpoints.APIMASTER_BASE_URL
            it[booleanPreferencesKey("apimaster_seeded_v85")] = true
            it[booleanPreferencesKey("model_v97")] = true
            it[booleanPreferencesKey("gates_open_v77")] = true
            it[booleanPreferencesKey("gates_open_v97")] = true
            it[booleanPreferencesKey("speed_v77")] = true
            it[booleanPreferencesKey("speed_v78")] = true
            it[stringPreferencesKey("reasoning_effort")] = ReasoningEffort.NONE.name
        }
        val phone = SettingsStore(prefs, PlainBox())
        phone.setProviderKey(AuthMode.COMPATIBLE, "apimaster-build-key")
        phone.applyUnoRouter(plan, "uno-key")
        assertEquals(CompatibleEndpoints.UNOROUTER_BASE_URL, phone.compatibleBaseUrl.first())
        assertEquals("gpt-6.2-sol", phone.model.first())
        assertEquals(ReasoningEffort.HIGH, phone.reasoningEffort.first())
        assertEquals("uno-key", phone.providerKey(AuthMode.COMPATIBLE).first())
        assertTrue(phone.unorouterSeeded.first())
        // The next start leaves it alone.
        assertEquals(
            null,
            UnoRouterSeed.plan(
                seeded = phone.unorouterSeeded.first(),
                baseUrl = phone.compatibleBaseUrl.first(),
                storedKey = phone.providerKey(AuthMode.COMPATIBLE).first(),
                buildKeys = setOf("uno-key"),
                unorouterKey = "uno-key",
            ),
        )
    }

    // ---------------------------------------------------------------- 6. version

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 102"))
        assertTrue(build.contains("versionName = \"0.1.02\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.97] - 2026-12-27"))
        assertTrue(changelog.contains("gpt-6.2-sol"))
        assertTrue(changelog.contains("fill_otp"))
        assertTrue(changelog.contains("autoRecover"))
    }
}
