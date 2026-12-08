package com.phoneuse.voice

/**
 * The wake phrase, apart from the listening so it can be checked without a microphone.
 *
 * The phrase is "헤이 웬디" (Hey Wendy): a name of its own. The app's name with a greeting in front ("하이 오픈폰")
 * was heard as the phone's own wake word ("하이 빅스비"), which then answered with Bixby instead.
 *
 * The recognizer returns a whole sentence with whatever spacing, punctuation or capitalisation it liked
 * ("헤이, 웬디." / "Hey Wendy"), so both sides are compared with everything but letters and digits dropped.
 */
object Hotword {
    /**
     * Accepted, already compacted. Korean recognition writes the same two words in a few ways ("헤이왠디",
     * "해이웬디"), and the English transcript is matched too so "Hey Wendy" coming back in English still wakes it.
     */
    val PHRASES = listOf("헤이웬디", "헤이왠디", "해이웬디", "heywendy", "heywendi")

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
