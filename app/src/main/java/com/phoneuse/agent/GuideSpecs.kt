package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * The specs of the pointing tools (v0.0.73). Their logic is [GuideModule]; they are separate from the screen tools
 * because they press nothing — what they do is paint over the app the user is in.
 */

private val markProps = buildJsonObject {
    put("type", "object")
    put(
        "description",
        "One mark. Give kind (box, point, underline or ripple) and either index (the element number on the screen you " +
            "saw) or x/y on the 0-1000 scale of the screen. A box gets label and number; point and underline take a " +
            "label too.",
    )
    putJsonObject("properties") {
        putJsonObject("kind") { put("type", "string"); put("description", "box (default), point, underline or ripple.") }
        putJsonObject("index") { put("type", "integer"); put("description", "Element number [n] on the screen you saw.") }
        putJsonObject("x") { put("type", "integer"); put("description", "Left to right, 0-1000, when there is no index.") }
        putJsonObject("y") { put("type", "integer"); put("description", "Top to bottom, 0-1000, when there is no index.") }
        putJsonObject("to_x") { put("type", "integer"); put("description", "Optional right edge of a box, 0-1000.") }
        putJsonObject("to_y") { put("type", "integer"); put("description", "Optional bottom edge of a box, 0-1000.") }
        putJsonObject("label") { put("type", "string"); put("description", "Short words to show with the mark, in the user's language.") }
        putJsonObject("number") { put("type", "integer"); put("description", "The number to write on a box (usually its element number).") }
    }
}

private val marks = buildJsonObject {
    put("type", "array")
    put("description", "1 to ${GuidePlan.MAX_MARKS} marks, drawn at once over the app the user is in.")
    putJsonObject("items") { put("type", "object") }
}

/** The specs of `guide_screen` and `guide_mode`. */
internal val GuideSpecs: List<ToolSpec> = listOf(
    ToolSpec(
        "guide_screen",
        "Point at things on the user's screen instead of pressing them: a box around a button (with its number and a " +
            "short label), an arrow at one spot, a line under a row, or the ring of a tap. The marks take no touch, so " +
            "the user's own finger still works on the app underneath — use this to show him what to press, or to " +
            "explain a screen while he looks at it. They fade after a few seconds. Press nothing when pointing is " +
            "asked for; guide_mode does that for a whole run.",
        schema(
            required = listOf("marks"),
            props = mapOf(
                "marks" to marks,
                "seconds" to prop("integer", "How long the marks stay, 1-${GuidePlan.MAX_SECONDS} (default ${GuidePlan.DEFAULT_SECONDS})."),
            ),
        ),
    ),
    ToolSpec(
        "guide_mode",
        "Turn guide mode on or off. With it on, tap, long_press and type_text no longer press or type: they mark the " +
            "control on the screen and answer what was pointed at, so the user does the pressing. Everything else " +
            "(getting the screen, scrolling, going back, opening an app) still runs. Shown once in the answer's card — " +
            "the user can switch it off there or in Settings.",
        schema(
            required = listOf("on"),
            props = mapOf("on" to prop("boolean", "true points at controls instead of pressing; false presses again.")),
        ),
    ),
)
