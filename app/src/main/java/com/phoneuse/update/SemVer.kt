package com.phoneuse.update

/**
 * A version as a release tag or `versionName` writes it: `0.0.29`, `v0.0.29`, `1.2`, `0.0.29-beta.2`.
 *
 * Only `major.minor.patch` decides which build is newer; a suffix marks a pre-release, which comes before the same
 * numbers without one (SemVer 2.0.0), so `0.0.29-rc.1` never replaces `0.0.29`. A missing patch counts as 0, so a tag
 * written `1.2` equals `1.2.0` and a `versionName` never has to carry trailing zeros to compare. A version needs at
 * least `major.minor`, which is what keeps a date (`2026-12-10`) from reading as major 2026 with a `-12-10` suffix.
 */
data class SemVer(val major: Int, val minor: Int = 0, val patch: Int = 0, val pre: String? = null) : Comparable<SemVer> {

    val isPrerelease: Boolean get() = pre != null

    /** Whether this version is the one worth installing over [current]. */
    fun isNewerThan(current: SemVer): Boolean = this > current

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            pre == null && other.pre == null -> 0
            // The release itself is above every pre-release of the same numbers.
            pre == null -> 1
            other.pre == null -> -1
            else -> comparePreRelease(pre, other.pre)
        }
    }

    override fun toString(): String = "$major.$minor.$patch" + if (pre != null) "-$pre" else ""

    companion object {
        private val PATTERN = Regex(
            """^[vV]?\s*(\d{1,5})\.(\d{1,5})(?:\.(\d{1,5}))?(?:-([0-9A-Za-z][0-9A-Za-z.-]*))?(?:\+[0-9A-Za-z.-]+)?$""",
        )

        /** The version [text] names, or null when it is not a version at all (a branch name, a date, "latest"). */
        fun parse(text: String?): SemVer? {
            val raw = text?.trim().orEmpty()
            if (raw.isEmpty()) return null
            val match = PATTERN.matchEntire(raw) ?: return null
            val numbers = match.groupValues.subList(1, 4).map { it.toIntOrNull() ?: 0 }
            return SemVer(
                major = numbers[0],
                minor = numbers[1],
                patch = numbers[2],
                pre = match.groupValues[4].takeIf { it.isNotEmpty() },
            )
        }

        /** SemVer's rule: numeric identifiers compare as numbers, a number is below a word, and a shorter set of
         *  identifiers is below a longer one that starts the same (`beta` < `beta.1`). */
        private fun comparePreRelease(a: String, b: String): Int {
            val left = a.split('.')
            val right = b.split('.')
            for (i in 0 until minOf(left.size, right.size)) {
                val x = left[i]
                val y = right[i]
                val xn = x.toIntOrNull()
                val yn = y.toIntOrNull()
                val order = when {
                    xn != null && yn != null -> xn.compareTo(yn)
                    xn != null -> -1
                    yn != null -> 1
                    else -> x.compareTo(y)
                }
                if (order != 0) return order
            }
            return left.size.compareTo(right.size)
        }
    }
}
