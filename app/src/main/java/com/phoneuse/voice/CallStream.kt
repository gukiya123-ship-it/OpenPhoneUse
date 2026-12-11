package com.phoneuse.voice

/**
 * Where a streamed reply may be spoken: the sentences of the text as it arrives.
 *
 * A call does not wait for the whole answer. The reply is read as it is written, one finished sentence at a time, so
 * the user hears the first line a second after they stop talking instead of after the run has finished. This is the
 * cutting, kept separate from the speaking so it can be tested without a microphone: [take] returns the pieces that
 * are complete in the text so far, from a position the caller keeps, and where to go on from.
 *
 * A sentence ends at a full stop, question mark or exclamation mark (ASCII or full width), an ellipsis or a line
 * break — but only where a person would hear the end: a full stop between digits ("3.5", "v0.0.49", the "1." of a
 * numbered list) is part of what it sits in, and a closing quote or bracket after the mark belongs to the sentence
 * that just ended. A piece shorter than [MIN_PIECE] is not spoken on its own: it waits for the rest of the sentence,
 * because a lone mark read out mid-thought sounds like a glitch.
 *
 * One more cut exists, and only for the start of a reply: a model writes its first sentence over a second or two, and
 * waiting for its full stop is exactly the silence a call is trying to lose. Once [EAGER_MIN] characters have arrived,
 * the first piece is cut at the first comma or space and read — six characters is a word or two, so the voice starts on
 * the opening words while the rest of the sentence is still being written.
 *
 * Every piece after that is a whole sentence. A comma in the middle of the reply is not a cut any more: each cut costs
 * an extra synthesis of its own and a seam between two pieces, and a reply that is spoken in few pieces is what a
 * listener hears as one continuous answer.
 */
object CallStream {
    /** A piece shorter than this waits for its sentence to continue; a sentence that is only a mark is no sentence. */
    const val MIN_PIECE = 2

    /**
     * How much text has to be there before the opening piece is cut at a comma or a space rather than at a sentence
     * end: a word or two, enough to be worth a synthesis of its own. Six characters into a Korean reply is the first
     * few syllables, so the first sound starts while the model is still writing that sentence.
     */
    const val EAGER_MIN = 6

    private const val MARKS = ".!?。？！…"
    private const val CLOSERS = ")\"'”’」』】*_~"
    private const val COMMAS = ",，、"

    /**
     * The pieces of [text] that can be spoken now, starting at [from], and the index to go on from. Text before [from]
     * has already been spoken or handed over; a partial sentence at the end is left for a later call.
     *
     * [first] says nothing of this reply has been spoken yet, which allows the opening piece to be cut at a comma or a
     * space; every piece after it waits for its sentence to end.
     */
    fun take(text: String, from: Int, first: Boolean = false): Pair<List<String>, Int> {
        val begin = from.coerceIn(0, text.length)
        val pieces = mutableListOf<String>()
        var start = begin
        var i = begin
        var opening = first
        while (i < text.length) {
            val end = sentenceEnd(text, i)
            if (end < 0) {
                // Not a sentence end: the opening piece may still leave at a comma or a space, so the first words are
                // heard while the first sentence is still being written.
                val cut = eagerCut(text, start, i, opening && pieces.isEmpty())
                if (cut > 0) {
                    val piece = text.substring(start, cut).trim()
                    if (piece.length >= MIN_PIECE) {
                        pieces += piece
                        start = cut
                        opening = false
                    }
                }
                i++
                continue
            }
            val piece = text.substring(start, end).trim()
            if (piece.length >= MIN_PIECE) {
                pieces += piece
                start = end
                opening = false
            }
            // A piece too short to stand alone stays at the head of the next one.
            i = end
        }
        var next = start
        while (next < text.length && text[next].isWhitespace()) next++
        return pieces to maxOf(next, begin)
    }

    /**
     * Where the piece that began at [start] should be cut at [i] although its sentence goes on, or -1 when it should
     * not: a comma or a space once [EAGER_MIN] characters have arrived, and only while nothing has been spoken yet.
     */
    private fun eagerCut(text: String, start: Int, i: Int, opening: Boolean): Int {
        if (!opening) return -1
        if (i - start < EAGER_MIN) return -1
        val ch = text[i]
        if (ch in COMMAS) return i + 1
        // The space belongs to neither piece; a piece that would be only a mark is no piece (checked by the caller).
        if (ch == ' ') return i
        return -1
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
        // "3.5", "v0.0.49", "1. 가격": a full stop inside a number or after a list number is not an end.
        if (ch == '.' && i > 0 && text[i - 1].isDigit()) return -1
        if (ch == '.' && i + 1 < text.length && text[i + 1].isDigit()) return -1
        var j = i + 1
        while (j < text.length && text[j] in CLOSERS) j++
        // The mark has to be followed by a break (or the end of what has arrived) to be an end.
        return if (j >= text.length || text[j].isWhitespace()) j else -1
    }
}
