package com.phoneuse.voice

/**
 * The wake phrase, apart from the listening so it can be checked without a microphone.
 *
 * The recognizer returns a whole sentence with whatever spacing, punctuation or capitalisation it liked
 * ("하이, 오픈 폰." / "Hi OpenPhone"), so both sides are compared with everything but letters and digits
 * dropped. The short form is enough on its own: the phrase and the app's name are the same word, and saying
 * "오픈폰" alone is exactly how the app is called.
 */
object Hotword {
    /** Accepted, already compacted. "오픈폰" also covers "하이 오픈폰". */
    val PHRASES = listOf("오픈폰", "openphone")

    /** Letters and digits only, lowercased: what the comparison runs on. */
    fun compact(heard: String): String = buildString(heard.length) {
        for (ch in heard) if (ch.isLetterOrDigit()) append(ch.lowercaseChar())
    }

    /** True when what was heard holds the wake phrase. */
    fun matches(heard: String): Boolean {
        if (heard.isBlank()) return false
        val squashed = compact(heard)
        return PHRASES.any { squashed.contains(it) }
    }

    /** The language the loop listens in: the phrase is Korean, so Korean is recognised even on an English phone. */
    const val LANGUAGE_TAG = "ko-KR"
}
