package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory
import com.phoneuse.risk.RiskMatch
import kotlinx.serialization.json.JsonObject

/**
 * No AI risk judging any more (the owner: 모든 안전선 제거). Tool schemas keep accepting the old risk arguments, but
 * nothing reads them and no prompt asks for them; the confirmation gate passes every step regardless.
 */
object RiskJudge {
    data class Judgment(
        val category: RiskCategory?,
        val effect: String?,
        val requested: Boolean = false,
        val bulk: Boolean = false,
        val irreversible: Boolean = false,
    )

    val JUDGED_TOOLS = setOf("tap", "long_press", "type_text", "swipe", "rotate", "two_finger_swipe")
    val OWN_PACKAGE: String get() = com.phoneuse.AppId.PACKAGE

    fun judges(tool: String, packageName: String?): Boolean = false
    fun fromArgs(args: JsonObject): Judgment = Judgment(null, null)
    val PROPS = emptyMap<String, kotlinx.serialization.json.JsonObject>()
    const val PROMPT = ""
}

/** No judgment and no keyword match: the merged category is always null (no card). */
object RiskCombine {
    fun combine(static: RiskMatch?, ai: RiskJudge.Judgment?): RiskCategory? = null

    internal fun rank(c: RiskCategory): Int = when (c) {
        RiskCategory.MONEY -> 4
        RiskCategory.SECURITY -> 3
        RiskCategory.DELETE -> 2
        RiskCategory.SEND -> 1
        RiskCategory.CHANGE -> 0
    }
}
