package com.phoneuse.app

import com.phoneuse.voice.ApprovalReply
import com.phoneuse.voice.CallBrain
import com.phoneuse.voice.CallEngines
import com.phoneuse.voice.CallKeys
import com.phoneuse.voice.CallProgress
import com.phoneuse.voice.HybridVoice
import com.phoneuse.voice.LiveBackend
import com.phoneuse.voice.LiveEngine
import com.phoneuse.voice.OpenAiRealtimeProtocol
import com.phoneuse.voice.VoiceApproval
import com.phoneuse.voice.chooseLiveEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.91 — SkyLive's real-time two-way voice brought into Daisy:
 *
 * 1. Three engines in SkyLive's order — COMPAT (APIMaster hybrid: continuous speech recognition → Daisy's own agent →
 *    sentence-by-sentence voice), OPENAI Realtime (gpt-realtime-2.1-mini by default, gpt-realtime-2.1 optional) and
 *    GEMINI Live — chosen in Settings and switchable from the call screen's engine chips.
 * 2. The one-tap [음성] call button and the call screen connect straight to the real-time engine; a sentence can also
 *    be typed on the call screen.
 * 3. Barge-in, hands-free voice approval ("응 / 진행해" · "취소 / 멈춰"), live progress briefings and microphone
 *    mute for every engine.
 * 4. Realtime voice commands run on Daisy's existing VirtualDisplay-only agent loop in the background (the live
 *    model's direct screen tools are refused while the background display is on), never on the user's own screen.
 */
class V091IntegrityTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()

    private fun main(path: String) = file("src/main/java/com/phoneuse/$path")

    @Test fun theThreeEnginesResolveInSkyLivesOrder() {
        // AUTO: the APIMaster hybrid first (no extra key — SkyLive's default), then OpenAI Realtime, then Gemini Live.
        assertEquals(LiveEngine.COMPAT, CallEngines.resolve(LiveBackend.AUTO, CallKeys(compat = true, openAiRealtime = true, gemini = true)))
        assertEquals(LiveEngine.COMPAT, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "sk-key"))
        assertEquals(LiveEngine.OPENAI, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "sk-key", compat = false))
        assertEquals(LiveEngine.GEMINI, chooseLiveEngine(LiveBackend.AUTO, "AIza-key", "", compat = false))
        assertNull(chooseLiveEngine(LiveBackend.AUTO, "", "", compat = false))
        // An explicit choice with its key wins; without its key the next engine in the order carries the call.
        assertEquals(LiveEngine.GEMINI, chooseLiveEngine(LiveBackend.GEMINI, "AIza-key", "sk-key"))
        assertEquals(LiveEngine.COMPAT, chooseLiveEngine(LiveBackend.GEMINI, "", "sk-key"))
        assertEquals(LiveEngine.OPENAI, chooseLiveEngine(LiveBackend.OPENAI, "AIza-key", "sk-key"))
        assertEquals(LiveEngine.OPENAI, chooseLiveEngine(LiveBackend.OPENAI, "", "sk-key", compat = false))
        assertEquals(LiveEngine.COMPAT, chooseLiveEngine(LiveBackend.COMPAT, "", ""))
        // The saved setting round-trips every engine and reads nonsense as AUTO.
        assertEquals(LiveBackend.COMPAT, LiveBackend.parse("compat"))
        assertEquals(LiveBackend.COMPAT, LiveBackend.parse("COMPAT"))
        assertEquals(LiveBackend.AUTO, LiveBackend.parse("nonsense"))
        assertEquals(listOf(LiveEngine.COMPAT, LiveEngine.OPENAI, LiveEngine.GEMINI), CallEngines.ORDER)
        for (e in LiveEngine.entries) assertEquals(e, CallEngines.resolve(CallEngines.backendOf(e), CallKeys(compat = true, openAiRealtime = true, gemini = true)))
    }

    @Test fun openAiRealtimeOffersTheTwoSkyLiveModels() {
        assertEquals("gpt-realtime-2.1-mini", OpenAiRealtimeProtocol.DEFAULT_MODEL)
        assertEquals(listOf("gpt-realtime-2.1-mini", "gpt-realtime-2.1"), OpenAiRealtimeProtocol.MODELS)
        assertEquals("wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1-mini", OpenAiRealtimeProtocol.url())
        assertEquals("wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1", OpenAiRealtimeProtocol.url(" gpt-realtime-2.1 "))
        assertEquals("gpt-realtime-2.1-mini", OpenAiRealtimeProtocol.modelOf(null))
        assertEquals("gpt-realtime-2.1", OpenAiRealtimeProtocol.modelOf(" gpt-realtime-2.1 "))
        assertEquals("gpt-realtime-2.1-mini", OpenAiRealtimeProtocol.modelOf("gpt-realtime"))
        val session = main("voice/CallSession.kt")
        assertTrue(session.contains("OpenAiRealtimeProtocol.modelOf(model)"))
        // Gemini Live keeps gemini-4-live.
        val gemini = main("voice/GeminiLiveCall.kt")
        assertTrue(gemini.contains("const val DEFAULT_MODEL = \"gemini-4-live\""))
    }

    @Test fun handsFreeVoiceApprovalSpeaksTheSkyLiveWords() {
        for (word in listOf("응", "어", "진행해", "승인", "오케이", "응, 해줘!", "그래해", "ㅇㅇ", "yes", "허용")) {
            assertEquals(word, ApprovalReply.APPROVE, VoiceApproval.parse(word))
        }
        for (word in listOf("아니", "취소", "취소해", "안 돼", "거부", "하지 마", "no")) {
            assertEquals(word, ApprovalReply.DENY, VoiceApproval.parse(word))
        }
        for (word in listOf("멈춰", "그만", "중지", "그만해", "stop", "멈춰줘")) {
            assertEquals(word, ApprovalReply.STOP, VoiceApproval.parse(word))
        }
        assertEquals(ApprovalReply.UNKNOWN, VoiceApproval.parse("날씨 알려줘"))
        assertEquals(ApprovalReply.UNKNOWN, VoiceApproval.parse(""))
        assertEquals(ChatUserGate.CONFIRM_YES, VoiceApproval.gateAnswer(ApprovalReply.APPROVE))
        assertEquals(ChatUserGate.CONFIRM_NO, VoiceApproval.gateAnswer(ApprovalReply.DENY))
        assertEquals(ChatUserGate.CONFIRM_NO, VoiceApproval.gateAnswer(ApprovalReply.STOP))
        assertNull(VoiceApproval.gateAnswer(ApprovalReply.UNKNOWN))
        assertTrue(VoiceApproval.question("결제할까?").contains("응"))
        assertTrue(VoiceApproval.question("결제할까?").contains("취소"))
        assertTrue(VoiceApproval.outcomeLine(ApprovalReply.APPROVE).isNotBlank())
        assertTrue(VoiceApproval.outcomeLine(ApprovalReply.STOP).isNotBlank())
        // Every engine is wired to the one gate: the hybrid in CallSession, the two WebSocket lanes in their route().
        val session = main("voice/CallSession.kt")
        assertTrue(session.contains("VoiceConfirm.resolve("))
        assertTrue(session.contains("VoiceApproval.parse(said)"))
        for (path in listOf("voice/OpenAiRealtimeCall.kt", "voice/GeminiLiveCall.kt")) {
            val src = main(path)
            assertTrue("$path does not resolve a pending card by voice", src.contains("VoiceConfirm.pending() != null"))
            assertTrue(src.contains("VoiceConfirm.resolve(said)"))
        }
        val confirm = main("voice/VoiceConfirm.kt")
        assertTrue(confirm.contains("AppGraph.runner.chatGate.answer(card.id, answer)"))
        assertTrue(confirm.contains("AppGraph.runner.stop()"))
    }

    @Test fun theProgressBrieferSaysOneShortStepAndNeverAPassword() {
        assertEquals("지금 카카오톡 여는 중이야.", CallProgress.brief("앱 열기: 카카오톡"))
        assertEquals("지금 검색 누르는 중이야.", CallProgress.brief("탭: 검색"))
        assertEquals("지금 화면 넘기는 중이야.", CallProgress.brief("스크롤"))
        // Words typed into a field are never read back — only that something is being typed.
        val typed = CallProgress.brief("입력: 비밀번호1234")!!
        assertEquals("지금 글자 입력하는 중이야.", typed)
        assertFalse(typed.contains("1234"))
        // Bookkeeping steps and the user's own line stay quiet; a raw tool name is never read out.
        assertNull(CallProgress.brief("완료"))
        assertNull(CallProgress.brief("나: 계산기 열어줘"))
        assertNull(CallProgress.brief("스크린샷"))
        assertNull(CallProgress.brief("background_tap"))
        assertNull(CallProgress.brief(""))
        // At most once every MIN_GAP_MS and at most MAX_PER_RUN times a task.
        assertEquals(7_000L, CallProgress.MIN_GAP_MS)
        assertTrue(CallProgress.due(now = 10_000, lastAt = 0, spoken = 0))
        assertFalse(CallProgress.due(now = 10_000, lastAt = 5_000, spoken = 1))
        assertTrue(CallProgress.due(now = 12_000, lastAt = 5_000, spoken = 1))
        assertFalse(CallProgress.due(now = 999_999, lastAt = 0, spoken = CallProgress.MAX_PER_RUN))
        val session = main("voice/CallSession.kt")
        assertTrue(session.contains("CallProgress.due(now, lastAt, spoken)"))
        assertTrue(session.contains("CallProgress.brief(latest)"))
        assertTrue(session.contains("progress.next()?.let"))
        // The background display's tools read as the same steps as the main-screen ones.
        val loop = main("agent/AgentLoop.kt")
        assertTrue(loop.contains("\"background_open_app\" to"))
        assertTrue(loop.contains("\"background_tap\" to"))
    }

    @Test fun theHybridEngineBargesInAndNeverEchoesItsOwnVoice() {
        assertTrue(HybridVoice.looksLikeEcho("카카오톡 여는 중이야", "카카오톡 여는 중이야. 잠깐만."))
        // A short word is never an echo: "응" over a question that itself contains "응" is the answer to it.
        assertFalse(HybridVoice.looksLikeEcho("응", "결제할까? 진행하려면 응이라고 말해줘."))
        assertFalse(HybridVoice.looksLikeEcho("유튜브 열어줘", "카카오톡 여는 중이야."))
        val session = main("voice/CallSession.kt")
        assertTrue(session.contains("private suspend fun runCompatCall("))
        assertTrue(session.contains("!HybridVoice.looksLikeEcho(vs.partial, _state.value.reply)"))
        assertTrue(session.contains("callVoice.stop()"))
        assertTrue(session.contains("VoiceRecognizer("))
        assertTrue(session.contains("AppGraph.runner.sendOrSteer(conversation, text, Source.APP)"))
        assertTrue(session.contains("hybridEars?.let"))
        // The three-engine dispatch and the mid-call engine switch.
        assertTrue(session.contains("CallEngines.resolve(backend, keys)"))
        assertTrue(session.contains("fun switchEngine(engine: LiveEngine)"))
        assertTrue(session.contains("fun sendText(text: String)"))
        assertTrue(session.contains("engine = LiveEngine.COMPAT"))
        assertTrue(session.contains("engineLabel = tr(\"APIMaster hybrid\", \"APIMaster 하이브리드\")"))
        // Mute reaches every engine (the WebSocket lanes through setMuted, the hybrid ears through cancel/start).
        assertTrue(session.contains("liveCall?.setMuted(muted)"))
        assertTrue(session.contains("if (muted) vr.cancel() else vr.start(hybridLanguage)"))
    }

    @Test fun realtimeVoiceWorkRunsOnTheBackgroundVirtualDisplay() {
        val bg = CallBrain.instructions(backgroundFirst = true)
        assertTrue(bg.contains("background virtual display"))
        assertTrue(bg.contains("run_phone_task"))
        assertTrue(bg.contains("Do not call tap_screen"))
        assertTrue("background call text is ${bg.toByteArray().size} bytes", bg.toByteArray().size <= CallBrain.MAX_BYTES)
        // Without the background display the old single-session fast-tool text stays.
        assertTrue(CallBrain.instructions().contains("never hand ordinary screen work to run_phone_task"))
        val direct = main("voice/LiveDirect.kt")
        assertTrue(direct.contains("backgroundOnly: () -> Boolean = { false }"))
        assertTrue(direct.contains("if (name in LiveTools.SCREEN_ACTIONS && backgroundOnly())"))
        assertTrue(direct.contains("run_phone_task with the full instruction instead"))
        val screen = main("voice/LiveScreen.kt")
        assertTrue(screen.contains("val SCREEN_ACTIONS = DIRECT - setOf(STEER_TASK, STOP_TASK, POINT_SCREEN, DRAW_SCREEN, CLEAR_SCREEN)"))
        for (path in listOf("voice/GeminiLiveCall.kt", "voice/OpenAiRealtimeCall.kt")) {
            val src = main(path)
            assertTrue("$path does not tell LiveDirect about the background display", src.contains("backgroundOnly = { com.phoneuse.virtual.BackgroundDisplay.preferBackground(context) && com.phoneuse.virtual.ShizukuLink.isReady() }"))
        }
        val session = main("voice/CallSession.kt")
        assertTrue(session.contains("CallBrain.instructions(personalization, note, customRules, backgroundFirst = backgroundFirstNow())"))
        assertTrue(session.contains("com.phoneuse.virtual.BackgroundDisplay.preferBackground(ctx) && com.phoneuse.virtual.ShizukuLink.isReady()"))
    }

    @Test fun theCallScreenCarriesTheEngineChipsAndTypedSentence() {
        val screen = main("ui/voice/CallScreen.kt")
        assertTrue(screen.contains("onSwitchEngine: (LiveEngine) -> Unit = {}"))
        assertTrue(screen.contains("onSendText: (String) -> Unit = {}"))
        assertTrue(screen.contains("EngineChip(tr(\"APIMaster hybrid\", \"APIMaster 하이브리드\"), state.engine == LiveEngine.COMPAT"))
        assertTrue(screen.contains("EngineChip(\"OpenAI Realtime\", state.engine == LiveEngine.OPENAI"))
        assertTrue(screen.contains("EngineChip(\"Gemini Live\", state.engine == LiveEngine.GEMINI"))
        assertTrue(screen.contains("state.engineLabel.ifBlank { tr(\"Live\", \"실시간\") }"))
        assertTrue(screen.contains("BasicTextField("))
        assertTrue(screen.contains("\"글로 지시하기…\""))
        val main = main("ui/MainActivity.kt")
        assertTrue(main.contains("onSwitchEngine = { engine -> CallSession.switchEngine(engine) }"))
        assertTrue(main.contains("onSendText = { text -> CallSession.sendText(text) }"))
        // The one-tap top-bar voice call button says it is the real-time voice call.
        val chat = main("ui/chat/ChatScreen.kt")
        assertTrue(chat.contains("데이지와 음성 통화 (실시간)"))
        // Settings: the engine choice and the OpenAI Realtime model choice; the Gemini key dialog stays masked.
        val choices = main("ui/settings/SettingsChoices.kt")
        assertTrue(choices.contains("LiveBackend.COMPAT to tr(\"APIMaster hybrid · ultra-fast\", \"APIMaster 초고속 하이브리드\")"))
        assertTrue(choices.contains("val LIVE_MODEL_LABELS"))
        assertTrue(choices.contains("LIVE_MODEL"))
        val settings = main("ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("Choice.LIVE_MODEL"))
        assertTrue(settings.contains("settings.setLiveRealtimeModel(v)"))
        assertTrue(settings.contains("PasswordVisualTransformation"))
        val store = main("app/SettingsStore.kt")
        assertTrue(store.contains("val liveRealtimeModel: Flow<String>"))
        assertTrue(store.contains("suspend fun setLiveRealtimeModel("))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 92"))
        assertTrue(build.contains("versionName = \"0.0.92\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.91] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.90] - 2026-12-25"))
    }
}
