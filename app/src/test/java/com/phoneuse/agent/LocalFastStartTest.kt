package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * The commands the phone carries out itself, before a model is asked: a short list, recognised only when the message
 * *is* the command. A shortcut that guessed wrong would act on the user's phone without them asking, so everything
 * else falls through to the agent.
 */
class LocalFastStartTest {
    @Test
    fun `opening an app is a command`() {
        assertEquals(LocalFastStart.Command.OpenApp("설정"), LocalFastStart.parse("설정 열어"))
        assertEquals(LocalFastStart.Command.OpenApp("유튜브"), LocalFastStart.parse("유튜브 켜줘"))
        assertEquals(LocalFastStart.Command.OpenApp("카카오톡"), LocalFastStart.parse("카카오톡 실행해줘"))
        assertEquals(LocalFastStart.Command.OpenApp("쿠팡"), LocalFastStart.parse("쿠팡 좀 열어"))
        assertEquals(LocalFastStart.Command.OpenApp("네이버"), LocalFastStart.parse("네이버 열어."))
    }

    @Test
    fun `back and home are commands`() {
        assertEquals(LocalFastStart.Command.Back, LocalFastStart.parse("뒤로 가"))
        assertEquals(LocalFastStart.Command.Back, LocalFastStart.parse("뒤로"))
        assertEquals(LocalFastStart.Command.Home, LocalFastStart.parse("홈으로"))
        assertEquals(LocalFastStart.Command.Home, LocalFastStart.parse("홈으로 가줘"))
        assertEquals(LocalFastStart.Command.Home, LocalFastStart.parse("홈 화면"))
    }

    @Test
    fun `a search on a search site is a page to open`() {
        val words = "무선 이어폰"
        val encoded = URLEncoder.encode(words, "UTF-8")
        val naver = LocalFastStart.parse("네이버에서 무선 이어폰 검색해") as LocalFastStart.Command.WebSearch
        assertEquals("네이버", naver.site)
        assertEquals(words, naver.words)
        assertEquals("https://search.naver.com/search.naver?query=$encoded", naver.url)

        // A search with no site named goes to the default one.
        val plain = LocalFastStart.parse("무선 이어폰 검색해") as LocalFastStart.Command.WebSearch
        assertEquals(LocalFastStart.DEFAULT_SEARCH, plain.site)
        assertEquals(naver.url, plain.url)

        val youtube = LocalFastStart.parse("유튜브에서 고양이 영상 찾아줘") as LocalFastStart.Command.WebSearch
        assertTrue(youtube.url.startsWith("https://www.youtube.com/results?search_query="))
    }

    @Test
    fun `the shops and maps people name open their own results`() {
        val encoded = URLEncoder.encode("무선 이어폰", "UTF-8")
        val coupang = LocalFastStart.parse("쿠팡에서 무선 이어폰 검색해") as LocalFastStart.Command.WebSearch
        assertEquals("https://www.coupang.com/np/search?q=$encoded", coupang.url)

        val daum = LocalFastStart.parse("다음에서 날씨 검색해") as LocalFastStart.Command.WebSearch
        assertTrue(daum.url.startsWith("https://search.daum.net/search?q="))

        // The map apps' own links: the place is searched where the user will act on it.
        val naverMap = LocalFastStart.parse("네이버 지도에서 강남역 찾아줘") as LocalFastStart.Command.WebSearch
        assertTrue(naverMap.url.startsWith("nmap://search?query="))
        val kakaoMap = LocalFastStart.parse("카카오맵에서 성수동 카페 찾아줘") as LocalFastStart.Command.WebSearch
        assertTrue(kakaoMap.url.startsWith("kakaomap://search?q="))
    }

    @Test
    fun `a search inside an app without a search link opens the app and leaves the search to the agent`() {
        // 배민 now has its own search address (v0.0.54); an app the registry has no link for still opens by name.
        val everytime = LocalFastStart.parse("에브리타임에서 장학금 검색해") as LocalFastStart.Command.AppSearch
        assertEquals("에브리타임", everytime.app)
        assertEquals("장학금", everytime.words)
    }

    @Test
    fun `anything longer than the command is not a command`() {
        assertNull(LocalFastStart.parse("유튜브 열어서 고양이 영상 틀어줘"))
        assertNull(LocalFastStart.parse("뒤로 가서 결제해줘"))
        assertNull(LocalFastStart.parse("설정 열어\n그리고 와이파이도 켜줘"))
        assertNull(LocalFastStart.parse("오늘 날씨 알려줘"))
        assertNull(LocalFastStart.parse(""))
        assertNull(LocalFastStart.parse("설정"))
        assertNull(LocalFastStart.parse("구글에서 검색해"))
        assertNull(LocalFastStart.parse("이번 주 금요일에 회의실 예약해줘"))
    }

    @Test
    fun `a sentence said in one breath is still refused when it is long`() {
        // Forty characters of one clause is a request, not a command with an app name in it.
        val long = "아주 긴 이름의 어떤 앱을 지금 이 자리에서 바로 열어줘 정말로"
        assertNull(LocalFastStart.parse(long))
        assertEquals(LocalFastStart.Command.OpenApp("설정"), LocalFastStart.parse("설정 열어"))
    }

    @Test fun aSearchInAKoreanAppOpensThatAppsOwnResults() {
        // The app's own URI template wins over a web search: one tap lands on its results, not its home screen.
        val baemin = LocalFastStart.parse("배민에서 치킨 검색해")
        assertTrue(baemin is LocalFastStart.Command.WebSearch)
        assertTrue((baemin as LocalFastStart.Command.WebSearch).url.startsWith("baemin://search?keyword="))
        val coupang = LocalFastStart.parse("쿠팡에서 이어폰 검색해") as LocalFastStart.Command.WebSearch
        assertTrue(coupang.url.startsWith("https://www.coupang.com/np/search?q="))
        val karrot = LocalFastStart.parse("당근에서 자전거 검색해") as LocalFastStart.Command.WebSearch
        assertTrue(karrot.url.startsWith("daangn://search?q="))
        // An app with no template in the registry still opens by name for the agent to search in.
        val et = LocalFastStart.parse("에브리타임에서 장학금 검색해")
        assertTrue(et is LocalFastStart.Command.AppSearch)
    }

    @Test fun deviceCommandsStayOneShot() {
        assertEquals(LocalFastStart.Command.Alarm(7, 0, dayOffset = 1), LocalFastStart.parse("내일 아침 7시 알람 맞춰 줘"))
        assertEquals(LocalFastStart.Command.Timer(600), LocalFastStart.parse("10분 타이머"))
        assertEquals(LocalFastStart.Command.SettingsPanel("wifi"), LocalFastStart.parse("와이파이 설정"))
    }
}
