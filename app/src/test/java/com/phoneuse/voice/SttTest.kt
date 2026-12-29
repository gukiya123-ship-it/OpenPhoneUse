package com.phoneuse.voice

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SttTest {
    // ---- the WAV file a take is sent as -------------------------------------------------------------

    @Test fun shortReadKeepsSignedSamplesAndSkipsStaleTail() {
        val buffer = ByteArray(8) { 42 }
        val size = SttAudio.encodeFrame(shortArrayOf(Short.MIN_VALUE, -1, 257, 80), 3, buffer)
        assertEquals(6, size)
        assertTrue(buffer.contentEquals(byteArrayOf(0, -128, -1, -1, 1, 1, 42, 42)))
    }

    @Test fun wavHasA44ByteRiffHeader() {
        val pcm = ByteArray(3200) { 7 }
        val wav = SttAudio.wav(pcm)
        assertEquals(3200 + 44, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        fun le32(at: Int) = (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8) or
            ((wav[at + 2].toInt() and 0xFF) shl 16) or ((wav[at + 3].toInt() and 0xFF) shl 24)
        fun le16(at: Int) = (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8)
        assertEquals(3200 + 36, le32(4))
        assertEquals(1, le16(20)) // PCM
        assertEquals(1, le16(22)) // mono
        assertEquals(16_000, le32(24))
        assertEquals(32_000, le32(28)) // byte rate
        assertEquals(2, le16(32)) // block align
        assertEquals(16, le16(34)) // bits
        assertEquals(3200, le32(40))
        // The samples follow the header untouched.
        assertEquals(7.toByte(), wav[44])
    }

    @Test fun anEmptyTakeIsStillAValidWav() {
        val wav = SttAudio.wav(ByteArray(0))
        assertEquals(44, wav.size)
    }

    // ---- loudness for the mic UI and the silence gate ------------------------------------------------

    @Test fun levelRunsFromQuietToLoud() {
        assertEquals(0f, SttAudio.level(0.0), 0.001f)
        assertTrue(SttAudio.level(30.0) < 0.15f) // a quiet room
        assertTrue(SttAudio.level(3_000.0) > 0.6f) // a voice
        assertEquals(1f, SttAudio.level(40_000.0), 0.001f)
    }

    @Test fun rmsAveragesTheFrame() {
        val frame = ShortArray(320) { 1000 }
        assertEquals(1000.0, SttAudio.rms(frame, 320), 0.5)
        assertEquals(0.0, SttAudio.rms(frame, 0), 0.001)
    }

    @Test fun aPauseAfterSpeechEndsTheTake() {
        val gate = SilenceGate()
        var decision = SilenceGate.Decision.KEEP
        repeat(50) { decision = gate.frame(3_000.0) } // 1 s of speech
        assertEquals(SilenceGate.Decision.KEEP, decision)
        assertTrue(gate.heard)
        repeat(59) { decision = gate.frame(20.0) }
        assertEquals(SilenceGate.Decision.KEEP, decision)
        decision = gate.frame(20.0) // 1.2 s of quiet
        assertEquals(SilenceGate.Decision.END_SILENCE, decision)
    }

    @Test fun aQuietRoomEndsWithNoSpeech() {
        val gate = SilenceGate()
        var decision = SilenceGate.Decision.KEEP
        repeat(400) { decision = gate.frame(10.0) } // 8 s
        assertEquals(SilenceGate.Decision.NO_SPEECH, decision)
        assertFalse(gate.heard)
    }

    @Test fun aBlipIsNotWorthARequest() {
        val gate = SilenceGate()
        repeat(5) { gate.frame(3_000.0) } // 100 ms of noise
        repeat(60) { gate.frame(10.0) }
        assertFalse(gate.heard)
    }

    @Test fun aLongTakeIsCapped() {
        val gate = SilenceGate()
        var decision = SilenceGate.Decision.KEEP
        repeat(3_000) { decision = gate.frame(3_000.0) } // 60 s of talking
        assertEquals(SilenceGate.Decision.CAP, decision)
    }

    // ---- what is sent ------------------------------------------------------------------------------

    @Test fun theRequestGoesToAudioTranscriptions() {
        assertEquals("https://api.cheaperinference.com/v1/audio/transcriptions", SttRequest.url("https://api.cheaperinference.com/v1/"))
        assertEquals("https://api.cheaperinference.com/v1/audio/transcriptions", SttRequest.url("https://api.cheaperinference.com/v1"))
        assertEquals("https://api.cheaperinference.com/v1/audio/transcriptions", SttRequest.url("https://api.cheaperinference.com/v1/audio/transcriptions"))
        assertEquals("https://host.example/v1/audio/transcriptions", SttRequest.url("host.example/v1"))
    }

    @Test fun koreanIsSentAsPlainKo() {
        assertEquals("ko", SttRequest.language("ko-KR"))
        assertEquals("en", SttRequest.language("en-US"))
        assertEquals("ko", SttRequest.language(""))
    }

    @Test fun theNamesPromptIsSentOnlyForKorean() {
        val ko = SttPrompt.forLanguage("ko-KR")
        assertTrue(ko!!.contains("당근마켓"))
        assertTrue(ko.contains("eClass"))
        assertNull(SttPrompt.forLanguage("en-US"))
    }

    @Test fun fieldsCarryModelLanguageAndPrompt() {
        val fields = SttRequest.fields("whisper-large-v3-turbo", "ko", SttPrompt.KOREAN).toMap()
        assertEquals("whisper-large-v3-turbo", fields["model"])
        assertEquals("ko", fields["language"])
        assertEquals("json", fields["response_format"])
        assertEquals("0", fields["temperature"])
        assertTrue(fields["prompt"]!!.contains("카카오톡"))
        // Without a prompt the field is left out entirely, for a server that does not know it.
        assertFalse(SttRequest.fields("whisper-1", "en", null).toMap().containsKey("prompt"))
    }

    @Test fun onlyAKeyAndTheSwitchMakeTheServerUsable() {
        assertTrue(SttConfig(key = "k").usable)
        assertFalse(SttConfig(key = "k", enabled = false).usable)
        assertFalse(SttConfig(key = "").usable)
        assertEquals(SttModels.DEFAULT, SttConfig().model)
    }

    @Test fun modelIdsFallBackToTheDefault() {
        assertEquals(SttModels.DEFAULT, SttModels.of(null))
        assertEquals("gpt-4o-transcribe", SttModels.of(" gpt-4o-transcribe "))
        assertTrue(SttModels.of("whisper-9-future").isNotEmpty())
        assertTrue(SttModels.label(SttModels.DEFAULT).contains("Transcribe 2 Pro"))
        assertTrue(SttModels.label(SttModels.DEFAULT).contains("(기본)"))
        assertEquals("transcribe-2-pro", SttModels.DEFAULT)
    }

    @Test fun theRowBesideTheSettingShowsTheModelNameOnOneLine() {
        // The long label belongs in the choice dialog; beside the setting it folded the row into three lines.
        assertEquals("Transcribe 2 Pro", SttModels.shortLabel(SttModels.DEFAULT))
        assertEquals("Transcribe 2 Pro", SttModels.shortLabel("transcribe-2-pro"))
        assertEquals("Gemini 3.5 Transcribe", SttModels.shortLabel("gemini-3.5-transcribe"))
        assertEquals("Grok STT", SttModels.shortLabel("grok-stt"))
        assertEquals("MAI Transcribe 2", SttModels.shortLabel("mai-transcribe-2"))
        assertEquals("Whisper 1", SttModels.shortLabel("whisper-1"))
        for (id in SttModels.ALL) {
            val short = SttModels.shortLabel(id)
            assertTrue(id, short.isNotBlank() && !short.contains("·") && short.length <= 22)
        }
        // An id from a newer build is shown as it is, like label does.
        assertEquals("whisper-9-future", SttModels.shortLabel("whisper-9-future"))
    }

    @Test fun theDefaultLeadsTheListAndTheRetiredModelIsGone() {
        assertEquals(SttModels.DEFAULT, SttModels.ALL.first())
        assertFalse(SttModels.ALL.contains("whisper-large-v3-turbo"))
        // A phone that saved the old default lands on the model that transcribes there instead.
        assertEquals(SttModels.DEFAULT, SttModels.of("whisper-large-v3-turbo"))
        assertEquals(SttModels.DEFAULT, SttModels.of(" whisper-large-v3-turbo "))
        // A model this build does not list keeps working, so a newer build's choice is not overwritten.
        assertEquals("gemini-3.5-transcribe", SttModels.of("gemini-3.5-transcribe"))
    }

    @Test fun theAnswerIsReadFromEveryShapeServersUse() {
        assertEquals("안녕하세요", SttResponse.textOf("""{"text":" 안녕하세요 "}"""))
        assertEquals("테스트", SttResponse.textOf("""{"transcription":"테스트"}"""))
        assertEquals("결과", SttResponse.textOf("""{"result":"결과"}"""))
        assertNull(SttResponse.textOf("""{"text":"   "}"""))
        assertNull(SttResponse.textOf("not json"))
        assertNull(SttResponse.textOf(""))
    }

    // ---- the request itself, against a server --------------------------------------------------------

    private lateinit var server: MockWebServer
    private val http = OkHttpClient()

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After fun tearDown() {
        server.shutdown()
    }

    private fun config(model: String = SttModels.DEFAULT) =
        SttConfig(model = model, baseUrl = server.url("/v1/").toString(), key = "stt-key")

    private fun echo(text: String) = MockResponse().setHeader("Content-Type", "application/json")
        .setBody("""{"text":"$text"}""")

    @Test fun sendsMultipartWithLanguageAndNamesPrompt() = runBlocking {
        server.enqueue(echo("카카오톡 열어줘"))
        val outcome = CheaperSttClient(http).transcribe(config(), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttOutcome.Text("카카오톡 열어줘"), outcome)
        val req = server.takeRequest()
        assertEquals("/v1/audio/transcriptions", req.path)
        assertEquals("Bearer stt-key", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"model\""))
        assertTrue(body.contains(SttModels.DEFAULT))
        assertTrue(body.contains("name=\"language\""))
        assertTrue(body.contains("ko"))
        assertTrue(body.contains("name=\"prompt\""))
        assertTrue(body.contains("당근마켓"))
        assertTrue(body.contains("name=\"file\"; filename=\"phoneuse-ko.wav\""))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
    }

    @Test fun englishTakesGoWithoutThePrompt() = runBlocking {
        server.enqueue(echo("open kakaotalk"))
        CheaperSttClient(http).transcribe(config(), "en-US", SttAudio.wav(ByteArray(320)))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("name=\"language\""))
        assertFalse(body.contains("name=\"prompt\""))
    }

    @Test fun aServerThatRefusesPromptIsRetriedWithoutIt() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"unknown parameter: prompt"}"""))
        server.enqueue(echo("토스 열어줘"))
        val outcome = CheaperSttClient(http).transcribe(config(), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttOutcome.Text("토스 열어줘"), outcome)
        val first = server.takeRequest().body.readUtf8()
        val second = server.takeRequest().body.readUtf8()
        assertTrue(first.contains("name=\"prompt\""))
        assertFalse(second.contains("name=\"prompt\""))
        assertTrue(second.contains("name=\"model\""))
    }

    @Test fun aRefusedKeyIsReportedAsAuth() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid key"}"""))
        val outcome = CheaperSttClient(http).transcribe(config(), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertTrue(outcome is SttOutcome.Failed)
        assertEquals(SttFailure.AUTH, (outcome as SttOutcome.Failed).reason)
        assertEquals(VoiceError.KEY, outcome.reason.voiceError())
    }

    @Test fun aBadModelIsReportedAsRejected() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no such model"}"""))
        val outcome = CheaperSttClient(http).transcribe(config("no-such-model"), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttFailure.REJECTED, (outcome as SttOutcome.Failed).reason)
        assertEquals(404, outcome.status)
    }

    @Test fun anEmptyAnswerIsNotText() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"text":""}"""))
        val outcome = CheaperSttClient(http).transcribe(config(), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttFailure.EMPTY, (outcome as SttOutcome.Failed).reason)
        assertEquals(VoiceError.NO_MATCH, outcome.reason.voiceError())
    }

    @Test fun aServerThatIsNotThereIsANetworkFailure() = runBlocking {
        val gone = SttConfig(model = SttModels.DEFAULT, baseUrl = "http://127.0.0.1:1/v1/", key = "k")
        val outcome = CheaperSttClient(http).transcribe(gone, "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttFailure.NETWORK, (outcome as SttOutcome.Failed).reason)
        assertEquals(VoiceError.NETWORK, outcome.reason.voiceError())
    }

    @Test fun aTakeWithoutAKeyNeverLeavesThePhone() = runBlocking {
        val outcome = CheaperSttClient(http).transcribe(SttConfig(key = ""), "ko-KR", SttAudio.wav(ByteArray(320)))
        assertEquals(SttFailure.NO_KEY, (outcome as SttOutcome.Failed).reason)
        assertEquals(0, server.requestCount)
    }
}
