package com.phoneuse.agent

import java.net.URLEncoder

/**
 * A command so plain that the phone can carry it out itself: "설정 열어", "뒤로 가", "네이버에서 무선 이어폰 검색해".
 *
 * A model round trip costs one to three seconds before anything happens on the screen, and for the handful of
 * commands people give all day ("유튜브 켜줘") that wait is the whole task. [parse] recognises exactly those, and only
 * when the message *is* the command: one clause, no attachments, nothing else asked in the same breath. Anything
 * longer, conditional or ambiguous ("유튜브 열어서 고양이 영상 틀어줘") returns null and goes to the agent as before,
 * because a wrong shortcut is worse than a slow one.
 *
 * Pure text in, a plan out: the handset side of it is [com.phoneuse.app.LocalCommandRunner].
 */
object LocalFastStart {
    /** The whole message being one of these is a plain navigation command. */
    private val BACK = setOf("뒤로", "뒤로가", "뒤로가기", "뒤로 가", "뒤로 가줘", "뒤로가줘", "back", "go back")
    private val HOME = setOf(
        "홈", "홈으로", "홈으로 가", "홈으로 가줘", "홈으로가", "홈화면", "홈 화면", "바탕화면", "바탕화면으로",
        "home", "go home",
    )

    /** Where a "…에서 … 검색해" goes when the site is one of these; the words are the last piece of the address. */
    private val SEARCH_SITES = listOf(
        "네이버" to "https://search.naver.com/search.naver?query=",
        "naver" to "https://search.naver.com/search.naver?query=",
        "구글" to "https://www.google.com/search?q=",
        "google" to "https://www.google.com/search?q=",
        "유튜브" to "https://www.youtube.com/results?search_query=",
        "youtube" to "https://www.youtube.com/results?search_query=",
        // The shops and maps people name all day, with the links the apps themselves publish (see
        // com.phoneuse.playbook.KoreaApps): a search opens their own results instead of a home screen.
        "쿠팡" to "https://www.coupang.com/np/search?q=",
        "coupang" to "https://www.coupang.com/np/search?q=",
        "다음" to "https://search.daum.net/search?q=",
        "daum" to "https://search.daum.net/search?q=",
        "네이버지도" to "nmap://search?query=",
        "네이버 지도" to "nmap://search?query=",
        "카카오맵" to "kakaomap://search?q=",
        "kakaomap" to "kakaomap://search?q=",
        "티맵" to "tmap://search?name=",
        "tmap" to "tmap://search?name=",
    )

    /** The words a message ends with when it asks for something to be opened. */
    private const val OPEN = "열어줘|열어\\s*줘|열어|켜줘|켜\\s*줘|켜|실행해줘|실행해\\s*줘|실행|틀어줘|틀어\\s*줘|틀어|오픈해줘|오픈|open"

    /** The words a message ends with when it asks for a search. */
    private const val SEARCH = "검색해줘|검색해\\s*줘|검색해|검색|찾아줘|찾아\\s*줘|찾아|search"

    /** "… 열어" with an app name in front; the name is what the app's own label is matched against. */
    private val OPEN_APP = Regex("^(.{1,24}?)\\s*(?:좀\\s*)?(?:$OPEN)$")

    /** "네이버에서 이어폰 검색해": a site, words, and the search verb. */
    private val SEARCH_IN = Regex("^(.{1,24}?)\\s*에서\\s+(.{1,80}?)\\s*(?:을|를)?\\s*(?:$SEARCH)$")

    /** "이어폰 검색해" with no site: the search goes to [DEFAULT_SEARCH]. */
    private val SEARCH_PLAIN = Regex("^(.{1,80}?)\\s*(?:을|를)?\\s*(?:$SEARCH)$")

    /** The site a search with no site named goes to. */
    const val DEFAULT_SEARCH = "네이버"

    sealed interface Command {
        /** The phone's own back gesture. */
        data object Back : Command

        /** The launcher's home screen. */
        data object Home : Command

        /** Open the app whose label is [name]. */
        data class OpenApp(val name: String) : Command

        /** Open [url], a search page already filled with the words. */
        data class WebSearch(val site: String, val words: String, val url: String) : Command

        /** Open the app [app]; the search itself is left to the agent, which reads the screen it opens. */
        data class AppSearch(val app: String, val words: String) : Command

        /** Set the media volume to [level] percent (0..100), or a step ([step] +1/-1) when no level was said. */
        data class Volume(val level: Int, val step: Int = 0) : Command

        /** The phone's own alarm at [hour]:[minute], [dayOffset] 0 (today/next) or 1 (tomorrow). */
        data class Alarm(val hour: Int, val minute: Int, val dayOffset: Int = 0) : Command

        /** The phone's own countdown of [seconds]. */
        data class Timer(val seconds: Int) : Command

        /** Open the dialer with [number] in it: the user's own press makes the call. */
        data class Dial(val number: String) : Command

        /** A settings panel (Wi-Fi, Bluetooth) — the switch itself is the user's, the panel is one tap. */
        data class SettingsPanel(val kind: String) : Command
    }

    /**
     * The command [text] is, or null when it is anything else — a sentence, several instructions, a question, or a
     * command with a condition in it. The message is read as a whole: a shortcut never runs on part of what the user
     * said.
     */
    fun parse(text: String): Command? {
        val t = text.trim().trimEnd('.', '!', '?', '~', '。', '！', '？', ',', ' ')
        if (t.isEmpty() || t.length > MAX_CHARS) return null
        // A message with a line break or a second clause is more than one command.
        if (t.contains('\n')) return null
        val lower = t.lowercase()
        if (lower in BACK) return Command.Back
        if (lower in HOME) return Command.Home

        // "쿠팡에서 이어폰 검색해" / "네이버에서 날씨 검색해"
        SEARCH_IN.find(t)?.let { m ->
            val site = cleanName(m.groupValues[1])
            val words = m.groupValues[2].trim()
            if (site.isEmpty() || words.isEmpty()) return null
            val encoded = URLEncoder.encode(words, "UTF-8")
            // The app's own search route first (KoreanApps' URI templates: 쿠팡, 배민, 당근, 유튜브 …): one tap opens
            // the app on its results, with no model round trip and no home screen in between.
            val template = com.phoneuse.playbook.KoreaApps.byName(site)?.search
            if (template != null) {
                val filled = if (template.contains("<words>")) template.replace("<words>", encoded) else template + encoded
                return Command.WebSearch(site, words, filled)
            }
            val url = SEARCH_SITES.firstOrNull { it.first.equals(site, ignoreCase = true) }?.second
            return if (url != null) Command.WebSearch(site, words, url + encoded)
            else Command.AppSearch(site, words)
        }

        // "무선 이어폰 검색해": the default search site.
        SEARCH_PLAIN.find(t)?.let { m ->
            val words = m.groupValues[1].trim()
            // Nothing to search, a site where the words should be ("구글에서 검색해"), or a sentence.
            if (words.isEmpty() || words.endsWith("에서") || words.split(' ').size > MAX_WORDS) return null
            if (SEARCH_SITES.any { it.first.equals(words, ignoreCase = true) }) return null
            val url = SEARCH_SITES.first { it.first == DEFAULT_SEARCH }.second
            return Command.WebSearch(DEFAULT_SEARCH, words, url + URLEncoder.encode(words, "UTF-8"))
        }

        // The device itself: volume, alarm, timer, a call, a settings panel. These are the commands a phone can carry
        // out in a tenth of a second, and waiting for a model to say so is the whole delay.
        device(t)?.let { return it }

        // "설정 열어", "유튜브 켜줘", "카카오톡 실행"
        OPEN_APP.find(t)?.let { m ->
            val name = cleanName(m.groupValues[1])
            // "유튜브 열어서 고양이 영상 틀어줘" is two instructions with an app name in the middle, not a name.
            if (name.isEmpty() || name.split(' ').size > MAX_APP_WORDS) return null
            if (NOT_A_NAME.any { it in name }) return null
            return Command.OpenApp(name)
        }
        return null
    }

    /**
     * The device commands, read as a whole sentence: an exact volume level or a step, an alarm time, a countdown, a
     * number to call, or a settings panel. Anything conditional ("9시 알람 맞추고 음악 틀어줘") is not one of these
     * and goes to the agent.
     */
    fun device(text: String): Command? {
        val t = text.trim().trimEnd('.', '!', '?', '~', '。', '！', '？', ',', ' ')
        if (t.isEmpty()) return null
        VOLUME_LEVEL.find(t)?.let { m -> m.groupValues[1].toIntOrNull()?.let { v -> if (v in 0..100) return Command.Volume(v) } }
        // Up or down: a step of a tenth of the range. Down alone used to fall through, so "소리 줄여" waited for a
        // model round trip to turn the volume down.
        if (VOLUME_UP.containsMatchIn(t) || VOLUME_DOWN.containsMatchIn(t)) {
            return Command.Volume(-1, step = if (VOLUME_DOWN.containsMatchIn(t)) -1 else 1)
        }
        ALARM.find(t)?.let { m ->
            // Groups: 1 day, 2 the am/pm before the hour, 3 hour, 4 minute, 5 the am/pm after it.
            val day = if (m.groupValues[1].isNotEmpty()) 1 else 0
            val hour = m.groupValues[3].toIntOrNull() ?: return@let
            val minute = m.groupValues[4].toIntOrNull() ?: 0
            val pm = m.groupValues[2].ifEmpty { m.groupValues[5] }
            val afternoon = pm in listOf("오후", "저녁", "밤")
            val h = when {
                afternoon && hour < 12 -> hour + 12
                pm.isEmpty() && hour < 12 && t.contains("오후") -> hour + 12
                else -> hour
            }
            if (h !in 0..23 || minute !in 0..59) return@let
            return Command.Alarm(h, minute, day)
        }
        TIMER.find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@let
            val seconds = if (m.groupValues[2] == "초") n else n * 60
            if (seconds in 1..(24 * 3600)) return Command.Timer(seconds)
        }
        DIAL.find(t)?.let { m ->
            val digits = m.groupValues[1].filter { it.isDigit() }
            if (digits.length in 7..11) return Command.Dial(m.groupValues[1].trim())
        }
        if (WIFI.containsMatchIn(t)) return Command.SettingsPanel("wifi")
        if (BLUETOOTH.containsMatchIn(t)) return Command.SettingsPanel("bluetooth")
        return null
    }

    /** "볼륨 30%", "media volume 30" */
    private val VOLUME_LEVEL = Regex("""^(?:미디어\s*)?(?:볼륨|음량)\s*(\d{1,3})\s*(?:%|퍼센트)?(?:로|으로)?$""", RegexOption.IGNORE_CASE)

    /** "볼륨 올려", "소리 키워" */
    private val VOLUME_UP = Regex("""(?:볼륨|음량|소리)\s*(?:좀\s*)?(?:올려|키워|높여|크게)""")

    /** "볼륨 내려", "소리 줄여" */
    private val VOLUME_DOWN = Regex("""(?:볼륨|음량|소리)\s*(?:좀\s*)?(?:내려|줄여|낮춰|작게)""")

    /** "7시 알람", "내일 오전 7시 30분 알람 맞춰" */
    private val ALARM = Regex("""^(?:(오늘|내일)\s*)?(오전|오후|아침|저녁|밤)?\s*(\d{1,2})\s*시(?:\s*(\d{1,2})\s*분?)?\s*(오전|오후)?(?:에|쯤)?\s*(?:알람|기상)\s*(?:맞춰|맞춰줘|설정해|켜|걸어|걸어줘)?$""")

    /** "10분 타이머", "90초 타이머 맞춰" */
    private val TIMER = Regex("""^(\d{1,4})\s*(분|초)\s*(?:짜리\s*)?(?:타이머|알람|카운트다운)\s*(?:맞춰|맞춰줘|설정해|켜|걸어|걸어줘)?$""")

    /** "010-1234-5678로 전화", "01012345678 전화 걸어" */
    private val DIAL = Regex("""^(0\d{1,2}[- ]?\d{3,4}[- ]?\d{4})\s*(?:로|으로|에게|한테)?\s*(?:전화|통화)\s*(?:걸어|걸어줘|해|해줘|줘)?$""")

    private val WIFI = Regex("""^(?:와이파이|wifi|wi-fi)\s*(?:켜|꺼|켜줘|꺼줘|설정|열어|열어줘)?$""", RegexOption.IGNORE_CASE)
    private val BLUETOOTH = Regex("""^(?:블루투스|블루투스\s*설정|bt)\s*(?:켜|꺼|켜줘|꺼줘|설정|열어|열어줘)?$""", RegexOption.IGNORE_CASE)

    /** A short message only: a real request is longer than this and was never one of these commands. */    private const val MAX_CHARS = 40

    /** Words in a search: more than this is a sentence, not words to look for. */
    private const val MAX_WORDS = 5

    /** Words an app's name does not hold: an app the user names is one or two words ("Samsung Notes"). */
    private const val MAX_APP_WORDS = 3

    /** Command words that cannot be inside an app's name, so a clause with a verb in it is never read as one. */
    private val NOT_A_NAME = listOf(
        "열어", "켜", "실행", "틀어", "검색", "찾아", "가서", "하고", "그리고", "에서",
        // A device word in front of a verb is a device command read wrong, never an app's name.
        "와이파이", "블루투스", "데이터", "볼륨", "음량", "알람", "타이머",
    )

    /** [raw] without the particles and filler a spoken command carries ("유튜브 좀", "설정 창"). */
    private fun cleanName(raw: String): String = raw.trim()
        .removePrefix("내 ").removePrefix("나 ")
        .trim()
        .trimEnd('.', '!', '?', '~', ',')
        .trim()
}
