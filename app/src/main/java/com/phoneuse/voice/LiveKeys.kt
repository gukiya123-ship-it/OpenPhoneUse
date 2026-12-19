package com.phoneuse.voice

/**
 * The Gemini Live keys, as the settings field holds them: one key, or several separated by a comma, a semicolon or a
 * new line. A call uses the first and moves to the next only when that one is used up, so a free key's daily limit no
 * longer ends the call's real-time voice for the day.
 *
 * Kept pure, without Android types, so the rotation can be checked by a unit test: [parse], [quota], [next].
 */
object LiveKeys {
    /** Every key in [raw], in the order the user wrote them, without spaces or repeats. */
    fun parse(raw: String): List<String> = raw
        .split(',', ';', '\n', '\r')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** The key as the settings row may show it: the last four characters, everything before hidden. */
    fun masked(key: String): String = if (key.length <= 4) "••••" else "••••" + key.takeLast(4)

    /** "3개 저장됨" — how many keys the field holds, for the settings row. */
    fun count(raw: String): Int = parse(raw).size

    /**
     * Whether a Live error means this key is out of quota rather than broken: the server says `RESOURCE_EXHAUSTED`
     * (gRPC) or 429 / quota / rate-limit (HTTP or the message text). Those are the errors another key may survive.
     */
    fun quota(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return "resource_exhausted" in text ||
            "429" in text ||
            "quota" in text ||
            "rate limit" in text ||
            "rate-limit" in text ||
            "exceeded" in text
    }

    /**
     * [existing] keys with any of [seed] that are missing added at the end: an update that carries a new key list adds
     * the new keys to an install that already saved some, and never drops or reorders what the user has.
     */
    fun merge(existing: String, seed: String): String {
        val have = parse(existing)
        val add = parse(seed).filterNot { it in have }
        return (have + add).joinToString("\n")
    }

    /** The key after [index], wrapping to the first: a call that has tried them all starts over only when told to. */
    fun next(index: Int, size: Int): Int = if (size <= 0) 0 else (index + 1) % size

    /**
     * The two shapes Google's Gemini API keys come in (v0.0.80): classic AI Studio keys start with `AIza`, and the
     * newer keys Google began issuing for the Live API start with `AQ.` (a dot inside the prefix). Both are allowed
     * by the settings field and by the key check; nothing in this app refuses a key for the old prefix alone.
     */
    val PREFIXES: List<String> = listOf("AIza", "AQ.")

    /** Whether [key] looks like a Gemini API key: a known prefix, 20-200 characters, no whitespace. */
    fun valid(key: String): Boolean {
        val k = key.trim()
        if (k.length !in 20..200) return false
        if (k.any { it.isWhitespace() }) return false
        return PREFIXES.any { k.startsWith(it) }
    }

    /** The keys in [raw] that do not look like a Gemini API key (empty when every one is fine or the field is blank). */
    fun invalid(raw: String): List<String> = parse(raw).filterNot { valid(it) }

    /** Whether every key in [raw] is accepted (blank counts as accepted: the field is optional). */
    fun allValid(raw: String): Boolean = invalid(raw).isEmpty()

    /** The settings field's placeholder: both key shapes are accepted. */
    const val PLACEHOLDER = "AIza… 또는 AQ.… (한 줄에 하나씩)"
}
