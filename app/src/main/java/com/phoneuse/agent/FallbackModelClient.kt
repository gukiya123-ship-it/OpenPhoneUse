package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelException
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import com.phoneuse.model.WebSearchCall
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The main agent's two lanes: a direct Gemini call answers first, and the provider the user chose answers the moment
 * that lane says no — a 429 from the free tier's rate limit, a 5xx, a bad key, a dropped connection, a reply the app
 * cannot read. The step itself does not change; the next call is the same call, one lane over, so a free Gemini key
 * makes a run faster and its absence, its limit or its failure costs nothing.
 *
 * The rules that keep it from causing trouble of its own:
 * - The switch is for the rest of the run ([switched], shared by every level client of that run): hopping between two
 *   models mid-task would throw away a reading of the screen the other one had built up, at a step each time.
 * - Only before the first streamed character ([onTextDelta] or a search). Once half an answer is on the screen, that
 *   answer is kept and the failure goes up as before, so no word is ever said twice.
 * - A context overflow is not a reason to switch: the run has to shorten its own input either way, and the fallback
 *   would fail the same way.
 */
class FallbackModelClient(
    private val primary: ModelClient,
    private val fallback: ModelClient,
    /** Shared by one run's clients: once any of them moved over, they all stay over ([switched]). */
    private val state: AtomicBoolean = AtomicBoolean(false),
    /** Told once, when the run moves over (a log line; never shown to the user). */
    private val onSwitch: (Throwable) -> Unit = {},
) : ModelClient {

    /** Whether this run has moved to [fallback] for good. */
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
        if (switched) return call(fallback, instructions, input, tools, onTextDelta, onSearch)
        var streamed = false
        try {
            return call(
                primary, instructions, input, tools,
                { streamed = true; onTextDelta(it) },
                onSearch?.let { search -> { c: WebSearchCall -> streamed = true; search(c) } },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Nothing has been said yet and the other lane can answer: switch and send the same request there.
            if (streamed || !fallsBack(e)) throw e
            state.set(true)
            onSwitch(e)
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

    private fun fallsBack(e: Throwable): Boolean = when (e) {
        is CancellationException -> false
        is ModelException -> !isOverflow(e)
        // A connection that broke, a reply that could not be read: the other lane may do better.
        else -> true
    }

    private fun isOverflow(e: ModelException): Boolean =
        e.code == "context_length_exceeded" ||
            e.message.orEmpty().contains("context_length_exceeded") ||
            e.message.orEmpty().contains("maximum context length", ignoreCase = true) ||
            e.message.orEmpty().contains("exceeds the context window", ignoreCase = true)
}
