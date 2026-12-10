package com.phoneuse.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import com.phoneuse.voice.VoicePhase
import com.phoneuse.voice.VoiceState
import kotlin.math.PI
import kotlin.math.sin

/**
 * Live waveform: [bars] rounded bars that breathe while quiet and rise with [level] (0..1), tallest in the
 * middle. Shared by the composer, the fold voice button and the assistant's voice sheet.
 */
@Composable
fun VoiceWave(level: Float, color: Color, modifier: Modifier = Modifier, bars: Int = 28) {
    val smooth by animateFloatAsState(level, spring(stiffness = Spring.StiffnessMediumLow), label = "voiceLevel")
    val phase by rememberInfiniteTransition(label = "voiceWave").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "voicePhase",
    )
    Canvas(modifier) {
        val step = size.width / bars
        val stroke = (step * 0.5f).coerceAtMost(3.dp.toPx())
        val mid = size.height / 2
        for (i in 0 until bars) {
            val pos = (i + 0.5f) / bars
            val envelope = sin(PI * pos).toFloat()
            val wobble = 0.5f + 0.5f * sin(phase + i * 0.55f)
            val amount = (0.1f + 0.08f * wobble + smooth * envelope * (0.5f + 0.5f * wobble)).coerceAtMost(1f)
            val h = (size.height * amount).coerceAtLeast(stroke)
            val x = step * (i + 0.5f)
            drawLine(color, Offset(x, mid - h / 2), Offset(x, mid + h / 2), strokeWidth = stroke, cap = StrokeCap.Round)
        }
    }
}

/**
 * The composer while dictating: × cancel, the live waveform over everything heard so far in the dictation (or
 * the inline error), a 지우기 chip that wipes the words and keeps listening while they are there, and the one
 * round button that finishes (■ while listening; a spinner while the final text comes; 🎤 to try again after
 * an error).
 */
@Composable
fun VoiceBar(
    state: VoiceState,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconBtn(PuIcons.Close, tr("Cancel voice input", "음성 입력 취소"), onCancel, tint = c.textSub, iconSize = 20.dp)
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .padding(vertical = 4.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.Center,
        ) {
            if (state.phase == VoicePhase.ERROR) {
                VoiceErrorText(state, fontSize = 14.5f)
            } else {
                VoiceWave(
                    level = if (state.phase == VoicePhase.LISTENING) state.level else 0f,
                    color = if (state.phase == VoicePhase.PROCESSING) c.textSub else c.accent,
                    modifier = Modifier.fillMaxWidth().height(if (state.hasSpoken) 18.dp else 22.dp),
                )
                if (state.hasSpoken) {
                    Text(
                        state.spoken,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        color = c.text,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (state.phase != VoicePhase.PROCESSING) {
                    // The same button started it: say plainly that it also finishes.
                    Text(
                        tr("Listening · tap again to finish", "듣고 있어요 · 다시 누르면 완료"),
                        fontSize = 12.5.sp,
                        color = c.textSub,
                    )
                }
            }
        }
        if (state.hasSpoken && state.listening) VoiceClearChip(onClear)
        VoiceDoneButton(state, onDone, onRetry)
    }
}

/** Small pill that wipes every word heard so far and leaves the mic listening (a misheard dictation). */
@Composable
fun VoiceClearChip(onClear: () -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.chip)
            .border(1.dp, c.line, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClear)
            .semantics { contentDescription = tr("Clear what was heard", "들은 내용 지우기") }
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PuIcons.Close, null, tint = c.textSub, modifier = Modifier.size(11.dp))
        Spacer(Modifier.width(3.dp))
        Text(tr("Clear", "지우기"), color = c.textSub, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * The one button that ends the dictation: the mic turns into a stop square (■) as it starts, and tapping that
 * same spot again finishes. A spinner while the last segment's words come, and 🎤 to try again after an error.
 */
@Composable
private fun VoiceDoneButton(state: VoiceState, onDone: () -> Unit, onRetry: () -> Unit, size: Dp = 44.dp) {
    val c = pu
    val error = state.phase == VoicePhase.ERROR
    val processing = state.phase == VoicePhase.PROCESSING
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(c.primary)
            .clickable(enabled = !processing, role = Role.Button, onClick = if (error) onRetry else onDone)
            .semantics {
                contentDescription = when {
                    error -> tr("Try again", "다시 말하기")
                    processing -> tr("Finishing", "마무리하는 중")
                    else -> tr("Tap again to finish", "다시 눌러 완료")
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = state.phase,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "voiceDone",
        ) { phase ->
            when (phase) {
                VoicePhase.PROCESSING -> CircularProgressIndicator(Modifier.size(18.dp), color = c.onPrimary, strokeWidth = 2.dp)
                VoicePhase.ERROR -> Icon(PuIcons.Mic, null, tint = c.onPrimary, modifier = Modifier.size(20.dp))
                // The same button the mic was: ■ means "tap this to stop and keep the words".
                else -> Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(c.onPrimary))
            }
        }
    }
}

@Composable
private fun VoiceErrorText(state: VoiceState, fontSize: Float, align: TextAlign = TextAlign.Start) {
    Text(
        state.error?.message.orEmpty(),
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = fontSize.sp,
        lineHeight = (fontSize + 6).sp,
        color = pu.accentText,
        textAlign = align,
    )
}

/**
 * The big round mic (fold flex mode, the assistant's voice sheet): a [size] filled circle in a halo that swells
 * with the voice. Shows 🎤 when idle and the live waveform over a small ■ while listening. Tapping it starts,
 * and tapping the same button again stops and keeps the words.
 */
@Composable
fun VoiceOrb(state: VoiceState, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 96.dp) {
    val c = pu
    val listening = state.phase == VoicePhase.LISTENING
    val halo by animateFloatAsState(
        if (listening) 1f + 0.22f * state.level else if (state.active) 1.04f else 1f,
        spring(stiffness = Spring.StiffnessMediumLow),
        label = "voiceHalo",
    )
    val haloColor by animateColorAsState(if (state.active && !isError(state)) c.accentBorder else c.inputBorder, label = "voiceHaloColor")
    Box(modifier.size(size * 1.21f), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 1.21f).scale(halo).clip(CircleShape).background(haloColor))
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(c.primary)
                .clickable(enabled = state.phase != VoicePhase.PROCESSING, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = if (state.listening) tr("Stop listening", "듣기 끝내기") else tr("Speak by voice", "음성으로 말하기") },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = state.listening || state.phase == VoicePhase.PROCESSING,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "voiceOrb",
            ) { live ->
                if (live) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(size * 0.05f)) {
                        VoiceWave(
                            level = if (listening) state.level else 0f,
                            color = c.onPrimary,
                            modifier = Modifier.size(size * 0.5f, size * 0.3f),
                            bars = 9,
                        )
                        // The stop cue on the very button that started it: tap here again to finish.
                        if (listening) Box(Modifier.size(size * 0.11f).clip(RoundedCornerShape(2.dp)).background(c.onPrimary))
                    }
                } else {
                    Icon(PuIcons.Mic, null, tint = c.onPrimary, modifier = Modifier.size(size * 0.4f))
                }
            }
        }
    }
}

private fun isError(state: VoiceState) = state.phase == VoicePhase.ERROR

/**
 * The words next to or under [VoiceOrb]: [idleTitle]/[idleHint] at rest; while listening, everything heard so
 * far in the dictation (or "듣고 있어요") and the cue that the same button finishes; the inline error after a
 * failure. [onClear] adds a 지우기 chip under the words so a misheard dictation is spoken again from scratch.
 */
@Composable
fun VoiceCaption(
    state: VoiceState,
    idleTitle: String,
    idleHint: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
    onClear: (() -> Unit)? = null,
) {
    val c = pu
    Column(modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when (state.phase) {
            VoicePhase.IDLE -> {
                Text(idleTitle, Modifier.fillMaxWidth(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = align)
                Text(idleHint, Modifier.fillMaxWidth(), fontSize = 13.5.sp, color = c.textSub, textAlign = align)
            }
            VoicePhase.ERROR -> VoiceErrorText(state, fontSize = 14.5f, align = align)
            else -> {
                Text(
                    state.spoken.ifEmpty { tr("Listening…", "듣고 있어요…") },
                    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    fontWeight = if (state.hasSpoken) FontWeight.Normal else FontWeight.SemiBold,
                    color = c.text,
                    textAlign = align,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (state.phase == VoicePhase.PROCESSING) tr("Finishing…", "마무리하는 중…") else tr("Tap this button again to finish", "다 말했으면 같은 버튼을 다시 누르세요"),
                    Modifier.fillMaxWidth(),
                    fontSize = 13.5.sp,
                    color = c.textSub,
                    textAlign = align,
                )
                if (onClear != null && state.hasSpoken && state.phase != VoicePhase.PROCESSING) {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = if (align == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
                        VoiceClearChip(onClear)
                    }
                }
            }
        }
    }
}
