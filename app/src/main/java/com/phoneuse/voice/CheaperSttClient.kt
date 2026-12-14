package com.phoneuse.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Why a take could not be transcribed; [VoiceRecognizer] decides between Android's recognizer and a message. */
enum class SttFailure {
    /** No key saved, or the setting is off. */
    NO_KEY,

    /** The server could not be reached. */
    NETWORK,

    /** The key was refused (401/403). */
    AUTH,

    /** The server answered but not with a transcription (a bad model id, a rejected file). */
    REJECTED,

    /** The server heard nothing (an empty text). */
    EMPTY,
}

sealed interface SttOutcome {
    data class Text(val text: String) : SttOutcome
    /** [status] is the HTTP status when the server answered at all; [detail] is its own message, trimmed. */
    data class Failed(val reason: SttFailure, val status: Int = 0, val detail: String = "") : SttOutcome
}

/**
 * `POST {base}/audio/transcriptions` on CheaperInference (an OpenAI-compatible transcription endpoint):
 * `Authorization: Bearer <key>`, multipart `model`, `file` (a 16 kHz mono WAV), `language=ko`, `response_format=json`
 * and `prompt` — the names and app names the user says, which the model uses to spell a slurred word right.
 *
 * A server that does not know `prompt` answers 400/422 with a complaint about it; that take is sent once more
 * without the prompt, so an older endpoint still transcribes. Every failure is returned, never thrown, because a
 * dictation falling back to Android's recognizer is far better than one that ends in an error.
 */
class CheaperSttClient(
    private val http: OkHttpClient,
    /** How long one transcription may take; a take is a few seconds of speech. */
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    suspend fun transcribe(config: SttConfig, languageTag: String, wav: ByteArray): SttOutcome {
        if (!config.usable) return SttOutcome.Failed(SttFailure.NO_KEY)
        val language = SttRequest.language(languageTag)
        val prompt = SttPrompt.forLanguage(languageTag)
        val first = post(config, language, prompt, wav)
        // The endpoint may not take `prompt`: the same audio goes once more without it.
        if (first is SttOutcome.Failed && prompt != null && first.reason == SttFailure.REJECTED && first.status in PROMPT_REFUSED) {
            return post(config, language, null, wav)
        }
        return first
    }

    private suspend fun post(config: SttConfig, language: String, prompt: String?, wav: ByteArray): SttOutcome =
        withContext(Dispatchers.IO) {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .apply {
                    for ((name, value) in SttRequest.fields(config.model, language, prompt)) {
                        addFormDataPart(name, value)
                    }
                    addFormDataPart(
                        "file",
                        SttRequest.fileName(language),
                        wav.toRequestBody(WAV_MEDIA),
                    )
                }
                .build()
            val request = Request.Builder()
                .url(SttRequest.url(config.baseUrl))
                .header("Authorization", "Bearer ${com.phoneuse.app.KeyText.key(config.key)}")
                .post(body)
                .build()
            val call = http.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
            val (status, text) = try {
                call.newCall(request).execute().use { response ->
                    response.code to (response.body?.string().orEmpty())
                }
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                return@withContext SttOutcome.Failed(SttFailure.NETWORK, detail = e.message.orEmpty().take(120))
            }
            when {
                status == 401 || status == 403 -> SttOutcome.Failed(SttFailure.AUTH, status, detail(text))
                status !in 200..299 -> SttOutcome.Failed(
                    if (status in PROMPT_REFUSED) SttFailure.REJECTED else SttFailure.REJECTED,
                    status,
                    detail(text),
                )
                else -> SttResponse.textOf(text)?.let { SttOutcome.Text(it) }
                    ?: SttOutcome.Failed(SttFailure.EMPTY, status, detail(text))
            }
        }

    /** The server's complaint, short enough not to fill a log line. */
    private fun detail(body: String): String = body.trim().take(160)

    private companion object {
        /**
         * The whole request's limit. A call's sentence is a few seconds of sound: a server that has not answered in
         * eight seconds has hung, and waiting the twenty a dictation tolerates leaves the call silent with nothing to
         * hear and nothing to retry — the user says it again instead.
         */
        const val TIMEOUT_MS = 8_000L
        /** A request or file the server would not take. */
        val WAV_MEDIA = "audio/wav".toMediaType()

        /** A server that does not know the `prompt` field answers one of these. */
        val PROMPT_REFUSED = setOf(400, 415, 422)
    }
}
