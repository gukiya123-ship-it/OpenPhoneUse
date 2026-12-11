package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.PopupGuard
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The local click that needs no model call. It is taken only where the screen leaves no doubt, and never on a
 * screen that talks about money, a send or a deletion.
 */
class LocalUiStepTest {
    private fun button(label: String, id: Int = 1, clickable: Boolean = true) = UiNode(
        windowId = 1, path = listOf(id), className = "android.widget.Button", text = label,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, 100 * id, 900, 100 * id + 80), clickable = clickable,
    )

    private fun screen(
        text: String,
        nodes: List<UiNode>,
        popup: PopupGuard.Popup? = null,
        packageName: String = "com.example.app",
    ): CompressedScreen {
        val elements = LinkedHashMap<Int, UiNode>()
        val labels = LinkedHashMap<Int, String>()
        nodes.forEachIndexed { i, node ->
            elements[i] = node
            labels[i] = node.text ?: node.contentDescription ?: ""
        }
        return CompressedScreen(text, elements, labels, packageName, labels, 1080, 2400, popup = popup)
    }

    @Test fun aPopupsSkipControlIsClickedLocally() {
        val close = button("오늘 그만 보기")
        val popup = PopupGuard.Popup(PopupGuard.Kind.AD, close, "오늘 그만 보기")
        val hit = LocalUiStep.find(screen("오늘 그만 보기 (광고)", listOf(close), popup))
        assertEquals(LocalUiStep.Hit.Kind.POPUP, hit?.kind)
        assertEquals(close, hit?.node)
    }

    @Test fun aCancelControlIsNeverClicked() {
        val cancel = button("취소")
        assertFalse(LocalUiStep.closeLabel("취소"))
        assertFalse(LocalUiStep.closeLabel("Cancel"))
        // A payment sheet's cancel is the task's own dialog, not an interruption.
        assertNull(LocalUiStep.find(screen("카드 정보 취소", listOf(cancel))))
    }

    @Test fun aPermissionDialogGrantsWhileInUse() {
        val allow = button("앱 사용 중에만 허용")
        val deny = button("허용 안 함", id = 2)
        val text = "사진 및 동영상에 액세스하도록 허용하시겠습니까? 앱 사용 중에만 허용 허용 안 함"
        val hit = LocalUiStep.find(screen(text, listOf(allow, deny)))
        assertEquals(LocalUiStep.Hit.Kind.PERMISSION, hit?.kind)
        assertEquals(allow, hit?.node)
        // The deny option is never the grant.
        assertFalse(LocalUiStep.grantLabel("허용 안 함"))
        assertFalse(LocalUiStep.grantLabel("Don't allow"))
        assertTrue(LocalUiStep.grantLabel("허용"))
        assertTrue(LocalUiStep.grantLabel("Allow"))
    }

    @Test fun twoGrantsAreNotAChoiceTheAppMayMake() {
        val a = button("허용")
        val b = button("한 번만 허용", id = 2)
        assertNull(LocalUiStep.find(screen("권한 허용", listOf(a, b))))
    }

    @Test fun anIntroPagesOnlyWayOnIsClickedLocally() {
        val next = button("다음")
        val hit = LocalUiStep.find(screen("새로운 기능을 소개합니다", listOf(next)))
        assertEquals(LocalUiStep.Hit.Kind.CONTINUE, hit?.kind)
        // 건너뛰기 beside 다음 is still a page whose way on is clear, but not the skip itself.
        val skip = button("건너뛰기", id = 2)
        assertEquals(LocalUiStep.Hit.Kind.CONTINUE, LocalUiStep.find(screen("환영합니다", listOf(next, skip)))?.kind)
    }

    @Test fun aScreenWithManyControlsAndTwoNextsIsLeftToTheModel() {
        val next = button("다음")
        val other = button("프로필 설정", id = 2)
        assertNull(LocalUiStep.find(screen("설정", listOf(next, other))))
        // Three controls and a 다음: a real screen, not an intro.
        val many = listOf(button("다음"), button("a", 2), button("b", 3))
        assertNull(LocalUiStep.find(screen("메뉴", many)))
        // Two 다음 labels: which one is the way on is the model's call.
        assertNull(LocalUiStep.find(screen("선택", listOf(button("다음"), button("다음", 2)))))
    }

    @Test fun nothingIsClickedOnAScreenAboutMoneyOrSending() {
        for (dangerous in listOf("결제하기 전에 확인하세요", "구매하시겠습니까?", "송금할 금액", "삭제하시겠습니까?", "메시지를 보내기")) {
            val next = button("다음")
            assertNull(dangerous, LocalUiStep.find(screen(dangerous, listOf(next))))
        }
        assertTrue(LocalUiStep.dangerous("ORDER TOTAL"))
        assertTrue(LocalUiStep.dangerous("delete this"))
        assertFalse(LocalUiStep.dangerous("새로운 기능을 소개합니다"))
    }

    @Test fun anUnlabelledControlIsNeverClicked() {
        val icon = UiNode(
            windowId = 1, path = listOf(0), className = "android.widget.ImageView", text = null,
            contentDescription = null, hint = null, viewId = null, bounds = Bounds(900, 40, 1040, 180), clickable = true,
        )
        assertNull(LocalUiStep.find(screen("광고", listOf(icon))))
    }

    @Test fun ordinaryAppScreensGetNoLocalClick() {
        val rows = (1..6).map { button("상품 $it", it) }
        assertNull(LocalUiStep.find(screen("상품 목록", rows, packageName = "com.coupang.mobile")))
    }
}
