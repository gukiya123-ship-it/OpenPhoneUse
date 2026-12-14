package com.phoneuse.agent

import com.phoneuse.i18n.tr

/**
 * Guards against a run that taps at nothing: the owner's "데이지 헛발질 그만하게" (v0.0.55).
 *
 * Three rules, all checked in the run itself so no model improvement is needed for them to hold:
 *
 * 1. A tap that leaves the screen exactly as it was is said out loud in the very next turn — not only after five
 *    unchanged steps as before — so the model cannot quietly repeat the same dead tap.
 * 2. The same place on the same screen that changed nothing twice is *dead* for the rest of that screen: the next tap
 *    on it is refused before anything is touched, with the ways out named (scroll, back, deep link, the numbered
 *    boxes, OCR points). A screen that moves on clears the list.
 * 3. A screen whose accessibility tree names almost nothing (a web view, a canvas, a game) gets a note with the tap
 *    that names the numbered candidate boxes and the OCR points as the surer way to aim ([AntiMisfire.blindTapNote]).
 *    It notes, it does not refuse: a tap that may miss is worth more than a run that cannot press anything (v0.0.56).
 *
 * The bookkeeping holds no Android types, so the rules are checked on the JVM (`AntiMisfireTest`).
 */
class DeadTargets {
    /** The screen the targets belong to (see [com.phoneuse.agent.ScreenJournal.fingerprint]). */
    private var screenKey: Int? = null
    private val misses = HashMap<String, Int>()
    private val dead = HashSet<String>()

    /** A new screen drops every list: a dead place on yesterday's screen says nothing about today's. */
    fun onScreen(key: Int) {
        if (key == screenKey) return
        screenKey = key
        misses.clear()
        dead.clear()
    }

    /** Nothing is known any more (the user took the phone, a new run): start over. */
    fun reset() {
        screenKey = null
        misses.clear()
        dead.clear()
    }

    /**
     * How a target is named: the tool, the place rounded to a 24 px bucket (the same button is hit within a few pixels
     * by two guesses) and the label when the tree gave one, so a renumbered element on the same screen is still the
     * same target.
     */
    fun key(kind: String, label: String?, x: Int, y: Int): String {
        val bx = Math.floorDiv(x, BUCKET)
        val by = Math.floorDiv(y, BUCKET)
        val name = label?.trim()?.lowercase()?.take(MAX_LABEL).orEmpty()
        return "$kind|$bx|$by|$name"
    }

    fun isDead(key: String): Boolean = key in dead

    /** One more tap on [key] changed nothing. True when that makes it dead (the next tap is refused). */
    fun miss(key: String): Boolean {
        val n = (misses[key] ?: 0) + 1
        misses[key] = n
        if (n < LIMIT) return false
        dead += key
        return true
    }

    /** The target did something: it is alive again. */
    fun hit(key: String) {
        misses.remove(key)
        dead.remove(key)
    }

    fun blockedCount(): Int = dead.size

    companion object {
        /** Two taps that changed nothing are enough: a third cannot work. */
        const val LIMIT = 2
        /** The same control hit within this many pixels is the same target. */
        const val BUCKET = 24
        private const val MAX_LABEL = 24
    }
}

/** The words the guards put in front of the model; all of them bilingual like the rest of the app. */
object AntiMisfire {
    /**
     * Rule 1: told in the next turn after an action that left the screen exactly as it was. It is deliberately blunt:
     * a weak model reads a plain result as "the tap worked, the screen is just like that".
     */
    fun unchangedWarning(): String = tr(
        "[WARNING: the last action changed nothing on the screen — do not tap the same place or a similar button " +
            "again. Take another route: scroll to a part not tried, go back, use the app's own search or a deep " +
            "link, or find the control again by its number (C-number) or by the text read off the screen.]",
        "[경고: 직전 액션으로 화면이 전혀 바뀌지 않았어요 — 같은 위치나 비슷한 버튼을 다시 누르지 마세요. 다른 길로 " +
            "가세요: 아직 안 해 본 부분으로 스크롤, 뒤로가기, 앱 자체 검색이나 딥링크, 또는 화면에서 읽은 글자나 " +
            "번호 박스(C-number)로 그 버튼을 다시 찾으세요.]",
    )

    /** Rule 2: the tap that would be the third on a place that did nothing twice. Nothing was done. */
    fun deadRefusal(label: String?, x: Int, y: Int): String {
        val what = label?.takeIf { it.isNotBlank() }?.let { "\"${it.take(30)}\" ($x, $y)" } ?: "($x, $y)"
        return tr(
            "STOPPED: $what changed nothing the two times it was tapped on this screen, so it was not tapped again. " +
                "Nothing was done this time. Use another route: scroll to a part that was not tried, go back, open " +
                "the app's own search or a deep link, or tap one of the numbered candidate boxes (C-number) in this " +
                "answer instead.",
            "STOPPED: 이 화면에서 $what 은(는) 두 번 눌러도 아무 반응이 없었어요. 그래서 이번에는 누르지 않았어요. " +
                "다른 길로 가세요: 아직 안 해 본 부분으로 스크롤, 뒤로가기, 앱 자체 검색이나 딥링크, 또는 이 답에 " +
                "있는 번호 박스(C-number)를 누르세요.",
        )
    }

    /**
     * Rule 3, as a note on a tap that did happen (v0.0.56): a screen whose tree names almost nothing is tapped, and
     * the answer says how to aim more surely next time. v0.0.55 answered this with a refusal instead, and on a web
     * view, an input and a small button Daisy could then press nothing at all — each attempt cost a model turn and the
     * run looked lost, which is worse than a tap that may miss.
     */
    fun blindTapNote(): String = tr(
        "(NOTE: this screen's accessibility tree names almost nothing, so this tap was a guessed point and may have " +
            "landed on the wrong thing. Check the screen below: if it did not move, aim with one of the numbered " +
            "candidate boxes (C-number) or a point from the [OCR] lines instead of guessing again.)",
        "(참고: 이 화면은 접근성 트리에 글자가 거의 없어서 찍은 좌표로 눌렀고, 엉뚱한 곳에 닿았을 수 있어요. 아래 화면을 " +
            "확인하세요: 안 바뀌었으면 다시 찍지 말고 번호 박스(C-number)나 [OCR] 줄에 적힌 좌표로 누르세요.)",
    )

    /** Said once with the OCR lines so the model knows where the words came from. */
    fun ocrNote(): String = tr(
        "(OCR: the words below were read from the picture of this screen, because the tree could not name them. Each " +
            "line ends with the point to tap for it.)",
        "(OCR: 이 화면의 접근성 트리에 글자가 없어 그림에서 직접 읽은 글자예요. 각 줄 끝의 좌표를 누르면 됩니다.)",
    )
}
