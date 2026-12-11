package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a streamed reply is cut into sentences for the call: a sentence is spoken as soon as it is complete, so the
 * first line is heard while the rest is still being written, and nothing is said twice.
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
        val full = "지금은 v0.0.47이고 다음은 v0.0.48이에요. 더 볼까요?"
        val (pieces, next) = CallStream.take(full, 0)
        assertEquals(listOf("지금은 v0.0.47이고 다음은 v0.0.48이에요.", "더 볼까요?"), pieces)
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
    fun `the opening piece leaves at a space once enough has arrived`() {
        // The first sentence is still being written, and waiting for its full stop is the silence a call is losing.
        val text = "가격은 3만원이고 배송은 내일 도착해요"
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("가격은 3만원이고 배송은"), pieces)
        assertEquals(text.indexOf("내일"), next)
        // The rest of the sentence follows as one piece when it ends.
        val (rest, _) = CallStream.take(text + " 내일이에요.", next, first = false)
        assertEquals(listOf("내일 도착해요 내일이에요."), rest)
    }

    @Test
    fun `a comma cuts a long sentence before its end is written`() {
        // No full stop yet: the piece leaves at the comma, so the voice starts while the sentence is still coming.
        val text = "배송은 내일 도착하는데, 취소는 안 돼요"
        val (pieces, next) = CallStream.take(text, 0)
        assertEquals(listOf("배송은 내일 도착하는데,"), pieces)
        assertEquals(text.indexOf("취소"), next)
        // Once the sentence ends, the rest is one piece.
        val (rest, _) = CallStream.take(text + ".", next)
        assertEquals(listOf("취소는 안 돼요."), rest)
    }

    @Test
    fun `nothing leaves before the minimum, so a fragment is never a piece`() {
        assertTrue(CallStream.take("짧은 말, 그리고", 0, first = true).first.isEmpty())
        assertTrue(CallStream.take("응, 그래", 0, first = true).first.isEmpty())
    }

    @Test
    fun `only the first piece may leave at a space`() {
        // A finished sentence, then a long one still being written: its words wait for a mark or a comma.
        val text = "네. 그리고 내일 오전에 다시 확인해서 알려줄게요"
        val (pieces, next) = CallStream.take(text, 0, first = true)
        assertEquals(listOf("네."), pieces)
        assertEquals(3, next)
        assertTrue(CallStream.take(text, next, first = false).first.isEmpty())
    }
}
