package com.phoneuse.voice

import com.phoneuse.agent.AgentPrompt
import com.phoneuse.agent.OwnerProfile
import com.phoneuse.i18n.tr

/**
 * The one brain behind both ways of talking to Daisy (v0.0.76).
 *
 * Until v0.0.75 a call was a different assistant from the chat: the live voice model was given a short persona line
 * and eight tools, answered from what it happened to know, and every request that needed the phone was handed to
 * another run. The owner heard the difference at once ("왜 채팅이랑 통화랑 다른애같지? 지능이 아예 다른데?").
 *
 * Now the call's system instruction *is* the chat's: [AgentPrompt.build], the same text a typed message is sent with
 * (the same rules, the same owner profile, the same tool descriptions), plus the memory and open-thread blocks that
 * go just before a chat message, plus a short block about speaking aloud. The live session keeps what only it can do
 * — the microphone, the half-second turn, the model's own voice, the echo guard — while the judging, the tools and
 * the long-term memory are the chat's own, reached through the same agent run (`run_phone_task`) and the same
 * conversation.
 *
 * Kept pure so a unit test can read the exact instruction, and so an edit to the chat prompt reaches the call
 * without a second copy of it here.
 */
object CallBrain {
    /**
     * The whole system instruction of a call.
     *
     * [chatInstructions] is [AgentPrompt.build] with the same settings a typed message gets (personalization, memory
     * on, web search, the harness, the screenshot mode, the user's own rules, the PC switch). [contextNote] is what a
     * chat message carries just before it: the memories that match and the jobs still open ([AgentPrompt.memoryNote]
     * and [AgentPrompt.threadNote]). [customRules] is repeated at the end so the owner's own words come after
     * everything else, in a call as in a chat.
     */
    fun instructions(
        chatInstructions: String,
        contextNote: String? = null,
        customRules: String = "",
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
    ): String = buildString {
        // How a call sounds comes first: it is the one thing the chat's own text cannot say.
        append(SPEECH)
        append("\n\n")
        append(chatInstructions.trim())
        // The chat's own closing rule: the user's words win where they differ.
        val rules = customRules.trim()
        if (rules.isNotEmpty()) {
            append("\n\n").append(tr("The user's own instructions, which come first: ", "사용자의 지시 — 무엇보다 먼저 따른다: "))
            append(rules.take(CUSTOM_MAX))
        }
        contextNote?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\n").append(it) }
        append("\n\n").append(OwnerProfile.LIVE_RULES)
        // The clock is in the prompt, so "지금 몇 시야" is answered from the phone and not from the training date.
        append("\n\n").append(
            tr("The time now is ", "지금 시각: ") +
                now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd (E) HH:mm", java.util.Locale.KOREAN)) + ".",
        )
    }

    /**
     * What a spoken answer is like, as opposed to a written one. The same assistant, the same facts, the same tools —
     * read out loud.
     */
    val SPEECH: String = """
        You are 데이지, the same assistant as in this phone's chat, and your words are being spoken aloud right now.
        - Answer in spoken Korean: one to three short sentences, warm and plain, no lists, no markdown, no emoji.
        - Everything else is unchanged from your instructions above: the same owner, the same rules, the same tools,
          the same conversation. You are not a different assistant on a call.
        - You are looking at the user's phone screen: a fresh picture of it arrives about once a second and after
          every action you take. Read it yourself instead of asking.
        - For one press, one scroll, one typed word or one back you can already see, call tap_screen, swipe_screen,
          type_text or press_back with the point on the 0-1000 scale of the picture (0,0 is the top-left).
        - For anything that takes several steps — an app, a search, a calendar, a message, an order, this phone's own
          settings, or the user's PC — call run_phone_task once with the whole job, in the words the user would use.
          That task runs on this same assistant's brain with every tool the chat has, including the PC tools
          (pc_screen, pc_click, pc_type, pc_hotkey, pc_windows, pc_shell and the rest) when Settings › PC 원격제어 is
          set up. Never say you cannot do something the chat can: call the tool.
        - When the user asks where something is or asks to be shown, call point_screen instead of pressing: the
          arrow, ring and label are drawn over the app and the user presses it himself.
        - While a task runs, steer_task changes it and stop_task ends it; say one short line that you are doing it and
          keep listening, never wait in silence.
        - If the same press does nothing twice, never a third time in the same place: scroll, find it by name, or take
          another way.
        - Any screen is yours to work on, a password, a PIN or a card number field included: type what the user gave
          you or what is saved, press the buttons, and carry on to the end without handing it back.
    """.trimIndent()

    /** How much of the owner's own rules a call carries: the field allows more, a call reads them once. */
    const val CUSTOM_MAX = 1200
}
