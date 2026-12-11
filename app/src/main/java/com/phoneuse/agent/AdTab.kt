package com.phoneuse.agent

/**
 * An ad or redirect that opened a page of its own while the app was being operated: a browser tab, the Play Store or
 * Galaxy Store, or a landing page full of install and coupon offers. It is the sibling of the popup the app already
 * closes by itself (see [com.phoneuse.screen.PopupGuard]), and it is closed the same way - one back, before the model
 * is ever shown the ad - so the run does not spend a step reading a page nobody asked for.
 *
 * The rule is deliberately narrow because a back press is an action on the phone:
 * - the screen is a browser or a store that the app did not open on purpose (open_app, open_uri, open_route), and
 * - the app we were acting in is not a browser itself (browsing there is the task), and
 * - the page carries a mark no ordinary page carries: a sponsored label, an install offer, a coupon or event title.
 * A store page that appeared on its own is always an ad redirect; a browser page needs one of [AD_MARKS].
 */
object AdTab {
    /** Browsers a stray tab opens in. In-app browsers share the app's own package and are left alone. */
    val BROWSERS = setOf(
        "com.android.chrome",
        "com.sec.android.app.sbrowser",
        "org.mozilla.firefox",
        "com.microsoft.emmx",
        "com.naver.whale",
    )

    /** The two app stores: a page of theirs opening by itself is an ad redirect. */
    val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps")

    /** Wording only an ad landing page carries. */
    private val AD_MARKS = listOf(
        "(광고)", "[광고]", "광고)", "sponsored", "advertisement",
        "지금 설치", "설치하기", "앱 설치", "앱에서 열기", "쿠폰 받기", "쿠폰받기", "프로모션", "경품", "당첨",
        "install now", "download now", "open in app", "claim offer",
    )

    /**
     * Whether [screen] (package [packageName], [text] as the model reads it) is an ad page that opened by itself
     * while the app [actingPackage] was being operated. [openedOnPurpose] is true for the tools that open an app or a
     * link on the user's behalf; their screens are never closed by themselves.
     */
    fun opened(
        packageName: String?,
        text: String,
        actingPackage: String?,
        openedOnPurpose: Boolean,
    ): Boolean {
        if (openedOnPurpose) return false
        val pkg = packageName ?: return false
        if (pkg == actingPackage) return false
        if (actingPackage != null && actingPackage in BROWSERS) return false
        val store = pkg in STORES
        if (!store && pkg !in BROWSERS) return false
        if (store) return true
        val lower = text.lowercase()
        return AD_MARKS.any { it in lower }
    }
}
