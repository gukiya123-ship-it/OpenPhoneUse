package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * The screen tools' specs. Their logic is ToolExecutor's own screen module (it shares the executor's screen
 * state); delegate is run by AgentLoop's helper and is offered only while that helper works.
 */

private val index = prop("integer", "Element number shown as [n] on the screen.")
private val coordX = prop("integer", "X pixel coordinate.")
private val coordY = prop("integer", "Y pixel coordinate.")

private val direction = enumProp("Scroll direction.", listOf("up", "down", "left", "right"))

/** The screenshot option that draws real pixel coordinates, for screens whose element tree is unreadable. */
private val gridProp = prop(
    "boolean",
    "Draw a pixel coordinate grid on the picture, labelled with real screen pixels. Use it on a game, a canvas or " +
        "a photo editor, where the element list cannot tell you where to tap.",
)

private val batchActions = buildJsonObject {
    put("type", "array")
    put(
        "description",
        "Steps run in order. Allowed tools: tap, long_press, type_text, scroll, scroll_until, swipe, pinch, rotate, two_finger_swipe, press_key, " +
            "open_app, open_uri, wait. Use rotate or two_finger_swipe only as the first step, with coordinates and no args.target. " +
            "A step that names an element uses args.index (on the screen you saw) or " +
            "args.target, the element's visible label (button text, tab name, field hint). target works on screens " +
            "you have not seen yet: the step waits up to 3 s for the label to appear, so one batch can run through " +
            "several screens. A step that pays, sends, deletes or changes a setting carries risk and effect in its " +
            "args like the single tool. Stops where a target never appears, an index is gone or a step fails, and " +
            "returns the screen there.",
    )
    putJsonObject("items") {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("tool") { put("type", "string") }
            putJsonObject("args") { put("type", "object") }
        }
        putJsonArray("required") {
            add(JsonPrimitive("tool"))
            add(JsonPrimitive("args"))
        }
    }
}

/** The step shape of batch_actions: the same {tool, args} objects, but only the ordinary tools and a few of them. */
private val batchActionSteps = buildJsonObject {
    put("type", "array")
    put("minItems", 2)
    put("maxItems", 4)
    put(
        "description",
        "2 to 4 steps run in order. Allowed tools: ${BatchAction.TOOLS.sorted().joinToString(", ")}. " +
            "A step names its element with args.index (on the screen you saw) or args.target (its visible label, " +
            "which may be on a screen you have not seen yet). Steps that pay, send, delete or change a setting go " +
            "alone instead (tap, type_text with submit, ... as their own call).",
    )
    putJsonObject("items") {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("tool") { put("type", "string") }
            putJsonObject("args") { put("type", "object") }
        }
        putJsonArray("required") {
            add(JsonPrimitive("tool"))
            add(JsonPrimitive("args"))
        }
    }
}

internal object ScreenToolSpecs {
    val all: List<ToolSpec> = listOf(
        ToolSpec(
            "tap",
            "Tap an element by index, or a point by x and y. Set user_authorized only if the user explicitly asked for this send/post action.",
            schema(
                props = mapOf(
                    "index" to index, "x" to coordX, "y" to coordY,
                    "user_authorized" to prop("boolean", "True if the user explicitly asked for this send/post action."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "long_press",
            "Long-press an element by index, or a point by x and y.",
            schema(props = mapOf("index" to index, "x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "type_text",
            "Type text into an editable element. Set submit to press the keyboard action key afterwards.",
            schema(
                required = listOf("index", "text"),
                props = mapOf(
                    "index" to index,
                    "text" to prop("string", "Text to enter."),
                    "submit" to prop("boolean", "Press Enter/Search after typing."),
                    "user_authorized" to prop("boolean", "True if the user explicitly asked to send this text."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "scroll",
            "Scroll a scrollable element by index, or the screen center if no index is given.",
            schema(required = listOf("direction"), props = mapOf("index" to index, "direction" to direction)),
        ),
        ToolSpec(
            "scroll_until",
            "Scroll a long list by itself until the item you name appears, then stop on it. The phone swipes smoothly " +
                "and reads the screen between swipes (no model round trip), so a marketplace feed, a shopping result " +
                "list, a long menu or a chat list is searched in one step instead of one scroll per turn. Give the words " +
                "of the item (keywords) or a regex. It returns the element number, text and position to use next, or " +
                "NOT FOUND with the items it passed. Set direction=up when the item may be above the current screen.",
            schema(
                props = mapOf(
                    "keywords" to arr(str("Words the item's label has (any of them). Case and spacing are ignored."), "For example [\"아이폰 15\", \"iPhone 15\"]."),
                    "regex" to str("A regular expression to match the item's label, when the words are not enough."),
                    "exclude_keywords" to arr(str("Labels to skip (an ad, a sold-out card, a different model)."), "For example [\"광고\", \"판매완료\"]."),
                    "direction" to direction,
                    "max_swipes" to prop("integer", "How many swipes the search may take (default 12, at most ${ScrollUntil.MAX_SWIPES})."),
                ),
            ),
        ),
        ToolSpec(
            "swipe",
            "Swipe between two points. Start away from the screen edges: an edge start is the system back/home " +
                "gesture, so starts near an edge are moved inward. Prefer scroll for lists.",
            schema(
                required = listOf("x1", "y1", "x2", "y2"),
                props = mapOf(
                    "x1" to coordX, "y1" to coordY,
                    "x2" to coordX, "y2" to coordY,
                    "duration_ms" to prop("integer", "Swipe duration in milliseconds (default 300)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "pinch",
            "Two-finger pinch centered on a point: zoom in (fingers spread) or out (fingers close) on a map, photo, " +
                "document or game board. Repeat it to zoom further. pinch_out and pinch_in are the same gesture with " +
                "the direction already chosen.",
            schema(
                required = listOf("x", "y", "zoom"),
                props = mapOf(
                    "x" to coordX, "y" to coordY,
                    "zoom" to enumProp("in makes things bigger, out smaller.", listOf("in", "out")),
                ),
            ),
        ),
        // v0.0.73: the direction as its own tool, the way the open-source agents offer it — a model told to "zoom in"
        // passes the point and forgets the extra word, and one call that always does what its name says costs nothing.
        ToolSpec(
            "pinch_out",
            "Zoom in: two fingers start close together around (x, y) and spread apart, so a map, a photo, a document " +
                "or a video gets bigger. Repeat to zoom further.",
            schema(required = listOf("x", "y"), props = mapOf("x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "pinch_in",
            "Zoom out: two fingers start apart around (x, y) and come together, so a map, a photo, a document or a " +
                "video gets smaller. Repeat to zoom further out.",
            schema(required = listOf("x", "y"), props = mapOf("x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "rotate",
            "Turn a selected sticker or a map by twisting two fingers around (x, y). They start to the left and right of the pivot. " +
                "Choose a smaller spread_px to fit both fingers on a narrow target. Near an edge the pivot or spread may change. " +
                "The result reports the actual pivot and finger starts. Check the resulting screen before adjusting.",
            schema(
                required = listOf("x", "y", "direction", "degrees"),
                props = mapOf(
                    "x" to coordX, "y" to coordY,
                    "direction" to enumProp("Turn as viewed on screen.", listOf("clockwise", "counterclockwise")),
                    "degrees" to prop("integer", "Amount of rotation, from 1 to 180 degrees."),
                    "spread_px" to prop("integer", "Optional positive distance between finger starts in pixels. Defaults to about a third of the short screen side, also the maximum. Fitted to even pixels (minimum 2)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "two_finger_swipe",
            "Move two fingers side by side in the same direction, keeping their spacing. The midpoint travels from (x1, y1) to (x2, y2). " +
                "Use it to pan a drawing canvas or tilt a 3D map when the app supports it. " +
                "Aim away from edges because both contacts can shift inward. Check the resulting screen.",
            schema(
                required = listOf("x1", "y1", "x2", "y2"),
                props = mapOf(
                    "x1" to coordX, "y1" to coordY, "x2" to coordX, "y2" to coordY,
                    "duration_ms" to prop("integer", "Duration in milliseconds, from 1 to 10000 (default 300)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "press_key",
            "Press a system key.",
            schema(
                required = listOf("key"),
                props = mapOf(
                    "key" to enumProp(
                        "System key.",
                        listOf("back", "home", "recents", "notifications", "quick_settings"),
                    ),
                ),
            ),
        ),
        ToolSpec(
            "open_app",
            "Open an app by package name, or by a part of its label.",
            schema(
                props = mapOf(
                    "package" to prop("string", "Package name."),
                    "name" to prop("string", "App label or part of it."),
                    "fresh" to prop("boolean", "Start the app over at its start screen instead of where it was last left."),
                ),
            ),
        ),
        ToolSpec(
            "open_uri",
            "Open a URI: a web or app link (https:, tel:, geo:, ...), an intent: deep link " +
                "(intent://...#Intent;...;end), a bare Settings action such as android.settings.DISPLAY_SETTINGS, or a " +
                "local file as file:///storage/... or an absolute path (an APK opens the system installer, other files " +
                "open in a viewer through the app's FileProvider; never hand another app a raw file:// URI).",
            schema(
                required = listOf("uri"),
                props = mapOf("uri" to prop("string", "URI, intent: URI, file:// URI or absolute path, or android.settings.* action name.")),
            ),

        ),
        ToolSpec(
            "list_apps",
            "List installed apps, optionally filtered by label or package.",
            schema(props = mapOf("query" to prop("string", "Case-insensitive filter."))),
        ),
        ToolSpec(
            "screenshot",
            "Capture a screenshot together with the current screen elements.",
            schema(props = mapOf("grid" to gridProp)),
        ),
        ToolSpec(
            "drag",
            "Press and drag: hold an element (by index) or a point and move it to another point, then let go. For " +
                "reordering a list item, moving a slider handle, or moving an icon. For scrolling a list use scroll, " +
                "for a plain stroke swipe.",
            schema(
                required = listOf("x2", "y2"),
                props = mapOf(
                    "index" to index, "x1" to coordX, "y1" to coordY, "x2" to coordX, "y2" to coordY,
                    "duration_ms" to prop("integer", "How long the press holds before the move, in milliseconds (default 800)."),
                ),
            ),
        ),
        ToolSpec(
            "wait_for",
            "Wait until text appears on screen (a loading spinner ends, a payment completes, a chat message arrives) and " +
                "return the screen then. Gives up after timeout_ms and returns the screen as it is, saying what was not found.",
            schema(
                required = listOf("text"),
                props = mapOf(
                    "text" to prop("string", "The text (or part of it) to wait for, as the screen shows it."),
                    "timeout_ms" to prop("integer", "How long to wait, at most 30000 (default 8000)."),
                ),
            ),
        ),
        ToolSpec(
            "wait",
            "Wait before looking at the screen again.",
            schema(required = listOf("ms"), props = mapOf("ms" to prop("integer", "Milliseconds, at most 5000."))),
        ),
        ToolSpec(
            "batch",
            "Run several steps, across several screens, in one call. Every call you save is seconds saved.",
            schema(required = listOf("actions"), props = mapOf("actions" to batchActions)),
        ),
        ToolSpec(
            "batch_actions",
            "Run 2 to 4 steps you are sure of in one turn: type in several fields, then tap a button, or scroll and " +
                "tap. Faster than one call per step. Anything that pays, sends, deletes or changes a setting does not " +
                "belong here; send it alone so it is confirmed by itself. The batch stops by itself when a step lands " +
                "on another app or an empty screen, and returns the screen it reached.",
            schema(required = listOf("actions"), props = mapOf("actions" to batchActionSteps)),
        ),
        ToolSpec(
            "delegate",
            "Hand one mechanical, bounded piece of work in the open app to a fast helper model, e.g. scroll the " +
                "whole result list and collect each item's name and price, page through reviews, or repeat a tap. " +
                "The helper acts through the same safety checks, reports back with the screen it ended on, and you " +
                "keep every decision: what to pick, what to answer. Do not delegate judgement, sending or paying.",
            schema(
                required = listOf("task"),
                props = mapOf(
                    "task" to prop("string", "Exactly what to do and what to collect, in one or two sentences."),
                    "done_when" to prop("string", "When to stop, e.g. 'the list ends' or '30 items collected'."),
                    "max_steps" to prop("integer", "Helper model calls allowed (default 15, at most 30)."),
                ),
            ),
        ),
        ToolSpec(
            "get_screen",
            "Look at the phone's current screen (element tree), optionally with a screenshot. Call it when you need the phone state.",
            schema(props = mapOf("screenshot" to prop("boolean", "Also capture a screenshot."), "grid" to gridProp)),
        ),
    )
}
