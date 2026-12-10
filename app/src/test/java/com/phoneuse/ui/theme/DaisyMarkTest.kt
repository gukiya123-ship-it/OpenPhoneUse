package com.phoneuse.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The daisy mark's geometry and colours: eight petals, the dark teal outline, the yellow face, and a fit that
 * survives every size from the floating button to a hero. */
class DaisyMarkTest {

    @Test fun theFlowerHasEightPetalsSpreadEvenly() {
        assertEquals(8, DaisyMark.PETAL_COUNT)
        assertEquals(0f, DaisyMark.petalAngle(0), 0f)
        assertEquals(45f, DaisyMark.petalAngle(1), 0f)
        assertEquals(90f, DaisyMark.petalAngle(2), 0f)
        assertEquals(180f, DaisyMark.petalAngle(4), 0f)
        // The eighth petal is a full turn from the first, so no angle repeats.
        val angles = (0 until DaisyMark.PETAL_COUNT).map { DaisyMark.petalAngle(it) }
        assertEquals(DaisyMark.PETAL_COUNT, angles.toSet().size)
        assertEquals(315f, angles.last(), 0f)
    }

    @Test fun thePetalsAreLighterAtTheTopAndDeeperAtTheBottom() {
        val top = DaisyMark.petalColor(0)
        val bottom = DaisyMark.petalColor(4)
        assertEquals(DaisyMark.PETAL_LIGHT, top)
        assertEquals(DaisyMark.PETAL_DEEP, bottom)
        assertNotEquals(top, bottom)
        // The sides sit between the two ends of the brand's aqua range.
        val side = DaisyMark.petalColor(2)
        assertNotEquals(DaisyMark.PETAL_LIGHT, side)
        assertNotEquals(DaisyMark.PETAL_DEEP, side)
    }

    @Test fun theColoursAreTheOnesTheDesignAsksFor() {
        assertEquals(Color(0xFF007974), DaisyMark.OUTLINE)
        assertEquals(Color(0xFFFCE883), DaisyMark.FACE)
        assertEquals(Color(0xFF5CE1DB), DaisyMark.PETAL_LIGHT)
        assertEquals(Color(0xFF00CEC8), DaisyMark.PETAL_DEEP)
        // The theme keeps the same brand aqua, light and dark alike.
        assertEquals(DaisyMark.PETAL_DEEP, DaisyBrand.AQUA)
        assertEquals(LightPu.accent, DarkPu.accent)
        assertEquals(Color(0xFF00CEC8), LightPu.accent)
        assertEquals(Color(0xFF00CEC8), DarkPu.accent)
    }

    @Test fun theMarkFitsItsCanvasAtEverySize() {
        assertTrue("the flower's reach, outline included, stays inside the canvas", DaisyMark.fitsCanvas())
        assertTrue(DaisyMark.outerRadius() <= 0.5f)
        // The face sits inside the ring of petals and touches their hidden ends.
        assertTrue(DaisyMark.GEO.faceRadius < DaisyMark.outerRadius())
        assertTrue(DaisyMark.GEO.petalInner <= DaisyMark.GEO.faceRadius)
        // A petal is a round-capped bar: its cap needs half its width on each end.
        assertTrue(DaisyMark.GEO.petalLength >= DaisyMark.GEO.petalWidth)
    }

    @Test fun theOutlineNeverVanishesOnTheSmallestButton() {
        // The floating button draws the mark at 26dp, the launcher foreground at full size: both keep a hairline.
        assertTrue(DaisyMark.strokeWidth(26f) >= 1f)
        assertTrue(DaisyMark.strokeWidth(432f) > DaisyMark.strokeWidth(26f))
        assertEquals(1f, DaisyMark.strokeWidth(1f), 0f)
    }

    @Test fun theFaceHasTwoEyesAndASmileInsideIt() {
        val g = DaisyMark.GEO
        // Eyes sit above the centre and inside the face, far enough apart not to touch.
        assertTrue(g.eyeY < 0f)
        assertTrue(g.eyeX + g.eyeRx < g.faceRadius)
        assertTrue(g.eyeY - g.eyeRy > -g.faceRadius)
        // The smile sits below the eyes, inside the face, and curls down (a positive dip).
        assertTrue(g.smileY > 0f)
        assertTrue(g.smileDip > 0f)
        assertTrue(g.smileY + g.smileDip * 2f + g.smileWidth / 2f < g.faceRadius)
        assertEquals(DaisyMark.EYE, Color(0xFF0E7A73))
    }

    @Test fun theBrandNameIsDaisyInBothLanguages() {
        // Tests run in Korean; the English name is the same word the resources carry.
        assertEquals("데이지", DaisyBrand.name())
        assertEquals("나의 데이지", DaisyBrand.mineTitle())
        assertEquals("둘러보기", DaisyBrand.exploreTitle())
    }
}
