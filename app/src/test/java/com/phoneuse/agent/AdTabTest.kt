package com.phoneuse.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ad pages that opened by themselves: a store page is always one, a browser page only with an ad mark, and never
 * a page the app opened on purpose or while the user is browsing.
 */
class AdTabTest {

    private val acting = "com.coupang.mobile"

    @Test fun aStorePageThatOpenedByItselfIsAnAd() {
        assertTrue(AdTab.opened("com.android.vending", "쿠팡", acting, openedOnPurpose = false))
        assertTrue(AdTab.opened("com.sec.android.app.samsungapps", "앱", acting, openedOnPurpose = false))
    }

    @Test fun aBrowserPageNeedsAnAdMark() {
        val ad = "지금 설치 · 무료 쿠폰 받기"
        assertTrue(AdTab.opened("com.android.chrome", ad, acting, openedOnPurpose = false))
        assertFalse(AdTab.opened("com.android.chrome", "네이버 지도 - 길찾기", acting, openedOnPurpose = false))
        assertFalse(AdTab.opened("com.sec.android.app.sbrowser", "무선 이어폰 최저가", acting, openedOnPurpose = false))
    }

    @Test fun theAppsOwnPageAndDeliberateOpensAreNeverClosed() {
        // Same package: an in-app browser or a redirect inside the app's own window.
        assertFalse(AdTab.opened(acting, "지금 설치 · 쿠폰", acting, openedOnPurpose = false))
        // open_app / open_uri / open_route: the app asked for that page.
        assertFalse(AdTab.opened("com.android.chrome", "지금 설치", acting, openedOnPurpose = true))
        assertFalse(AdTab.opened("com.android.vending", "", acting, openedOnPurpose = true))
        // Browsing in a browser is the task itself.
        assertFalse(AdTab.opened("com.android.vending", "", "com.android.chrome", openedOnPurpose = false))
    }

    @Test fun anUnrelatedAppIsNotAnAdTab() {
        assertFalse(AdTab.opened("com.kakao.talk", "이벤트", acting, openedOnPurpose = false))
        assertFalse(AdTab.opened(null, "지금 설치", acting, openedOnPurpose = false))
    }
}
