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
            val url = SEARCH_SITES.firstOrNull { it.first.equals(site, ignoreCase = true) }?.second
            return if (url != null) Command.WebSearch(site, words, url + URLEncoder.encode(words, "UTF-8"))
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

    /** A short message only: a real request is longer than this and was never one of these commands. */    private const val MAX_CHARS = 40

    /** Words in a search: more than this is a sentence, not words to look for. */
    private const val MAX_WORDS = 5

    /** Words an app's name does not hold: an app the user names is one or two words ("Samsung Notes"). */
    private const val MAX_APP_WORDS = 3

    /** Command words that cannot be inside an app's name, so a clause with a verb in it is never read as one. */
    private val NOT_A_NAME = listOf("열어", "켜", "실행", "틀어", "검색", "찾아", "가서", "하고", "그리고", "에서")

    /** [raw] without the particles and filler a spoken command carries ("유튜브 좀", "설정 창"). */
    private fun cleanName(raw: String): String = raw.trim()
        .removePrefix("내 ").removePrefix("나 ")
        .trim()
        .trimEnd('.', '!', '?', '~', ',')
        .trim()
}
