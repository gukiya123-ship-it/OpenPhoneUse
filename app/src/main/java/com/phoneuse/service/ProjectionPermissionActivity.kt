package com.phoneuse.service

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/**
 * Asks the user once for permission to read the screen in the background, and hands the answer to
 * [ProjectionService]. It shows nothing of its own: the system's own consent dialog is the whole screen.
 *
 * Started by the `background_screenshot` tool's first use, and from Settings.
 */
class ProjectionPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(MediaProjectionManager::class.java)
        if (manager == null) {
            finish()
            return
        }
        @Suppress("DEPRECATION")
        val prompt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // v0.0.85 (Joyride): Android 14+ can ask for the whole default display up front, instead of the dialog's
            // "single app" default choice.
            manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(prompt, REQUEST)
    }

    @Deprecated("The consent dialog only answers through this callback.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST) return
        if (resultCode == RESULT_OK && data != null) {
            val deadline = intent.getLongExtra(LIVE, 0)
            if (deadline != 0L && deadline != com.phoneuse.voice.JoyrideSession.window?.deadline) {
                finish()
                return
            }
            val intent = Intent(this, ProjectionService::class.java)
                .putExtra(LIVE, deadline)
                .putExtra(ProjectionService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(ProjectionService.EXTRA_RESULT_DATA, data)
            try {
                startForegroundService(intent)
            } catch (e: RuntimeException) {
                android.util.Log.w("PhoneUse", "Screen capture start refused")
            }
        }
        finish()
    }

    companion object {
        private const val REQUEST = 73

        /** Opens the system consent dialog over whatever is in front; the answer goes to [ProjectionService]. */
        internal const val LIVE = "live_deadline"
        fun start(context: android.content.Context, deadline: Long? = null) {
            val intent = Intent(context, ProjectionPermissionActivity::class.java)
                .putExtra(LIVE, deadline ?: 0L)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
