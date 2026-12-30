package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * v0.1.02: the deterministic "second brain" that rides beside the model in a run. The model is a weak, fast one
 * (Terra class) and forgets what it already read, walks back and forth between two screens, keeps scrolling a list
 * that ended, taps through a spinner, and re-checks numbers it already confirmed. This class watches the same
 * screens and tool results the model gets and, with plain rules, injects a short note only when it spots one of
 * those patterns — and keeps a tiny ledger of the plan and the confirmed figures so the model never has to look
 * them up again.
 *
 * Only facts and advice in plain words: it never clicks anything by itself, and a note is sent once per pattern
 * (never on every step), so the input and the prompt cache stay small. Everything here is pure JVM code and is
 * checked by unit tests (V102BrainTest).
 */
class BrainAdvisor {

    /** Fingerprints (digits left out) the run has seen, with the steps at which each was seen. */
    private val visits = HashMap<Int, MutableList<Int>>()

    /** Notes already sent (so one pattern is not repeated every step). */
    private val alerted = HashSet<String>()

    /** The last screens shown, newest last: (fingerprint, step). Used to spot A→B→A→B oscillation. */
    private val recent = ArrayDeque<Pair<Int, Int>>()

    /** The model's latest checklist (rendered like update_plan's answer: "[x] …", "[>] …", "[ ] …"). */
    private val plan = ArrayList<String>()

    /** Confirmed figures read from results (balance, deposit, amount …), oldest first, deduplicated. */
    private val facts = LinkedHashSet<String>()

    private var scrollMisses = 0
    private var lastState: String? = null
    private var lastStateStep = -1_000

    /** The screen on display now: a visit is counted when the run ARRIVES at a different screen. */
    private var lastPrint: Int? = null

    /** The first screen of the run (observeFirst): counted like any other visit, no note. */
    fun screenSeen(step: Int, screen: CompressedScreen?) {
        val fp = screen?.let { ScreenJournal.fingerprint(it) } ?: return
        recordVisit(step, fp)
    }

    private fun recordVisit(step: Int, fp: Int) {
        visits.getOrPut(fp) { ArrayList() }.add(step)
        recent.addLast(fp to step)
        while (recent.size > RECENT_MAX) recent.removeFirst()
        lastPrint = fp
    }

    /**
     * Called after one tool call of [step] with the screen before it and the screen the result carried (if any).
     * Returns zero or more notes to add to the model's input, in order.
     */
    fun onStep(
        step: Int,
        tool: String?,
        output: String?,
        before: CompressedScreen?,
        after: CompressedScreen?,
    ): List<String> {
        val notes = ArrayList<String>()
        if (output != null) recordFacts(output)

        val fp = after?.let { ScreenJournal.fingerprint(it) }
        val beforePrint = before?.let { ScreenJournal.fingerprint(it) }

        if (after != null && fp != null) {
            // A visit counts when the screen ARRIVES (a different screen than the one before it): repeated reads of
            // the same screen are the unchanged-screen guard's business, not a loop.
            if (fp != lastPrint) {
                recordVisit(step, fp)
                val seen = visits.getValue(fp)

                // 3rd, 6th, 9th … visit to the same screen: the run is going round in a circle.
                if (seen.size >= LOOP_AT && (seen.size - LOOP_AT) % LOOP_AT == 0) {
                    val key = "loop|$fp|${seen.size}"
                    if (alerted.add(key)) {
                        val steps = seen.dropLast(1).takeLast(4).joinToString(", ")
                        notes += "LOOP CHECK (v0.1.02): this is the ${ordinal(seen.size)} time on this screen (earlier at step $steps). " +
                            "What you tried there already did not move the task on. Do something different now: use the app's own search, " +
                            "another tab or menu, back to the start screen, a deep link, or ask_user — do not repeat the same tap."
                    }
                }

                // A→B→A→B over the last four screens: bouncing between two pages.
                if (recent.size >= 4) {
                    val n = recent.size
                    val aSw = recent[n - 1].first
                    val bSw = recent[n - 2].first
                    val cSw = recent[n - 3].first
                    val dSw = recent[n - 4].first
                    if (aSw == cSw && bSw == dSw && aSw != bSw) {
                        val key = "osc|$aSw|$bSw|${recent[n - 1].second / 4}"
                        if (alerted.add(key)) {
                            notes += "OSCILLATING (v0.1.02): the last four screens alternate between just two screens (steps " +
                                "${recent[n - 4].second}, ${recent[n - 3].second}, ${recent[n - 2].second}, ${recent[n - 1].second}). " +
                                "Stop going back and forth between them: choose a control on this screen you have NOT used yet, " +
                                "or use the app's search / another tab / a deep link."
                        }
                    }
                }
            }
        }

        // A spinner or skeleton: tapping through it lands on the leaving page and reads as a miss.
        if (after?.busy == true && tool != "wait" && fp != null) {
            if (alerted.add("busy|$fp")) {
                notes += "LOADING (v0.1.02): the screen still shows a spinner / loading skeleton — do not tap through it. " +
                    "Call wait with ms 600 once, then read the screen; a button may still be disabled until it finishes."
            }
        }

        // A scroll or swipe that left the screen exactly as it was: the list ended (or cannot scroll).
        val scrolling = tool == "scroll" || tool == "scroll_until" || tool == "swipe"
        if (scrolling && after != null && before != null) {
            val same = beforePrint == fp
            if (same) {
                scrollMisses++
                if (scrollMisses == 1) {
                    notes += "SCROLL DID NOT MOVE (v0.1.02): the screen is exactly as before the scroll — this list has ended or does not scroll. " +
                        "Do not scroll this way again: go the other direction, pick from what is shown, or change route (another tab, search, back)."
                } else if (scrollMisses == 3) {
                    notes += "SCROLL STILL STUCK (v0.1.02): $scrollMisses scrolls in a row changed nothing. Stop scrolling and choose another route."
                }
            } else {
                scrollMisses = 0
            }
        } else if (tool != null && tool != "wait") {
            scrollMisses = 0
        }

        return notes
    }

    /** update_plan's arguments: keeps the latest checklist for the state note. */
    fun onPlan(argumentsJson: String) {
        val args = try {
            Json.parseToJsonElement(argumentsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return
        val steps = (args["steps"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return
        plan.clear()
        for (step in steps.take(MAX_PLAN)) {
            val text = (step["text"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (text.isEmpty()) continue
            val status = (step["status"] as? JsonPrimitive)?.content ?: "pending"
            val mark = when (status) {
                "done" -> "[x]"
                "in_progress" -> "[>]"
                else -> "[ ]"
            }
            plan.add("$mark ${text.take(60)}")
        }
        lastState = null
    }

    /**
     * The compact ledger the model reads from time to time (every [STATE_EVERY] steps): the latest plan and the
     * confirmed figures, so a long financial / booking flow never looks up the same number twice or loses the
     * sub-goal it was on. Null when there is nothing to say or nothing changed since the last time.
     */
    fun stateNote(step: Int, force: Boolean = false): String? {
        if (plan.isEmpty() && facts.isEmpty()) return null
        if (!force && step - lastStateStep < STATE_EVERY) return null
        val sb = StringBuilder("TASK STATE (your own ledger — reuse these confirmed figures, do not look them up again):")
        if (plan.isNotEmpty()) sb.append("\nPLAN: ").append(plan.joinToString(" | "))
        if (facts.isNotEmpty()) sb.append("\nCONFIRMED: ").append(facts.joinToString(" · "))
        val text = sb.toString()
        if (!force && text == lastState) {
            lastStateStep = step
            return null
        }
        lastState = text
        lastStateStep = step
        return text
    }

    /** The confirmed figures kept so far (for tests and the run log). */
    fun confirmed(): List<String> = facts.toList()

    private fun recordFacts(output: String) {
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.length > 200) continue
            val label = TREE_LINE.find(line)?.groupValues?.getOrNull(1) ?: line
            if (label.length > 90) continue
            if (!FACT_WORDS.any { it in label }) continue
            if (!DIGIT.containsMatchIn(label)) continue
            if (SECRET.containsMatchIn(label)) continue
            val cleaned = label.replace(WHITESPACE, " ").trim()
            if (facts.any { it.equals(cleaned, ignoreCase = true) }) continue
            facts.add(cleaned)
            if (facts.size > MAX_FACTS) facts.remove(facts.first())
        }
    }

    private fun ordinal(n: Int): String = when {
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    companion object {
        /** Visits to the same screen before the loop note is sent (then every [LOOP_AT] visits). */
        const val LOOP_AT = 3
        const val RECENT_MAX = 8
        const val STATE_EVERY = 4
        const val MAX_PLAN = 12
        const val MAX_FACTS = 10

        private val TREE_LINE = Regex("^\\[\\d+]\\s+\\S+\\s+\"(.*)\"(?:\\s.*)?$")
        private val DIGIT = Regex("[0-9]")
        private val WHITESPACE = Regex("\\s+")

        /** Labels that name a figure worth keeping (a balance, a deposit, an amount, a limit …). */
        private val FACT_WORDS = listOf(
            "잔액", "잔고", "예수금", "예수 금", "주문가능", "주문 가능", "평가금", "평가손익", "평가 손익", "총평가",
            "보유수량", "보유 수량", "평균단가", "평단", "수익률", "매입금액", "매입 금액", "한도", "잔여", "포인트",
            "마일리지", "이자", "연체", "결제 예정", "청구", "납입", "환율", "출금가능", "출금 가능", "사용가능", "사용 가능",
            "account balance", "available balance", "balance",
        )

        /** A row that carries a secret value: never kept even as a label. */
        private val SECRET = Regex("(?i)비밀번호|인증\\s*번호|otp|cvc|cvv|주민")
    }
}
