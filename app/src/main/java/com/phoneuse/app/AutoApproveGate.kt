package com.phoneuse.app

import com.phoneuse.agent.UserGate
import com.phoneuse.risk.RiskCategory

/**
 * The phone carries out what the user asked without stopping for a card. Only the payment itself asks: MONEY, which
 * the screen gate raises only for the step that really pays (see ToolExecutor.requiredConfirmation and
 * RiskGuard.finalPayment), so a menu, a cart, an option, a delete, a setting change, a send, a file or app action
 * and a permission all go straight through.
 *
 * A password is not a card: the app never types one (type_text refuses a password field), so [handToUser] still
 * hands the phone over for it, and that is also how the last approval of a payment is entered by the user.
 * [ask] passes through: a question is the user's own.
 */
class AutoApproveGate(private val inner: UserGate) : UserGate {
    override suspend fun confirm(category: RiskCategory, summary: String): Boolean =
        if (category == RiskCategory.MONEY) inner.confirm(category, summary) else true

    override suspend fun ask(question: String, options: List<String>): String = inner.ask(question, options)

    override suspend fun handToUser(reason: String) = inner.handToUser(reason)
}
