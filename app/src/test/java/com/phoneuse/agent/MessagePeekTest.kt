package com.phoneuse.agent

import com.phoneuse.phone.StoredNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The message peek: which message gets a card, what it is tagged with, and that two taps only start a request. */
class MessagePeekTest {
    private fun note(
        text: String,
        title: String = "민지",
        pkg: String = "com.kakao.talk",
        at: Long = 1_000_000L,
        group: Boolean = false,
    ) = StoredNotification("k", pkg, "카카오톡", title, text, at, group)

    @Test fun aLongMessageOrOneWithNumbersIsWorthACard() {
        val now = 1_030_000L
        assertTrue(MessagePeek.worth(note("가" .repeat(120)), now))
        assertTrue(MessagePeek.worth(note("이번 달 회비 30,000원 보내 주세요"), now))
        assertFalse(MessagePeek.worth(note("ㅇㅇ"), now))
        assertFalse(MessagePeek.worth(note("가".repeat(200), pkg = "com.instagram.android"), now))
        assertFalse(MessagePeek.worth(note("가".repeat(200), group = true), now))
        // An old notification is not a message arriving now.
        assertFalse(MessagePeek.worth(note("가".repeat(120)), now + 300_000L))
    }

    @Test fun theTagsNameWhatTheMessageCarries() {
        assertEquals(listOf("금액"), MessagePeek.tags("회비 30,000원입니다"))
        assertEquals(listOf("일정"), MessagePeek.tags("내일 3시에 만나요"))
        assertTrue(MessagePeek.tags("계좌 110-123-456789 로 보내줘").contains("계좌"))
        assertTrue(MessagePeek.tags("주소는 흑석로 84").contains("장소"))
        assertTrue(MessagePeek.tags("운송장 1234-5678 택배 왔어요").contains("택배"))
    }

    @Test fun theCardShowsTheFirstRealLineCut() {
        assertEquals("첫 줄", MessagePeek.line("\n\n첫 줄\n둘째 줄"))
        assertTrue(MessagePeek.line("가".repeat(400)).length <= 120)
    }

    @Test fun thePeekStartsARequestRatherThanSendingAnything() {
        val peek = MessagePeek.of(note("내일 3시에 강남역에서 봐요. 늦으면 연락할게요"))
        val reply = MessagePeek.replyPrompt(peek)
        assertTrue(reply.contains("답장 초안"))
        assertTrue(reply.contains("보내지는 말고"))
        assertTrue(reply.contains("[알림에서 온 메시지]"))
        val summary = MessagePeek.summaryPrompt(peek)
        assertTrue(summary.contains("요약"))
        assertTrue(summary.contains(peek.body))
    }

    @Test fun aBurstFromOneSenderIsOneCardAndTheNextPersonIsAnother() {
        val shown = ArrayList<MessagePeek.Peek>()
        var now = 5_000_000L
        val long = "가".repeat(120)
        MessagePeek.consider(note(long, title = "민지", at = now), { shown += it }, now)
        MessagePeek.consider(note(long, title = "민지", at = now + 1_000), { shown += it }, now + 1_000)
        assertEquals(1, shown.size)
        MessagePeek.consider(note(long, title = "철수", at = now + 2_000), { shown += it }, now + 2_000)
        assertEquals(2, shown.size)
        // Without a service (accessibility off) nothing is shown, and nothing throws.
        MessagePeek.consider(note(long, title = "영희", at = now), null, now)
    }
}
