package com.phoneuse.assist

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.phoneuse.i18n.tr
import com.phoneuse.notify.AppScreen
import com.phoneuse.ui.MainActivity
import com.phoneuse.voice.CallService
import com.phoneuse.voice.CallSession

/**
 * The second Quick Settings tile (v0.0.73): one tap and Daisy is on the phone with the user, instead of the voice sheet
 * that only takes one sentence. Tappy's tile and AURA's shortcut both start the whole assistant; the call is the part
 * of Daisy that needs a way in from any screen, so it gets its own switch beside the voice one.
 *
 * A tap while a call is up brings the app's call screen back rather than starting a second call. The tile says which of
 * the two it will do ([onStartListening] reads the session), and it holds no state of its own.
 */
class CallTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (com.phoneuse.voice.JoyrideSession.window != null) {
            render()
            return
        }
        val call = CallSession.state.value
        if (call.active) {
            // Already on a call: its own screen, which is where the call is ended.
            startApp()
            render()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // A tile cannot ask for a permission; the app can, and its call button asks for it in one tap.
            Toast.makeText(this, tr("Allow the microphone in Daisy, then tap again", "데이지에서 마이크를 허용한 뒤 다시 눌러 주세요"), Toast.LENGTH_SHORT).show()
            startApp()
            render()
            return
        }
        // The tile's tap is a user action, and the app is being brought forward with it: the microphone service starts.
        CallService.launch(this)
        startApp()
        render()
    }

    /**
     * Brings the app up; a call that is already active opens on its screen by itself.
     *
     * Through `startActivityAndCollapse` rather than a plain `startActivity` (v0.0.75): a tile that starts an activity
     * the old way leaves the Quick Settings panel over it, so the tap looked like it did nothing until the panel was
     * swiped away by hand. Android 14 (API 34) only accepts the PendingIntent form of that call and throws on the old
     * one, so the newer phone gets the PendingIntent and the older one the Intent; a plain start stays as the last
     * resort if the system refuses both (a tile that opened nothing at all would be worse).
     */
    private fun startApp() {
        val intent = MainActivity.screenIntent(this, AppScreen.HOME)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val collapsed = runCatching {
                val pending = PendingIntent.getActivity(
                    this,
                    REQUEST_OPEN,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                startActivityAndCollapse(pending)
            }.isSuccess
            if (collapsed) return
            // Android 14 refuses the Intent overload above, so nothing else is tried there.
            runCatching { startActivity(intent) }
            return
        }
        // Below Android 14 the Intent overload is the only one this phone has: no PendingIntent form exists there. The
        // suppression is that one case (lint judges the call by targetSdk 36, where it would throw — and the branch
        // above keeps it from ever being reached there).
        if (!collapseWithIntent(intent)) runCatching { startActivity(intent) }
    }

    /** The pre-Android-14 way of collapsing the panel; see [startApp]. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun collapseWithIntent(intent: Intent): Boolean = runCatching { startActivityAndCollapse(intent) }.isSuccess

    private fun render() {
        val tile = qsTile ?: return
        val call = CallSession.state.value
        if (com.phoneuse.voice.JoyrideSession.window != null) {
            tile.state = Tile.STATE_UNAVAILABLE
            tile.subtitle = tr("Live in progress", "라이브 진행 중")
            tile.updateTile()
            return
        }
        tile.state = if (call.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = tr("Call Daisy", "데이지 통화")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (call.active) tr("On a call — open", "통화 중 — 열기") else tr("Talk, hands free", "손 안 대고 말하기")
        }
        tile.updateTile()
    }

    private companion object {
        /** One request code for the tile's own PendingIntent: it is only ever the app's home screen. */
        const val REQUEST_OPEN = 4011
    }
}
