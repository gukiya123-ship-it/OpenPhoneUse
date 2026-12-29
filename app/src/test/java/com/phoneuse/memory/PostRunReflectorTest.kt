package com.phoneuse.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a finished run leaves behind: the task, a rule the user stated, and the pitfalls of an app. */
class PostRunReflectorTest {
    private fun input(
        request: String = "쿠팡에서 생수 주문해줘",
        summary: String? = "쿠팡에서 생수 2박스를 주문했어요.",
        ok: Boolean = true,
        pkg: String? = "com.coupang",
        failures: List<PostRunReflector.Failure> = emptyList(),
    ) = PostRunReflector.Input(request = request, summary = summary, ok = ok, packageName = pkg, appLabel = "쿠팡", failures = failures)

    @Test fun aFinishedTaskIsRememberedWithWhatItWas() {
        val out = PostRunReflector.reflect(input())
        val task = out.memories.first { it.kind == MemoryKind.TASK }
        assertTrue(task.text, task.text.contains("생수"))
        assertTrue(task.text, task.text.contains("주문했어요"))
        assertEquals(Confidence.SURE, task.confidence)
        assertEquals("com.coupang", task.packageName)
        assertTrue(task.tags!!.contains("쿠팡") || task.tags.contains("생수"))
    }

    @Test fun aFailedTaskIsLearnedRatherThanAssumed() {
        val out = PostRunReflector.reflect(input(summary = "결제 화면에서 막혀 주문을 마치지 못했어요.", ok = false))
        assertEquals(Confidence.LEARNED, out.memories.first { it.kind == MemoryKind.TASK }.confidence)
    }

    @Test fun aRuleTheUserStatedBecomesAHabitWithWeight() {
        val out = PostRunReflector.reflect(input(request = "앞으로는 일정은 네이버 캘린더에만 넣어줘", summary = "일정을 넣었어요."))
        val habit = out.memories.firstOrNull { it.kind == MemoryKind.HABIT }
        assertNotNull(habit)
        assertTrue(habit!!.text.contains("앞으로"))
        assertEquals(PostRunReflector.IMPORTANCE_RULE, habit.importance)
    }

    @Test fun anOrdinaryAskIsNotARule() {
        val out = PostRunReflector.reflect(input(request = "오늘 날씨 알려줘", summary = "맑아요."))
        assertTrue(out.memories.none { it.kind == MemoryKind.HABIT })
    }

    @Test fun aPitfallAndTheWayPastItBecomeACaution() {
        val out = PostRunReflector.reflect(
            input(
                failures = listOf(
                    PostRunReflector.Failure("tap [12] 결제하기", "ERROR: popup covers the screen", "press_key back → tap [12] 결제하기"),
                    // Never got past: nothing to teach.
                    PostRunReflector.Failure("tap [30] 더보기", "ERROR: no element [30]", null),
                ),
            ),
        )
        assertEquals(1, out.cautions.size)
        val caution = out.cautions.single()
        assertEquals("com.coupang", caution.packageName)
        assertTrue(caution.steps, caution.steps.contains("막힘") && caution.steps.contains("통과"))
    }

    @Test fun sensitiveRequestsDoNotLeaveDigitsInTags() {
        val code = (1..6).joinToString("")
        val out = PostRunReflector.reflect(input(request = "인증번호 $code 입력해 줘"))
        assertTrue(out.memories.none { code in it.tags.orEmpty() })
    }

    @Test fun aSecretIsMaskedAndNeverStored() {
        val out = PostRunReflector.reflect(
            input(summary = "인증번호 482913 을 입력해 로그인했어요."),
        )
        val task = out.memories.first { it.kind == MemoryKind.TASK }
        assertTrue(task.text, "*" in task.text)
        assertTrue("the code stayed out: ${task.text}", "482913" !in task.text)
        assertNull(MemorySecrets.refusal(task.text))
    }

    @Test fun aCardNumberInASummaryKeepsTheTaskOutOfMemory() {
        val out = PostRunReflector.reflect(input(summary = "카드 4111 1111 1111 1111 로 결제했어요."))
        assertTrue(out.memories.none { it.kind == MemoryKind.TASK })
    }

    @Test fun nothingToSayWritesNothing() {
        val out = PostRunReflector.reflect(PostRunReflector.Input(request = "", summary = null, ok = true))
        assertTrue(out.memories.isEmpty())
        assertTrue(out.cautions.isEmpty())
    }
}
