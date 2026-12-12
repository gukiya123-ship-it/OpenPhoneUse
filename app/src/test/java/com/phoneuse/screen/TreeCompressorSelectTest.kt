package com.phoneuse.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A shop screen with thousands of views: what one screen sends when it has more elements than the list carries.
 * Every control must survive, a price must survive, and the tail of the long list is what gets left out.
 */
class TreeCompressorSelectTest {
    private fun node(
        text: String? = null,
        cls: String = "android.widget.TextView",
        b: Bounds = Bounds(0, 0, 100, 100),
        clickable: Boolean = false,
        editable: Boolean = false,
        children: List<UiNode> = emptyList(),
    ) = UiNode(
        windowId = 1, path = emptyList(), className = cls, text = text,
        contentDescription = null, hint = null, viewId = null, bounds = b,
        clickable = clickable, editable = editable, checkable = false,
        password = false, children = children,
    )

    /** A product row: a container that repeats the name of the text under it, a price, and two buttons. */
    private fun row(i: Int, y: Int): UiNode {
        val name = node("상품 $i", b = Bounds(20, y, 700, y + 40))
        val price = node("${10_000 + i}원", b = Bounds(20, y + 40, 500, y + 80))
        val buy = node("담기", b = Bounds(800, y + 40, 1000, y + 80), clickable = true)
        val like = node("찜", b = Bounds(700, y, 800, y + 40), clickable = true)
        return node(cls = "android.widget.LinearLayout", b = Bounds(0, y, 1080, y + 90), children = listOf(name, price, like, buy))
    }

    private fun bigScreen(rows: Int): ScreenSnapshot {
        // Rows are packed tight, as a dense product grid is: 60 of them still fit on the screen.
        val kids = (0 until rows).map { row(it, 40 + it * 40) }
        val root = node(cls = "android.widget.LinearLayout", b = Bounds(0, 0, 1080, 2520), children = kids)
        return ScreenSnapshot("com.coupang.mobile", 1080, 2520, listOf(root))
    }

    @Test fun everyRowThatIsShownIsShownWhole() {
        val c = TreeCompressor.compress(bigScreen(60))
        // The list carries 140 lines; a row is four of them (name, price, 찜, 담기), so about 35 rows go in — and
        // each of them has its price and both of its controls, never buttons without the price they belong to.
        val controls = c.labels.values.count { it == "담기" || it == "찜" }
        val prices = c.labels.values.count { it.endsWith("원") }
        assertEquals(controls, prices * 2)
        assertTrue("only ${prices} prices", prices >= 30)
        assertTrue(c.text.contains("more elements omitted"))
    }

    @Test fun pricesAreKeptBeforeOrdinaryText() {
        // Many plain text lines and one price: the price stays even when the text quota is used up.
        // Plain words, no digit in them (a number in a line makes it worth keeping by itself).
        val texts = (0 until 200).map { node("설명" + (0xAC00 + it).toChar(), b = Bounds(0, 0, 500, 40)) }
        val price = node("42,900원", b = Bounds(0, 60, 500, 100))
        val root = node(cls = "android.widget.LinearLayout", b = Bounds(0, 0, 1080, 2520), children = texts + price)
        val c = TreeCompressor.compress(ScreenSnapshot("com.coupang.mobile", 1080, 2520, listOf(root)))
        assertTrue(c.text.contains("42,900원"))
    }

    @Test fun aContainerRepeatingItsChildIsDroppedOnce() {
        val echo = node(cls = "android.widget.FrameLayout", b = Bounds(0, 0, 1080, 90), children = listOf(row(0, 10)))
        val root = node(cls = "android.widget.LinearLayout", b = Bounds(0, 0, 1080, 2520), children = listOf(echo))
        val c = TreeCompressor.compress(ScreenSnapshot("com.coupang.mobile", 1080, 2520, listOf(root)))
        assertEquals(1, c.labels.values.count { it == "상품 0" })
    }

    @Test fun anOrdinaryScreenIsUntouched() {
        val root = node(cls = "android.widget.LinearLayout", b = Bounds(0, 0, 1080, 2520), children = listOf(row(0, 10)))
        val c = TreeCompressor.compress(ScreenSnapshot("com.coupang.mobile", 1080, 2520, listOf(root)))
        assertTrue(c.text.contains("[1] "))
        assertFalse(c.text.contains("omitted"))
    }
}
