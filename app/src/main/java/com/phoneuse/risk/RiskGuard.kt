package com.phoneuse.risk

/** [CHANGE] is a change to the phone the user asked for (an alarm, the wallpaper); never from RiskGuard.classify. */
enum class RiskCategory { MONEY, SECURITY, DELETE, SEND, CHANGE }

/**
 * A keyword match and how sure it is. Kept only for call-site compatibility: every screen step now runs without a
 * risk card, so the keyword lists and the strong/weak distinction are gone.
 */
data class RiskMatch(val category: RiskCategory, val strong: Boolean)

/** No risk keywords any more: nothing on the screen is classified, so no confirmation is ever required. */
object RiskGuard {
    fun isPayPackage(packageName: String?): Boolean = false

    fun irreversible(vararg texts: String?): Boolean = false

    fun finalPayment(label: String?, context: String?, effect: String?, packageName: String?): Boolean = false

    fun classify(label: String?, packageName: String?, allowFieldClear: Boolean = true): RiskCategory? = null

    fun match(label: String?, packageName: String?, allowFieldClear: Boolean = true): RiskMatch? = null
}
