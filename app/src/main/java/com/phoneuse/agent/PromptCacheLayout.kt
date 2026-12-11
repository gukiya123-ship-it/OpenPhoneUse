package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.model.Usage
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Keeps the prompt of a run cache-friendly: the part the model has already seen keeps its exact bytes, and everything
 * that changes (the time, the harness plan, what to avoid, a saved shortcut, the steering of the moment) is added at
 * the END of the input, in one order that never moves.
 *
 * Why it matters: the provider caches the prefix of the request (instructions, tool schemas, conversation so far) and
 * bills a cache hit at a fraction of the price and, more importantly here, of the latency. The worker model is the
 * fast one, but every step still sends the whole conversation; a prefix that changes between steps (a note inserted
 * before it, an item edited in place) throws that cache away and makes every step start from cold. So this order is
 * kept:
 *
 * 1. the instructions (byte-identical for the whole run; see [AgentPrompt.build]);
 * 2. the tool list (identical for the whole run; delegate stays listed even after it fails);
 * 3. the conversation, oldest first, only ever appended to;
 * 4. the dynamic tail: the fixed notes of this run ([tail]) first, then each step's results and screens as they come.
 *
 * The tail is written once per run (or once per note), never rewritten, so the items before it are never touched.
 */
object PromptCacheLayout {
    /**
     * The per-run notes, in this order, joined into one developer message: the harness plan, what to avoid in this
     * app, a direct route for this request, the time the run started. Null/blank parts are left out; null when there
     * is nothing to say.
     */
    fun tail(vararg parts: String?): String? {
        val body = parts.mapNotNull { it?.trim()?.takeIf { p -> p.isNotEmpty() } }.joinToString("\n\n")
        return body.ifBlank { null }
    }

    /** Adds [note] at the very end of [input]; nothing when it is blank. */
    fun append(input: MutableList<InputItem>, note: String?) {
        val text = note?.trim().orEmpty()
        if (text.isEmpty()) return
        input += InputItem.DeveloperText(text)
    }

    /**
     * "[Now] Friday 2026-12-11 09:41 (Asia/Seoul)" for [atMs], so a run knows the date without a tool call. The day
     * name is English like the rest of the model-facing notes, whatever the phone language is.
     */
    fun nowNote(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val at = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(atMs), zone)
        val text = at.format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm", java.util.Locale.ENGLISH))
        return "[Now] $text (${zone.id})"
    }

    /** Whether [after] starts with every item of [before], unchanged: the prompt cache still hits up to here. */
    fun prefixKept(before: List<InputItem>, after: List<InputItem>): Boolean =
        before.size <= after.size && before.indices.all { before[it] == after[it] }

    /**
     * One run's cache use, from the usage of each model call: how much of the input the provider served from its
     * cache. It is logged per step (see [StepTimings.cachedTokens]) and as one line at the end of the run, so the
     * harness can be judged on the phone: a run whose hit rate collapses is a run that rewrites its prefix.
     */
    class CacheTracker {
        var calls: Int = 0
            private set
        var inputTokens: Int = 0
            private set
        var cachedTokens: Int = 0
            private set

        fun add(usage: Usage?) {
            usage ?: return
            calls++
            inputTokens += usage.inputTokens
            cachedTokens += usage.cachedTokens.coerceIn(0, usage.inputTokens)
        }

        /** Cached share of the input, 0 to 1; 0 when the provider sent no token counts. */
        val hitRate: Double get() = if (inputTokens <= 0) 0.0 else cachedTokens.toDouble() / inputTokens

        /** The share as a whole percent, -1 when the provider sent no token counts. */
        val hitPercent: Int get() = if (inputTokens <= 0) -1 else (hitRate * 100).toInt()

        /** One line for the run log; null when no call carried token counts. */
        fun line(): String? {
            if (inputTokens <= 0) return null
            return "prompt cache $hitPercent% ($cachedTokens of $inputTokens input tokens over $calls calls)"
        }

        fun reset() {
            calls = 0
            inputTokens = 0
            cachedTokens = 0
        }
    }
}
