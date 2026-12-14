package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.WebSearchCall
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * CheaperInference kept cutting runs short: its stream dropped in the middle of an answer two turns in a row and the
 * step failed although the phone was online and a Gemini key was sitting in the app. This wrapper is the failsafe the
 * owner asked for — the chosen server still answers first, but two failures in a row move the run onto the Gemini key
 * at once, without a wait, and it stays there for the rest of the run.
 *
 * The rules are the same ones [FallbackModelClient] keeps, so a switch never says a word twice:
 * - Nothing streamed yet: the same request is sent to the fallback and its answer is the step's.
 * - Half an answer already shown: that answer is kept and the failure goes up as before.
 * - A context overflow or a usage limit is not a reason to switch: the other lane would fail (or refuse) the same way.
 * - Only a lost connection, a 5xx or a 429 counts toward [threshold]; a refusal of this request (bad input) is not
 *   repeated on another model.
 *
 * The run is told once, through [onSwitch], so the work log can say the step was answered by the failsafe.
 */
class GeminiFailsafeClient(
    private val primary: ModelClient,
    /** The lane the run answers on once it has switched (see [switched]); Gemini at its own model id. */
    val fallback: ModelClient,
    private val threshold: Int = DEFAULT_THRESHOLD,
    private val state: AtomicBoolean = AtomicBoolean(false),
    private val failures: AtomicInteger = AtomicInteger(0),
    private val onSwitch: (Throwable) -> Unit = {},
) : ModelClient {

    /** Whether this run already moved to the failsafe for good. */
    val switched: Boolean get() = state.get()

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn = send(instructions, input, tools, onTextDelta, null)

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
        onSearch: (WebSearchCall) -> Unit,
    ): ModelTurn = send(instructions, input, tools, onTextDelta, onSearch)

    private suspend fun send(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
        onSearch: ((WebSearchCall) -> Unit)?,
    ): ModelTurn {
        if (state.get()) return call(fallback, instructions, input, tools, onTextDelta, onSearch)
        var streamed = false
        try {
            val turn = call(
                primary, instructions, input, tools,
                { streamed = true; onTextDelta(it) },
                onSearch?.let { search -> { c: WebSearchCall -> streamed = true; search(c) } },
            )
            failures.set(0)
            return turn
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (streamed || !counts(e)) throw e
            if (failures.incrementAndGet() < threshold) throw e
            state.set(true)
            onSwitch(e)
            // 0 ms: the same request, the other key, in this very step.
            return call(fallback, instructions, input, tools, onTextDelta, onSearch)
        }
    }

    private suspend fun call(
        client: ModelClient,
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
        onSearch: ((WebSearchCall) -> Unit)?,
    ): ModelTurn = if (onSearch != null) {
        client.next(instructions, input, tools, onTextDelta, onSearch)
    } else {
        client.next(instructions, input, tools, onTextDelta)
    }

    /** A failure the other lane can plausibly answer better: a connection that never answered, a 5xx, a 429. */
    private fun counts(e: Throwable): Boolean {
        val m = e as? ModelException ?: return false
        if (ModelRetry.usageLimit(m) || ModelRetry.contextOverflow(m)) return false
        return m.status == null || m.status == 429 || m.status >= 500
    }

    companion object {
        /** Failures in a row before the run moves over. One failure is an accident; two is the server. */
        const val DEFAULT_THRESHOLD = 2
    }
}
