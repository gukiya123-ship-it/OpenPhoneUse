package com.phoneuse.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Share into Daisy: what a shared post turns into, and that the user's request comes before the app's text. */
class ShareIntentsTest {
    private val post = SharedContent(
        text = "이번 주말 홍대에서 팝업스토어 한다고 합니다. 12/20~21, 11시부터 20시까지.\nhttps://maps.naver.com/x",
        subject = "팝업스토어 안내",
        images = 2,
    )

    @Test fun theRequestComesFirstAndTheSharedTextIsMarked() {
        val p = ShareIntents.prompt(ShareAction.COMPARE, post)
        assertTrue(p.startsWith("공유한 내용으로 웹에서 최저가와 조건을 비교해 줘"))
        assertTrue(p.contains("팝업스토어 안내"))
        assertTrue(p.contains("[공유한 내용]"))
        assertTrue(p.contains("https://maps.naver.com/x"))
        assertTrue(p.contains("사진 2장"))
    }

    @Test fun plainAskIsTheTextItself() {
        val p = ShareIntents.prompt(ShareAction.ASK, post)
        assertTrue(p.startsWith("팝업스토어 안내"))
        assertTrue(p.contains("[공유한 내용]"))
    }

    @Test fun eachActionAsksForTheThingItNames() {
        assertTrue(ShareIntents.prompt(ShareAction.EVENT, post).contains("캘린더"))
        assertTrue(ShareIntents.prompt(ShareAction.REPLY, post).contains("답장 초안"))
        assertTrue(ShareIntents.prompt(ShareAction.SUMMARY, post).contains("요약"))
    }

    @Test fun aPictureOnlyShareOffersOnlyTheField() {
        val pictures = SharedContent(text = "", images = 1)
        assertEquals(listOf(ShareAction.ASK), ShareAction.offered(pictures))
        assertTrue(ShareAction.offered(post).contains(ShareAction.COMPARE))
    }

    @Test fun theLinkIsTheFirstAddressWithoutSentencePunctuation() {
        assertEquals("https://example.com/a", ShareIntents.link("여기 봐: https://example.com/a."))
        assertNull(ShareIntents.link("링크 없음"))
    }

    @Test fun theSubjectIsNotRepeatedWhenItIsTheText() {
        val same = SharedContent(text = "같은 글", subject = "같은 글")
        val p = ShareIntents.prompt(ShareAction.SUMMARY, same)
        assertEquals(1, Regex("같은 글").findAll(p).count())
    }
}
