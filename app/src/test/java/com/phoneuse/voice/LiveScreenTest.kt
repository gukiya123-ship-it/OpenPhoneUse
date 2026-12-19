package com.phoneuse.voice

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.UiNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live screen of a call (v0.0.68): how often a picture goes up, which screens never do, what a point on it means,
 * and how the model's fast tools are read. All pure, so every rule is checked without a phone.
 */
class LiveScreenTest {

    // ---- When a frame is due ----

    @Test fun theFirstFrameGoesAtOnceAndThenAtMostOnceASecond() {
        assertTrue(LiveFrame.due(now = 5_000, lastAt = 0, changed = false))
        // Right after a frame, nothing goes, changed or not.
        assertFalse(LiveFrame.due(now = 5_200, lastAt = 5_000, changed = true))
        assertFalse(LiveFrame.due(now = 5_999, lastAt = 5_000, changed = true))
        // A second later a changed screen goes.
        assertTrue(LiveFrame.due(now = 6_000, lastAt = 5_000, changed = true))
    }

    @Test fun aStillScreenIsRefreshedOnTheTimerAndNothingElse() {
        assertFalse(LiveFrame.due(now = 6_000, lastAt = 5_000, changed = false))
        assertFalse(LiveFrame.due(now = 8_900, lastAt = 5_000, changed = false))
        assertTrue(LiveFrame.due(now = 9_000, lastAt = 5_000, changed = false))
    }

    @Test fun aRunningTaskSlowsThePicturesDown() {
        // The dock is on the screen while a task runs, and every picture hides it for the capture: three seconds
        // apart is a blink the user can bear, one second apart is not.
        assertEquals(3_000L, LiveFrame.BUSY_GAP_MS)
        assertFalse(LiveFrame.due(now = 6_000, lastAt = 5_000, changed = true, minGap = LiveFrame.BUSY_GAP_MS))
        assertTrue(LiveFrame.due(now = 8_000, lastAt = 5_000, changed = true, minGap = LiveFrame.BUSY_GAP_MS))
    }

    @Test fun theFrameMatchesSkydivesDefault1280AtQuality70() {
        // v0.0.81: the owner asked for Skydive's own default: 1280 px on the long side, JPEG quality 70.
        assertEquals(1280, LiveFrame.MAX_EDGE)
        assertEquals(70, LiveFrame.QUALITY)
        assertTrue(LiveFrame.MAX_EDGE >= 1280)
    }

    // ---- What is never sent ----

    @Test fun onlyOurOwnAppIsNeverSent() {
        assertTrue(LiveScreenGuard.sends(ownAppInFront = false))
        // Settings shows the user's API keys in plain text.
        assertFalse(LiveScreenGuard.sends(ownAppInFront = true))
        // v0.0.69: a password, PIN or card screen goes up like any other — the call works on it.
    }

    @Test fun anImageRefusalStopsThePicturesAndNotTheCall() {
        assertTrue(LiveReject.imageRefused("Invalid mimeType: image/jpeg is not supported"))
        assertTrue(LiveReject.imageRefused("Unknown name \"video\" at 'realtime_input'"))
        assertTrue(LiveReject.imageRefused("Unknown name \"mediaChunks\" at 'realtime_input'"))
        // A refused key or an exhausted quota is the call's own failure, not a picture's.
        assertFalse(LiveReject.imageRefused("API key not valid. Please pass a valid API key."))
        assertFalse(LiveReject.imageRefused("Resource has been exhausted (e.g. check quota)."))
    }

    // ---- The point the model gave ----

    @Test fun aPointOnTheThousandScaleIsReadAsItIs() {
        assertEquals(0, LivePoint.of(0, framePixels = 540))
        assertEquals(500, LivePoint.of(500, framePixels = 540))
        assertEquals(1_000, LivePoint.of(1_000, framePixels = 540))
        // Beyond the scale is clamped to the screen's edge, never wrapped.
        assertEquals(1_000, LivePoint.of(1_400, framePixels = 1_170))
        assertEquals(0, LivePoint.of(-30, framePixels = 540))
    }

    @Test fun aPointInThePicturesOwnPixelsIsTurnedIntoTheScale() {
        // 0-1000 is the scale Gemini answers in, so a value inside it is taken as that scale (270 is a quarter down
        // the screen), never guessed to be a pixel of the picture.
        assertEquals(270, LivePoint.of(270, framePixels = 540))
        // A value that cannot be on the 0-1000 scale is read as the picture's own pixels: the bottom of a 1170-px
        // tall picture is the bottom of the screen.
        assertEquals(1_000, LivePoint.of(1_170, framePixels = 1_170))
        // A wide picture keeps the proportion: 1600 of 2000 is 80% across.
        assertEquals(800, LivePoint.of(1_600, framePixels = 2_000))
        // Without a picture size there is nothing to convert from, so the value is kept and clamped.
        assertEquals(1_000, LivePoint.of(1_200, framePixels = null))
    }

    @Test fun theScaleBecomesAPixelOnThePhoneOwnScreen() {
        assertEquals(0, LivePoint.px(0, 1080))
        assertEquals(1_079, LivePoint.px(1_000, 1080))
        assertEquals(539, LivePoint.px(500, 1080))
        assertEquals(1_169, LivePoint.px(1_000, 1170))
        assertEquals(0, LivePoint.px(500, 0))
    }

    // ---- The field "type this" goes into ----

    @Test fun theFieldWithTheCaretIsTheOneTypedInto() {
        val first = field(text = "검색", focused = false)
        val caret = field(text = "메시지", focused = true)
        assertEquals(caret, LiveField.target(listOf(first, caret)))
    }

    @Test fun aSingleFieldIsFoundWithoutACaretAndAScreenWithNoneSaysSo() {
        val only = field(text = "이름", focused = false)
        assertEquals(only, LiveField.target(listOf(only)))
        assertNull(LiveField.target(listOf(node(text = "로그인", editable = false))))
        // Two fields and no caret is a guess: the model is told to tap one first.
        assertNull(LiveField.target(listOf(field(text = "아이디", focused = false), field(text = "비번", focused = false))))
    }

    // ---- What the model's fast tools mean ----

    @Test fun aTapIsAPointOnTheThousandScale() {
        val command = LiveTools.command(LiveTools.TAP_SCREEN, args("""{"x":850,"y":120}"""))
        assertEquals(LiveCommand.Tap(850, 120), command)
        // Half a point is still a point: the values are clamped to the screen, never off it.
        assertEquals(LiveCommand.Tap(1_000, 999), LiveTools.command(LiveTools.TAP_SCREEN, args("""{"x":2500,"y":999}"""), 540, 1170))
    }

    @Test fun aTapWithoutBothPointsIsNotATap() {
        assertNull(LiveTools.command(LiveTools.TAP_SCREEN, args("""{"x":850}""")))
        assertNull(LiveTools.command(LiveTools.TAP_SCREEN, args("{}")))
        assertNull(LiveTools.command(LiveTools.TAP_SCREEN, args("""{"x":"오른쪽","y":120}""")))
    }

    @Test fun aSwipeIsADirectionOrTwoPoints() {
        // "밑으로 내려" — the direction goes through the engine's own scroll, which knows the app's conventions.
        assertEquals(LiveCommand.Scroll("down"), LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"direction":"Down"}""")))
        assertEquals(LiveCommand.Scroll("up"), LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"direction":"up"}""")))
        // A drag keeps its own points and its own length, within what a phone can do.
        assertEquals(
            LiveCommand.Swipe(500, 750, 500, 250, 260),
            LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"x":500,"y":750,"to_x":500,"to_y":250}""")),
        )
        assertEquals(
            LiveCommand.Swipe(0, 0, 1_000, 1_000, 2_000),
            LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"x":0,"y":0,"to_x":1000,"to_y":1000,"duration_ms":99000}""")),
        )
        // Neither a direction nor a full pair: nothing to do.
        assertNull(LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"direction":"sideways"}""")))
        assertNull(LiveTools.command(LiveTools.SWIPE_SCREEN, args("""{"x":500}""")))
    }

    @Test fun typingCarriesTheWordsAndTheEnter() {
        assertEquals(LiveCommand.Type("강남역", false), LiveTools.command(LiveTools.TYPE_TEXT, args("""{"text":"강남역"}""")))
        assertEquals(LiveCommand.Type("강남역", true), LiveTools.command(LiveTools.TYPE_TEXT, args("""{"text":"강남역","enter":true}""")))
        // Empty words are not a keystroke, and a long paragraph is cut to what one field should hold.
        assertNull(LiveTools.command(LiveTools.TYPE_TEXT, args("""{"text":""}""")))
        assertNull(LiveTools.command(LiveTools.TYPE_TEXT, args("{}")))
        val long = LiveTools.command(LiveTools.TYPE_TEXT, args("""{"text":"${"가".repeat(5_000)}"}""")) as LiveCommand.Type
        assertEquals(LiveTools.MAX_TEXT, long.text.length)
    }

    @Test fun backSteerAndStopAreReadToo() {
        assertEquals(LiveCommand.Back, LiveTools.command(LiveTools.PRESS_BACK, args("{}")))
        assertEquals(
            LiveCommand.Steer("아니 그거 말고 첫 번째"),
            LiveTools.command(LiveTools.STEER_TASK, args("""{"instruction":"  아니 그거 말고 첫 번째  "}""")),
        )
        assertNull(LiveTools.command(LiveTools.STEER_TASK, args("""{"instruction":"   "}""")))
        assertEquals(LiveCommand.StopTask, LiveTools.command(LiveTools.STOP_TASK, args("{}")))
        // A name this build does not have is not turned into an action.
        assertNull(LiveTools.command("no_such_tool", args("""{"name":"coupang"}""")))
    }

    // ---- The picture frame ----

    @Test fun thePictureGoesUpAsAJpegFrameAndTheOldFieldStillExists() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val frame = GeminiLiveCall.GeminiLiveProtocol.imageFrame(jpeg)["realtimeInput"]!!.jsonObject
        val video = frame["video"]!!.jsonObject
        assertEquals("image/jpeg", video["mimeType"]!!.jsonPrimitive.content)
        assertEquals("/9gBAg==", video["data"]!!.jsonPrimitive.content)
        // A live model that does not know `video` gets the older name for the same blob, once.
        val legacy = GeminiLiveCall.GeminiLiveProtocol.imageFrame(jpeg, legacy = true)["realtimeInput"]!!.jsonObject
        assertFalse(legacy.containsKey("video"))
        assertEquals("image/jpeg", legacy["mediaChunks"]!!.jsonArray[0].jsonObject["mimeType"]!!.jsonPrimitive.content)
    }

    // ---- v0.0.80: live ink and the faster frame loop ----

    @Test fun theLiveModelCanDrawAndClearInk() {
        val draw = LiveTools.command(
            LiveTools.DRAW_SCREEN,
            args("""{"marks":[{"kind":"circle","x":500,"y":500,"radius":80,"label":"여기"}],"seconds":10}"""),
        ) as LiveCommand.Draw
        assertEquals(10, draw.seconds)
        assertEquals(1, draw.marks.size)
        assertEquals(8, (LiveTools.command(LiveTools.DRAW_SCREEN, args("""{"marks":[{"kind":"box","x":1,"y":1}]}""")) as LiveCommand.Draw).seconds)
        assertEquals(60, (LiveTools.command(LiveTools.DRAW_SCREEN, args("""{"marks":[{"x":1,"y":1}],"seconds":999}""")) as LiveCommand.Draw).seconds)
        assertEquals(LiveCommand.ClearMarks, LiveTools.command(LiveTools.CLEAR_SCREEN, args("{}")))
        // No marks is not a drawing; an unknown name is not an action.
        assertNull(LiveTools.command(LiveTools.DRAW_SCREEN, args("{}")))
        assertNull(LiveTools.command(LiveTools.DRAW_SCREEN, args("""{"marks":[]}""")))
        assertTrue(LiveTools.DRAW_SCREEN in LiveTools.DIRECT)
        assertTrue(LiveTools.CLEAR_SCREEN in LiveTools.DIRECT)
    }

    @Test fun theScreenLoopLooksMoreOftenForAChange() {
        assertEquals(120L, LiveFrame.TICK_MS)
        // The per-frame gap is still one second: 1 fps is the live picture.
        assertEquals(1_000L, LiveFrame.MIN_GAP_MS)
        assertTrue(LiveFrame.TICK_MS < 250L)
    }

    @Test fun theRestOfThePhonesHandsAreReadInThisSessionToo() {
        // v0.0.81: long press, press by words, scroll, system keys, open app and open link — all direct commands.
        assertEquals(LiveCommand.LongPress(500, 600), LiveTools.command(LiveTools.LONG_PRESS_SCREEN, args("""{"x":500,"y":600}""")))
        assertNull(LiveTools.command(LiveTools.LONG_PRESS_SCREEN, args("""{"x":500}""")))
        assertEquals(LiveCommand.TapText("로그인", false), LiveTools.command(LiveTools.TAP_TEXT, args("""{"text":"  로그인  "}""")))
        assertEquals(LiveCommand.TapText("카카오톡", true), LiveTools.command(LiveTools.TAP_TEXT, args("""{"label":"카카오톡","long":true}""")))
        assertNull(LiveTools.command(LiveTools.TAP_TEXT, args("""{"text":"   "}""")))
        assertEquals(LiveCommand.Scroll("down"), LiveTools.command(LiveTools.SCROLL_SCREEN, args("""{"direction":"DOWN"}""")))
        assertNull(LiveTools.command(LiveTools.SCROLL_SCREEN, args("""{"direction":"sideways"}""")))
        for (key in listOf("home", "recents", "notifications", "quick_settings")) {
            assertEquals(LiveCommand.PressKey(key), LiveTools.command(LiveTools.PRESS_KEY, args("""{"key":"$key"}""")))
        }
        // Back through press_key is the same back the older tool sends.
        assertEquals(LiveCommand.Back, LiveTools.command(LiveTools.PRESS_KEY, args("""{"key":"back"}""")))
        assertNull(LiveTools.command(LiveTools.PRESS_KEY, args("""{"key":"power"}""")))
        assertEquals(LiveCommand.OpenApp("카카오톡"), LiveTools.command(LiveTools.OPEN_APP, args("""{"name":" 카카오톡 "}""")))
        assertEquals(LiveCommand.OpenApp("com.kakao.talk"), LiveTools.command(LiveTools.OPEN_APP, args("""{"package":"com.kakao.talk"}""")))
        assertNull(LiveTools.command(LiveTools.OPEN_APP, args("""{"name":"  "}""")))
        assertEquals(LiveCommand.OpenUrl("https://map.naver.com"), LiveTools.command(LiveTools.OPEN_URL, args("""{"url":"https://map.naver.com"}""")))
        assertNull(LiveTools.command(LiveTools.OPEN_URL, args("""{"url":"  "}""")))
        for (name in listOf(
            LiveTools.LONG_PRESS_SCREEN, LiveTools.TAP_TEXT, LiveTools.SCROLL_SCREEN, LiveTools.PRESS_KEY,
            LiveTools.OPEN_APP, LiveTools.OPEN_URL,
        )) {
            assertTrue("$name is not direct", name in LiveTools.DIRECT)
        }
    }

    @Test fun theSetupDeclaresTheDrawAndClearTools() {
        val setup = GeminiLiveCall.GeminiLiveSetup.json("gemini-4-live").toString()
        assertTrue(setup.contains("\"draw_screen\""))
        assertTrue(setup.contains("\"clear_screen\""))
        assertTrue(setup.contains("\"radius\""))
        assertTrue(setup.contains("\"points\""))
        // v0.0.81: the single-session tools are declared in the same setup.
        for (name in listOf("long_press_screen", "tap_text", "scroll_screen", "press_key", "open_app", "open_url")) {
            assertTrue("missing $name", setup.contains("\"$name\""))
        }
    }

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    private fun field(text: String?, focused: Boolean) = node(text = text, editable = true, focused = focused)

    private fun node(
        text: String?,
        editable: Boolean = false,
        focused: Boolean = false,
        password: Boolean = false,
    ) = UiNode(
        windowId = 1,
        path = listOf(0),
        className = "android.widget.EditText",
        text = text,
        contentDescription = null,
        hint = null,
        viewId = null,
        bounds = Bounds(0, 0, 100, 100),
        editable = editable,
        focused = focused,
        password = password,
    )
}
