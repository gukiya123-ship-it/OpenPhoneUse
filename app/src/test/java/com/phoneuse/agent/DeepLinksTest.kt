package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The direct-route table: a request that names a phone setting starts on that settings page instead of walking the
 * home screen, the app list and the app's menus, and a request that needs a query gets the page that takes it.
 */
class DeepLinksTest {
    @Test fun aSettingRequestGetsItsOwnPage() {
        val wifi = DeepLinks.match("와이파이 꺼줘")
        assertEquals("android.settings.WIFI_SETTINGS", wifi.single().uri)
        assertEquals("android.settings.BLUETOOTH_SETTINGS", DeepLinks.match("블루투스 연결해줘").single().uri)
        assertEquals("android.settings.SOUND_SETTINGS", DeepLinks.match("소리 크게 해줘").single().uri)
        assertEquals("android.settings.BATTERY_SAVER_SETTINGS", DeepLinks.match("배터리 절전 켜줘").single().uri)
        assertEquals("android.settings.LOCALE_SETTINGS", DeepLinks.match("언어 한국어로 바꿔줘").single().uri)
        assertEquals("android.settings.ACCESSIBILITY_SETTINGS", DeepLinks.match("접근성 설정 열어줘").single().uri)
    }

    @Test fun aBareSettingsRequestOnlyCountsWhenItIsAboutSettings() {
        assertTrue(DeepLinks.match("설정에서 알림 꺼줘").none { it.uri == "android.settings.SETTINGS" })
        assertEquals("android.settings.SETTINGS", DeepLinks.match("설정 열어줘").single().uri)
        assertEquals("android.settings.SETTINGS", DeepLinks.match("open settings").single().uri)
    }

    @Test fun aRequestThatNeedsAQueryGetsATemplate() {
        val map = DeepLinks.match("지도에서 강남역 찾아줘").last()
        assertTrue(map.uri, map.uri.startsWith("geo:0,0?q="))
        val youtube = DeepLinks.match("유튜브에서 재즈 검색해줘").last()
        assertTrue(youtube.uri, youtube.uri.contains("youtube.com/results"))
    }

    @Test fun atMostTwoShortcutsAndNoDuplicates() {
        val hits = DeepLinks.match("와이파이 켜고 지도 열어줘")
        assertTrue(hits.size <= DeepLinks.MAX)
        assertEquals(hits.size, hits.map { it.uri }.distinct().size)
    }

    @Test fun anOrdinaryRequestGetsNoShortcut() {
        assertTrue(DeepLinks.match("엄마한테 문자 보내줘").isEmpty())
        assertNull(DeepLinks.note(emptyList()))
    }

    @Test fun theNoteNamesTheUriAndTheTemplateToFill() {
        val note = DeepLinks.note(DeepLinks.match("와이파이 꺼줘"))!!
        assertTrue(note.startsWith("[Direct route]"))
        assertTrue(note.contains("open_uri(\"android.settings.WIFI_SETTINGS\")"))
        val map = DeepLinks.note(DeepLinks.match("지도 열어줘"))!!
        assertTrue(map.contains("replace <...> with the words from the request"))
    }
}
