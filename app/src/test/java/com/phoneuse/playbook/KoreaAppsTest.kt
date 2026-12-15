package com.phoneuse.playbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 32-app registry: coverage without duplicates, guides the store can keep, the names a request uses, and the
 * deep links only where the app publishes one.
 */
class KoreaAppsTest {
    @Test fun everyAppOnePackage() {
        assertEquals(32, KoreaApps.apps.size)
        assertEquals(KoreaApps.COUNT, KoreaApps.apps.size)
        assertEquals(KoreaApps.apps.size, KoreaApps.apps.map { it.packageName }.toSet().size)
    }

    @Test fun everyGroupIsCovered() {
        val groups = KoreaApps.apps.groupingBy { it.group }.eachCount()
        assertEquals(KoreaAppGroup.entries.toSet(), groups.keys)
        // The brief's mix: several of each, and the messengers, maps and shopping stand out.
        assertTrue(groups.getValue(KoreaAppGroup.MESSENGER) >= 4)
        assertTrue(groups.getValue(KoreaAppGroup.SHOPPING) >= 5)
        assertTrue(groups.getValue(KoreaAppGroup.MAPS) >= 6)
    }

    @Test fun theBriefsAppsAreAllThere() {
        val expected = listOf(
            "com.kakao.talk", "org.telegram.messenger", "jp.naver.line.android", "com.discord",
            "com.instagram.android", "com.google.android.youtube", "com.everytime.v2", "com.towneers.www",
            "com.nhn.android.navercafe", "com.instagram.barcelona",
            "com.sampleapp", "com.coupang.mobile.eats", "com.fineapp.yogiyo", "com.starbucks.co",
            "co.kr.catchtable.android.catchtable_app",
            "com.coupang.mobile", "com.nhn.android.search", "com.nhn.android.shopping", "com.musinsa.store",
            "com.oliveyoung", "com.ebay.kr.gmarket", "com.croquis.zigzag", "com.dbs.kurly.m2",
            "com.nhn.android.nmap", "net.daum.android.map", "com.kakao.taxi", "com.skt.tmap.ku",
            "com.korail.talk", "kr.co.srail.app", "com.cultsstory.yanolja.nativeapp",
            "viva.republica.toss", "com.kakaopay.app",
        )
        assertEquals(32, expected.size)
        for (pkg in expected) assertNotNull(pkg, KoreaApps.byPackage(pkg))
    }

    @Test fun everyGuidePassesTheStoresOwnChecks() {
        for (app in KoreaApps.apps) {
            val book = app.playbook()
            assertEquals(app.label, book.app)
            assertEquals(app.packageName, book.packageName)
            assertEquals(KoreaApp.BUILTIN_VERSION, book.testedVersion)
            val text = PlaybookStore.render(book)
            val parsed = PlaybookStore.parse("${app.packageName}.md", text)
            assertTrue("${app.packageName}: ${parsed.exceptionOrNull()?.message}", parsed.isSuccess)
            assertTrue(app.packageName, text.toByteArray().size <= PlaybookStore.MAX_BYTES)
            val note = KoreaApps.note(app)
            assertNotNull(note)
            assertTrue(note!!.startsWith("[한국 앱 · ${app.packageName}]"))
            assertTrue(note, note.contains(app.label))
        }
    }

    @Test fun aRequestFindsItsAppByName() {
        assertEquals("com.kakao.talk", KoreaApps.byName("카카오톡에서 엄마한테 보내줘")?.packageName)
        assertEquals("com.coupang.mobile", KoreaApps.byName("쿠팡에서 무선 이어폰 최저가")?.packageName)
        // The more specific name wins over the shorter one inside it.
        assertEquals("com.nhn.android.nmap", KoreaApps.byName("네이버 지도로 길찾기")?.packageName)
        assertEquals("com.nhn.android.navercafe", KoreaApps.byName("네이버 카페 글 써줘")?.packageName)
        assertEquals("com.nhn.android.shopping", KoreaApps.byName("네이버플러스스토어에서 찾아봐")?.packageName)
        assertEquals("com.nhn.android.search", KoreaApps.byName("네이버에서 검색해줘")?.packageName)
        assertEquals("com.coupang.mobile.eats", KoreaApps.byName("쿠팡이츠로 시켜줘")?.packageName)
        assertEquals("com.google.android.youtube", KoreaApps.byName("youtube 에서 찾아줘")?.packageName)
        assertNull(KoreaApps.byName("그거 해줘"))
        assertNull(KoreaApps.byPackage("com.example.nothing"))
    }

    @Test fun searchAndRouteLinksFillTheirPlaceholders() {
        assertEquals(
            "https://www.coupang.com/np/search?q=%EB%AC%B4%EC%84%A0%20%EC%9D%B4%EC%96%B4%ED%8F%B0",
            KoreaApps.searchUri("com.coupang.mobile", "무선 이어폰"),
        )
        assertEquals("nmap://search?query=%EC%97%AD%EC%82%BC", KoreaApps.searchUri("com.nhn.android.nmap", "역삼"))
        assertNull(KoreaApps.searchUri("com.kakao.talk", "엄마"))
        assertNull(KoreaApps.searchUri("com.coupang.mobile", "  "))
        assertEquals(
            "nmap://route/public?dlat=37.5&dlng=127&dname=%EC%A7%91",
            KoreaApps.routeUri("com.nhn.android.nmap", 37.5, 127.0, "집"),
        )
        assertNull(KoreaApps.routeUri("com.kakao.talk", 37.5, 127.0, "집"))
    }

    @Test fun onlyAppsThatPublishASearchLinkHaveOne() {
        val withSearch = KoreaApps.apps.filter { it.search != null }
        assertTrue(withSearch.size >= 6)
        for (app in withSearch) {
            assertTrue(app.packageName, app.search!!.contains("<words>"))
        }
        for (app in KoreaApps.apps.filter { it.group == KoreaAppGroup.MESSENGER }) {
            assertNull(app.packageName, app.search)
        }
    }

    @Test fun everyTemplateUsesOnlyItsOwnPlaceholders() {
        for (app in KoreaApps.apps) {
            app.search?.let { assertFalse(it, it.contains("<lat>") || it.contains("<lng>")) }
            app.route?.let {
                assertTrue(it, it.contains("<lat>") && it.contains("<lng>"))
                assertFalse(it, it.contains("<words>"))
            }
        }
    }

    @Test fun theTrapsOfTheRealAppsAreInTheirGuides() {
        // v0.0.64: the pitfalls that cost money, a wrong send or a wrong train, in the guide of the app they belong to.
        fun guide(pkg: String) = KoreaApps.byPackage(pkg)!!.body()
        for ((pkg, line) in listOf(
            // 카카오톡: the room, the file send, the five-minute window.
            "com.kakao.talk" to "방 제목과 인원수",
            "com.kakao.talk" to "'파일'",
            "com.kakao.talk" to "모두에게서 삭제",
            // 쿠팡·배민: reorder first, one-time vs subscription, paid options ticked by default, the parcel photo.
            "com.coupang.mobile" to "재주문",
            "com.coupang.mobile" to "정기배송",
            "com.coupang.mobile" to "기본으로 체크된 유료 옵션",
            "com.coupang.mobile" to "배송(보관) 사진",
            "com.sampleapp" to "재주문",
            "com.sampleapp" to "기본으로 체크된 유료 옵션",
            "com.musinsa.store" to "사진 1장 이상",
            // 지도·택시·기차: a future time, the exit and the stop, the roadside pin, the direction and its timer.
            "com.nhn.android.nmap" to "출발·도착 시각",
            "com.nhn.android.nmap" to "5자리 정류장 번호",
            "net.daum.android.map" to "출발 시각",
            "com.kakao.taxi" to "도로변 정문",
            "com.korail.talk" to "순방향",
            "com.korail.talk" to "결제 제한 시간",
            "kr.co.srail.app" to "순방향",
            // 에브리타임: which board, and whether it is anonymous.
            "com.everytime.v2" to "익명",
        )) {
            assertTrue("$pkg: $line", line in guide(pkg))
        }
        // The guide still fits the store's file limit with room for the notes the app adds.
        for (app in KoreaApps.apps) {
            assertTrue(app.packageName, app.playbook().body.toByteArray().size < 2048)
        }
    }

    @Test fun theGroupWireNamesRoundTrip() {
        for (group in KoreaAppGroup.entries) {
            assertEquals(group, KoreaAppGroup.fromWire(group.wire))
            assertEquals(group, KoreaAppGroup.fromWire(group.name))
        }
        assertNull(KoreaAppGroup.fromWire("banking"))
        assertNull(KoreaAppGroup.fromWire(null))
    }
}
