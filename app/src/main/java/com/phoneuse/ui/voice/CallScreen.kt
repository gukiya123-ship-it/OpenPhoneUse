package com.phoneuse.ui.voice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallState
import com.phoneuse.voice.VoiceModel

/**
 * The call, full screen: the orb that swells with the user's voice, what the user just said, what Daisy is saying,
 * the voice being used (and the model's download when the first call is still fetching it) and two buttons —
 * the microphone and the end of the call. The whole screen is a call, so it is drawn in the app's own colours over
 * everything else; the assistant's answer is read aloud, and the text here is the same answer to read along.
 */
@Composable
fun CallScreen(
    state: CallState,
    model: VoiceModel,
    onMute: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    /** Fold the call screen away and keep talking: the call goes on and the chat is usable again. */
    onMinimize: (() -> Unit)? = null,
    /** Try the voice model's download again after it failed (the reason line is the tap target). */
    onRetryModel: (() -> Unit)? = null,
) {
    val c = pu
    val speaking = state.phase == CallPhase.SPEAKING
    val thinking = state.phase == CallPhase.THINKING
    val halo by animateFloatAsState(
        if (state.phase == CallPhase.LISTENING && !state.muted) 1f + 0.25f * state.level else if (speaking) 1.12f else 1f,
        spring(stiffness = Spring.StiffnessMediumLow),
        label = "callHalo",
    )
    val haloColor by animateColorAsState(
        when {
            state.muted -> c.inputBorder
            speaking -> c.accent
            state.phase == CallPhase.ERROR -> c.dangerSoft
            else -> c.accentBorder
        },
        label = "callHaloColor",
    )
    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("On a call with Daisy", "데이지와 통화 중"),
                Modifier.weight(1f),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textSub,
                maxLines = 1,
            )
            Text(
                state.tts.ifEmpty { tr("Connecting", "연결 중") },
                fontSize = 12.5.sp,
                color = c.textSub,
                maxLines = 1,
            )
            if (state.phase != CallPhase.ERROR && onMinimize != null) {
                Spacer(Modifier.width(4.dp))
                IconBtn(PuIcons.ChevronDown, tr("Fold the call and keep talking", "통화는 두고 화면만 접기"), onMinimize, tint = c.textSub, iconSize = 20.dp)
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(150.dp).scale(halo).clip(CircleShape).background(haloColor))
            Box(
                Modifier.size(118.dp).clip(CircleShape).background(c.primary),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    thinking -> CircularProgressIndicator(Modifier.size(34.dp), color = c.onPrimary, strokeWidth = 2.5.dp)
                    state.phase == CallPhase.ERROR -> Icon(PuIcons.Alert, null, tint = c.onPrimary, modifier = Modifier.size(40.dp))
                    state.muted -> Icon(PuIcons.Mic, null, tint = c.onPrimary, modifier = Modifier.size(40.dp))
                    else -> VoiceWave(
                        level = if (speaking) 0.8f else if (state.phase == CallPhase.LISTENING) state.level else 0f,
                        color = c.onPrimary,
                        modifier = Modifier.size(64.dp, 40.dp),
                        bars = 11,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            phaseLine(state),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (state.phase == CallPhase.ERROR) c.accentText else c.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        val retry = (model as? VoiceModel.Failed)?.let { onRetryModel }
        Text(
            modelLine(model, state.tts),
            Modifier
                .then(
                    if (retry != null) {
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.sunken)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = tr("Download the voice again", "음성 다시 받기"),
                                onClick = retry,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    } else {
                        Modifier
                    },
                ),
            fontSize = 12.5.sp,
            color = if (model is VoiceModel.Failed) c.accentText else c.textSub,
            textAlign = TextAlign.Center,
            maxLines = 3,
        )
        Spacer(Modifier.height(18.dp))
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.surface)
                .border(1.dp, c.line, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val said = state.heard
            Text(
                tr("You", "나"),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textSub,
            )
            Text(
                said.ifEmpty { tr("Say anything — I answer as soon as you stop.", "하고 싶은 말을 하세요. 말이 끝나면 바로 답해요.") },
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
                color = if (said.isEmpty()) c.textSub else c.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.reply.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                Text(
                    tr("Daisy", "데이지"),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.accentText,
                )
                Text(
                    state.reply,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    color = c.text,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.phase == CallPhase.ERROR) {
                CallButton(tr("Close", "닫기"), PuIcons.Close, c.danger, c.dangerSoft, onEnd)
            } else {
                CallButton(
                    if (state.muted) tr("Unmute", "마이크 켜기") else tr("Mute", "음소거"),
                    PuIcons.Mic,
                    if (state.muted) c.accent else c.text,
                    if (state.muted) c.accentBorder else c.sunken,
                    onMute,
                )
                Spacer(Modifier.width(40.dp))
                CallButton(tr("End call", "통화 종료"), PuIcons.Phone, c.danger, c.dangerSoft, onEnd)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** The one line under the orb: what the call is doing, in the user's words. */
private fun phaseLine(state: CallState): String = when (state.phase) {
    CallPhase.STARTING -> tr("Opening the microphone…", "마이크를 여는 중…")
    CallPhase.LISTENING ->
        if (state.muted) tr("Microphone off", "마이크 꺼짐") else tr("I'm listening", "듣고 있어요")
    CallPhase.THINKING -> tr("Thinking…", "생각하는 중…")
    CallPhase.SPEAKING -> tr("Speaking — talk over me anytime", "말하는 중 · 끼어들어도 돼요")
    CallPhase.ERROR -> state.error ?: tr("The call ended", "통화가 끝났어요")
    CallPhase.IDLE -> tr("The call ended", "통화가 끝났어요")
}

/** The voice being used, and what the first call is still fetching. */
private fun modelLine(model: VoiceModel, tts: String): String = when (model) {
    is VoiceModel.Downloading -> tr(
        "Supertonic 3 voice downloading ${model.percent}% — the phone's voice speaks meanwhile",
        "Supertonic 3 음성 ${model.percent}% 받는 중 · 그동안은 휴대폰 기본 음성으로 말해요",
    )
    VoiceModel.Ready -> if (tts.isBlank()) tr("Supertonic 3 voice", "Supertonic 3 음성") else tts
    is VoiceModel.Failed -> tr(
        "Voice download failed (${model.reason}) — using the phone's voice. Tap to try again",
        "음성 내려받기 실패 (${model.reason}) · 휴대폰 기본 음성으로 말해요 · 눌러서 다시 받기",
    )
    VoiceModel.Missing -> tr("Supertonic 3 voice starts on the first call", "Supertonic 3 음성은 첫 통화에서 준비돼요")
}

@Composable
private fun CallButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, background: Color, onClick: () -> Unit) {
    val c = pu
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(background)
                .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
        }
        Text(label, fontSize = 12.sp, color = c.textSub, maxLines = 1)
    }
}

/**
 * The small call button that floats at the very top of the screen while the assistant works in another app: one tap
 * mutes or unmutes the microphone, the other ends the call, so a call is never out of reach behind the app on screen.
 * Draws nothing when there is no call.
 */
@Composable
fun CallPill(
    state: CallState,
    onMute: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
    onStop: () -> Unit = {},
) {
    if (!state.active) return
    val c = pu
    val shape = RoundedCornerShape(24.dp)
    val line = when {
        state.muted -> tr("Muted", "음소거됨")
        state.phase == CallPhase.THINKING -> tr("Thinking", "생각 중")
        state.phase == CallPhase.SPEAKING -> tr("Speaking", "말하는 중")
        else -> tr("Listening", "듣는 중")
    }
    val words = (if (state.phase == CallPhase.SPEAKING) state.reply else state.heard).trim()
    Row(
        modifier
            .widthIn(max = 330.dp)
            .clip(shape)
            .background(c.surface.copy(alpha = 0.97f))
            .border(1.dp, if (state.muted) c.inputBorder else c.accentBorder, shape)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.padding(start = 6.dp, end = 4.dp)) {
            VoiceWave(
                level = if (state.phase == CallPhase.LISTENING) state.level else if (state.phase == CallPhase.SPEAKING) 0.7f else 0f,
                color = if (state.muted) c.textSub else c.accent,
                modifier = Modifier.size(26.dp, 16.dp),
                bars = 6,
            )
        }
        Column(Modifier.padding(end = 4.dp)) {
            Text(
                if (state.live) tr("$line · Live", "$line · 실시간") else line,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (state.muted) c.textSub else c.accentText,
                maxLines = 1,
            )
            if (words.isNotEmpty()) {
                Text(
                    words,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = c.text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconBtn(
            icon = PuIcons.Mic,
            label = if (state.muted) tr("Unmute the call", "통화 마이크 켜기") else tr("Mute the call", "통화 음소거"),
            onClick = onMute,
            tint = if (state.muted) c.textSub else c.accent,
            iconSize = 17.dp,
            size = 34.dp,
        )
        // 정지: the reply stops, the call keeps listening, so the user can talk over Daisy.
        IconBtn(
            icon = PuIcons.Pause,
            label = tr("Stop the reply", "답변 멈추기"),
            onClick = onStop,
            tint = c.text2,
            iconSize = 16.dp,
            size = 34.dp,
        )
        IconBtn(
            icon = PuIcons.Phone,
            label = tr("End the call", "통화 끄기"),
            onClick = onEnd,
            tint = c.danger,
            iconSize = 17.dp,
            size = 34.dp,
        )
    }
}
