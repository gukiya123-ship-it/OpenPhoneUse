package com.phoneuse.agent

import com.phoneuse.playbook.KoreaApps

/**
 * The direct route for a request that names a phone setting or a place: an `open_uri` action the worker can send as
 * its first step instead of walking the home screen, the app list, the app's menus and its settings tab.
 *
 * This is the largest fixed speed-up on a cheap worker model, because it removes four or five steps that each cost a
 * model call and a screen read: Wi-Fi is `android.settings.WIFI_SETTINGS`, not "open Settings, scroll, tap 연결, tap
 * Wi-Fi". The table is a short, stable list of settings pages (the same actions the agent's own instructions mention),
 * and the families that need a query (search, a map, a text, a call) carry a template the model fills.
 *
 * The note only says where the request can start; whether that page is the one the phone shows and what to do on it
 * stays the model's judgement, so a wrong guess costs one step, as before.
 */
object DeepLinks {
    /** A ready-made start: [uri] to open, [label] what it opens, [keys] the words of a request that ask for it. */
    data class Shortcut(val keys: List<String>, val uri: String, val label: String)

    private val SHORTCUTS = listOf(
        Shortcut(listOf("와이파이", "와이파이", "wifi", "wi-fi", "무선랜"), "android.settings.WIFI_SETTINGS", "Wi-Fi"),
        Shortcut(listOf("블루투스", "bluetooth", "기기 연결"), "android.settings.BLUETOOTH_SETTINGS", "Bluetooth"),
        Shortcut(listOf("소리", "음량", "볼륨", "무음", "진동", "sound", "volume", "ring"), "android.settings.SOUND_SETTINGS", "Sound and volume"),
        Shortcut(listOf("방해 금지", "방해금지", "집중 모드", "do not disturb", "dnd"), "android.settings.ZEN_MODE_SETTINGS", "Do Not Disturb"),
        Shortcut(listOf("밝기", "화면 밝기", "brightness"), "android.settings.DISPLAY_SETTINGS", "Display"),
        Shortcut(listOf("글자 크기", "글씨 크기", "font size"), "android.settings.DISPLAY_SETTINGS", "Display (text size)"),
        Shortcut(listOf("배터리", "절전", "battery", "power saving"), "android.settings.BATTERY_SAVER_SETTINGS", "Battery"),
        Shortcut(listOf("저장 공간", "저장공간", "용량", "storage"), "android.settings.INTERNAL_STORAGE_SETTINGS", "Storage"),
        Shortcut(listOf("위치", "gps", "location"), "android.settings.LOCATION_SOURCE_SETTINGS", "Location"),
        Shortcut(listOf("개인정보", "권한", "privacy", "permission"), "android.settings.PRIVACY_SETTINGS", "Privacy"),
        Shortcut(listOf("언어", "language", "locale"), "android.settings.LOCALE_SETTINGS", "Language"),
        Shortcut(listOf("접근성", "accessibility"), "android.settings.ACCESSIBILITY_SETTINGS", "Accessibility"),
        Shortcut(listOf("핫스팟", "테더링", "hotspot", "tethering"), "android.settings.TETHER_SETTINGS", "Hotspot"),
        Shortcut(listOf("데이터", "모바일 데이터", "mobile data"), "android.settings.DATA_USAGE_SETTINGS", "Data usage"),
        Shortcut(listOf("앱 정보", "앱 설정", "app info", "app settings"), "android.settings.APPLICATION_SETTINGS", "Apps"),
        Shortcut(listOf("알림 설정", "notification settings", "알림"), "android.settings.NOTIFICATION_SETTINGS", "Notifications"),
        Shortcut(listOf("계정", "구글 계정", "account", "google account"), "android.settings.SYNC_SETTINGS", "Accounts"),
        Shortcut(listOf("nfc", "엔에프씨"), "android.settings.NFC_SETTINGS", "NFC"),
        Shortcut(listOf("개발자 옵션", "developer option"), "android.settings.APPLICATION_DEVELOPMENT_SETTINGS", "Developer options"),
        Shortcut(listOf("설정", "settings"), "android.settings.SETTINGS", "Settings home"),
    )

    /** Families where the request itself carries what to look up; the model fills the query. */
    private val TEMPLATES = listOf(
        Shortcut(listOf("지도", "길찾기", "가는 길", "지하철", "버스", "map", "directions"), "geo:0,0?q=<place>", "Maps search for a place"),
        Shortcut(listOf("유튜브", "youtube"), "https://www.youtube.com/results?search_query=<words>", "YouTube search"),
        Shortcut(listOf("네이버", "naver"), "https://search.naver.com/search.naver?query=<words>", "Naver search"),
        Shortcut(listOf("웹에서", "검색해서", "인터넷", "브라우저", "web"), "https://www.google.com/search?q=<words>", "Web search page"),
    )

    /**
     * A search inside one named app, for the apps that publish a search link (see [com.phoneuse.playbook.KoreaApps]):
     * "쿠팡에서 무선 이어폰 최저가 찾아줘" can open 쿠팡's own results instead of its home screen and a search box.
     * Only when the request names both the app and a search; the app's own name is what picks the row.
     */
    private val APP_SEARCH: List<Shortcut> = KoreaApps.apps
        .filter { it.search != null }
        .sortedByDescending { app -> app.names.filter { name -> name != app.packageName }.maxOf { it.length } }
        .map { app ->
            Shortcut(
                listOf(app.label.lowercase(), app.englishLabel.lowercase(), app.packageName),
                app.search!!,
                "${app.label} search",
            )
        }

    /** Words that make a request a search rather than a visit to the app. */
    private val SEARCH_WORDS = listOf("검색", "찾아", "찾아봐", "알아봐", "최저가", "가격", "비교", "search", "find", "price")

    /** The shortcut that opens the Settings home, which every other page makes unnecessary. */
    private const val SETTINGS_HOME = "android.settings.SETTINGS"

    /**
     * The shortcuts [message] asks for, at most [MAX] of them: a settings page by its words, and one search, map or
     * named-app family when the request names one. Empty when it names none.
     */
    fun match(message: String, max: Int = MAX): List<Shortcut> {
        val text = message.lowercase()
        val hits = ArrayList<Shortcut>()
        for (s in SHORTCUTS) {
            // "설정" alone is in half the requests; it only counts when the request is about settings itself.
            if (s.uri == SETTINGS_HOME && !asksSettings(text)) continue
            if (s.keys.any { it in text }) hits += s
            if (hits.size >= max) break
        }
        // A named page (Wi-Fi, language) makes the Settings home unnecessary.
        if (hits.size > 1) hits.removeAll { it.uri == SETTINGS_HOME }
        if (hits.size < max) {
            for (t in TEMPLATES) if (t.keys.any { it in text }) {
                hits += t
                break
            }
        }
        // A named app's own search page beats the generic web search, and comes after the settings pages.
        if (hits.size < max && SEARCH_WORDS.any { it in text }) {
            APP_SEARCH.firstOrNull { s -> s.keys.any { it in text } && hits.none { it.uri == s.uri } }?.let { hits += it }
        }
        return hits.take(max)
    }

    /** The note for the run; null when the request names no direct route. */
    fun note(shortcuts: List<Shortcut>): String? {
        if (shortcuts.isEmpty()) return null
        return buildString {
            append("[Direct route] ")
            if (shortcuts.size == 1) append("This request can start here") else append("This request can start at these")
            append(": open_uri instead of hunting the menus, then do the rest on the screen it gives.\n")
            for (s in shortcuts) {
                append("- ").append(s.label).append(": open_uri(\"").append(s.uri).append("\")")
                if ('<' in s.uri) append(" — replace <...> with the words from the request")
                append('\n')
            }
            append("If the page is not what the request wanted, go on from the screen it shows (the app's search or settings search gets you there in one step).")
        }.trimEnd()
    }

    private fun asksSettings(text: String): Boolean {
        val words = text.replace("설정", " ")
        // "설정에서 와이파이" is about Wi-Fi, which has its own page; a bare "설정 열어줘" is about Settings.
        return text.contains("설정 열") || text.contains("설정 화면") || text.contains("설정 앱") ||
            text.trim() == "설정" || text.contains("open settings") || text.contains("settings app")
    }

    /** Most shortcuts in one note. */
    const val MAX = 2

    /** The run log line for a shortcut note (never shown to the user). */
    fun label(shortcuts: List<Shortcut>): String = shortcuts.joinToString(", ") { it.label }
}
