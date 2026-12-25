package com.phoneuse.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The mark of 2026-12-11: seven flat aqua petals round a cream face, the tilted eyes and the smile, and no outline.
 * The launcher icon, the monochrome icon and the in-app mark are one drawing, so these tests hold all three to the
 * same table and the same three colours.
 */
class DaisyMarkTest {

    @Test fun theFlowerHasSevenPetals() {
        assertEquals(7, DaisyMark.PETAL_COUNT)
        // The petal edge is a closed table, and its bumps are the petals: exactly seven of them, none repeated.
        val peaks = DaisyMark.OUTLINE.indices.count { i ->
            DaisyMark.edge(i) > DaisyMark.edge(i - 1) && DaisyMark.edge(i) >= DaisyMark.edge(i + 1)
        }
        assertEquals(DaisyMark.PETAL_COUNT, peaks)
        // Every 3 degrees of the turn, so the table closes on itself without a seam.
        assertEquals(0f, 360f % DaisyMark.step(), 0.001f)
        assertEquals(120, DaisyMark.OUTLINE.size)
    }

    @Test fun theColoursAreTheOnesTheDrawingAsksFor() {
        // Seven flat aqua petals (#43EBD9), the cream face (#FCECAE), and the deep teal of the eyes and the smile
        // (#033241) — the same teal the icon's tile is made of.
        assertEquals(Color(0xFF43EBD9), DaisyMark.PETAL)
        assertEquals(Color(0xFFFCECAE), DaisyMark.FACE)
        assertEquals(Color(0xFF033241), DaisyMark.INK)
        assertEquals(DaisyMark.INK, DaisyMark.BACKDROP)
        // The brand aqua is the light theme's accent (v0.0.83 "Bloom").
        assertEquals(DaisyBrand.AQUA, LightPu.accent)
        assertEquals(Color(0xFF2FD8CC), DaisyBrand.AQUA)
        assertEquals(DarkPu.primary, Color(0xFF4FE3D6))
    }

    @Test fun thePetalsCarryNoOutline() {
        // The petals are filled and nothing else: the smile is the mark's only stroked path.
        val source = file("src/main/java/com/phoneuse/ui/theme/Daisy.kt").readText()
        assertEquals(1, Regex("Stroke\\(").findAll(source).count())
        assertTrue("the old outline colour is still in the mark", !source.contains("0xFF007974"))
    }

    @Test fun theMarkFitsItsCanvasAtEverySize() {
        assertTrue("the flower's reach stays inside the canvas", DaisyMark.fitsCanvas())
        assertTrue(DaisyMark.reach() * DaisyMark.GEO.faceRadius <= 0.5f)
        // The newest drawing reaches 2.625 face radii out, so the face is a smaller share of the mark than before.
        assertEquals(2.625f, DaisyMark.reach(), 0.001f)
        // The face sits entirely inside the ring of petals, so no petal gap needs an outline to read.
        assertTrue(DaisyMark.OUTLINE.min() > 1f)
    }

    @Test fun theFaceIsDrawnInsideThePetals() {
        val g = DaisyMark.GEO
        // Both eyes sit on the cream, apart from each other and from its edge.
        for ((x, y, r) in listOf(
            Triple(g.eyeLeftX, g.eyeLeftY, g.eyeLeftR),
            Triple(g.eyeRightX, g.eyeRightY, g.eyeRightR),
        )) {
            assertTrue("an eye leaves the face", hypot(x, y) + r < 1f)
            assertTrue("an eye is too small to read", r > 0.1f)
        }
        assertTrue(g.eyeRightX - g.eyeLeftX > g.eyeLeftR + g.eyeRightR)
        // The right eye sits higher than the left, as it does in the drawing: the face is tilted.
        assertTrue(g.eyeRightY < g.eyeLeftY)
    }

    @Test fun theSmileHangsBelowTheEyesAndStaysOnTheCream() {
        val g = DaisyMark.GEO
        val half = g.smileStroke / 2f
        // The line's lowest point, round half-width included, sits below both eyes.
        val lowest = g.smileY + g.smileRadius + half
        assertTrue("the smile is not below the eyes", lowest > g.eyeLeftY && lowest > g.eyeRightY)
        assertTrue("the smile curls the wrong way", g.smileSweep > 0f && g.smileSweep < 180f)
        // Every point of the drawn line, its round ends included, stays on the face.
        var a = g.smileStart
        while (a <= g.smileStart + g.smileSweep) {
            val rad = Math.toRadians(a.toDouble())
            val x = g.smileX + g.smileRadius * cos(rad).toFloat()
            val y = g.smileY + g.smileRadius * sin(rad).toFloat()
            assertTrue("the smile leaves the face at $a degrees", hypot(x, y) + half < 1f)
            a += 2f
        }
        assertTrue("the smile climbs to the right", g.smileX > 0f)
    }

    @Test fun theLauncherIconDrawsTheSameFlower() {
        val mono = resource("drawable/ic_launcher_monochrome.xml")
        // One quadratic per sampled edge: the same table the mark is drawn from.
        assertEquals(DaisyMark.OUTLINE.size, Regex("Q").findAll(mono).count())
        // The eyes and the smile are punched out of the one flat shape, so the system's tint still shows the face.
        assertTrue(mono.contains("android:fillType=\"evenOdd\""))
        assertTrue(mono.contains("android:viewportWidth=\"108\""))
        assertTrue("the old eight-petal icon is still there", !mono.contains("M45.56,43.2"))
    }

    @Test fun theStatusBarIconIsTheSameFlower() {
        val stat = resource("drawable/ic_stat_phoneuse.xml")
        assertEquals(DaisyMark.OUTLINE.size, Regex("Q").findAll(stat).count())
        assertTrue(stat.contains("android:fillType=\"evenOdd\""))
        assertTrue(stat.contains("android:viewportWidth=\"24"))
    }

    @Test fun theLauncherLayersAreTheIconColours() {
        for (folder in listOf("drawable-nodpi", "drawable-night-nodpi")) {
            val background = image("$folder/ic_launcher_background.png")
            assertEquals(432, background.width)
            assertEquals(432, background.height)
            // A single deep teal, edge to edge: no gradient, no second tile colour at night.
            assertEquals(0x033241, background.getRGB(8, 8) and 0xFFFFFF)
            assertEquals(0x033241, background.getRGB(424, 424) and 0xFFFFFF)

            val foreground = image("$folder/ic_launcher_foreground.png")
            assertEquals(432, foreground.width)
            // The flower's own three colours, and the middle of the icon left transparent for them.
            val seen = HashSet<Int>()
            for (y in 0 until 432 step 2) {
                for (x in 0 until 432 step 2) {
                    val px = foreground.getRGB(x, y)
                    if ((px ushr 24) == 0xFF) seen.add(px and 0xFFFFFF)
                }
            }
            assertTrue("the petals are missing", seen.contains(0x43EBD9))
            assertTrue("the face is missing", seen.contains(0xFCECAE))
            assertTrue("the eyes and smile are missing", seen.contains(0x033241))
            assertEquals("the foreground is not transparent around the flower", 0, foreground.getRGB(2, 2) ushr 24)
        }
    }

    @Test fun theBrandNameIsDaisyInBothLanguages() {
        // Tests run in Korean; the English name is the same word the resources carry.
        assertEquals("데이지", DaisyBrand.name())
        assertEquals("마이", DaisyBrand.mineTitle())
        assertEquals("둘러보기", DaisyBrand.exploreTitle())
    }

    private fun resource(path: String): String = file("src/main/res/$path").readText()

    private fun image(path: String) = ImageIO.read(file("src/main/res/$path"))

    private fun file(relative: String): File =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
            ?: error("not found: $relative (from ${File(".").absolutePath})")
}
