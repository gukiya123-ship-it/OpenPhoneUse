package com.phoneuse.agent

import com.phoneuse.overlay.GuideItem
import com.phoneuse.overlay.GuideKind
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

/**
 * `guide_screen` and guide mode (v0.0.73): a mark names an element on the screen the model saw or a point on the
 * 0..1000 scale, everything else is refused with a readable line, and the mode turns a press into a mark without
 * touching the app.
 */
class GuideModuleTest {

    private val json = Json

    @After fun modeOff() = GuideMode.off()

    private fun screen(): CompressedScreen {
        val status = UiNode(
            windowId = 1,
            path = listOf(0),
            className = "android.widget.TextView",
            text = "상태 표시줄",
            contentDescription = null,
            hint = null,
            viewId = null,
            bounds = Bounds(0, 0, 1080, 60),
        )
        val button = UiNode(
            windowId = 1,
            path = listOf(1),
            className = "android.widget.Button",
            text = "로그인",
            contentDescription = null,
            hint = null,
            viewId = null,
            bounds = Bounds(120, 1400, 960, 1520),
            clickable = true,
        )
        return CompressedScreen(
            text = "[0] 상태 표시줄\n[1] 로그인",
            elements = mapOf(0 to status, 1 to button),
            labels = mapOf(0 to "상태 표시줄", 1 to "로그인"),
            packageName = "com.example",
            fullLabels = mapOf(0 to "상태 표시줄", 1 to "로그인"),
            displayWidth = 1080,
            displayHeight = 2400,
            density = 2.75f,
        )
    }

    private fun args(text: String): JsonObject = json.parseToJsonElement(text).let { it as JsonObject }

    @Test fun anElementIndexBecomesABoxAroundThatElement() {
        val items = GuidePlan.items(screen(), args("""{"marks":[{"kind":"box","index":1,"label":"로그인","number":1}]}"""))
        assertEquals(1, items.size)
        val box = items.single()
        assertEquals(GuideKind.BOX, box.kind)
        assertEquals(Bounds(120, 1400, 960, 1520), box.bounds)
        assertEquals("로그인", box.text)
        assertEquals(1, box.number)
    }

    @Test fun aPointIsReadOnTheThousandScale() {
        val items = GuidePlan.items(screen(), args("""{"marks":[{"kind":"point","x":500,"y":500,"label":"여기"}]}"""))
        val point = items.single()
        assertEquals(GuideKind.POINT, point.kind)
        // Half of 1080 and half of 2400, on the 0..1000 scale.
        assertEquals(539, point.x)
        assertEquals(1199, point.y)
    }

    @Test fun aBoxFromTwoPointsCoversThem() {
        val items = GuidePlan.items(screen(), args("""{"marks":[{"kind":"underline","x":100,"y":900,"to_x":900,"to_y":950}]}"""))
        assertEquals(GuideKind.UNDERLINE, items.single().kind)
        assertEquals(Bounds(107, 2159, 971, 2279), items.single().bounds)
    }

    @Test fun theLabelIsCutToWhatFits() {
        val long = "가".repeat(GuideItem.MAX_TEXT + 30)
        val items = GuidePlan.items(screen(), args("""{"marks":[{"x":10,"y":10,"label":"$long"}]}"""))
        assertTrue(items.single().text!!.length <= GuideItem.MAX_TEXT + 1)
    }

    @Test fun aMarkWithNoPlaceIsRefused() {
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"box","label":"x"}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("index"))
        }
    }

    @Test fun anElementThatIsNotThereIsRefused() {
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"box","index":7}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("[7]"))
        }
    }

    @Test fun anUnknownKindIsRefused() {
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"hexagon","x":1,"y":1}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("kind"))
        }
    }

    // ---- v0.0.80: the ink shapes Skydive draws ----

    @Test fun aCircleAroundAnElementOrAPointWithRadius() {
        val around = GuidePlan.items(screen(), args("""{"marks":[{"kind":"circle","index":1,"label":"여기"}]}""")).single()
        assertEquals(GuideKind.CIRCLE, around.kind)
        assertEquals(Bounds(120, 1400, 960, 1520), around.bounds)
        // x=500,y=500 with radius 100 on a 1080x2400 screen: centre (539,1199), radius 107 px.
        val at = GuidePlan.items(screen(), args("""{"marks":[{"kind":"circle","x":500,"y":500,"radius":100}]}""")).single()
        assertEquals(GuideKind.CIRCLE, at.kind)
        assertEquals(539 - 107, at.bounds.left)
        assertEquals(539 + 107, at.bounds.right)
        assertEquals(1199 - 107, at.bounds.top)
        assertEquals(1199 + 107, at.bounds.bottom)
    }

    @Test fun anArrowKeepsItsTailAndTipDirection() {
        val up = GuidePlan.items(screen(), args("""{"marks":[{"kind":"arrow","x":500,"y":800,"to_x":500,"to_y":200,"label":"누르세요"}]}""")).single()
        assertEquals(GuideKind.ARROW, up.kind)
        // Tail at the bottom, tip above it: the direction is kept, not sorted into a box.
        assertEquals(539, up.bounds.left)
        assertEquals(1919, up.bounds.top)
        assertEquals(539, up.bounds.right)
        assertEquals(479, up.bounds.bottom)
        assertEquals("누르세요", up.text)
        // An index as the tip points at that element's centre.
        val atButton = GuidePlan.items(screen(), args("""{"marks":[{"kind":"arrow","x":100,"y":200,"index":1}]}""")).single()
        assertEquals(540, atButton.bounds.right)
        assertEquals(1460, atButton.bounds.bottom)
        // No tip at all is refused.
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"arrow","x":1,"y":1}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("tip"))
        }
    }

    @Test fun aTextBubbleNeedsWordsAndAPlace() {
        val bubble = GuidePlan.items(screen(), args("""{"marks":[{"kind":"text","x":200,"y":300,"text":"여기를 누르면 돼요"}]}""")).single()
        assertEquals(GuideKind.TEXT, bubble.kind)
        assertEquals("여기를 누르면 돼요", bubble.text)
        assertEquals(215, bubble.bounds.left)
        assertEquals(719, bubble.bounds.top)
        // "label" is accepted as the words too, and missing words are refused.
        assertEquals("메모", GuidePlan.items(screen(), args("""{"marks":[{"kind":"label","x":10,"y":10,"label":"메모"}]}""")).single().text)
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"text","x":10,"y":10}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("text"))
        }
    }

    @Test fun aFreehandLineIsAPolylineOnThePixelScreen() {
        val pairs = GuidePlan.items(screen(), args("""{"marks":[{"kind":"line","points":[[100,100],[500,100],[500,300]]}]}""")).single()
        assertEquals(GuideKind.LINE, pairs.kind)
        assertEquals(listOf(107, 239, 539, 239, 539, 719), pairs.points)
        // A flat list of numbers and the "freehand" alias are read the same way.
        val flat = GuidePlan.items(screen(), args("""{"marks":[{"kind":"freehand","points":[100,100,500,100]}]}""")).single()
        assertEquals(listOf(107, 239, 539, 239), flat.points)
        // One point is not a line.
        try {
            GuidePlan.items(screen(), args("""{"marks":[{"kind":"line","points":[[100,100]]}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("points"))
        }
    }

    @Test fun theLongestGuideMayStaySixtySeconds() {
        assertEquals(60_000L, GuidePlan.MAX_SECONDS * 1000L)
        val items = GuidePlan.items(screen(), args("""{"marks":[{"x":10,"y":10}]}"""), seconds = 999)
        assertEquals(60_000L, items.single().ttlMs)
    }

    @Test fun theLiveDrawConvertsTheThousandScaleAndRefusesAnIndex() {
        val live = GuidePlan.live(
            1080, 2400,
            args("""{"marks":[{"kind":"circle","x":500,"y":500,"to_x":900,"to_y":700},{"kind":"arrow","x":500,"y":800,"to_x":200,"to_y":100,"label":"여기"}]}"""),
            seconds = 8,
        )
        assertEquals(2, live.size)
        assertEquals(GuideKind.CIRCLE, live[0].kind)
        assertEquals(8_000L, live[0].ttlMs)
        assertEquals(GuideKind.ARROW, live[1].kind)
        // 200/1000 * 1079 = 215 on the x axis and 239 on y.
        assertEquals(215, live[1].bounds.right)
        assertEquals(239, live[1].bounds.bottom)
        try {
            GuidePlan.live(1080, 2400, args("""{"marks":[{"index":1}]}"""))
            fail("expected a refusal")
        } catch (e: ArgException) {
            assertTrue(e.message!!.contains("index"))
        }
    }

    @Test fun clearGuideIsOneOfTheTools() {
        assertTrue("clear_guide" in GuideModule.NAMES)
        assertTrue(GuideSpecs.any { it.name == "clear_guide" })
        assertTrue(GuideSpecs.first { it.name == "guide_screen" }.description.contains("circle"))
    }

    @Test fun theSecondsAreTheMarksLifetime() {
        val items = GuidePlan.items(screen(), args("""{"marks":[{"index":0}]}"""), seconds = 9)
        assertEquals(9_000L, items.single().ttlMs)
    }

    @Test fun guideModeTurnsAPressIntoAMarkAndBack() {
        assertFalse(GuideMode.on.value)
        GuideMode.set(true)
        assertTrue(GuideMode.intercepts("tap"))
        assertTrue(GuideMode.intercepts("long_press"))
        assertTrue(GuideMode.intercepts("type_text"))
        // A press is pointed at; a screen move is redirected too (v0.0.75, see below), never intercepted as a press.
        assertFalse(GuideMode.intercepts("scroll"))
        assertFalse(GuideMode.intercepts("get_screen"))
        assertTrue(GuideMode.notice().startsWith("GUIDE MODE ON"))
        GuideMode.set(false)
        assertFalse(GuideMode.intercepts("tap"))
    }

    /**
     * v0.0.75: in guide mode the phone is not moved for the user either. A scroll would have scrolled his list and an
     * open_app would have switched his app, while the tap beside them only pointed — the mode promised him the phone.
     */
    @Test fun guideModeRedirectsScreenMovesAndNothingElse() {
        assertFalse(GuideMode.redirects("scroll"))
        GuideMode.set(true)
        assertTrue(GuideMode.redirects("scroll"))
        assertTrue(GuideMode.redirects("scroll_until"))
        assertTrue(GuideMode.redirects("open_app"))
        // Back, home and recents leave the screen; volume, camera and the like are not the user's screen.
        assertTrue(GuideMode.redirects("press_key", "back"))
        assertTrue(GuideMode.redirects("press_key", "home"))
        assertTrue(GuideMode.redirects("press_key", "recents"))
        assertFalse(GuideMode.redirects("press_key", "volume_up"))
        assertFalse(GuideMode.redirects("press_key", null))
        // Reading the screen is how guide mode works at all; a URL is not a press the user can make himself.
        assertFalse(GuideMode.redirects("get_screen"))
        assertFalse(GuideMode.redirects("open_uri"))
        assertFalse(GuideMode.redirects("tap"))
        GuideMode.set(false)
        assertFalse(GuideMode.redirects("scroll"))
        assertFalse(GuideMode.redirects("press_key", "back"))
    }

    /** The loop tells a guide step apart by its answer, so a pointed-at payment never owes the run a receipt. */
    @Test fun aGuideAnswerIsRecognisedAndAnOrdinaryOneIsNot() {
        assertTrue(ToolExecutor.wasGuide("GUIDE: marked \"로그인\" on the screen instead of pressing it"))
        assertTrue(ToolExecutor.wasGuide("GUIDE: nothing was done — the phone stays where the user has it."))
        assertFalse(ToolExecutor.wasGuide("OK"))
        assertFalse(ToolExecutor.wasGuide("ERROR: tap failed"))
    }

    @Test fun theStepMarksBoxTheControlAndRingTheSpot() {
        val marks = guideStepMarks(Bounds(10, 20, 110, 80), "로그인")
        assertEquals(2, marks.size)
        assertEquals(GuideKind.BOX, marks[0].kind)
        assertEquals("로그인", marks[0].text)
        assertEquals(GuideKind.RIPPLE, marks[1].kind)
        assertEquals(60, marks[1].x)
        assertEquals(50, marks[1].y)
    }

    @Test fun describeCountsWhatWasDrawn() {
        val marks = listOf(
            GuideItem.box(Bounds(0, 0, 10, 10), "a"),
            GuideItem.box(Bounds(0, 0, 10, 10), "b"),
            GuideItem.point(1, 1, "c"),
        )
        assertEquals("2 boxes, 1 pointer", GuidePlan.describe(marks))
    }
}
