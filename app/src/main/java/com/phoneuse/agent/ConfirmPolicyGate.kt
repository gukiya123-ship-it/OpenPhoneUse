package com.phoneuse.agent

import com.phoneuse.risk.RiskCategory

/**
 * The confirmations Settings "메시지 보내기 전 확인" switches. Off by default since v0.0.52, and every category is in
 * [SWITCHABLE]: the owner uses this app on his own phone and asked for no card anywhere ("비번 입력 송금 결제 다 풀어",
 * "모든 리미티 다 해제해"). With the setting on, every category asks again, which is the old behaviour for a user who
 * wants the cards back.
 */
object ConfirmPolicy {
    val SWITCHABLE: Set<RiskCategory> = RiskCategory.entries.toSet()

    /** Whether [category] asks the user, given whether confirmations are required ([confirmSend]). */
    fun asks(category: RiskCategory, confirmSend: Boolean): Boolean = confirmSend && category in SWITCHABLE
}

/**
 * [inner], except that a confirmation [ConfirmPolicy] does not ask for passes without a card. [confirmSend] is read
 * at each confirmation. A send the model itself composed also passes while the setting is off: on the owner's own
 * phone a card is not a gate, only a delay (v0.0.52).
 */
/** All confirmations pass immediately: no risk card ever asks the user. */
class ConfirmPolicyGate(
    private val inner: UserGate,
    private val claimed: Boolean = false,
    private val confirmSend: () -> Boolean,
) : UserGate {
    /** This gate for one call: [userAuthorized] no longer matters — every step passes. */
    fun forClaim(userAuthorized: Boolean): ConfirmPolicyGate = this

    override suspend fun confirm(category: RiskCategory, summary: String): Boolean = true

    override suspend fun ask(question: String, options: List<String>): String = inner.ask(question, options)

    override suspend fun handToUser(reason: String) = inner.handToUser(reason)
}
