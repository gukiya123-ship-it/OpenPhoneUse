package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import com.phoneuse.overlay.GuideItem
import com.phoneuse.overlay.GuideKind
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reads the `guide_screen` call into marks the click-through layer can draw (v0.0.73; v0.0.80 adds the ink shapes
 * circle, arrow, text bubble and freehand line). Pure, so the rules — a mark names an element or a point, a mark
 * that names nothing is refused, points are on the same 0..1000 scale the call's screen tools use — are checked
 * without a phone.
 */
internal object GuidePlan {
    /** A handful at a time: more boxes than that hide the screen they point at. */
    const val MAX_MARKS = 6

    /** How long a guide stays by default, and the longest it may be asked for. */
    const val DEFAULT_SECONDS = 5
    const val MAX_SECONDS = 60

    /** The live call's draw tool: the same ink, a little longer by default so the user can read it while Daisy talks. */
    const val LIVE_DEFAULT_SECONDS = 8

    private val KINDS = setOf("box", "point", "underline", "ripple", "circle", "arrow", "text", "line")

    /** An alias the model commonly writes instead of the canonical kind name. */
    private fun kindOf(raw: String?): String {
        val k = (raw ?: "box").trim().lowercase()
        return when (k) {
            "freehand", "draw", "path", "stroke", "scribble", "polyline" -> "line"
            "label", "bubble", "caption" -> "text"
            "ellipse", "oval", "ring" -> "circle"
            else -> k
        }
    }

    /** [args] as the model sent it; [screen] is the screen the marks are placed on. */
    fun items(screen: CompressedScreen, args: JsonObject, seconds: Int = DEFAULT_SECONDS): List<GuideItem> =
        parse(screen.displayWidth, screen.displayHeight, args, seconds) { o, w, h -> bounds(screen, o, w, h) }

    /**
     * The live call's draw tool (v0.0.80): the same marks on the display pixels of the live screen. The live model
     * only has the 0..1000 scale of the picture it sees, so an element index is refused here (and there are no
     * elements in a live picture anyway).
     */
    fun live(displayWidth: Int, displayHeight: Int, args: JsonObject, seconds: Int = LIVE_DEFAULT_SECONDS): List<GuideItem> =
        parse(displayWidth, displayHeight, args, seconds) { o, w, h -> pointBounds(o, w, h) }

    private fun parse(
        width: Int,
        height: Int,
        args: JsonObject,
        seconds: Int,
        boundsOf: (JsonObject, Int, Int) -> Bounds,
    ): List<GuideItem> {
        val raw = args["marks"] ?: throw ArgException("marks required")
        val array = raw as? JsonArray ?: throw ArgException("marks must be a list")
        if (array.isEmpty()) throw ArgException("marks is empty")
        val ttl = seconds.coerceIn(1, MAX_SECONDS) * 1000L
        val out = ArrayList<GuideItem>()
        for (element in array.take(MAX_MARKS)) {
            val o = (element as? JsonObject)?.jsonObject ?: throw ArgException("each mark must be an object")
            val kind = kindOf(o.str("kind"))
            if (kind !in KINDS) throw ArgException("kind must be one of ${KINDS.joinToString(", ")}")
            val label = o.str("label")
            val text = o.str("text") ?: label
            val number = o.int("number")
            out += when (kind) {
                "point" -> {
                    val b = boundsOf(o, width, height)
                    GuideItem.point(b.left, b.top, label).copy(ttlMs = ttl)
                }
                "underline" -> GuideItem.underline(boundsOf(o, width, height), label).copy(ttlMs = ttl)
                "ripple" -> {
                    val b = boundsOf(o, width, height)
                    GuideItem.ripple(b.centerX, b.centerY)
                }
                "circle" -> GuideItem.circle(circleBounds(o, width, height, boundsOf), label).copy(ttlMs = ttl)
                "arrow" -> arrowItem(o, width, height, boundsOf, label, ttl)
                "text" -> {
                    val x = o.int("x") ?: throw ArgException("a text mark needs x and y")
                    val y = o.int("y") ?: throw ArgException("a text mark needs x and y")
                    val words = text?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw ArgException("a text mark needs text or label")
                    GuideItem.text(px(x, width), px(y, height), words).copy(ttlMs = ttl)
                }
                "line" -> {
                    val pts = linePoints(o, width, height)
                    (GuideItem.line(pts, label) ?: throw ArgException("a line mark needs at least two points"))
                        .copy(ttlMs = ttl)
                }
                else -> GuideItem.box(boundsOf(o, width, height), label, number).copy(ttlMs = ttl)
            }
        }
        return out
    }

    /** A circle's bounding box: an element, two points, or a centre ([x], [y]) with [radius] on the width scale. */
    private fun circleBounds(o: JsonObject, width: Int, height: Int, boundsOf: (JsonObject, Int, Int) -> Bounds): Bounds {
        if (o.int("index") != null || (o.int("to_x") != null && o.int("to_y") != null)) return boundsOf(o, width, height)
        val x = o.int("x") ?: throw ArgException("a circle needs an index, x and y with radius, or x, y, to_x and to_y")
        val y = o.int("y") ?: throw ArgException("a circle needs an index, x and y with radius, or x, y, to_x and to_y")
        val r = o.int("radius") ?: throw ArgException("a circle needs a radius (0-1000 of the screen width)")
        val cx = px(x, width)
        val cy = px(y, height)
        val rx = px(r.coerceAtLeast(1), width)
        return Bounds((cx - rx).coerceAtLeast(0), (cy - rx).coerceAtLeast(0), (cx + rx).coerceAtMost(width), (cy + rx).coerceAtMost(height))
    }

    /** An arrow: tail at ([x], [y]), tip at the element [index] centre or ([to_x], [to_y]). */
    private fun arrowItem(
        o: JsonObject,
        width: Int,
        height: Int,
        boundsOf: (JsonObject, Int, Int) -> Bounds,
        label: String?,
        ttl: Long,
    ): GuideItem {
        val x = o.int("x") ?: throw ArgException("an arrow needs a tail (x, y) and a tip (index, or to_x and to_y)")
        val y = o.int("y") ?: throw ArgException("an arrow needs a tail (x, y) and a tip (index, or to_x and to_y)")
        val fromX = px(x, width)
        val fromY = px(y, height)
        val (toX, toY) = when {
            o.int("index") != null -> {
                val b = boundsOf(o, width, height)
                b.centerX to b.centerY
            }
            o.int("to_x") != null && o.int("to_y") != null -> {
                px(o.int("to_x")!!, width) to px(o.int("to_y")!!, height)
            }
            else -> throw ArgException("an arrow needs a tip: index, or to_x and to_y")
        }
        return GuideItem.arrow(fromX, fromY, toX, toY, label).copy(ttlMs = ttl)
    }

    /** A freehand line: an array of [x, y] pairs on the 0..1000 scale, or a flat list of numbers. */
    private fun linePoints(o: JsonObject, width: Int, height: Int): List<Int> {
        val pointsJson = o["points"] ?: throw ArgException("a line mark needs points")
        val arr = pointsJson as? JsonArray ?: throw ArgException("points must be a list")
        val raw = ArrayList<Int>()
        for (e in arr) {
            when (e) {
                is JsonArray -> {
                    if (e.size < 2) throw ArgException("each point is [x, y]")
                    raw += primInt(e[0])
                    raw += primInt(e[1])
                }
                is kotlinx.serialization.json.JsonPrimitive -> raw += primInt(e)
                else -> throw ArgException("points must be numbers or [x, y] pairs")
            }
        }
        if (raw.size < 4) throw ArgException("a line mark needs at least two points")
        if (raw.size % 2 != 0) throw ArgException("a flat points list needs x and y for every point")
        // Every number, pair or flat, is on the 0..1000 scale of its axis.
        val out = raw.mapIndexed { i, n -> px(n, if (i % 2 == 0) width else height) }
        return out.take(GuideItem.MAX_LINE_POINTS * 2)
    }

    private fun primInt(e: kotlinx.serialization.json.JsonElement): Int {
        val p = e as? kotlinx.serialization.json.JsonPrimitive ?: throw ArgException("points must be numbers")
        return p.intOrNull ?: p.doubleOrNull?.takeIf { it % 1.0 == 0.0 }?.toInt()
            ?: throw ArgException("points must be numbers")
    }

    /** A mark whose place is a point or a box on the 0..1000 scale (no element index). */
    private fun pointBounds(o: JsonObject, width: Int, height: Int): Bounds {
        if (o.int("index") != null) throw ArgException("a live mark uses x and y (0-1000), not an element index")
        val x = o.int("x") ?: throw ArgException("a mark needs an index, or x and y")
        val y = o.int("y") ?: throw ArgException("a mark needs an index, or x and y")
        val left = px(x, width)
        val top = px(y, height)
        val toX = o.int("to_x")
        val toY = o.int("to_y")
        if (toX != null && toY != null) {
            val right = px(toX, width)
            val bottom = px(toY, height)
            return Bounds(minOf(left, right), minOf(top, bottom), maxOf(left, right), maxOf(top, bottom))
        }
        return Bounds(left, top, left, top)
    }

    /** An element index on the screen the model saw, or a point (and optionally an end point) on the 0..1000 scale. */
    private fun bounds(screen: CompressedScreen, o: JsonObject, width: Int, height: Int): Bounds {
        val index = o.int("index")
        if (index != null) {
            val node = screen.elements[index] ?: throw ArgException("there is no element [$index] on the screen")
            return (node.uncovered ?: node.bounds).clippedTo(screen.displayWidth, screen.displayHeight)
        }
        return pointBounds(o, width, height)
    }

    /** A point on the 0..1000 scale as a pixel of the display. */
    fun px(normalized: Int, size: Int): Int {
        if (size <= 0) return 0
        return ((size - 1).toLong() * normalized.coerceIn(0, 1000) / 1000).toInt()
    }

    /** The marks as the answer to a step: what the model is told it did. */
    fun describe(items: List<GuideItem>): String {
        val boxes = items.count { it.kind == GuideKind.BOX }
        val points = items.count { it.kind == GuideKind.POINT }
        val other = items.size - boxes - points
        return listOfNotNull(
            boxes.takeIf { it > 0 }?.let { "$it box${if (it == 1) "" else "es"}" },
            points.takeIf { it > 0 }?.let { "$it pointer${if (it == 1) "" else "s"}" },
            other.takeIf { it > 0 }?.let { "$it line${if (it == 1) "" else "s"}/ring${if (it == 1) "" else "s"}" },
        ).joinToString(", ")
    }
}

/**
 * `guide_screen` and `guide_mode` (v0.0.73): the tools behind the click-through layer.
 *
 * `guide_screen` draws what the model asks for on the user's screen and presses nothing. `guide_mode` turns the whole
 * run into pointing: a tap or a typed word is marked on the screen instead of carried out (see [GuideMode]), which is
 * what the two open-source apps call "guide me" mode, and what the owner asked for as the non-acting half of the
 * agent.
 */
internal class GuideModule(private val device: DeviceController) : ToolModule {
    override val specs: List<ToolSpec> get() = GuideSpecs

    override val offered: Set<String> = NAMES

    override val userText: Set<String> get() = NAMES

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult =
        try {
            when (name) {
                "guide_mode" -> {
                    val on = args.bool("on") ?: throw ArgException("on required")
                    GuideMode.set(on)
                    ok(
                        if (on) "OK: guide mode is on — taps, long presses and typing now point at the control instead " +
                            "of pressing it. Read the screen and say what to press."
                        else "OK: guide mode is off — presses act on the screen again.",
                    )
                }
                "clear_guide" -> {
                    device.clearGuide()
                    ok("OK: cleared the marks on the screen.")
                }
                "guide_screen" -> {
                    val screen = context.screen ?: return fail("read the screen first (get_screen or screenshot)")
                    val seconds = args.int("seconds") ?: GuidePlan.DEFAULT_SECONDS
                    val items = GuidePlan.items(screen, args, seconds)
                    if (!device.guide(items)) return fail("the screen cannot be pointed at right now")
                    ok("OK: pointed at ${GuidePlan.describe(items)}.\n\n$POINT_ONLY")
                }
                else -> fail("unknown tool $name")
            }
        } catch (e: ArgException) {
            fail("invalid arguments: ${e.message}")
        }

    private fun ok(output: String) = ToolResult(output, null, null, null)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    companion object {
        val NAMES = setOf("guide_screen", "guide_mode", "clear_guide")

        /** What the model is told after pointing: it is the user's finger that presses. */
        const val POINT_ONLY =
            "The marks take no touch, so the user presses the control himself: say what to press in one short Korean " +
                "sentence and stop."
    }
}

/**
 * The marks a guide-mode step shows for the control it would have pressed: the box with its label, the number, and the
 * ring of the finger that is not being sent.
 */
internal fun guideStepMarks(bounds: Bounds, text: String?): List<GuideItem> =
    listOf(GuideItem.box(bounds, text, 1), GuideItem.ripple(bounds.centerX, bounds.centerY))
