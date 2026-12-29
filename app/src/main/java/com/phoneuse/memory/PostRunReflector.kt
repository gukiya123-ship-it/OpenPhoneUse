package com.phoneuse.memory

/**
 * What one finished run taught the app, extracted without another model call: the task and how it ended, a rule
 * the user stated along the way, and the steps that went wrong with what got past them.
 *
 * Everything it writes is passed through [MemorySecrets.redact] first: a task summary may say that a code was
 * typed, never the code. A text that still holds a secret is dropped rather than stored. The text is a record of
 * what happened (a reference for a later task), never an instruction taken from a screen: the kinds it writes
 * ([MemoryKind.TASK], [MemoryKind.HABIT]) are labelled as such in the prompt.
 */
object PostRunReflector {
    /** One step of the run, as the chat shows it. */
    data class Step(val label: String, val ok: Boolean)

    /** A step that failed and, when it did, the step that got the run past it. */
    data class Failure(val step: String, val error: String, val fixedBy: String?)

    data class Input(
        val request: String,
        val summary: String?,
        /** finish said the task was done (false: it could not be done, or the run failed). */
        val ok: Boolean,
        val packageName: String? = null,
        val appLabel: String? = null,
        val steps: List<Step> = emptyList(),
        val failures: List<Failure> = emptyList(),
    )

    /** A pitfall to keep for an app: [task] names it, [steps] the "막힘: … → 통과: …" line. */
    data class Caution(val packageName: String, val task: String, val steps: String)

    data class Output(val memories: List<NewMemory>, val cautions: List<Caution>)

    private const val MAX_REQUEST = 70
    private const val MAX_SUMMARY = 150
    private const val MAX_RULE = 140

    fun reflect(input: Input, now: Long = System.currentTimeMillis()): Output {
        if (input.request.isBlank() && input.summary.isNullOrBlank()) return Output(emptyList(), emptyList())
        // Tags are persisted separately from the redacted task text and can be sent back to the model.
        val safeRequest = if (MemorySecrets.refusal(input.request) == null) MemorySecrets.redact(input.request) else ""
        val terms = MemoryText.terms(safeRequest).filterNot { it.any(Char::isDigit) }.take(4)
        val tags = MemoryStore.cleanTags((terms + input.appLabel?.let { MemoryText.terms(it) }.orEmpty()).joinToString(" "))
        val memories = ArrayList<NewMemory>()
        taskMemory(input, tags, now)?.let { memories += it }
        ruleMemory(input, tags, now)?.let { memories += it }
        val cautions = input.failures.filter { it.fixedBy != null }.take(2).mapNotNull { f ->
            val pkg = input.packageName ?: return@mapNotNull null
            val task = MemoryStore.clean(MemorySecrets.redact(f.step)).take(40)
            if (task.isBlank() || MemorySecrets.refusal(task) != null) return@mapNotNull null
            val line = AppTips.caution(f.step, f.fixedBy)
            val safe = MemorySecrets.redact(line)
            if (MemorySecrets.refusal(safe) != null) null else Caution(pkg, task, safe)
        }
        return Output(memories, cautions)
    }

    /** The run as a fact: what was asked (the request, or the summary's own start) and how it ended. */
    private fun taskMemory(input: Input, tags: String?, now: Long): NewMemory? {
        val summary = input.summary?.let { firstSentence(it) }?.take(MAX_SUMMARY)?.trim().orEmpty()
        val request = firstSentence(input.request).take(MAX_REQUEST).trim()
        val text = when {
            request.isNotBlank() && summary.isNotBlank() -> "‘$request’ 작업: $summary"
            summary.isNotBlank() -> summary
            else -> return null
        }
        // A card or resident number is not recorded at all; a code is masked and the task may be kept.
        if (MemorySecrets.hasAccountNumber(text)) return null
        val safe = MemorySecrets.redact(text.take(MemoryStore.MAX_TEXT))
        if (MemorySecrets.refusal(safe) != null) return null
        return NewMemory(
            text = safe,
            kind = MemoryKind.TASK,
            // A task that finished is a fact about this phone; one that failed is what the agent learned.
            confidence = if (input.ok) Confidence.SURE else Confidence.LEARNED,
            // A to-do-like sentence in the summary still belongs to the task's own record, not a new todo.
            importance = if (input.ok) IMPORTANCE_DONE else 0,
            tags = tags,
            packageName = input.packageName,
        )
    }

    /** A rule the user stated while asking ("앞으로는 …만", "항상 …"): a habit from then on. */
    private fun ruleMemory(input: Input, tags: String?, now: Long): NewMemory? {
        if (!MemorySecrets.statesRule(input.request)) return null
        val clause = input.request.split('.', '!', '?', '。', '\n').map { it.trim() }.firstOrNull { MemorySecrets.statesRule(it) } ?: return null
        if (MemorySecrets.hasAccountNumber(clause)) return null
        val text = MemorySecrets.redact(clause.take(MAX_RULE)).trim()
        if (text.length < 4 || MemorySecrets.refusal(text) != null) return null
        return NewMemory(text = text, kind = MemoryKind.HABIT, confidence = Confidence.SURE, importance = IMPORTANCE_RULE, tags = tags)
    }

    /** The first sentence of [text] without quotes (often the text that was sent or typed) and without line breaks. */
    fun firstSentence(text: String): String {
        val clean = text.replace(Regex("\"[^\"]*\"|“[^”]*”"), "…").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        val end = Regex("^.*?[.!?。](\\s|$)").find(clean)?.value?.trim()
        return end ?: clean
    }

    /** A finished task outranks an everyday fact when relevance ties. */
    const val IMPORTANCE_DONE = 40

    /** A rule the user stated outranks almost everything: it applies to every later run. */
    const val IMPORTANCE_RULE = 80
}
