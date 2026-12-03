package com.phoneuse.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupGuardTest {
    private val full = Bounds(0, 0, 1080, 2400)

    private fun node(
        text: String? = null,
        desc: String? = null,
        b: Bounds = Bounds(0, 0, 200, 100),
        clickable: Boolean = false,
        cls: String? = "android.view.View",
        children: List<UiNode> = emptyList(),
    ) = UiNode(
        windowId = 1, path = emptyList(), className = cls, text = text,
        contentDescription = desc, hint = null, viewId = null, bounds = b,
        clickable = clickable, children = children,
    )

    private fun window(vararg kids: UiNode, b: Bounds = full, id: Int = 1) = UiNode(
        windowId = id, path = emptyList(), className = "android.widget.FrameLayout", text = null,
        contentDescription = null, hint = null, viewId = null, bounds = b, children = kids.toList(),
    )

    private fun snap(vararg roots: UiNode) =
        ScreenSnapshot("com.example.shop", 1080, 2400, roots.toList())

    private fun closeButton(label: String, b: Bounds = Bounds(940, 60, 1040, 160)) =
        node(text = label, b = b, clickable = true, cls = "android.widget.ImageButton")

    @Test fun fullScreenAdIsFoundAndNamedInTheHeader() {
        val close = closeButton("닫기")
        val screen = snap(
            window(
                node(text = "(광고) 오늘만 특가", b = Bounds(0, 200, 1080, 400)),
                node(text = "지금 설치", b = Bounds(200, 1800, 880, 1920), clickable = true),
                close,
            ),
        )
        val popup = PopupGuard.find(screen)
        assertNotNull(popup)
        assertEquals(PopupGuard.Kind.AD, popup!!.kind)
        assertSame(close, popup.close)

        val c = TreeCompressor.compress(screen)
        val header = c.text.lines().first()
        assertTrue(header, header.contains("POPUP (ad/promo)"))
        val index = c.elements.entries.first { it.value === close }.key
        assertTrue(header, header.contains("[$index] \"닫기\""))
        assertTrue(c.text.contains("popup-close"))
    }

    @Test fun skipControlWinsOverPlainClose() {
        val close = closeButton("닫기")
        val forever = closeButton("오늘 하루 보지 않기", Bounds(100, 2100, 700, 2200))
        val screen = snap(window(node(text = "(광고) 쿠폰 이벤트", b = Bounds(0, 300, 1080, 500)), close, forever))
        val popup = PopupGuard.find(screen)!!
        assertSame(forever, popup.close)
        assertEquals("오늘 하루 보지 않기", popup.label)
    }

    @Test fun skipOnlyInterstitialIsFound() {
        val skip = closeButton("건너뛰기", Bounds(820, 2200, 1040, 2300))
        val screen = snap(window(node(text = "새로운 기능을 만나보세요", b = Bounds(0, 400, 1080, 600)), skip))
        val popup = PopupGuard.find(screen)!!
        assertEquals(PopupGuard.Kind.INTERSTITIAL, popup.kind)
        assertSame(skip, popup.close)
    }

    @Test fun smallWindowOverTheAppIsFound() {
        val close = closeButton("닫기", Bounds(900, 900, 1000, 1000))
        val base = window(node(text = "장바구니", b = Bounds(0, 100, 400, 200)), b = full, id = 1)
        val popupRoot = window(
            node(text = "이벤트 참여하고 쿠폰 받기", b = Bounds(100, 600, 980, 760)),
            close,
            b = Bounds(60, 500, 1020, 1500),
            id = 2,
        )
        val popup = PopupGuard.find(snap(base, popupRoot))!!
        assertEquals(PopupGuard.Kind.AD, popup.kind)
        assertSame(close, popup.close)
    }

    @Test fun splitScreenIsNotAPopup() {
        val left = window(node(text = "메모", b = Bounds(0, 100, 500, 200)), b = Bounds(0, 0, 540, 2400), id = 1)
        val right = window(
            node(text = "이벤트 쿠폰", b = Bounds(560, 200, 1060, 400)),
            closeButton("닫기", Bounds(900, 900, 1000, 1000)),
            b = Bounds(540, 0, 1080, 2400),
            id = 2,
        )
        // The two windows sit side by side; neither covers the other.
        assertNull(PopupGuard.find(snap(left, right)))
    }

    @Test fun aTaskDialogIsNotAPopup() {
        // A bottom sheet the task itself opened: "결제하기" with a plain X, no offer and no skip label.
        val screen = snap(
            window(
                node(text = "주문 금액 12,000원", b = Bounds(0, 1600, 1080, 1700)),
                node(text = "결제하기", b = Bounds(100, 2000, 980, 2100), clickable = true),
                closeButton("닫기", Bounds(940, 1500, 1040, 1600)),
            ),
        )
        assertNull(PopupGuard.find(screen))
    }

    @Test fun aLabelInsideAClickableRowClosesByTheRow() {
        val label = node(text = "닫기", b = Bounds(930, 610, 1010, 690))
        val row = node(b = Bounds(900, 580, 1040, 720), clickable = true, children = listOf(label))
        val screen = snap(
            window(
                node(text = "(광고)", b = Bounds(0, 100, 200, 160)),
                row,
            ),
        )
        val popup = PopupGuard.find(screen)!!
        assertSame(row, popup.close)
    }

    @Test fun aLongEventArticleIsNotAPopup() {
        val article = (1..20).joinToString(" ") { "이벤트 안내 문단 $it" }
        val screen = snap(window(node(text = article, b = Bounds(0, 200, 1080, 1600))))
        assertNull(PopupGuard.find(screen))
    }

    @Test fun aCheckoutIsNeverAnInterruption() {
        // A payment sheet that mentions a coupon and offers a plain close: the task's own step, left alone.
        val screen = snap(
            window(
                node(text = "쿠폰 적용", b = Bounds(0, 1500, 400, 1560)),
                node(text = "결제 금액 12,000원", b = Bounds(0, 1700, 1080, 1780)),
                node(text = "결제하기", b = Bounds(100, 2000, 980, 2100), clickable = true),
                closeButton("닫기", Bounds(940, 1400, 1040, 1500)),
            ),
        )
        assertNull(PopupGuard.find(screen))
    }

    @Test fun noPopupKeepsTheHeaderAsBefore() {
        val c = TreeCompressor.compress(snap(window(node(text = "홈", b = Bounds(0, 100, 200, 200)))))
        assertEquals("app: com.example.shop | screen 1080x2400", c.text.lines().first())
        assertNull(c.popup)
    }

    @Test fun dismissLabelsAreRecognizedButCancelIsNot() {
        assertTrue(PopupGuard.isDismissLabel("닫기"))
        assertTrue(PopupGuard.isDismissLabel(" X "))
        assertTrue(PopupGuard.isDismissLabel("Close"))
        assertTrue(PopupGuard.isDismissLabel("오늘 그만 보기"))
        assertTrue(!PopupGuard.isDismissLabel("취소"))
        assertTrue(!PopupGuard.isDismissLabel("확인"))
        assertTrue(!PopupGuard.isDismissLabel("장바구니 담기"))
        assertTrue(!PopupGuard.isDismissLabel(""))
    }

    @Test fun skipLabelsAreOnlyInterruptionWords() {
        assertTrue(PopupGuard.skipLabel("나중에"))
        assertTrue(PopupGuard.skipLabel("Skip"))
        assertTrue(!PopupGuard.skipLabel("닫기"))
    }
}
