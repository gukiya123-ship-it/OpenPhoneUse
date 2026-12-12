package com.phoneuse.voice

/**
 * The wake phrase, apart from the listening so it can be checked without a microphone.
 *
 * The phrase is "데이지야": the app's own name, called out. A greeting in front of it is not required — on a Galaxy
 * the greeting's "헤이" is what the phone's own assistant answers to ("하이 빅스비"), so the phrase starts with the
 * name alone. Variants are still accepted so a phrase that is said naturally is not lost: the name by itself
 * ("데이지") is what a recognizer writes when it drops the ending of a three-syllable call, "하이 데이지" /
 * "헤이 데이지" / "Hi Daisy" are accepted when that is what came back, and the English transcript ("Daisy") is
 * matched too.
 *
 * The recognizer returns a whole sentence with whatever spacing, punctuation or capitalisation it liked
 * ("데이지야!" / "Daisy."), so both sides are compared with everything but letters and digits dropped.
 */
object Hotword {
    /** The phrase as the app writes it to the user. */
    const val SPOKEN = "데이지야"

    /** The same phrase in English, as shown in the English strings and matched in an English transcript. */
    const val SPOKEN_EN = "Daisy"

    /**
     * Accepted, already compacted (letters and digits only, lowercased). Korean recognition writes this name in many
     * ways — the ending dropped, the middle vowel flattened, the ㅈ heard as ㅅ or ㅊ, an extra syllable — and English
     * recognition writes "Daisy". v0.0.52 adds the misspellings the owner's phone actually produced while the
     * notification said it was listening ("데이지"/"데이지야" were recognised as 데지, 다이지, 데이즈, 데이지아, 데이쥐,
     * 데이시 and nothing woke). Each one is three syllables of the name and never an everyday Korean word, so an
     * ordinary sentence does not wake it; a greeting in front ("하이 데이지") still reduces to one of these.
     */
    val PHRASES = listOf(
        // The name as it is written, with and without the vocative ending.
        "데이지야", "데이지",
        // The ending or the first vowel dropped.
        "데지야", "데지", "대이지야", "대이지", "디이지", "데이즈",
        // A syllable added or the 받침 heard instead of the vowel.
        "데이지아", "데이지어", "데이쥐", "데이시", "데이치", "다이지", "다이지야",
        // English, and the app's own name in English letters.
        "daisy", "deiji", "daisyya",
    )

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
