package com.phoneuse.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The keyless web search: the engine's HTML read as results, the redirect unwrapped, and the grounded answer's
 * sources taken out of its metadata. No network here — each function is checked on a fixed page or answer.
 */
class FastSearchTest {
    private val page = """
        <div class="result results_links">
          <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.coupang.com%2Fvp%2Fproducts%2F123&amp;rut=abc">무선 이어폰 최저가 - 쿠팡</a>
          <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.coupang.com%2F">₩42,900 무료배송 &amp; 내일 도착</a>
        </div>
        <div class="result results_links">
          <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fsearch.naver.com%2Fsearch.naver%3Fquery%3D%25EC%259D%25B4%25EC%2596%25B4%25ED%258F%25B0">네이버 검색</a>
          <a class="result__snippet" href="#">리뷰 <b>요약</b>입니다</a>
        </div>
    """.trimIndent()

    @Test fun readsTwoResultsWithTheirRealAddresses() {
        val hits = FastSearch.parseDuckDuckGo(page, 5)
        assertEquals(2, hits.size)
        assertEquals("무선 이어폰 최저가 - 쿠팡", hits[0].title)
        assertEquals("https://www.coupang.com/vp/products/123", hits[0].url)
        assertEquals("₩42,900 무료배송 & 내일 도착", hits[0].snippet)
        assertEquals("https://search.naver.com/search.naver?query=%EC%9D%B4%EC%96%B4%ED%8F%B0", hits[1].url)
        assertEquals("리뷰 요약 입니다", hits[1].snippet)
    }

    @Test fun honoursTheLimitAndIgnoresACaptchaPage() {
        assertEquals(1, FastSearch.parseDuckDuckGo(page, 1).size)
        assertTrue(FastSearch.parseDuckDuckGo("<html><body>Are you a robot?</body></html>").isEmpty())
    }

    @Test fun aRedirectBecomesThePageItPointsAt() {
        assertEquals("https://example.com/a?b=1", FastSearch.realUrl("//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1&rut=x"))
        assertEquals("https://example.com/plain", FastSearch.realUrl("https://example.com/plain"))
        assertNull(FastSearch.realUrl("intent://scan"))
    }

    @Test fun theGroundedAnswerCarriesItsOwnSources() {
        val answer = Json.parseToJsonElement(
            """
            {"candidates":[{"content":{"parts":[{"text":"최저가는 42,900원이에요. 출처: 쿠팡"}]},
              "groundingMetadata":{"groundingChunks":[
                {"web":{"uri":"https://www.coupang.com/vp/products/123","title":"쿠팡"}},
                {"web":{"uri":"https://www.coupang.com/vp/products/123","title":"쿠팡 (again)"}},
                {"web":{"uri":"https://danawa.com/x","title":"다나와"}}
              ]}}]}
            """.trimIndent(),
        ).jsonObject
        val candidate = answer["candidates"]!!.let { (it as kotlinx.serialization.json.JsonArray)[0] }.jsonObject
        val hits = FastSearch.groundingHits(candidate)
        assertEquals(listOf("쿠팡", "다나와"), hits.map { it.title })
        assertEquals(2, hits.size)
    }

    @Test fun renderedResultEndsWithTheLinks() {
        val r = SearchResult(
            "최저가는 42,900원이에요.",
            listOf(SearchHit("쿠팡", "https://coupang.com/x", "무료배송"), SearchHit("다나와", "https://danawa.com/y", "")),
            "grounded",
        )
        val text = r.render()
        assertTrue(text.startsWith("최저가는 42,900원이에요."))
        assertTrue(text.contains("1. 쿠팡"))
        assertTrue(text.contains("https://danawa.com/y"))
        assertFalse(text.contains("null"))
    }

    @Test fun aSearchWithNoKeyStillAsksTheSameQuestion() {
        // The request body is the one [WebSearch] describes, whatever model or key runs it.
        val body = WebSearch.groundedRequest("흑석동 삼겹살", "ko")
        assertTrue(body.toString().contains("흑석동 삼겹살"))
        assertTrue(body.toString().contains("google_search"))
        assertTrue(WebSearch.groundedUrl("m", "k").endsWith(":generateContent?key=k"))
    }
}
