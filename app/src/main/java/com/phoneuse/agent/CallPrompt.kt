package com.phoneuse.agent

import com.phoneuse.chat.ChatMessage
import com.phoneuse.i18n.tr
import com.phoneuse.memory.MemoryRanker
import com.phoneuse.memory.OpenThread
import com.phoneuse.chat.MessageRole
import com.phoneuse.model.InputItem
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What a call's plain turn is sent with: a short instruction set and the last few turns, instead of the agent's ~27 KB
 * instruction set with its tools. This is the whole of the difference in a request — the shorter the prefix, the
 * sooner the first word comes back, and a spoken answer is one or three sentences that no tool can make better.
 *
 * v0.0.76: it is no longer a stranger to the chat. The owner's profile, the jobs still open and the memories that
 * match the sentence ride along, and the prompt says plainly that it is the same assistant — the app runs anything
 * that needs the phone through the chat's own tools.
 *
 * Everything that needs the phone, an app, or facts read now is routed to the agent before it gets here
 * (see `CallRoute`), so this prompt never has to describe tools; it says how to sound, not what to operate.
 */
object CallPrompt {
    /**
     * The clock is in the prompt: "지금 몇 시야" and "오늘이 무슨 요일이야" are the kind of small question the call
     * should answer at once, and without it the model would guess from its training date.
     */
    fun instructions(
        now: ZonedDateTime = ZonedDateTime.now(),
        threads: List<OpenThread> = emptyList(),
        /** The memories that match what was just said: the call's own light turn knows what the chat knows. */
        memories: List<MemoryRanker.Scored> = emptyList(),
    ): String {
        val stamp = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd (E) HH:mm", Locale.KOREAN))
        // What is still in the air goes in front of the answer (v0.0.74): a call starts with "그거 어떻게 됐어".
        val pending = threads.take(2).takeIf { it.isNotEmpty() }?.joinToString("\n") { t ->
            "- " + t.kind.label + " · " + t.text + (t.due?.takeIf { d -> d.isNotBlank() }?.let { d -> tr(" (due ", " (기한 ") + d + ")" } ?: "")
        }
        return """
            너는 데이지, 이 폰에서 사용자를 돕는 개인 비서야. 지금은 사용자와 통화 중이라 네 말이 소리로 읽혀.
            - 보통 1~3문장으로 짧게, 말하듯이 답해. 목록·마크다운·이모지·기호 나열은 쓰지 마.
            - 사용자가 아는 것을 묻거나 잡담을 하면 그냥 대답해. 확인이 필요하면 짧게 되물어.
            - 모르는 것은 아는 척하지 말고 짧게 모른다고 해.
            - 반말로 친근하게, 사용자를 '너'나 이름 없이 부르고 과하게 아는 척하지 마.
            - 결론 먼저, 확인 안 된 날짜·결제·완료는 추정하지 말고 검증된 사실만 말해.
            - 가격·재고·잔여석·영업시간은 검색 요약 말고 실제 화면으로 확인하고, 결제 전 내역·총액을 다시 봐. 두 번 실패하면 다른 길로.
            지금 시각: $stamp
            ${if (pending != null) "\n아직 챙길 일(먼저 궁금해할 수 있어요. 물으면 바로 답하고, 아니면 한 번만 짧게 물어봐):\n$pending" else ""}
            ${if (memories.isNotEmpty()) "\n사용자에 대해 알고 있는 것(해당할 때만 쓰고, 나열하지 마):\n" + MemoryRanker.block(memories) else ""}
            너는 채팅에서 답하는 그 데이지와 같은 비서야(v0.0.76). 폰을 움직여야 하는 일은 앱이 채팅과 같은 도구로 처리하니,
            여기서는 묻는 말에 정확히 답하기만 하면 돼.

            ${OwnerProfile.PROFILE}
            ${OwnerProfile.STYLE}
        """.trimIndent()
    }

    /**
     * The last [count] turns of the conversation as input, each cut to [PER_TURN] characters: enough for "그거 어떻게
     * 됐어" to make sense, short enough that the request stays small. Cards, steps and citations are left out — a call
     * hears words.
     */
    fun turns(earlier: List<ChatMessage>, count: Int = 6): List<InputItem> {
        if (count <= 0) return emptyList()
        val kept = earlier.filter { it.text.isNotBlank() }.takeLast(count)
        return kept.map { message ->
            val text = if (message.text.length <= PER_TURN) message.text else message.text.take(PER_TURN) + "…"
            when (message.role) {
                MessageRole.USER -> InputItem.UserText(text)
                MessageRole.ASSISTANT -> InputItem.AssistantText(text)
            }
        }
    }

    /** How much of one earlier message the call's request carries. */
    const val PER_TURN = 300
}
