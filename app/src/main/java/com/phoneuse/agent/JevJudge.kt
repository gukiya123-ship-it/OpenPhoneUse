package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.jev.JevAnswer
import com.phoneuse.jev.JevAssist
import com.phoneuse.jev.JevClient
import com.phoneuse.jev.JevQuestion
import com.phoneuse.jev.JevRect

/**
 * The run's calls to Jev, the assistant model: a second opinion on a step that may pay or send, a check that a
 * finish really shows the result, and the coordinates of an element the main model cannot find. Each one is
 * optional: a null answer leaves the run exactly as it is without Jev, and nothing here ever throws.
 */
class JevJudge(
    val client: JevClient,
    /** Settings "모델에 보내는 화면 내용": with screenshots off, Jev reads the screen's text only. */
    private val screenshots: Boolean = true,
) {
    /** Where a box was found: the element it lands on (when one is close) and the point to touch. */
    data class Located(val rect: JevRect, val index: Int?, val label: String?, val confidence: Double)

    /**
     * What a tap or typing will do, as a category, or null when the assistant sees nothing or is not sure. Asked
     * only where the keywords or the acting model already flagged something, or where the label says nothing
     * ([JevAssist.ambiguous]) - so the extra call is spent where it can change the outcome.
     */
    suspend fun riskOf(tool: String, screen: CompressedScreen, index: Int?, typed: String? = null): RiskCategory? {
        val label = index?.let { screen.fullLabels[it] }?.trim().orEmpty()
        val state = buildString {
            append(JevAssist.stateOf(screen))
            append("\n다음 동작: ").append(tool)
            if (label.isNotEmpty()) append(" · ").append(label)
            if (!typed.isNullOrBlank()) append(" · 입력: ").append(typed.take(200))
        }
        val answer = client.ask(
            state,
            mapOf(
                "risk" to JevQuestion.Choice(
                    "이 동작이 실제로 하는 일은? 화면에 보이는 컨트롤과 그 문맥으로 판단하세요.",
                    JevAssist.RISK_OPTIONS,
                ),
            ),
        )?.get("risk")
        return JevAssist.risk(answer)
    }

    /**
     * Whether the screen clearly shows that the user's request is NOT finished, so a finish right now would be
     * wrong. Only a confident "no" counts (see [DOUBT]); anything else leaves the finish alone.
     */
    suspend fun finishDoubt(request: String, screen: CompressedScreen?, jpeg: ByteArray?): Boolean {
        val answer = client.ask(
            state = buildString {
                append("사용자 요청: ").append(request.take(300)).append('\n')
                append(JevAssist.stateOf(screen))
            },
            questions = mapOf(
                "done" to JevQuestion.Noul(
                    "이 화면은 사용자가 요청한 일이 끝났거나, 끝났다고 확인해 줄 수 있는 상태를 보여 주나요?",
                    "끝났다는 것이 화면에서 확인된다 (완료 메시지, 결과 화면, 보낸 메시지)" to
                        "끝나지 않았거나 오류·입력 대기·다른 화면에 머물러 있다",
                ),
            ),
            image = jpeg.takeIf { screenshots && it != null },
        )?.get("done") as? JevAnswer.Noul ?: return false
        return answer.yes < DOUBT
    }

    /** Finds [target] on the current screen; null when Jev cannot say or is unsure. */
    suspend fun locate(target: String, screen: CompressedScreen, jpeg: ByteArray?): Located? {
        // Only an endpoint that answers Box questions can say where something is (see JevProtocol).
        if (!client.supportsBox) return null
        val image = jpeg ?: return null
        val answers = client.ask(
            state = JevAssist.stateOf(screen),
            questions = mapOf(
                "visible" to JevQuestion.Noul("`photo`에 \"$target\"이(가) 보이나요?"),
                "at" to JevQuestion.Box("`photo`에서 \"$target\""),
            ),
            image = image,
        ) ?: return null
        val visible = (answers["visible"] as? JevAnswer.Noul)?.yes ?: 0.0
        if (visible < VISIBLE) return null
        val box = answers["at"] as? JevAnswer.Box ?: return null
        if (box.confidence < JevAssist.BOX_CONFIDENCE) return null
        val index = JevAssist.element(box, screen)
        return Located(
            rect = JevAssist.pixels(box, screen.displayWidth, screen.displayHeight),
            index = index,
            label = index?.let { screen.fullLabels[it]?.take(60) },
            confidence = box.confidence,
        )
    }

    companion object {
        /** A yes probability below this is "clearly not done": an almost certain no. */
        const val DOUBT = 0.2

        /** The target must be at least this likely to be on screen before its box is used. */
        const val VISIBLE = 0.5
    }
}
