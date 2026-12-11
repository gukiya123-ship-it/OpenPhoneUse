package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a streamed reply is cut into sentences for the call: a sentence is spoken as soon as it is complete, so the
 * first line is heard while the rest is still being written, and nothing is said twice. The opening piece leaves early
 * at a comma or a space (six characters in); every piece after it is a whole sentence.
 */
class CallStreamTest {
    @Test
    fun `a finished sentence is taken and the position moves past it`() {
        val text = "가격은 3만 2천원이에요. 배송은 내일 도착해요."
        val (pieces, next) = CallStream.take(text, 0)
        assertEquals(listOf("가격은 3만 2천원이에요.", "배송은 내일 도착해요."), pieces)
        assertEquals(text.length, next)
        assertTrue(CallStream.take(text, next).first.isEmpty())
    }

    @Test
    fun `a sentence still being written is left for the next read`() {
        val (pieces, next) = CallStream.take("가격은 3만원이고 배송은", 0)
        assertTrue(pieces.isEmpty())
        assertEquals(0, next)
        // The rest arrives: now the whole sentence is read.
        val full = "가격은 3만원이고 배송은 내일이에요. 그 밖에"
        val (later, after) = CallStream.take(full, 0)
        assertEquals(listOf("가격은 3만원이고 배송은 내일이에요."), later)
        assertEquals(full.indexOf("그"), after) // past the sentence and the space after it
    }

    @Test
    fun `a full stop inside a number does not end the sentence`() {
        val full = "지금은 v0.0.48이고 다음은 v0.0.49예요. 더 볼까요?"
        val (pieces, next) = CallStream.take(full, 0)
        assertEquals(listOf("지금은 v0.0.48이고 다음은 v0.0.49예요.", "더 볼까요?"), pieces)
        assertEquals(full.length, next)
    }

    @Test
    fun `a list number is not a sentence`() {
        val (pieces, _) = CallStream.take("1. 가격은 3만원이에요. 2. 배송은 내일이에요.", 0)
        assertEquals(listOf("1. 가격은 3만원이에요.", "2. 배송은 내일이에요."), pieces)
    }

    @Test
    fun `a question mark, an exclamation and a line break end a sentence`() {
        val text = "정말요? 네!\n바로 보내드릴게요"
        val (pieces, next) = CallStream.take(text, 0)
        assertEquals(listOf("정말요?", "네!"), pieces)
        assertEquals(8, next) // past "정말요? 네!" and the line break
        assertEquals("바로 보내드릴게요", CallStream.tail(text, next))
    }

    @Test
    fun `a closing quote belongs to the sentence it follows`() {
        val (pieces, _) = CallStream.take("\"내일 도착해요.\" 그리고 재고가 있어요.", 0)
        assertEquals(listOf("\"내일 도착해요.\"", "그리고 재고가 있어요."), pieces)
    }

    @Test
    fun `short but real sentences are each read`() {
        val (pieces, next) = CallStream.take("네. 알겠습니다. 바로 처리할게요.", 0)
        assertEquals(listOf("네.", "알겠습니다.", "바로 처리할게요."), pieces)
        assertEquals("네. 알겠습니다. 바로 처리할게요.".length, next)
    }

    @Test
    fun `the tail is what never got its full stop`() {
        val text = "먼저 확인할게요. 잠시만"
        val (_, next) = CallStream.take(text, 0)
        assertEquals("잠시만", CallStream.tail(text, next))
        assertEquals("", CallStream.tail(text, text.length))
    }

    @Test
    fun `a position past the end is safe`() {
        assertEquals(emptyList<String>(), CallStream.take("짧은 글", 99).first)
        assertEquals("", CallStream.tail("짧은 글", 99))
    }

    @Test
    fun `the opening piece leaves at a space once six characters are there`() {
        // The first sentence is still being written, and waiting for its full stop is the silence a call is losing.
        val text = "가격은 3만원이고 배송은 내일 도착해요"
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("가격은 3만원이고"), pieces)
        assertEquals(text.indexOf("배송"), next)
        // The rest of the sentence follows as one piece when it ends.
        val (rest, _) = CallStream.take(text + " 내일이에요.", next, first = false)
        assertEquals(listOf("배송은 내일 도착해요 내일이에요."), rest)
    }

    @Test
    fun `six characters are enough, fewer are not`() {
        // "지금 확인해" is exactly six, so the first sound starts on it; the piece is still a cut, not a word.
        val text = "지금 확인해 볼게요, 잠시만요"
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("지금 확인해"), pieces)
        assertEquals(text.indexOf("볼"), next)
        assertEquals(listOf("볼게요, 잠시만요."), CallStream.take(text + ".", next).first)
        // "네 말" is three: too short to be worth a synthesis, so the first piece waits for the sentence end.
        assertTrue(CallStream.take("네 말 알겠어요", 0, first = true).first.isEmpty())
    }

    @Test
    fun `the opening piece leaves at the first boundary once six characters are there`() {
        // A space and a comma are both a place a listener hears a small break: whichever comes first after six
        // characters is where the first synthesis starts, so the first word of the reply is a syllable away.
        val spaced = "배송은 내일 도착하는데, 취소는 안 돼요"
        val (pieces, next) = CallStream.take(spaced, 0, first = true)
        assertEquals(listOf("배송은 내일"), pieces)
        assertEquals(spaced.indexOf("도착"), next)
        // The rest waits for the sentence's end, comma and all: one synthesis, no seam in the middle of it.
        assertEquals(listOf("도착하는데, 취소는 안 돼요."), CallStream.take(spaced + ".", next).first)

        val comma = "도착예정일은, 내일이에요"
        val (atComma, after) = CallStream.take(comma, 0, first = true)
        assertEquals(listOf("도착예정일은,"), atComma)
        assertEquals(comma.indexOf("내일이에요"), after)
        assertEquals(listOf("내일이에요."), CallStream.take(comma + ".", after).first)
    }

    @Test
    fun `a comma in a later sentence does not cut it`() {
        // One synthesis per sentence: a comma is a seam in the sound and a second call into the engine.
        val text = "네. 배송은 내일 도착하는데, 취소는 안 돼요."
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("네.", "배송은 내일 도착하는데, 취소는 안 돼요."), pieces)
        assertEquals(text.length, next)
    }

    @Test
    fun `nothing leaves before the minimum, so a fragment is never a piece`() {
        assertTrue(CallStream.take("짧은 말, 그리고", 0, first = true).first.isEmpty())
        assertTrue(CallStream.take("응, 그래 그래서요", 0, first = true).first.isEmpty())
    }

    @Test
    fun `only the first piece may leave before its sentence ends`() {
        // A finished sentence, then a long one still being written: its words wait for the sentence's end.
        val text = "네. 그리고 내일 오전에 다시 확인해서 알려줄게요"
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("네."), pieces)
        assertEquals(3, next)
        assertTrue(CallStream.take(text, next, first = false).first.isEmpty())
        // A space never cuts a later piece even when the text is long.
        assertTrue(CallStream.take("네. 그리고 내일 오전에 다시 확인해서 알려줄게요 정말로", 3).first.isEmpty())
    }
}
