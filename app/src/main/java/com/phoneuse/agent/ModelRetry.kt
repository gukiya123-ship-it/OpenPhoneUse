package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelFailure
import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * When and how long to retry a failed model call; shared by the main loop and the delegate helper.
 *
 * - A network error (no status) is retried [NETWORK_RETRIES] times.
 * - A stream that had already sent text gets ONE re-send ([STREAM_RETRIES]), at once ([STREAM_RETRY_MS]): v0.0.55
 *   raised this to three with the full exponential backoff, so a server that drops long answers made every step wait
 *   1 s, 2 s and 4 s and re-upload its whole prompt three times — the runs crawled ("속도도 개구려지고", v0.0.56).
 *   One quick re-send keeps a lost word from ending the turn, and a server that keeps dropping is answered by the
 *   failsafe lane ([GeminiFailsafeClient]) rather than by waiting here.
 * - A 429 or 5xx is retried [RATE_RETRIES] times with exponential backoff and jitter, waiting at least what the server
 *   asked for (Retry-After or a rate-limit reset header), never more than [MAX_WAIT_MS] at a time.
 * - A usage cap (the subscription is exhausted for hours), any other 4xx, a context overflow and a response the
 *   model ended early are never retried: the same request cannot succeed now.
 */
internal object ModelRetry {
    const val NETWORK_RETRIES = 2
    /** Re-sends for a connection that broke after the stream had already sent text: one, without a real wait. */
    const val STREAM_RETRIES = 1
    /** The wait before that one re-send: a fresh socket, not a backoff. */
    const val STREAM_RETRY_MS = 150L
    const val RATE_RETRIES = 4
    const val BASE_MS = 1000L
    const val MAX_WAIT_MS = 30_000L

    fun usageLimit(e: ModelException): Boolean {
        if (e.code in USAGE_CODES) return true
        val m = e.message.orEmpty()
        return e.status == 429 && (USAGE_CODES.any { m.contains(it) } || m.contains("usage limit", ignoreCase = true))
    }

    fun contextOverflow(e: ModelException): Boolean =
        e.code == "context_length_exceeded" || e.message.orEmpty().contains("context_length_exceeded") ||
            e.message.orEmpty().contains("maximum context length", ignoreCase = true) ||
            e.message.orEmpty().contains("exceeds the context window", ignoreCase = true)

    /** Whether attempt number [attempt] (0 = the first retry) may go after [e]. */
    fun shouldRetry(e: ModelException, attempt: Int): Boolean {
        if (!e.retryable || usageLimit(e) || contextOverflow(e)) return false
        // v0.0.78: a call that never started answering (TTFT timeout) is not retried here again — the loop sends it
        // once more itself ([AgentLoop] timeout resume), so a dead server cannot hold the screen for minutes.
        if (e.failure == ModelFailure.TIMEOUT) return false
        val status = e.status
        return when {
            status == null -> attempt < (if (e.afterOutput) STREAM_RETRIES else NETWORK_RETRIES)
            status == 429 || status >= 500 -> attempt < RATE_RETRIES
            else -> false
        }
    }

    /** The wait before retry [attempt]: 1 s, 2 s, 4 s, ... plus up to 50% jitter, at least Retry-After, capped. */
    fun delayMs(e: ModelException, attempt: Int, random: Random = Random.Default): Long {
        // A stream that broke mid-answer is re-sent straight away (v0.0.56): the connection was fine a moment ago, and
        // the seconds a backoff would spend are exactly what made the run feel slow. A server that asked for a wait
        // still gets it.
        if (e.afterOutput) {
            return maxOf(STREAM_RETRY_MS, e.retryAfterMs ?: 0L).coerceAtMost(MAX_WAIT_MS)
        }
        val backoff = BASE_MS shl attempt.coerceAtMost(5)
        val jittered = backoff + (backoff * 0.5 * random.nextDouble()).toLong()
        return maxOf(jittered, e.retryAfterMs ?: 0L).coerceAtMost(MAX_WAIT_MS)
    }

    /**
     * A lost connection is not a failed call: the run waits for the phone to be online again (a few seconds is the
     * usual case) and goes on from the step it was on, without spending an attempt. Two resumes, then the ordinary
     * retries with their own backoff.
     */
    const val NETWORK_RESUMES = 2
    const val RESUME_WAIT_MS = 60_000L

    /** Calls [block], retrying as above; [onRetry] runs before each wait. Throws the last [ModelException]. */
    suspend fun <T> call(onRetry: () -> Unit = {}, random: Random = Random.Default, block: suspend () -> T): T {
        var attempt = 0
        var resumes = 0
        while (true) {
            try {
                return block()
            } catch (e: ModelException) {
                // No status = the request never reached the server: a connection that dropped, not a refusal.
                if (e.status == null && resumes < NETWORK_RESUMES && !com.phoneuse.app.NetworkGate.online()) {
                    onRetry()
                    if (com.phoneuse.app.NetworkGate.awaitOnline(RESUME_WAIT_MS)) {
                        resumes++
                        attempt = 0
                        continue
                    }
                }
                if (!shouldRetry(e, attempt)) throw e
                onRetry()
                delay(delayMs(e, attempt, random))
                attempt++
            }
        }
    }

    /** What the user is told when a model call finally failed with [e]. */
    fun message(e: ModelException): String = when {
        // Already said in full by the plan route (planFailure), and it must not promise a reset or a quick retry.
        e.code == ModelException.PLAN_USAGE_LIMIT -> e.message.orEmpty()
        usageLimit(e) -> tr(
            "You've reached your model usage limit. Try again after it resets, or switch the model or sign-in in Settings.",
            "모델 사용 한도에 도달했어요. 한도가 초기화된 뒤 다시 시도하거나 설정에서 모델이나 로그인 방식을 바꿔 주세요.",
        )
        e.status == 429 -> tr("The model is busy (rate limited). Please try again in a moment.", "모델 요청이 너무 많아요(속도 제한). 잠시 후 다시 시도해 주세요.")
        contextOverflow(e) -> tr("This conversation got too long for the model. Please start a new chat.", "대화가 너무 길어져 모델이 처리할 수 없어요. 새 대화에서 다시 시도해 주세요.")
        e.failure == ModelFailure.NETWORK -> tr("Couldn't reach the model. Check your internet connection and try again.", "모델에 연결하지 못했어요. 인터넷 연결을 확인하고 다시 시도해 주세요.")
        e.failure == ModelFailure.TIMEOUT -> tr("The model didn't start answering in time. Please try again.", "모델이 제때 답을 시작하지 않아요. 다시 시도해 주세요.")
        e.failure == ModelFailure.STREAM_ENDED -> tr("The model's answer was cut off. Please try again.", "모델 응답이 중간에 끊겼어요. 다시 시도해 주세요.")
        e.failure == ModelFailure.STOPPED_EARLY -> {
            val why = e.code?.removePrefix("incomplete:")?.let { " ($it)" }.orEmpty()
            tr("The model stopped before finishing its answer$why. Please try again.", "모델이 답을 끝내기 전에 멈췄어요$why. 다시 시도해 주세요.")
        }
        e.failure == ModelFailure.BAD_RESPONSE -> tr("The model's answer couldn't be read. Please try again.", "모델 응답을 읽지 못했어요. 다시 시도해 주세요.")
        else -> tr("Model call failed: ${e.message}", "모델 호출 실패: ${e.message}")
    }

    private val USAGE_CODES = setOf("usage_limit_reached", "usage_not_included", "insufficient_quota")
}
