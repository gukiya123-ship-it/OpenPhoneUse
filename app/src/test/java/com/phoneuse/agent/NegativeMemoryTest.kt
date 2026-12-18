package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The avoid hints: what a wasted step teaches, in a line that carries no typed text, and the note a later run in the
 * same app gets.
 */
class NegativeMemoryTest {
    @Test fun aTapThatChangedNothingBecomesAHint() {
        val lesson = NegativeMemory.lesson(
            "com.coupang",
            "탭: 광고 배너",
            "OK\n\n# Screen\napp: com.coupang\n…\n\nΔ unchanged: the screen is exactly as it was before your last action",
        )!!
        assertEquals("com.coupang", lesson.packageName)
        assertTrue(lesson.line, lesson.line.startsWith("탭: 광고 배너 changes nothing"))
        assertTrue(lesson.line.endsWith("take another route"))
    }

    @Test fun aFailedOrStoppedStepIsKeptToo() {
        assertTrue(NegativeMemory.lesson("com.app", "탭: 더 보기", "STOPPED: the screen changed")!!.line.contains("does not work here"))
        assertTrue(NegativeMemory.lesson("com.app", "스크롤: down", "ERROR: scroll failed")!!.line.contains("fails"))
    }

    @Test fun aStepThatWorkedOrSaysNothingAboutTheAppIsNotKept() {
        assertNull(NegativeMemory.lesson("com.app", "탭: 검색", "OK\n\nΔ screen changed"))
        assertNull(NegativeMemory.lesson("com.app", "탭: 검색", "CANCELLED by user"))
        assertNull(NegativeMemory.lesson("com.app", "탭: 검색", "ERROR: invalid arguments: bad JSON"))
        assertNull(NegativeMemory.lesson(null, "탭: 검색", "ERROR: tap failed"))
    }

    @Test fun theHintNeverCarriesWhatWasTyped() {
        val lesson = NegativeMemory.lesson(
            "com.app",
            "입력: 받는 사람 — \"엄마 010-1234-5678\"",
            "ERROR: type_text failed",
        )!!
        assertTrue(lesson.line, !lesson.line.contains("010-1234"))
        assertTrue(lesson.line, !lesson.line.contains("엄마"))
    }

    @Test fun theStoredLineIsFoundAgain() {
        val stored = NegativeMemory.stored("탭: 광고 배너 changes nothing — take another route")
        assertTrue(NegativeMemory.isAvoid(stored))
        assertEquals("탭: 광고 배너 changes nothing — take another route", NegativeMemory.text(stored))
    }

    @Test fun theNoteListsWhatNotToTryAgainAndIsBounded() {
        val note = NegativeMemory.note(
            listOf(
                NegativeMemory.stored("탭: 광고 changes nothing — take another route"),
                NegativeMemory.stored("탭: 더 보기 fails — take another route"),
            ),
        )!!
        assertTrue(note.startsWith("[Avoid in this app]"))
        assertTrue(note.contains("- 탭: 광고 changes nothing — take another route"))
        assertTrue(note.contains("- 탭: 더 보기 fails — take another route"))
        assertNull(NegativeMemory.note(emptyList()))
        assertEquals(4, NegativeMemory.note((1..9).map { NegativeMemory.stored("step $it fails") })!!.lines().count { it.startsWith("- ") })
    }

    /** The executor keeps the hint of a step that changed nothing, for the app it happened in. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun theExecutorHandsAWastedStepToItsSink() = runTest {
        val button = UiNode(
            windowId = 0, path = listOf(1), className = "android.widget.Button", text = "광고 배너",
            contentDescription = null, hint = null, viewId = null, bounds = Bounds(100, 100, 300, 160), clickable = true,
        )
        val snap = ScreenSnapshot("com.coupang", 1080, 2400, listOf(button))
        val lessons = mutableListOf<NegativeMemory.Lesson>()
        val executor = ToolExecutor(FakeDeviceController(listOf(snap)), FakeUserGate(), onAvoid = { lessons += it }, confirmSend = true)
        val args = """{"index":1}"""
        // The same tap twice: the second one changes nothing, which is the lesson.
        executor.execute(InputItem.FunctionCall("c1", "tap", args), TreeCompressor.compress(snap))
        executor.execute(InputItem.FunctionCall("c2", "tap", args), TreeCompressor.compress(snap))
        assertTrue(lessons.toString(), lessons.any { it.packageName == "com.coupang" && it.line.contains("광고 배너") })
    }

    /** The kept lines merge (the same line once) and stay a short list. */
    @Test fun theSameHintIsKeptOnceAndTheListStaysShort() {
        var lines = com.phoneuse.app.AvoidNoteStore.merge(emptyList(), "tap: 광고 배너 changes nothing — take another route")
        lines = com.phoneuse.app.AvoidNoteStore.merge(lines, "tap: 광고 배너 changes nothing — take another route ")
        assertEquals(1, lines.size)
        for (i in 1..10) lines = com.phoneuse.app.AvoidNoteStore.merge(lines, "tap: 버튼 $i changes nothing")
        assertEquals(com.phoneuse.app.AvoidNoteStore.MAX_PER_APP, lines.size)
        assertTrue(lines.first().contains("버튼 10"))
    }
}
