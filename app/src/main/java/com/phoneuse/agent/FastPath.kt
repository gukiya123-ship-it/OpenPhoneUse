package com.phoneuse.agent

import com.phoneuse.i18n.tr
import kotlinx.serialization.Serializable

/**
 * A route that already worked in one app: the steps of a task that finished successfully, in the wording the app
 * shows steps with ("탭: 검색"). A later task in the same app is offered the matching route as a ready-made batch,
 * so the model sends one batch instead of exploring the same screens turn by turn: fewer model calls, less input
 * and a faster task.
 *
 * Only mechanical steps are kept ([reusable]); a route that paid, sent, deleted, booked or changed an account is
 * never stored, so a fast path can never repeat something that costs the user.
 */
@Serializable
data class FastRoute(
    val app: String,
    val steps: List<String>,
    val uses: Int = 1,
    val at: Long = 0,
)

object FastPath {
    /** Stored routes per app. */
    const val MAX_ROUTES_PER_APP = 6

    /** Steps kept per route: the rest of a long task is not a shortcut any more. */
    const val MAX_STEPS = 8

    /** A route shorter than this teaches nothing worth a note. */
    const val MIN_STEPS = 2

    /** Words of a step that make a route unsafe to replay without the model looking at the screen. */
    private val RISKY = listOf(
        "결제", "구매", "송금", "이체", "전송", "삭제", "예약", "주문", "취소", "해지", "로그인", "비밀번호",
        "pay", "buy", "order", "send", "delete", "book", "cancel", "sign in", "log in", "password",
    )

    /** Steps that only move the screen; anything else ends the route (a decision the model must make itself). */
    private val MECHANICAL = listOf(
        "탭", "tap", "길게", "long", "입력", "type", "스크롤", "scroll", "뒤로", "back", "엔터", "enter", "열기", "open",
    )

    /** A step that makes a route worth storing: mechanical, and nothing that spends or changes anything. */
    fun reusable(step: String): Boolean {
        val t = step.lowercase()
        if (RISKY.any { it in t }) return false
        return MECHANICAL.any { it in t }
    }

    /**
     * The route worth storing from a successful run's [steps], or null when there is nothing to keep: fewer than
     * [MIN_STEPS] usable steps, or a step that spends or changes something.
     */
    fun route(app: String, steps: List<String>, at: Long): FastRoute? {
        val kept = ArrayList<String>()
        for (step in steps) {
            if (!reusable(step)) return null
            kept.add(step)
            if (kept.size == MAX_STEPS) break
        }
        if (kept.size < MIN_STEPS) return null
        return FastRoute(app, kept, 1, at)
    }

    /** [routes] with [route] added: the same step sequence counts as the same route and merges (uses + 1). */
    fun keep(routes: List<FastRoute>, route: FastRoute): List<FastRoute> {
        val same = routes.firstOrNull { it.steps == route.steps }
        val merged = if (same != null) {
            route.copy(uses = same.uses + 1)
        } else {
            route
        }
        return (listOf(merged) + routes.filter { it.steps != route.steps })
            .sortedByDescending { it.uses }
            .take(MAX_ROUTES_PER_APP)
    }

    /**
     * The stored route that best fits [task]: the one sharing the most words with it, a route used more often
     * first; null when none shares a word (a different task in the same app).
     */
    fun best(routes: List<FastRoute>, task: String): FastRoute? {
        val terms = words(task)
        if (terms.isEmpty()) return null
        val scored = routes.map { r -> r to words(r.steps.joinToString(" ")).count { it in terms } }
        val hit = scored.filter { it.second > 0 }.maxWithOrNull(compareBy<Pair<FastRoute, Int>> { it.second }.thenBy { it.first.uses })
        return hit?.first
    }

    /** The note that offers [route] to the model; null when a route is too short to be a shortcut. */
    fun note(route: FastRoute): String? {
        if (route.steps.size < MIN_STEPS) return null
        return buildString {
            append(
                tr(
                    "[Fast path · ${route.app}] A task here finished with these steps (${route.uses}×). If this screen " +
                        "matches, send them as ONE batch instead of looking around first; if anything differs, ignore this.",
                    "[빠른 경로 · ${route.app}] 이 앱에서 전에 이 순서로 작업이 끝났어요(${route.uses}회). 지금 화면이 같으면 " +
                        "하나씩 누르지 말고 이 단계들을 batch 하나로 보내세요. 화면이 다르면 무시하세요.",
                ),
            )
            append("\n- ").append(route.steps.joinToString(" → "))
        }
    }

    private fun words(text: String): Set<String> {
        val out = HashSet<String>()
        for (w in text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))) {
            if (w.length >= 2) out.add(w)
        }
        return out
    }
}
