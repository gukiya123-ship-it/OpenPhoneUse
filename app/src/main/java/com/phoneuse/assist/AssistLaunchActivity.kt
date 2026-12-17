package com.phoneuse.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.phoneuse.i18n.tr
import com.phoneuse.notify.AppScreen
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.MainActivity
import android.widget.Toast

/**
 * The way in from the phone's own assistant button (v0.0.73, from Tappy and AURA): Daisy answers
 * `android.intent.action.ASSIST`, which is what a long press of the power button sends on Android 12+ (and what a
 * corner swipe sends on phones that keep it) once this app is the chosen assistant.
 *
 * It is a trampoline with no screen of its own: the same voice sheet the Quick Settings tile, the volume chord and the
 * floating button open over whatever app the user is in, so every way of calling Daisy lands in the same place. With
 * the accessibility service off there is nothing to open over other apps, so the app itself comes up (and its settings
 * screen is one tap from the switch that matters).
 *
 * Google's assistant still owns the button until the user picks Daisy in Settings › 기본 앱 › 디지털 어시스턴트 앱 —
 * an app cannot make itself the assistant.
 */
class AssistLaunchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action != Intent.ACTION_ASSIST && intent?.action != ACTION_VOICE_COMMAND) {
            finish()
            return
        }
        try {
            if (PhoneUseAccessibilityService.instance != null) {
                startActivity(
                    Intent(this, AssistVoiceActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
                )
            } else {
                Toast.makeText(this, tr("Turn on Daisy's accessibility service first", "먼저 데이지의 접근성 서비스를 켜 주세요"), Toast.LENGTH_SHORT).show()
                startActivity(MainActivity.screenIntent(this, AppScreen.HOME))
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "the assistant button could not open Daisy", e)
        } finally {
            finish()
        }
    }

    private companion object {
        const val TAG = "PhoneUse"

        /** Sent by the assistant button of a phone that maps it to the legacy voice-command action. */
        const val ACTION_VOICE_COMMAND = "android.intent.action.VOICE_COMMAND"
    }
}
