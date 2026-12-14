package com.phoneuse.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The set-of-mark fallback: when the tree cannot say what to tap (a web view with one giant clickable node, a drawn
 * screen), the step's answer carries numbered tap regions with their pixel points.
 */
class CandidateBoxesTest {
    private fun node(
        text: String? = null, y: Int, clickable: Boolean = false, editable: Boolean = false,
        left: Int = 0, right: Int = 1080, height: Int = 100,
    ) = UiNode(
        windowId = 0, path = listOf(y), className = "android.view.View", text = text, contentDescription = null,
        hint = null, viewId = null, bounds = Bounds(left, y, right, y + height), clickable = clickable, editable = editable,
    )

    private fun screen(nodes: List<UiNode>) = TreeCompressor.compress(ScreenSnapshot("com.app", 1080, 2400, nodes))

    @Test fun aNormalTreeNeedsNoFallback() {
        val s = screen((1..6).map { node("버튼 $it", it * 100, clickable = true) })
        assertFalse(CandidateBoxes.needed(s, unchangedStreak = 0))
        assertEquals(6, CandidateBoxes.labelled(s))
    }

    @Test fun twoTapsThatChangedNothingTurnTheBoxesOn() {
        val s = screen((1..6).map { node("버튼 $it", it * 100, clickable = true) })
        assertFalse(CandidateBoxes.needed(s, unchangedStreak = 1))
        assertTrue(CandidateBoxes.needed(s, unchangedStreak = CandidateBoxes.UNCHANGED_TRIGGER))
    }

    @Test fun aTreeWithAlmostNoLabelledControlTurnsThemOnToo() {
        // A web view: many text nodes, one unnamed clickable sheet over them.
        val nodes = (1..8).map { node("글자 $it", it * 200) } + node(null, 0, clickable = true, height = 2000)
        assertTrue(CandidateBoxes.needed(screen(nodes), unchangedStreak = 0))
    }

    @Test fun aWithheldScreenNeverGetsBoxes() {
        val blocked = CompressedScreen(
            "app: com.app\n[screen withheld: capture failed]", emptyMap(), emptyMap(), "com.app", emptyMap(),
            1080, 2400, captureBlocked = true,
        )
        assertFalse(CandidateBoxes.needed(blocked, unchangedStreak = 5))
        assertTrue(CandidateBoxes.of(blocked).isEmpty())
        // A screen with nothing listed has nothing to box either.
        val empty = TreeCompressor.compress(ScreenSnapshot("com.app", 1080, 2400, emptyList()))
        assertFalse(CandidateBoxes.needed(empty, unchangedStreak = 5))
    }

    @Test fun theBoxesNameTheUnlabelledControlsAndTheCellsWithSomethingInThem() {
        val s = screen(
            listOf(
                node("검색", 100, clickable = true, height = 80),
                node(null, 300, clickable = true, height = 80), // an unnamed icon: act on its place
                node("이미지 배너", 700, height = 120),
                node("결과 목록", 1200, height = 80),
            ),
        )
        val boxes = CandidateBoxes.of(s)
        assertTrue(boxes.isNotEmpty())
        // The unnamed control comes first, with the point in its middle.
        assertEquals(540, boxes.first().x)
        assertEquals(340, boxes.first().y)
        assertEquals("C1", boxes.first().name)
        // The text regions of the grid are named by their text.
        assertTrue(boxes.any { it.label.contains("이미지 배너") })
        // No two boxes share a centre.
        assertEquals(boxes.size, boxes.map { it.x to it.y }.distinct().size)
    }

    @Test fun theNoteCarriesThePointsAndNumbers() {
        val s = screen(listOf(node(null, 300, clickable = true, height = 80), node("배너", 800, height = 120)))
        val note = CandidateBoxes.note(s, CandidateBoxes.of(s))!!
        assertTrue(note.startsWith("[Candidate boxes]"))
        assertTrue(note.contains("C1 (540, 340)"))
        assertTrue(note.contains("\"배너\""))
        assertTrue(note.contains("pixel grid"))
        assertNull(CandidateBoxes.note(s, emptyList()))
        assertNull(CandidateBoxes.note(null, CandidateBoxes.of(s)))
    }

    @Test fun aGridOfCellsKeepsThePointsOnTheScreen() {
        val s = screen((1..12).map { node("항목 $it", (it - 1) * 200, height = 150) })
        for (b in CandidateBoxes.of(s)) {
            assertTrue("${b.name} ${b.x},${b.y}", b.x in 0..1080 && b.y in 0..2400)
            assertTrue(b.left < b.right && b.top < b.bottom)
        }
    }

    @Test fun oneGiantClickableNodeAsksForTheBoxesBeforeTheFirstTap() {
        // A web view that exposes the whole page as one clickable node: nothing named to aim at, so the boxes (and the
        // grid) are the way in from the first step, not after two misses (v0.0.55, AntiMisfire rule 3).
        val s = screen(listOf(node(null, 0, clickable = true, height = 2400)))
        assertTrue(CandidateBoxes.dominant(s))
        assertTrue(CandidateBoxes.needed(s, unchangedStreak = 0))
        // An ordinary dialog with one big sheet but named controls is not "dominant" by itself when the tree is rich.
        val rich = screen((1..8).map { node("버튼 $it", it * 200, clickable = true, height = 100) })
        assertFalse(CandidateBoxes.dominant(rich))
    }

    @Test fun anOrdinaryScreenWithOneBigContainerAsksForNothingExtra() {
        // v0.0.56: nearly every screen has one element covering most of it (a list, a scaffold, a scroll view). In
        // v0.0.55 that alone counted as "dominant", so every step carried a gridded screenshot and a box list —
        // slower steps, bigger prompts, nothing gained. The boxes are for a tree that cannot be aimed at.
        val nodes = listOf(node(null, 0, clickable = true, height = 2400)) +
            (1..6).map { node("버튼 $it", 100 + it * 200, clickable = true, height = 120) }
        val s = screen(nodes)
        assertFalse(CandidateBoxes.dominant(s))
        assertFalse(CandidateBoxes.needed(s, unchangedStreak = 0))
    }

    @Test fun aBoxKnowsWhetherATapLandsOnIt() {
        val s = screen(listOf(node(null, 300, clickable = true, height = 80)))
        val box = CandidateBoxes.of(s).first()
        assertTrue(box.contains(box.x, box.y))
        assertTrue(box.contains(box.left - 5, box.top - 5))
        assertFalse(box.contains(box.right + CandidateBoxes.SLACK + 1, box.y))
    }
}
