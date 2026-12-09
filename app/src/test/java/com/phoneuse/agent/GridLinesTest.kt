package com.phoneuse.agent

import com.phoneuse.screen.GridLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridLinesTest {
    @Test
    fun oneRoundStepForBothAxes() {
        assertEquals(100, GridLines.stepFor(1080))
        assertEquals(200, GridLines.stepFor(2400))
        assertEquals(50, GridLines.stepFor(300))
    }

    @Test
    fun marksAreDisplayPixels() {
        assertEquals(listOf(100, 200, 300), GridLines.marks(350, 100))
        assertTrue(GridLines.marks(0, 100).isEmpty())
        assertTrue(GridLines.marks(100, 0).isEmpty())
    }

    @Test
    fun noteNamesTheStepAndTheSize() {
        val note = GridLines.note(1080, 2400)
        assertTrue(note, note.contains("200px"))
        assertTrue(note, note.contains("1080x2400"))
    }
}

class ScreenDiffTest {
    private fun screen(header: String, lines: List<String>) = (listOf(header) + lines).joinToString("\n")

    @Test
    fun repeatedTextLinesAreCountedAndActionsStay() {
        val before = screen(
            "app: com.app | screen 1080x2400",
            listOf(
                "[1] TextView \"안내 문구가 아주 길게 여기에 있습니다\" (540,100)",
                "[2] TextView \"같은 설명 또 하나\" (540,160)",
                "[3] Button \"확인\" clickable (540,300)",
            ),
        )
        val after = screen(
            "app: com.app | screen 1080x2400",
            listOf(
                "[1] TextView \"안내 문구가 아주 길게 여기에 있습니다\" (540,100)",
                "[2] TextView \"같은 설명 또 하나\" (540,160)",
                "[3] Button \"다른 버튼\" clickable (540,340)",
            ),
        )
        val diff = ScreenDiff.shorten(before, after)
        assertTrue(diff != null && diff.contains("unchanged text lines omitted"))
        assertTrue(diff!!.contains("다른 버튼"))
        assertTrue(diff.startsWith("app: com.app | diff | screen 1080x2400"))
    }

    @Test
    fun aNewScreenIsSentWhole() {
        val before = screen("app: com.app | screen 1080x2400", listOf("[1] Button \"확인\" clickable (540,300)"))
        val after = screen("app: com.other | screen 1080x2400", listOf("[1] Button \"확인\" clickable (540,300)"))
        assertNull(ScreenDiff.shorten(before, after))
        assertNull(ScreenDiff.shorten(null, after))
    }

    @Test
    fun aShortScreenIsNotWorthShortening() {
        val before = screen("app: com.app | screen 1080x2400", listOf("[1] Button \"A\" clickable (1,1)"))
        val after = screen("app: com.app | screen 1080x2400", listOf("[1] Button \"A\" clickable (1,1)"))
        assertNull(ScreenDiff.shorten(before, after))
    }
}
