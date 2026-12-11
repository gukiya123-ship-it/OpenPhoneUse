package com.phoneuse.ui.theme

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The petals while a task runs: each of the seven turns around its own hinge, a seventh of the loop apart, so the
 * flower ripples petal by petal instead of turning as one piece.
 */
class DaisyPetalsTest {

    private val loop = (2 * Math.PI).toFloat()
    private val phases = (0..48).map { it * loop / 48f }

    @Test fun theSevenPetalsTileTheOutline() {
        val n = DaisyMark.OUTLINE.size
        val all = (0 until DaisyMark.PETAL_COUNT).flatMap { DaisyPetals.samples(it).toList() }.map { it % n }.toSet()
        // Every sample edge belongs to a petal, and no petal takes more than its share.
        assertEquals((0 until n).toSet(), all)
        for (p in 0 until DaisyMark.PETAL_COUNT) {
            val count = DaisyPetals.samples(p).count()
            assertTrue("petal $p takes $count samples", count in DaisyPetals.slice()..DaisyPetals.slice() + 2)
        }
    }

    @Test fun eachPetalHingesInTheMiddleOfItsOwnSlice() {
        for (p in 0 until DaisyMark.PETAL_COUNT) {
            val middle = DaisyPetals.middle(p)
            // A seventh of a turn apart, the first one between 3 and 4 o'clock.
            assertEquals((p + 0.5f) * 360f / DaisyMark.PETAL_COUNT, middle, 0.01f)
            assertTrue(middle >= 0f && middle < 360f)
        }
    }

    @Test fun thePetalsAreNotAllInStep() {
        // The whole point: the seven are spread through the wave, so the flower ripples instead of turning as one
        // piece. Two petals mirrored across the flower can share a lean, but never all seven.
        for (phase in phases) {
            val leans = (0 until DaisyMark.PETAL_COUNT).map { DaisyPetals.lean(it, phase) }
            assertTrue("all petals move as one at $phase", leans.max() - leans.min() > DaisyPetals.LEAN * 1.2f)
            assertTrue("too few different leans at $phase", leans.toSet().size >= 5)
        }
    }

    @Test fun aPetalLeansBothWaysAndComesBackToItsPlace() {
        val p = 2
        val leans = phases.map { DaisyPetals.lean(p, it) }
        assertTrue("the petal never leans out", leans.any { it > DaisyPetals.LEAN * 0.98f })
        assertTrue("the petal never leans in", leans.any { it < -DaisyPetals.LEAN * 0.98f })
        assertTrue("the petal never returns to its place", leans.any { abs(it) < 0.02f })
        // A full loop puts every petal back exactly where it started.
        for (q in 0 until DaisyMark.PETAL_COUNT) {
            assertEquals(DaisyPetals.lean(q, 0f), DaisyPetals.lean(q, loop), 0.0001f)
            assertEquals(DaisyPetals.width(q, 0f), DaisyPetals.width(q, loop), 0.0001f)
        }
    }

    @Test fun aPetalTurnsEdgeOnWhileTheOthersFaceUs() {
        // The turn is what makes each petal read as turning on its own axis: full width when it faces the viewer,
        // a narrow edge when it is turned away, and the seven of them are not narrow at the same moment.
        var sawNarrow = false
        var sawFull = false
        for (phase in phases) {
            val widths = (0 until DaisyMark.PETAL_COUNT).map { DaisyPetals.width(it, phase) }
            assertTrue(widths.all { it in DaisyPetals.NARROW..1.0001f })
            if (widths.min() < DaisyPetals.NARROW + 0.01f) sawNarrow = true
            if (widths.max() > 0.99f) sawFull = true
            assertTrue("all petals turn at once", widths.max() - widths.min() > 0.2f)
        }
        assertTrue(sawNarrow)
        assertTrue(sawFull)
    }

    @Test fun everyPetalStaysInsideTheCanvasAndUnderTheFace() {
        val center = Offset(50f, 50f)
        val r = 100f * DaisyMark.GEO.faceRadius
        for (phase in phases) {
            for (p in 0 until DaisyMark.PETAL_COUNT) {
                // The hinge is always hidden by the face: only the outer part of a petal moves. (It is the first
                // point of the petal's own outline.)
                val hinge = DaisyPetals.place(DaisyPetals.outline(p).first(), p, phase, center, r)
                val hingeDistance = hypot(hinge.x - center.x, hinge.y - center.y) / r
                assertEquals("hinge of petal $p leaves the face", DaisyPetals.PIVOT, hingeDistance, 0.001f)
                assertTrue(hingeDistance <= 1f)
                // Nothing reaches past the drawn flower's own edge: the mark still fits its box.
                for (point in DaisyPetals.outline(p)) {
                    val at = DaisyPetals.place(point, p, phase, center, r)
                    val reach = hypot(at.x - center.x, at.y - center.y) / r
                    assertTrue("petal $p reaches past the canvas at $phase", reach <= DaisyMark.reach() + 0.01f)
                }
            }
        }
    }

    @Test fun aPetalIsItsOwnSliceOfTheMark() {
        // At the phase where a petal faces the viewer and sits in its place, the placed outline is exactly the slice
        // of the mark it was cut from.
        val center = Offset(0f, 0f)
        val r = 1f
        for (p in 0 until DaisyMark.PETAL_COUNT) {
            val calm = (loop - DaisyPetals.offset(p)) % loop
            assertEquals(0f, DaisyPetals.lean(p, calm), 1e-4f)
            assertEquals(1f, DaisyPetals.width(p, calm), 1e-4f)
            val placed = DaisyPetals.outline(p).map { DaisyPetals.place(it, p, calm, center, r) }
            assertEquals(DaisyPetals.samples(p).count() + 1, placed.size)
            // The hinge comes first, PIVOT face radii from the centre along the petal's middle.
            val a = Math.toRadians(DaisyPetals.middle(p).toDouble())
            val u = Offset(kotlin.math.cos(a).toFloat(), -kotlin.math.sin(a).toFloat())
            assertEquals(DaisyPetals.PIVOT, placed.first().x * u.x + placed.first().y * u.y, 0.001f)
            assertEquals(0f, placed.first().x * -u.y + placed.first().y * u.x, 0.001f)
        }
    }
}
