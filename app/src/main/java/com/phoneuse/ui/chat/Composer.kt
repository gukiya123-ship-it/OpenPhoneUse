package com.phoneuse.ui.chat

import com.phoneuse.i18n.tr
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.ui.theme.IconBtn
import com.phoneuse.ui.theme.PlexSans
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.SendCircle
import com.phoneuse.ui.theme.StopCircle
import com.phoneuse.ui.theme.pu
import com.phoneuse.ui.voice.VoiceBar
import com.phoneuse.ui.voice.rememberDraftVoiceInput

/**
 * The pill-shaped input from the boards: the + attach button (× while the attach sheet is open), multi-line
 * text, 🎤, and a 44dp round send button that becomes ■ stop while the agent runs. Typing while it runs steers
 * it: the words can join the task (추가) or go in front of it (우선) from a line above the field, so the field keeps
 * its whole width while a task runs and the text wraps downward instead of being squeezed (v0.0.62). [hasAttachments]
 * lets a message without text be sent.
 * 🎤 listens in place until it is tapped again. The pill turns into [VoiceBar] (waveform, live words, ×,
 * 지우기 and ■) and returns the recognised text to the editable draft. With text in the field, a × beside the
 * mic wipes it all in one tap.
 */
@Composable
fun Composer(
    conversationId: Long?,
    value: TextFieldValue,
    /**
     * Bumped when a send emptied the field (FieldSend): the text field is rebuilt as a fresh one, so a keyboard still
     * holding half a syllable cannot put the sent words back (v0.0.63).
     */
    fieldEpoch: Int = 0,
    onValueChange: (TextFieldValue) -> Unit,
    onAppendSpeech: (String) -> Unit,
    placeholder: String,
    running: Boolean,
    showMic: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** The 우선 button while a task runs: the words go in front of it, and the run comes back after them. */
    onPriority: (() -> Unit)? = null,
    /** v0.0.85: 병렬 — start the words as a parallel web task beside the run in progress (default 5 at once, max 8). */
    onParallel: (() -> Unit)? = null,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    attachOpen: Boolean = false,
    onAttach: (() -> Unit)? = null,
    hasAttachments: Boolean = false,
    /** A long take's tidied sentence replaces the words the field already holds (only when they are untouched). */
    onRefineSpeech: (spoken: String, polished: String) -> Unit = { _, _ -> },
) {
    val c = pu
    val voice = key(conversationId) {
        rememberDraftVoiceInput(onAppendSpeech, enabled = showMic, onRefineSpeech = onRefineSpeech)
    }
    val listening = voice.state.active
    // A confirmation hides the mic. Keep the words that were already visible.
    LaunchedEffect(voice, showMic) { if (!showMic) voice.interrupt() }
    val hasText = value.text.isNotBlank()
    val shape = RoundedCornerShape(28.dp)
    // The brand shows up where the user is about to commit something: a dictation, a running task, or words typed.
    val border by animateColorAsState(
        when {
            listening -> c.accent
            running -> c.accentBorder
            hasText -> c.accentBorder
            else -> if (c.dark) c.inputBorder else c.line
        },
        label = "composerBorder",
    )
    // A soft lift instead of a hard shadow: the composer floats over the conversation in both modes.
    val lift = if (c.dark) 0.5f else 0.16f
    Box(
        modifier
            .fillMaxWidth()
            .shadow(
                14.dp,
                shape,
                ambientColor = c.text.copy(alpha = lift * 0.5f),
                spotColor = c.text.copy(alpha = lift),
            )
            .clip(shape)
            .background(c.surface)
            .border(1.5.dp, border, shape)
            .padding(ComposerMetrics.Frame),
    ) {
        AnimatedContent(
            targetState = listening,
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.96f)) togetherWith fadeOut(tween(150))
            },
            label = "composerVoice",
        ) { active ->
            if (active) {
                VoiceBar(
                    voice.state,
                    onCancel = voice::cancel,
                    onDone = voice::done,
                    onRetry = voice::toggle,
                    onClear = voice::clear,
                )
            } else {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(ComposerMetrics.SteeringGap),
                ) {
                    // While a task runs the words can join it (추가) or go in front of it (우선). Since v0.0.62 the two
                    // have a line of their own above the field: in the same row they took the field's width away, so a
                    // sentence typed during a run was squeezed into a sliver and never read as one line of thought.
                    if (running && hasText) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ComposerMetrics.Gap),
                        ) {
                            Text(
                                tr("Send to the task in progress", "진행 중인 작업에 보내기"),
                                Modifier.weight(1f),
                                fontSize = 11.5.sp,
                                color = c.textSub,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            RunChoice(tr("Add", "추가"), tr("Add to the task in progress", "진행 중인 작업에 추가"), primary = false, onClick = onSend)
                            if (onPriority != null) {
                                RunChoice(tr("Priority", "우선"), tr("Do this first; the task in progress is held and comes back after it", "이 일을 먼저 해요. 하던 작업은 잠시 멈췄다가 이어서 해요"), primary = true, onClick = onPriority)
                            }
                            if (onParallel != null) {
                                RunChoice(tr("Parallel web", "병렬 웹"), tr("Run this as a parallel web task beside the task in progress (up to 5 at once)", "진행 중인 작업과 따로 병렬로 웹 검색·읽기를 해요 (동시에 최대 5개)"), primary = false, onClick = onParallel)
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(ComposerMetrics.Gap),
                    ) {
                        if (onAttach != null) AttachButton(attachOpen, onAttach)
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .padding(
                                    start = if (onAttach != null) ComposerMetrics.FieldStart else ComposerMetrics.FieldStartAlone,
                                    end = ComposerMetrics.FieldEnd,
                                    top = 11.dp,
                                    bottom = 11.dp,
                                ),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (value.text.isEmpty()) {
                                Text(placeholder, fontSize = 16.sp, lineHeight = 22.sp, color = c.textSub, maxLines = 1)
                            }
                            key(fieldEpoch) {
                            BasicTextField(
                                value = value,
                                onValueChange = onValueChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .semantics { contentDescription = placeholder },
                                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 16.sp, lineHeight = 22.sp, color = c.text),
                                cursorBrush = SolidColor(c.accent),
                                // Wraps downward, never sideways: six lines, then the field scrolls up with the cursor.
                                singleLine = false,
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            )
                            }
                        }
                        // One tap wipes the whole draft, typed or recognized, without closing the keyboard.
                        if (value.text.isNotEmpty()) {
                            IconBtn(
                                PuIcons.Close,
                                tr("Clear input", "입력한 내용 지우기"),
                                onClick = { onValueChange(FieldSend.CLEARED_FIELD) },
                                tint = c.textSub,
                                iconSize = 16.dp,
                                size = ComposerMetrics.IconButton,
                            )
                        }
                        if (showMic) {
                            IconBtn(
                                PuIcons.Mic,
                                tr("Voice input", "음성 입력"),
                                onClick = voice::toggle,
                                tint = c.accentText,
                                iconSize = 20.dp,
                                size = ComposerMetrics.IconButton,
                            )
                        }
                        if (running) StopCircle(onStop) else SendCircle(onSend, enabled = hasText || hasAttachments)
                    }
                }
            }
        }
    }
}

/** 40dp circle: + on the soft fill (화면, 사진, 파일 첨부), or a filled × while the sheet is open (ChatPhoto). */
@Composable
private fun AttachButton(open: Boolean, onClick: () -> Unit) {
    val c = pu
    Box(
        Modifier
            .size(ComposerMetrics.AttachButton)
            .clip(CircleShape)
            .background(if (open) c.primary else c.sunken)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (open) tr("Close attachments", "첨부 닫기") else tr("Attach screen, photo or file", "화면, 사진, 파일 첨부") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (open) PuIcons.Close else PuIcons.Plus,
            contentDescription = null,
            tint = if (open) c.onPrimary else c.text2,
            modifier = Modifier.size(if (open) 18.dp else 21.dp),
        )
    }
}

/** 추가 / 우선 while a task runs: a small pill that says which way the words go. */
@Composable
private fun RunChoice(label: String, hint: String, primary: Boolean, onClick: () -> Unit) {
    val c = pu
    Text(
        label,
        Modifier
            .heightIn(min = 34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (primary) c.primary else c.sunken)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .semantics { contentDescription = hint }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (primary) c.onPrimary else c.text,
        maxLines = 1,
    )
}
