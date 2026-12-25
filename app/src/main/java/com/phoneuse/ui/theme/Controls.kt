package com.phoneuse.ui.theme

import com.phoneuse.i18n.tr
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app's mark where a plain badge is wanted: the daisy on the deep-teal tile of the launcher icon, so the aqua
 * petals read against it. Kept beside [DaisyLogo] and [DaisyAvatar], which carry the brand today.
 */
@Composable
fun BrandMark(size: Dp = 26.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(DaisyMark.BACKDROP),
        contentAlignment = Alignment.Center,
    ) {
        DaisyLogo(size = size * 0.78f)
    }
}

/** A 44dp round transparent icon button. [size] shrinks it where a row needs the room. */
@Composable
fun IconBtn(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = pu.text,
    iconSize: Dp = 22.dp,
    size: Dp = 44.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * The send button: a filled deep-ink (light) / aqua (dark) circle with a soft glow when there is something to send,
 * and a quiet tinted circle while the field is empty (so the one button that ends a message never shouts).
 */
@Composable
fun SendCircle(onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val c = pu
    Box(
        modifier
            .size(size)
            .then(
                if (enabled) {
                    Modifier.shadow(10.dp, CircleShape, ambientColor = c.primary.copy(alpha = 0.38f), spotColor = c.primary.copy(alpha = 0.28f))
                } else {
                    Modifier
                },
            )
            .clip(CircleShape)
            .background(if (enabled) c.primary else c.sunken)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("Send", "보내기") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            PuIcons.Send,
            null,
            tint = if (enabled) c.onPrimary else c.textSub.copy(alpha = 0.55f),
            modifier = Modifier.size(if (size < 44.dp) 18.dp else 21.dp),
        )
    }
}

/** The stop button: a soft pink circle with a deep rounded square — the same weight as send, opposite meaning. */
@Composable
fun StopCircle(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val c = pu
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(c.dangerSoft)
            .border(1.dp, c.dangerBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("Stop", "중단") },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size * 0.32f).clip(RoundedCornerShape(4.dp)).background(c.danger))
    }
}

/** The switch: [width]×[height], deep ink (light) / aqua (dark) when on, a quiet warm grey off. */
@Composable
fun PuSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    width: Dp = 50.dp,
    height: Dp = 30.dp,
    enabled: Boolean = true,
) {
    val c = pu
    val knob = height - 6.dp
    val bg by animateColorAsState(if (checked) c.primary else c.switchOff, label = "switchBg")
    val x by animateDpAsState(if (checked) width - knob - 3.dp else 3.dp, label = "switchKnob")
    Box(
        modifier
            .size(width, height)
            .clip(CircleShape)
            .background(bg)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .semantics { contentDescription = label },
    ) {
        Box(
            Modifier
                .offset(x = x, y = 3.dp)
                .size(knob)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** Radio: a 21dp ring, a thick ink ring with a white centre when selected. */
@Composable
fun PuRadio(selected: Boolean, modifier: Modifier = Modifier) {
    val c = pu
    Box(
        modifier
            .size(21.dp)
            .clip(CircleShape)
            .background(if (selected) c.primary else Color.Transparent)
            .border(if (selected) 6.dp else 2.dp, if (selected) c.primary else c.radioOff, CircleShape),
    )
}

/** A soft segmented control: a warm sunken track, the selected option a lifted white pill. */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = pu
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(15.dp))
            .background(c.segmentBg)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((value, label) in options) {
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .then(if (on) Modifier.shadow(3.dp, RoundedCornerShape(12.dp), ambientColor = c.text.copy(alpha = 0.10f), spotColor = c.text.copy(alpha = 0.12f)) else Modifier)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) c.segmentOn else Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    letterSpacing = (-0.1).sp,
                    color = if (on) c.text else c.textSub,
                )
            }
        }
    }
}

/** The "빠름" tag next to the model name. */
@Composable
fun FastTag(modifier: Modifier = Modifier) {
    val c = pu
    Text(
        tr("Fast", "빠름"),
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.peachSoft)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = c.peach,
    )
}

enum class ButtonKind { PRIMARY, OUTLINE, DANGER }

/** Card buttons: 50dp, 16dp round — deep ink filled (primary), hairline white (outline), or soft pink (danger). */
@Composable
fun PuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    height: Dp = 50.dp,
    radius: Dp = 16.dp,
    enabled: Boolean = true,
    loading: Boolean = false,
    fontSize: Int = 15,
    maxLines: Int = 1,
) {
    val c = pu
    val shape = RoundedCornerShape(radius)
    val (bg, fg) = when (kind) {
        ButtonKind.PRIMARY -> c.primary to c.onPrimary
        ButtonKind.OUTLINE -> c.surface to c.text
        ButtonKind.DANGER -> c.dangerSoft to c.danger
    }
    Box(
        modifier
            .then(if (maxLines == 1) Modifier.height(height) else Modifier.heightIn(min = height))
            .then(
                if (enabled && kind == ButtonKind.PRIMARY) {
                    Modifier.shadow(8.dp, shape, ambientColor = c.primary.copy(alpha = 0.26f), spotColor = c.primary.copy(alpha = 0.2f))
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.4f))
            .then(
                when (kind) {
                    ButtonKind.OUTLINE -> Modifier.border(1.dp, c.inputBorder, shape)
                    ButtonKind.DANGER -> Modifier.border(1.dp, c.dangerBorder, shape)
                    else -> Modifier
                },
            )
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(20.dp), color = fg, strokeWidth = 2.dp)
        } else {
            Text(
                text,
                fontSize = fontSize.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.1).sp,
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = maxLines,
            )
        }
    }
}

/** Two equal buttons side by side. */
@Composable
fun ButtonPair(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}
