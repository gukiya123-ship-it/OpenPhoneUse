package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import com.phoneuse.overlay.GuideItem
import com.phoneuse.overlay.GuideKind
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Reads the `guide_screen` call into marks the click-through layer can draw (v0.0.73). Pure, so the rules — a mark
 * names an element or a point, a mark that names nothing is refused, points are on the same 0..1000 scale the call's
 * screen tools use — are checked without a phone.
 */
internal object GuidePlan {
    /** A handful at a time: more boxes than that hide the screen they point at. */
    const val MAX_MARKS = 6

    /** How long a guide stays by default, and the longest it may be asked for. */
    const val DEFAULT_SECONDS = 5
    const val MAX_SECONDS = 20

    private val KINDS = setOf("box", "point", "underline", "ripple")

    /** [args] as the model sent it; [screen] is the screen the marks are placed on. */
    fun items(screen: CompressedScreen, args: JsonObject, seconds: Int = DEFAULT_SECONDS): List<GuideItem> {
        val raw = args["marks"] ?: throw ArgException("marks required")
        val array = raw as? JsonArray ?: throw ArgException("marks must be a list")
        if (array.isEmpty()) throw ArgException("marks is empty")
        val ttl = seconds.coerceIn(1, MAX_SECONDS) * 1000L
        val out = ArrayList<GuideItem>()
        for (element in array.take(MAX_MARKS)) {
            val o = (element as? JsonObject)?.jsonObject ?: throw ArgException("each mark must be an object")
            val kind = name(o)
            val label = o.str("label")
            val number = o.int("number")
            val bounds = bounds(screen, o)
            out += when (kind) {
                "point" -> GuideItem.point(bounds.left, bounds.top, label).copy(ttlMs = ttl)
                "underline" -> GuideItem.underline(bounds, label).copy(ttlMs = ttl)
                "ripple" -> GuideItem.ripple(bounds.centerX, bounds.centerY)
                else -> GuideItem.box(bounds, label, number).copy(ttlMs = ttl)
            }
        }
        return out
    }

    private fun name(o: JsonObject): String {
        val kind = (o.str("kind") ?: "box").trim().lowercase()
        if (kind !in KINDS) throw ArgException("kind must be one of ${KINDS.joinToString(", ")}")
        return kind
    }

    /** An element index on the screen the model saw, or a point (and optionally an end point) on the 0..1000 scale. */
    private fun bounds(screen: CompressedScreen, o: JsonObject): Bounds {
        val index = o.int("index")
        if (index != null) {
            val node = screen.elements[index] ?: throw ArgException("there is no element [$index] on the screen")
            return (node.uncovered ?: node.bounds).clippedTo(screen.displayWidth, screen.displayHeight)
        }
        val x = o.int("x") ?: throw ArgException("a mark needs an index, or x and y")
        val y = o.int("y") ?: throw ArgException("a mark needs an index, or x and y")
        val left = px(x, screen.displayWidth)
        val top = px(y, screen.displayHeight)
        val toX = o.int("to_x")
        val toY = o.int("to_y")
        if (toX != null && toY != null) {
            return Bounds(left, top, px(toX, screen.displayWidth), px(toY, screen.displayHeight))
        }
        return Bounds(left, top, left, top)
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
        val NAMES = setOf("guide_screen", "guide_mode")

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
