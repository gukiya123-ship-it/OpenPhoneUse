package com.phoneuse.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.phoneuse.app.AppGraph
import com.phoneuse.i18n.tr
import com.phoneuse.voice.CallSession

/**
 * A signed one-tap entry to the translucent live launcher. Idle, a tap starts a
 * Daisy voice session at once (the signed [WidgetLinks.sessionStart] intent); while a call or a task is on, a tap
 * stops it ([WidgetActions.stopSession]). Added in one tap from Settings › 폰 조작 › 홈 화면에 위젯 추가.
 */
class OneTapWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val call by CallSession.state.collectAsState()
            val running by AppGraph.runner.running.collectAsState()
            val minutes by com.phoneuse.voice.JoyrideSession.remaining.collectAsState()
            val active = call.active || running
            OneTapButton(active, minutes)
        }
    }
}

@Composable
private fun OneTapButton(active: Boolean, minutes: Long) {
    val context = LocalContext.current
    val action: Action = when {
        minutes > 0 -> WidgetActions.stopLive(context)
        active -> WidgetActions.stopSession(context)
        else -> actionStartActivity(
            WidgetLinks.sessionStart(context).setClass(context, com.phoneuse.voice.LiveStartActivity::class.java),
        )
    }
    WidgetRoot(padding = 12.dp, radius = 24.dp, onClick = action) {
        Column(
            GlanceModifier.fillMaxSize().fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (active) tr("■ Stop Daisy", "■ 데이지 끄기") else tr("● Call Daisy", "● 데이지 부르기"),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold),
            )
            Text(
                if (minutes > 0) tr("$minutes min left", "${minutes}분 남음") else if (active) tr("Call or task on · tap to stop", "통화·작업 중 · 탭해서 끄기") else tr("Start live", "라이브 시작"),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
            )
        }
    }
}

class OneTapWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = OneTapWidget()
}
