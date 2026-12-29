package com.phoneuse.ui.voice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.DaisyAvatar
import com.phoneuse.ui.theme.DaisyCard
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.voice.CallPhase
import com.phoneuse.voice.CallState
import com.phoneuse.voice.LiveEngine
import com.phoneuse.voice.VoiceModel

/**
 * The call, full screen: the daisy at the centre breathing with the voice, one line of what the call is doing, the
 * words that were said and the words coming back as live captions, and three round controls along the bottom — the
 * microphone, the speaker and the end. Everything else stays off the screen, because a call is one thing at a time.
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
    /** Switch between the speaker and the earpiece. */
    onSpeaker: (() -> Unit)? = null,
    /** v0.0.91: hand the live call to another of the three engines (the chips under the header). */
    onSwitchEngine: (LiveEngine) -> Unit = {},
    /** v0.0.91: a sentence typed on the call screen — handled as if it had been said ("글로 지시하기"). */
    onSendText: (String) -> Unit = {},
) {
    val c = pu
    val speaking = state.phase == CallPhase.SPEAKING
    val listening = state.phase == CallPhase.LISTENING && !state.muted
    val halo by animateFloatAsState(
        if (listening) 1f + 0.22f * state.level else if (speaking) 1.1f else 1f,
        spring(stiffness = Spring.StiffnessMediumLow),
        label = "callHalo",
    )
    val haloColor by animateColorAsState(
        when {
            state.muted -> c.inputBorder
            speaking -> c.accent.copy(alpha = 0.32f)
            state.phase == CallPhase.ERROR -> c.dangerSoft
            else -> c.accentSoft
        },
        label = "callHaloColor",
    )
    // A slow pulse behind the daisy while the call is thinking, so the screen never looks frozen.
    val pulse = rememberInfiniteTransition(label = "callPulse")
    val ring by pulse.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring",
    )

    Column(
        modifier
            .fillMaxSize()
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The one line at the top: with whom, and how this call is carried.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr("On a call with Daisy", "데이지와 통화 중"),
                Modifier.weight(1f),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textSub,
                maxLines = 1,
            )
            if (state.live) {
                Text(
                    state.engineLabel.ifBlank { tr("Live", "실시간") },
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.accentSoft)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.accentText,
                    maxLines = 1,
                )
            }
            if (state.phase != CallPhase.ERROR && onMinimize != null) {
                Spacer(Modifier.width(4.dp))
                IconBtn(PuIcons.ChevronDown, tr("Fold the call and keep talking", "통화는 두고 화면만 접기"), onMinimize, tint = c.textSub, iconSize = 20.dp)
            }
        }

        // v0.0.91: the three real-time engines of SkyLive — tap a chip to hand the live call to that engine.
        if (state.phase != CallPhase.ERROR) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EngineChip(tr("APIMaster hybrid", "APIMaster 하이브리드"), state.engine == LiveEngine.COMPAT, Modifier.weight(1f)) { onSwitchEngine(LiveEngine.COMPAT) }
                EngineChip("OpenAI Realtime", state.engine == LiveEngine.OPENAI, Modifier.weight(1f)) { onSwitchEngine(LiveEngine.OPENAI) }
                EngineChip("Gemini Live", state.engine == LiveEngine.GEMINI, Modifier.weight(1f)) { onSwitchEngine(LiveEngine.GEMINI) }
            }
        }

        Spacer(Modifier.weight(1f))

        // The daisy itself, which is the call: still when the line is quiet, leaning petal by petal while it speaks,
        // swelling a little with the user's voice while it listens.
        Box(Modifier.size(196.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(176.dp)
                    .scale(if (state.phase == CallPhase.THINKING) ring else 1f)
                    .clip(CircleShape)
                    .background(haloColor.copy(alpha = if (speaking) 0.55f else 1f)),
            )
            Box(
                Modifier.size(132.dp).scale(halo).clip(CircleShape).background(c.surface),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    state.phase == CallPhase.ERROR -> Icon(PuIcons.Alert, null, tint = c.danger, modifier = Modifier.size(40.dp))
                    state.phase == CallPhase.THINKING -> CircularProgressIndicator(Modifier.size(34.dp), color = c.accentText, strokeWidth = 2.5.dp)
                    else -> DaisyAvatar(size = 96.dp)
                }
            }
            if (state.phase == CallPhase.LISTENING || speaking) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    VoiceWave(
                        level = if (speaking) 0.8f else if (listening) state.level else 0f,
                        color = if (state.muted) c.textSub else c.accent,
                        modifier = Modifier.size(88.dp, 20.dp),
                        bars = 13,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            phaseLine(state),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            fontSize = 19.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = if (state.phase == CallPhase.ERROR) c.danger else c.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        // Why the call is not on the real-time line, when it fell back to the app's own voice (v0.0.58).
        state.note?.let { note ->
            Text(
                note,
                Modifier.padding(horizontal = 24.dp),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = c.textSub,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
        }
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
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = if (model is VoiceModel.Failed) c.accentText else c.textSub,
            textAlign = TextAlign.Center,
            maxLines = 3,
        )

        Spacer(Modifier.height(16.dp))

        // The captions: what was said, in the user's own words, and the answer as it is spoken.
        DaisyCard(padding = 14.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("You", "나"), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = c.textSub)
                    Spacer(Modifier.weight(1f))
                    if (state.phase == CallPhase.ERROR && onMinimize != null) {
                        // nothing: the error line is above
                    }
                }
                Text(
                    state.heard.ifEmpty { tr("Say anything — I answer as soon as you stop.", "하고 싶은 말을 하세요. 말이 끝나면 바로 답해요.") },
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp,
                    color = if (state.heard.isEmpty()) c.textSub else c.text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.reply.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.lineSoft))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Daisy", "데이지"), Modifier.weight(1f), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = c.accentText)
                        if (speaking) {
                            VoiceWave(level = 0.7f, color = c.accent, modifier = Modifier.size(40.dp, 12.dp), bars = 5)
                        }
                    }
                    Text(
                        state.reply,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 14.5.sp,
                        lineHeight = 20.sp,
                        color = c.text,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // v0.0.91: a text sentence for the call — the same path as speech (a confirmation answer, an instruction, a
        // question), so a call can also be driven without the microphone and the hybrid engine is testable as typed.
        if (state.phase != CallPhase.ERROR) {
            var typed by rememberSaveable { mutableStateOf("") }
            val send = {
                val t = typed.trim()
                if (t.isNotEmpty()) {
                    onSendText(t)
                    typed = ""
                }
            }
            Row(
                Modifier.fillMaxWidth().widthIn(max = 420.dp).padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(c.surface)
                        .border(1.dp, c.line, RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (typed.isEmpty()) {
                        Text(tr("Type a sentence…", "글로 지시하기…"), fontSize = 13.5.sp, color = c.textSub, maxLines = 1)
                    }
                    BasicTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.5.sp, color = c.text),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    tr("Send", "보내기"),
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (typed.isBlank()) c.sunken else c.accentSoft)
                        .clickable(enabled = typed.isNotBlank(), role = Role.Button, onClick = send)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (typed.isBlank()) c.textSub else c.accentText,
                )
            }
        }

        if (state.active) {
            androidx.compose.material3.TextButton(onClick = com.phoneuse.voice.CallSession::stopSpeaking) {
                androidx.compose.material3.Text(tr("Interrupt", "말 끊기"))
            }
        }
        // The controls: three circles, the end at the middle where the thumb lands, all the same size.
        Row(
            Modifier.fillMaxWidth().widthIn(max = 420.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.phase == CallPhase.ERROR) {
                CallButton(tr("Close", "닫기"), PuIcons.Close, c.danger, c.dangerSoft, onEnd)
            } else {
                CallButton(
                    if (state.muted) tr("Unmute", "마이크 켜기") else tr("Mute", "음소거"),
                    PuIcons.Mic,
                    if (state.muted) c.accentText else c.text,
                    if (state.muted) c.accentSoft else c.sunken,
                    onMute,
                )
                CallButton(
                    if (state.speaker) tr("Earpiece", "수화부") else tr("Speaker", "스피커"),
                    PuIcons.Phone,
                    if (state.speaker) c.accentText else c.text,
                    if (state.speaker) c.accentSoft else c.sunken,
                    onSpeaker ?: {},
                    enabled = onSpeaker != null,
                )
                CallButton(tr("End call", "통화 종료"), PuIcons.Close, c.onPrimary, c.danger, onEnd)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** v0.0.91: one of the three real-time engine chips under the call header. */
@Composable
private fun EngineChip(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = pu
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) c.accentSoft else c.surface)
            .border(1.dp, if (active) c.accent else c.line, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) c.accentText else c.textSub,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** The one line under the daisy: what the call is doing, in the user's words. */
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
private fun modelLine(model: VoiceModel, tts: String): String {
    // v0.0.95: the call speaks with the natural Gemini voice — name it rather than the Supertonic download state.
    if (tts.startsWith("Gemini")) return tts
    return when (model) {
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
}

/** One round control: 68dp, its icon, and its name under it — the same shape for every control on the call. */
@Composable
private fun CallButton(
    label: String,
    icon: ImageVector,
    tint: Color,
    background: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val c = pu
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(if (enabled) background else c.sunken)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (enabled) tint else c.textSub, modifier = Modifier.size(27.dp))
        }
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textSub, maxLines = 1)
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
    onOpen: (() -> Unit)? = null,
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
        Row(
            Modifier
                .clip(RoundedCornerShape(18.dp))
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = tr("Open the call", "통화 화면 열기"), onClick = onOpen) else Modifier)
                .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VoiceWave(
                level = if (state.phase == CallPhase.LISTENING) state.level else if (state.phase == CallPhase.SPEAKING) 0.7f else 0f,
                color = if (state.muted) c.textSub else c.accent,
                modifier = Modifier.size(26.dp, 16.dp),
                bars = 6,
            )
            Column(Modifier.padding(start = 6.dp, end = 2.dp)) {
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
