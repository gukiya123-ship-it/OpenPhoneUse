package com.phoneuse.cards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The receipt: what a multi-step task did, one line per choice, and the request that does it again. */
class ReceiptCardTest {
    private val card = ReceiptCard(
        title = "장보기",
        app = "쿠팡",
        lines = listOf(
            ReceiptLine("상품", "무선 이어폰"),
            ReceiptLine("수량", "1개"),
            ReceiptLine("배송", "내일 도착"),
        ),
        total = "₩42,900",
        rerun = "쿠팡에서 무선 이어폰 다시 주문해 줘",
    )

    @Test fun aReceiptNeedsATitleAnAppAndOneLine() {
        assertNull(card.validate())
        assertEquals("title이 비었어요", card.copy(title = " ").validate())
        assertEquals("app이 비었어요", card.copy(app = "").validate())
        assertTrue(card.copy(lines = emptyList()).validate()!!.startsWith("lines"))
        assertTrue(card.copy(lines = listOf(ReceiptLine("", "1"))).validate()!!.contains("label"))
        assertTrue(card.copy(lines = List(9) { ReceiptLine("a", "b") }).validate()!!.startsWith("lines"))
    }

    @Test fun itIsACardTheModelMayShowAndReadsBackUnchanged() {
        val parsed = CardJson.parse("""{"kind":"receipt","title":"장보기","app":"쿠팡","lines":[{"label":"상품","value":"무선 이어폰"}],"total":"₩42,900","rerun":"다시 주문해 줘"}""")
        assertTrue("$parsed", parsed is CardParse.Ok)
        val r = (parsed as CardParse.Ok).card as ReceiptCard
        assertEquals("₩42,900", r.total)
        assertEquals("다시 주문해 줘", r.rerun)
        assertNull(r.validate())
    }

    @Test fun theHistoryLineNamesTheChoicesAndTheRerun() {
        val line = CardJson.summary(card)
        assertTrue(line, line.contains("쿠팡"))
        assertTrue(line, line.contains("무선 이어폰"))
        assertTrue(line, line.contains("42,900"))
        assertTrue(line, line.contains("다시 실행"))
    }
}
