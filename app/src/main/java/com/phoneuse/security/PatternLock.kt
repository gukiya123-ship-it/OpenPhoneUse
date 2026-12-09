package com.phoneuse.security

/**
 * A lock screen's 3×3 pattern: its rules, and the two ways it is written down.
 *
 * The vault keeps a pattern as its 0-based point index in reading order — `"0"` is the top-left dot, `"8"` the
 * bottom-right one — so [PatternGrid] can turn it into coordinates without knowing which numbering a lock screen
 * shows. `1`–`9`, the numbering Android's own lock screen uses, is accepted and returned at the edges with
 * [fromOneBased] and [toOneBased]. Pure: no Android types, so every rule here is tested without a device.
 *
 * A pattern is 4 to 9 distinct dots. Anything shorter, longer, repeated or off the grid is not a pattern an Android
 * lock screen would accept, and the vault refuses it.
 */
object PatternLock {
    /** Dots on the grid, and the highest valid point index. */
    const val POINTS = 9
    const val LAST_POINT = POINTS - 1
    const val MIN_POINTS = 4
    const val MAX_POINTS = POINTS

    /** Whether [pattern] is something a 3×3 lock screen could be set to: 4–9 distinct 0-based points. */
    fun valid(pattern: String): Boolean {
        if (pattern.length < MIN_POINTS || pattern.length > MAX_POINTS) return false
        val seen = HashSet<Int>(pattern.length)
        for (ch in pattern) {
            if (ch < '0' || ch > '8') return false
            if (!seen.add(ch - '0')) return false
        }
        return true
    }

    /** The points of [pattern] in the order they were drawn, or null when it is not a valid pattern. */
    fun parse(pattern: String): List<Int>? =
        if (valid(pattern)) pattern.map { it - '0' } else null

    /** A pattern from points in drawing order; null when they are not a valid pattern. */
    fun of(points: List<Int>): String? = points.joinToString("").takeIf { valid(it) }

    /** [pattern] written 1–9 (the lock screen's numbering), or null when it is not a valid pattern. */
    fun toOneBased(pattern: String): String? = parse(pattern)?.joinToString("") { (it + 1).toString() }

    /** A 1–9 pattern written 0-based, or null when it is not a valid pattern. */
    fun fromOneBased(pattern: String): String? {
        if (pattern.any { it !in '1'..'9' }) return null
        return of(pattern.map { it - '1' })
    }

    /**
     * The pattern after a finger touches [point], for the vault's on-screen pad: the point is added next, and
     * touching a dot already in the pattern starts it over from that dot (as a lock screen does) unless it is the
     * last one — a finger resting on the dot it just reached adds nothing.
     */
    fun tap(current: String, point: Int): String {
        if (point !in 0..LAST_POINT) return current
        val ch = '0' + point
        val at = current.indexOf(ch)
        if (at >= 0) {
            if (at == current.lastIndex) return current
            return point.toString()
        }
        if (current.length >= MAX_POINTS) return current
        return current + ch
    }
}
