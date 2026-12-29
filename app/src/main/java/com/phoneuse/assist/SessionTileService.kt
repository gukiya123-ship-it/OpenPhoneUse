package com.phoneuse.assist

import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.phoneuse.voice.LiveTile
import com.phoneuse.voice.liveTile
import com.phoneuse.voice.CallSession
import com.phoneuse.voice.JoyrideSession
import kotlinx.coroutines.*

class SessionTileService : TileService() {
    private var ticker: Job? = null

    override fun onStartListening() {
        ticker?.cancel()
        ticker = MainScope().launch {
            while (isActive) {
                render()
                delay(1000)
            }
        }
    }

    override fun onStopListening() { ticker?.cancel() }

    override fun onDestroy() {
        ticker?.cancel()
        super.onDestroy()
    }

    private fun render() {
        val live = JoyrideSession.window
        qsTile?.apply {
            state = when (liveTile(live != null, CallSession.state.value.active)) {
                LiveTile.STOP -> Tile.STATE_ACTIVE
                LiveTile.BUSY -> Tile.STATE_UNAVAILABLE
                LiveTile.START -> Tile.STATE_INACTIVE
            }
            subtitle = live?.let { "Active · " + it.clock(android.os.SystemClock.elapsedRealtime()) } ?: "라이브 시작"
            updateTile()
        }
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        when {
            JoyrideSession.window != null -> CallSession.stop()
            qsTile?.state == Tile.STATE_ACTIVE || CallSession.state.value.active -> Unit
            isLocked -> unlockAndRun { launchLive() }
            else -> launchLive()
        }
        render()
    }

    private fun launchLive() {
        val intent = JoyrideSession.intent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 99, intent, PendingIntent.FLAG_IMMUTABLE))
        } else startActivityAndCollapse(intent)
    }
}
