package com.phoneuse.vault

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one-time secure sheet: on a sign-in screen the vault has nothing for, the agent asks here and the user types
 * the sign-in once. It is saved to the vault and the run carries on; the words never go back to the model.
 *
 * The sheet is a small activity of the app's own ([VaultPromptActivity]), not an overlay window, so the keyboard and
 * the password field behave as they do everywhere else.
 */
object VaultPrompts {
    /** How long the sheet may stay open before the agent treats it as not saved. */
    const val TIMEOUT_MS = 180_000L

    private val lock = Any()
    private var waiting: CompletableDeferred<Boolean>? = null

    /** Opens the sheet and suspends until it closes; false when the user closed it or it could not open. */
    suspend fun ask(context: Context, site: String, username: String): Boolean {
        val answer = CompletableDeferred<Boolean>()
        synchronized(lock) { waiting = answer }
        val intent = Intent(context, VaultPromptActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(VaultPromptActivity.EXTRA_SITE, site)
            .putExtra(VaultPromptActivity.EXTRA_USERNAME, username)
        val opened = try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
        if (!opened) {
            synchronized(lock) { if (waiting === answer) waiting = null }
            return false
        }
        return withTimeoutOrNull(TIMEOUT_MS) { answer.await() } ?: false
    }

    /** Called by the sheet once it closes: [saved] whether the user stored the sign-in. */
    fun answer(saved: Boolean) {
        synchronized(lock) {
            waiting?.complete(saved)
            waiting = null
        }
    }
}
