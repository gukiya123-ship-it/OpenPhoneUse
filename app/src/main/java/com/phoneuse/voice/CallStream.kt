package com.phoneuse.voice

/**
 * Where a streamed reply may be spoken: the sentences of the text as it arrives.
 *
 * A call does not wait for the whole answer. The reply is read as it is written, one finished sentence at a time, so
 * the user hears the first line a second after they stop talking instead of after the run has finished. This is the
 * cutting, kept separate from the speaking so it can be tested without a microphone: [take] returns the sentences
 * that are complete in the text so far, from a position the caller keeps, and where to go on from.
 *
 * A sentence ends at a full stop, question mark or exclamation mark (ASCII or full width), an ellipsis or a line
 * break — but only where a person would hear the end: a full stop between digits ("3.5", "v0.0.47", the "1." of a
 * numbered list) is part of what it sits in, and a closing quote or bracket after the mark belongs to the sentence
 * that just ended. A piece shorter than [MIN_PIECE] is not spoken on its own: it waits for the rest of the sentence,
 * because a lone mark read out mid-thought sounds like a glitch.
 */
object CallStream {
    /** A piece shorter than this waits for its sentence to continue; a sentence that is only a mark is no sentence. */
    const val MIN_PIECE = 2

    private const val MARKS = ".!?。？！…"
    private const val CLOSERS = ")\"'”’」』】*_~"

    /**
     * The complete sentences of [text] from [from], and the index to continue from. Text before [from] has already
     * been spoken; a partial sentence at the end is left for a later call.
     */
    fun take(text: String, from: Int): Pair<List<String>, Int> {
        val begin = from.coerceIn(0, text.length)
        val pieces = mutableListOf<String>()
        var start = begin
        var i = begin
        while (i < text.length) {
            val end = sentenceEnd(text, i)
            if (end < 0) {
                i++
                continue
            }
            val piece = text.substring(start, end).trim()
            if (piece.length >= MIN_PIECE) {
                pieces += piece
                start = end
            }
            // A piece too short to stand alone stays at the head of the next one.
            i = end
        }
        var next = start
        while (next < text.length && text[next].isWhitespace()) next++
        return pieces to maxOf(next, begin)
    }

    /** What is left of [text] after [from]: the last sentence that never got its full stop. */
    fun tail(text: String, from: Int): String =
        if (from >= text.length) "" else text.substring(from.coerceIn(0, text.length)).trim()

    /**
     * The index just past the sentence that ends at [i] (the mark and any closing quote or bracket), or -1 when [i]
     * is not the end of a sentence a listener would hear the end of.
     */
    fun sentenceEnd(text: String, i: Int): Int {
        val ch = text[i]
        if (ch == '\n') return i + 1
        if (ch !in MARKS) return -1
        // "3.5", "v0.0.47", "1. 가격": a full stop inside a number or after a list number is not an end.
        if (ch == '.' && i > 0 && text[i - 1].isDigit()) return -1
        if (ch == '.' && i + 1 < text.length && text[i + 1].isDigit()) return -1
        var j = i + 1
        while (j < text.length && text[j] in CLOSERS) j++
        // The mark has to be followed by a break (or the end of what has arrived) to be an end.
        return if (j >= text.length || text[j].isWhitespace()) j else -1
    }
}
