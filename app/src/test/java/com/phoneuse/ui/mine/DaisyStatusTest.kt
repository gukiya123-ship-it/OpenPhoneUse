package com.phoneuse.ui.mine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hub's status card and its counts: what the phone must allow, and how the numbers read. */
class DaisyStatusTest {

    @Test fun theThreeThingsThePhoneMustAllowAreAlwaysShown() {
        val checks = DaisyStatus.checks(accessibility = true, overlay = false, notifications = true)
        assertEquals(
            listOf(DaisyCheckKey.ACCESSIBILITY, DaisyCheckKey.OVERLAY, DaisyCheckKey.NOTIFICATIONS),
            checks.map { it.key },
        )
        // Accessibility comes first: without it the other two do nothing.
        assertEquals("접근성 서비스", checks.first().label)
        for (check in checks) assertTrue(check.label.isNotBlank() && check.detail.isNotBlank())
        assertTrue(checks[0].on)
        assertFalse(checks[1].on)
        assertTrue(checks[2].on)
    }

    @Test fun theSummaryCountsWhatIsOn() {
        assertEquals("3개 중 3개 켜짐", DaisyStatus.summary(DaisyStatus.checks(true, true, true)))
        assertEquals("3개 중 2개 켜짐", DaisyStatus.summary(DaisyStatus.checks(true, false, true)))
        assertEquals("3개 중 0개 켜짐", DaisyStatus.summary(DaisyStatus.checks(false, false, false)))
        assertEquals(2, DaisyStatus.onCount(DaisyStatus.checks(true, false, true)))
        assertTrue(DaisyStatus.allOn(DaisyStatus.checks(true, true, true)))
        assertFalse(DaisyStatus.allOn(DaisyStatus.checks(true, true, false)))
    }

    @Test fun theRowsThatAreOffComeFirstInWhatNeedsAttention() {
        val checks = DaisyStatus.checks(accessibility = true, overlay = false, notifications = false)
        assertEquals(
            listOf(DaisyCheckKey.OVERLAY, DaisyCheckKey.NOTIFICATIONS),
            DaisyStatus.needsAttention(checks).map { it.key },
        )
        assertTrue(DaisyStatus.needsAttention(DaisyStatus.checks(true, true, true)).isEmpty())
    }

    @Test fun theCountsReadAsTheUserWouldSayThem() {
        assertEquals("3개", DaisyStatus.count(3, "saved", "개"))
        assertEquals("0개", DaisyStatus.count(0, "saved", "개"))
        // Routines show how many of them are switched on.
        assertEquals("3개 중 2개 켜짐", DaisyStatus.onOf(2, 3))
        assertEquals("0개 중 0개 켜짐", DaisyStatus.onOf(0, 0))
    }

    @Test fun theModelLineNamesTheModelAndFastMode() {
        assertEquals("gpt-6.1-terra", DaisyStatus.modelLine("gpt-6.1-terra", fast = false))
        assertEquals("gpt-6.1-terra · 빠름", DaisyStatus.modelLine("gpt-6.1-terra", fast = true))
        // Never a blank line: an unchosen model reads as automatic.
        assertEquals("자동", DaisyStatus.modelLine("", fast = false))
    }

    @Test fun theConnectionsCardSaysWhatIsWiredUp() {
        // The assistant row: set means the side button brings Daisy up.
        assertTrue(DaisyStatus.assistantLine(true).startsWith("지정됨"))
        assertTrue(DaisyStatus.assistantLine(false).startsWith("지정 안 됨"))
        // The vault row counts what is kept, and says what the vault is for when it is empty.
        assertTrue(DaisyStatus.vaultLine(3).startsWith("3개 저장됨"))
        assertTrue(DaisyStatus.vaultLine(0).contains("로그인"))
        // Today's model use, or that there was none.
        assertTrue(DaisyStatus.usageLine(0, 0).startsWith("오늘 쓴 기록이 없어요"))
        assertTrue(DaisyStatus.usageLine(5, 12_345).startsWith("오늘 5회"))
        assertTrue(DaisyStatus.usageLine(5, 12_345).contains("12.3k"))
        // The connectors summary passes through; an empty one still says what a connector is.
        assertEquals("Google 연결됨", DaisyStatus.connectorsLine("Google 연결됨"))
        assertTrue(DaisyStatus.connectorsLine("").contains("MCP"))
    }

    @Test fun everyCountHasItsName() {
        val counts = DaisyCounts(memories = 12, routines = 4, routinesOn = 2)
        assertEquals(12, counts.memories)
        assertEquals(4, counts.routines)
        assertEquals(2, counts.routinesOn)
        assertTrue(counts.routinesOn <= counts.routines)
    }
}
