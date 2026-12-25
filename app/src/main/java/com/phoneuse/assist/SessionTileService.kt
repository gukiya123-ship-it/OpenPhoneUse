package com.phoneuse.assist

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.voice.CallSession
import com.phoneuse.widget.WidgetLinks

/**
 * v0.0.85 (Joyride's StartTile): one Quick Settings tile that starts a Daisy voice session with a single tap and,
 * while a call or a task is on, stops it with the next tap. The state (INACTIVE / ACTIVE with subtitle) shows what
 * the tap will do. Added in one tap from Settings › 폰 조작 › 빠른 설정에 추가.
 */
class SessionTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        val call = CallSession.state.value
        val running = runCatching { AppGraph.runner.running.value }.getOrDefault(false)
        if (call.active || running) {
            runCatching { if (call.active) CallSession.stop() }
            runCatching { if (running) AppGraph.runner.stop() }
            render()
            return
        }
        // Idle: the signed one-tap session start opens the app and starts a voice session at once.
        launch(WidgetLinks.sessionStart(this))
        render()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launch(intent: Intent) {
        val open = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(open)
        }
    }

    private fun render() {
        val tile = qsTile ?: return
        val call = CallSession.state.value
        val running = runCatching { AppGraph.runner.running.value }.getOrDefault(false)
        val active = call.active || running
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = tr("Daisy session", "데이지 세션")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                call.active -> tr("On a call · tap to stop", "통화 중 · 탭해서 끄기")
                running -> tr("Working · tap to stop", "작업 중 · 탭해서 끄기")
                else -> tr("Tap to call Daisy", "탭해서 데이지 부르기")
            }
        }
        tile.updateTile()
    }
}
