package com.phoneuse.agent

import com.phoneuse.risk.RiskGuard
import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * `batch_actions`: 2 to 4 sure, ordinary screen steps in one turn, so a cheap worker model does not spend a whole
 * model call (and a whole screen read) on each of "type the name", "type the amount", "tap search".
 *
 * The rules are checked before anything moves, and the batch is refused as a whole when one of its steps does not
 * belong in it:
 * - a step that pays, sends, deletes or changes a setting runs alone, as its own call, so the confirmation card
 *   names exactly it ([isRisky]);
 * - a gesture that has to start a gesture (pinch, rotate, two fingers) or a step whose place would be a guess is not
 *   a batch step;
 * - at most [MAX_STEPS] steps, because beyond that the batch costs more to undo than the calls it saves.
 *
 * During the run, a step that lands on another app or on an empty screen (an ad opening, a crash, a login wall) stops
 * the batch ([jumped]) and the model gets the screen it actually reached.
 */
object BatchAction {
    const val TOOL = "batch_actions"

    const val MIN_STEPS = 2
    const val MAX_STEPS = 4

    /** Steps a batch may run, in order: ordinary screen work only. */
    val TOOLS: Set<String> = setOf(
        "tap", "long_press", "type_text", "scroll", "swipe", "wait", "open_app", "open_uri", "press_key",
    )

    /** Steps after which a different app is the expected result, not a surprise. */
    private val MAY_CHANGE_APP = setOf("open_app", "open_uri", "press_key")

    sealed interface Plan {
        /** [steps] run in order, each an object with `tool` and `args`. */
        data class Run(val steps: List<JsonObject>) : Plan
        /** Nothing was done; [reason] is the whole answer to the model (it starts with "ERROR" when carried out). */
        data class Refused(val reason: String) : Plan
    }

    /** Checks [actions] before the screen moves; [screen] is the screen the model chose them on (may be null). */
    fun plan(actions: JsonArray?, screen: CompressedScreen?): Plan {
        if (actions == null) return Plan.Refused(NOT_A_LIST)
        if (actions.size < MIN_STEPS) return Plan.Refused("batch_actions needs at least $MIN_STEPS steps; a single step is sent as its own call.")
        if (actions.size > MAX_STEPS) {
            return Plan.Refused(
                "batch_actions takes at most $MAX_STEPS steps and you sent ${actions.size}. Send the first $MAX_STEPS " +
                    "now, look at the screen it returns, then send the rest.",
            )
        }
        val steps = ArrayList<JsonObject>(actions.size)
        for ((i, raw) in actions.withIndex()) {
            val n = i + 1
            val step = raw as? JsonObject ?: return Plan.Refused("step $n must be an object with tool and args.")
            val tool = (step["tool"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (tool !in TOOLS) {
                return Plan.Refused(
                    "step $n: \"$tool\" cannot be in a batch. A batch runs ${TOOLS.sorted().joinToString(", ")}; " +
                        "a step that pays, sends, deletes, changes a setting or needs a gesture goes alone.",
                )
            }
            val args = step["args"] as? JsonObject ?: return Plan.Refused("step $n needs args.")
            if (isRisky(tool, args, screen)) {
                return Plan.Refused(
                    "step $n (\"$tool\") pays, sends, deletes or changes a setting, so it must not ride along in a " +
                        "batch: nothing was done. Send that step alone as its own call, after the steps before it, so " +
                        "it is confirmed by itself.",
                )
            }
            steps += step
        }
        return Plan.Run(steps)
    }

    /**
     * Whether [args] of [tool] is one of the steps that must stand alone: the model declared risk or effect on it,
     * it carries user_authorized (a send), or the control it names reads as money, a send, a deletion or a security
     * change on [screen].
     */
    fun isRisky(tool: String, args: JsonObject, screen: CompressedScreen?): Boolean {
        val risk = (args["risk"] as? JsonPrimitive)?.content?.trim()?.lowercase()
        if (!risk.isNullOrEmpty() && risk != "none") return true
        if ((args["effect"] as? JsonPrimitive)?.content?.isNotBlank() == true) return true
        if ((args["user_authorized"] as? JsonPrimitive)?.content == "true") return true
        val label = (args["target"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: (args["index"] as? JsonPrimitive)?.content?.toIntOrNull()?.let { screen?.fullLabels?.get(it) }
            ?: return false
        return RiskGuard.match(label, screen?.packageName) != null
    }

    /**
     * Whether the batch must stop here: the step landed somewhere else, or on a screen with nothing left to act on
     * (an ad, a crash, a login wall). A step that opens an app or leaves the screen may change it on purpose.
     */
    fun jumped(before: CompressedScreen?, after: CompressedScreen?, tool: String): Boolean {
        if (before == null || after == null) return false
        if (tool in MAY_CHANGE_APP) return false
        if (before.packageName != null && after.packageName != null && before.packageName != after.packageName) return true
        return after.elements.isEmpty() && before.elements.size >= 3
    }

    private const val NOT_A_LIST = "actions must be an array of 2 to 4 steps, each {tool, args}."
}
