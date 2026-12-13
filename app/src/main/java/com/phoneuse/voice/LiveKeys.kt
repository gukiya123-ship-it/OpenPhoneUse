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
}
