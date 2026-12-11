package com.phoneuse.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.pu
import com.phoneuse.update.AutoUpdater
import com.phoneuse.update.UpdateText

/** The aqua the overlay work uses (#00CEC8), so the banner reads as part of the same app. */
private val BannerAqua = Color(0xFF00CEC8)
private val BannerInk = Color(0xFF04302F)

/**
 * The one line the app shows while [AutoUpdater] works: the download's progress, the install permission it needs, or
 * the tap that reopens the system install screen. Nothing at all when there is no update — the chat stays as it is.
 *
 * The banner never blocks the screen (it sits over the top edge, one line high) and does nothing by itself: the
 * permission and the install screen are the user's taps, and the download keeps going whether it is tapped or not.
 */
@Composable
fun AutoUpdateBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by AutoUpdater.state.collectAsState()
    val (title, detail, action) = when (val s = state) {
        AutoUpdater.State.Idle, AutoUpdater.State.Checking -> return
        is AutoUpdater.State.Downloading -> Triple(
            tr("Updating in the background · v${s.release.version}", "백그라운드에서 업데이트 중 · v${s.release.version}"),
            UpdateText.progress(s.done, if (s.total > 0) s.total else s.release.apk?.size ?: 0L),
            null,
        )
        is AutoUpdater.State.Ready -> Triple(
            tr("v${s.release.version} is ready", "v${s.release.version} 준비됐어요"),
            tr("Tap “Install” on the system screen", "시스템 화면에서 ‘설치’를 눌러 주세요"),
            { AutoUpdater.openAgain(context) } to tr("Reopen", "다시 열기"),
        )
        is AutoUpdater.State.NeedsPermission -> Triple(
            tr("v${s.release.version} needs one permission", "v${s.release.version} 설치에 권한이 하나 필요해요"),
            tr("Allow “install unknown apps” and the install goes on", "‘출처를 알 수 없는 앱 설치’를 허용하면 이어서 설치해요"),
            { AutoUpdater.askPermission(context) } to tr("Allow", "허용"),
        )
        is AutoUpdater.State.Failed -> Triple(
            tr("Update didn't finish", "업데이트를 마치지 못했어요"),
            s.message,
            { AutoUpdater.dismiss() } to tr("Close", "닫기"),
        )
    }
    val c = pu
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(if (c.dark) Color(0xFF10302F) else Color(0xFFE6FAF9))
                .border(1.dp, BannerAqua.copy(alpha = 0.5f), shape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (c.dark) Color(0xFFB8FFFB) else BannerInk)
                Text(detail, fontSize = 11.5.sp, color = c.textSub, maxLines = 1)
            }
            if (action != null) {
                val (run, label) = action
                Text(
                    label,
                    Modifier
                        .padding(start = 10.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(BannerAqua)
                        .clickable(role = Role.Button, onClick = run)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = BannerInk,
                )
            }
        }
    }
}
