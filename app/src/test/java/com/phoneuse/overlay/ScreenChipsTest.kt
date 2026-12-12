package com.phoneuse.overlay

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The screen magnifier: three chips read off the screen's own labels, not off the app's name. */
class ScreenChipsTest {
    private fun screen(pkg: String, vararg labels: String): com.phoneuse.screen.CompressedScreen {
        val kids = labels.mapIndexed { i, l ->
            UiNode(
                windowId = 1, path = emptyList(), className = "android.widget.TextView", text = l,
                contentDescription = null, hint = null, viewId = null, bounds = Bounds(0, i * 60, 1000, i * 60 + 50),
                clickable = false, editable = false, checkable = false, password = false, children = emptyList(),
            )
        }
        val root = UiNode(
            windowId = 1, path = emptyList(), className = "android.widget.LinearLayout", text = null,
            contentDescription = null, hint = null, viewId = null, bounds = Bounds(0, 0, 1080, 2400),
            clickable = false, editable = false, checkable = false, password = false, children = kids,
        )
        return TreeCompressor.compress(ScreenSnapshot(pkg, 1080, 2400, listOf(root)))
    }

    @Test fun aProductPageOffersThePriceFirst() {
        val c = screen("com.coupang.mobile", "무선 이어폰", "42,900원", "무료배송", "장바구니", "구매하기")
        val chips = ScreenChips.of("com.coupang.mobile", c.fullLabels.values)
        assertEquals(3, chips.size)
        assertEquals(ChipKind.LOWEST_PRICE, chips[0].kind)
    }

    @Test fun aChatOffersAReplyDraft() {
        val c = screen("com.kakao.talk", "민지", "내일 3시에 봐요", "답장", "전송")
        val chips = ScreenChips.of("com.kakao.talk", c.fullLabels.values)
        assertEquals(ChipKind.REPLY_DRAFT, chips[0].kind)
    }

    @Test fun anAppointmentScreenOffersTheCalendar() {
        val c = screen("com.naver.android.land", "예약 날짜", "출발 14:30", "도착 15:10")
        val chips = ScreenChips.of("com.naver.android.land", c.fullLabels.values)
        assertEquals(ChipKind.ADD_EVENT, chips[0].kind)
    }

    @Test fun aBlankScreenStillGivesThreeUsefulChips() {
        val c = screen("com.example.plain")
        val chips = ScreenChips.of("com.example.plain", c.fullLabels.values)
        assertEquals(3, chips.size)
        assertEquals(ChipKind.SCREEN_SUMMARY, chips[0].kind)
        assertEquals(ChipKind.DO_IT, chips[1].kind)
        assertTrue(chips.all { it.prompt.isNotBlank() })
    }

    @Test fun aReadingIsOnlyUsedForTheAppItWasTakenFrom() {
        val c = screen("com.coupang.mobile", "42,900원")
        ScreenChips.publish(c, now = 10_000L)
        val reading = ScreenChips.latest.value
        assertTrue(ScreenChips.fresh("com.coupang.mobile", reading, now = 20_000L) != null)
        assertFalse(ScreenChips.fresh("com.kakao.talk", reading, now = 20_000L) != null)
        // Past its life, the sheet falls back to the app's own chips.
        assertFalse(ScreenChips.fresh("com.coupang.mobile", reading, now = 10_000L + ScreenChips.FRESH_MS + 1) != null)
        ScreenChips.clear()
    }
}
