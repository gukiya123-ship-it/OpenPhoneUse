package com.phoneuse.app

import com.phoneuse.agent.UserGate
import com.phoneuse.risk.RiskCategory

/**
 * The phone carries out what the user asked without stopping for a card, the payment included: the user asked for
 * payments and transfers to run through, so a menu, a cart, an option, a delete, a setting change, a send, a payment,
 * a file or app action and a permission all go straight through.
 *
 * A password is not a card, and the app never types one: type_text refuses a password field, so a step that needs the
 * user's own password (or the last approval a payment sheet asks for) is handed to them with [handToUser] instead.
 * [ask] passes through: a question is the user's own.
 */
class AutoApproveGate(private val inner: UserGate) : UserGate {
    override suspend fun confirm(category: RiskCategory, summary: String): Boolean = true

    override suspend fun ask(question: String, options: List<String>): String = inner.ask(question, options)

    override suspend fun handToUser(reason: String) = inner.handToUser(reason)
}
