package com.phoneuse.virtual

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.RemoteInput
import com.phoneuse.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Takes the pairing code the user typed into the notification's reply field and hands it to [AdbAutoPair]. The reply
 * field exists for the case where the accessibility service could not read the pairing window, so nothing here needs
 * the screen: only the code (and the port, when it was already found).
 */
class PairingCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val replies = RemoteInput.getResultsFromIntent(intent) ?: return
        val code = replies.getCharSequence(PairingNotifier.KEY_CODE)?.toString()?.filter(Char::isDigit).orEmpty()
        val port = intent.getIntExtra(PairingNotifier.EXTRA_PORT, 0).takeIf { it in 1..65535 }
        if (code.length != 6) {
            PairingNotifier.showInput(
                context,
                port,
                error = tr("The pairing code is six digits.", "페어링 코드는 6자리예요."),
            )
            return
        }
        // The pairing outlives this broadcast: keep it alive until the result is known.
        val pending = goAsync()
        val job = AdbAutoPair.start(context, port, code, AdbAutoPair.SOURCE_NOTIFICATION)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                job.join()
            } finally {
                pending.finish()
            }
        }
    }
}
