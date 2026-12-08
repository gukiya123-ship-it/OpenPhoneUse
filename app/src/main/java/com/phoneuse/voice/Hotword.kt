package com.phoneuse.voice

/**
 * The wake phrase, apart from the listening so it can be checked without a microphone.
 *
 * The phrase is "웬디야" (Wendy): a name of its own, called out. A greeting in front of a name was what collided
 * with the phone's own assistant on a Galaxy — "헤이 웬디" carries the same "헤이" that "하이 빅스비" answers to,
 * so Bixby woke up instead — and the phrase now starts with the name alone. The name by itself ("웬디", "Wendy")
 * counts too: that is what a recognizer writes when it drops the ending of a two-syllable call.
 *
 * The recognizer returns a whole sentence with whatever spacing, punctuation or capitalisation it liked
 * ("웬디야!" / "Wendy."), so both sides are compared with everything but letters and digits dropped.
 */
object Hotword {
    /** The phrase as the app writes it to the user. */
    const val SPOKEN = "웬디야"

    /** The same phrase in English, as shown in the English strings and matched in an English transcript. */
    const val SPOKEN_EN = "Wendy"

    /**
     * Accepted, already compacted. Korean recognition writes the same name in a few ways ("왠디야", "왠디"),
     * and the English transcript is matched too so "Wendy" coming back in English still wakes it.
     */
    val PHRASES = listOf("웬디야", "왠디야", "웬디", "왠디", "wendy")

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
