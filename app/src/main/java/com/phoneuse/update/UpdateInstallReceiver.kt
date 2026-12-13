package com.phoneuse.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import com.phoneuse.i18n.tr

/**
 * The answer to a `PackageInstaller` session: the system sends one broadcast when the user confirms the install (or
 * declines it), and this turns it into one plain line. Nothing here installs anything by itself — the confirmation is
 * always the user's tap on the system's own dialog.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALLED) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Some phones hand the confirmation dialog back here instead of showing it: opening it is the tap.
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, tr("Updated — open the app again", "업데이트했어요 · 앱을 다시 열어 주세요"), Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                // The user closed the system dialog: that is a choice, not an error worth a popup.
            }
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Toast.makeText(
                    context,
                    tr("The install did not finish", "설치가 끝나지 않았어요") + (message?.let { " · $it" } ?: ""),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    companion object {
        const val ACTION_INSTALLED = "com.phoneuse.update.INSTALLED"
        const val EXTRA_SESSION = "session_id"
    }
}
