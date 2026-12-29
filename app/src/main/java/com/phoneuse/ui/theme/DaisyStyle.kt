package com.phoneuse.ui.theme

import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.phoneuse.i18n.tr

/**
 * The one design language of the app — "Daisy Bloom" (v0.0.83): a warm cream page, white cards with a soft lift
 * and a hairline, deep teal ink for the one action that commits, the daisy's aqua as the brand glow and pastel
 * lavender / peach / sage / pink to tell kinds of things apart.
 *
 * Every screen draws its cards with [DaisyCard] and its header with [DaisyTopBar] or [DaisySubBar], so the chat, the
 * ideas, the hub and the settings read as one finished product rather than four screens that happen to share colours.
 */
object DaisyStyle {
    /** The radius every card shares. */
    val CardRadius = 24.dp

    /** Inside a card: wide enough that the content never touches the edge. */
    val CardPadding = 18.dp

    /** Between two cards on a page. */
    val PageGap = 14.dp

    /** Between rows inside a card. */
    val RowGap = 12.dp

    /** A page's side margin. */
    val PagePad = 18.dp

    /** The pill of a call-to-action, and of a tab. */
    val Pill = 999.dp

    /** The soft lift under a floating control. */
    val Lift = 12.dp
}

/** A soft white card: 24dp round, hairline border, faint shadow, content already padded unless [padded] is false. */
@Composable
fun DaisyCard(
    modifier: Modifier = Modifier,
    padded: Boolean = true,
    padding: Dp = DaisyStyle.CardPadding,
    radius: Dp = DaisyStyle.CardRadius,
    fill: Color = pu.surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = pu
    val shape = RoundedCornerShape(radius)
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(
                14.dp,
                shape,
                ambientColor = c.text.copy(alpha = if (c.dark) 0.30f else 0.045f),
                spotColor = c.text.copy(alpha = if (c.dark) 0.34f else 0.07f),
            )
            .clip(shape)
            .background(fill)
            .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.75f), shape)
            .then(click)
            .then(if (padded) Modifier.padding(padding) else Modifier),
        content = content,
    )
}

/**
 * The header of every main screen: a round menu button on the left, the app's pill in the middle (the seven-petal
 * daisy on its mint tile, and the name), and one quiet secondary control on the right.
 */
@Composable
fun DaisyTopBar(
    onLeft: () -> Unit,
    leftLabel: String = tr("Menu", "메뉴"),
    leftIcon: ImageVector = PuIcons.Menu,
    onCenter: (() -> Unit)? = null,
    centerLabel: String? = null,
    right: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** The daisy turns its petals while a task runs (the same breath as the floating button). */
    centerBusy: Boolean = false,
) {
    val c = pu
    Row(
        modifier.fillMaxWidth().height(62.dp).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // v0.0.85: the right side carries up to four one-tap buttons (화면 · 음성호출 · 통화 · 새 대화), so the left
        // box shrinks to the round button and the right box wraps its content instead of a fixed 92dp.
        Box(Modifier.width(50.dp), contentAlignment = Alignment.CenterStart) {
            RoundGlassButton(leftIcon, leftLabel, onLeft)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            DaisyLogoPill(onClick = onCenter, label = centerLabel, spinning = centerBusy)
        }
        Box(Modifier.wrapContentWidth(), contentAlignment = Alignment.CenterEnd) {
            right?.invoke()
        }
    }
}

/**
 * The header of a screen pushed over a tab (settings, the vault, routines, the archive's own pages): the same round
 * back button and centre title as [DaisyTopBar], with room for one quiet control on the right. Every sub-screen uses
 * it, so going one level deeper never changes the app's chrome.
 */
@Composable
fun DaisySubBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    right: (@Composable () -> Unit)? = null,
) {
    val c = pu
    Row(
        modifier.fillMaxWidth().height(62.dp).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterStart) {
            RoundGlassButton(PuIcons.Back, tr("Back", "뒤로"), onBack)
        }
        Text(
            title,
            Modifier.weight(1f),
            fontSize = 17.sp,
            lineHeight = 23.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            color = c.text,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterEnd) { right?.invoke() }
    }
}

/**
 * A heading over a group of rows on a page: the one type size and colour every screen's sections share, with an
 * optional quiet action on the right ("전체 보기 ›").
 */
@Composable
fun DaisySectionLabel(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f),
            fontSize = 13.5.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.1).sp,
            color = pu.textSub,
        )
        action?.invoke()
    }
}

/**
 * One row of a grouped card: an icon tile, a title and one quiet line, a value on the right and a chevron when it
 * goes somewhere. Rows inside a group are divided by a hairline that starts after the icon, as the hub and settings
 * both draw them.
 */
@Composable
fun DaisyRow(
    title: String,
    detail: String? = null,
    icon: ImageVector? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    badge: String? = null,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Pastel of the icon tile: "accent" (aqua), "lavender", "peach", "sage", "pink". */
    tone: String = "accent",
) {
    val c = pu
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    val (tileBg, tileInk) = when {
        danger -> c.dangerSoft to c.danger
        tone == "lavender" -> c.lavenderSoft to c.lavender
        tone == "peach" -> c.peachSoft to c.peach
        tone == "sage" -> c.sageSoft to c.sage
        tone == "pink" -> c.pinkSoft to c.pink
        else -> c.accentSoft to c.accentText
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .then(click)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(tileBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = tileInk, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(13.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false),
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.15).sp,
                    color = if (danger) c.danger else c.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Spacer(Modifier.width(6.dp))
                    DaisyBadge(badge)
                }
            }
            if (detail != null) {
                Text(
                    detail,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = c.textSub,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (value != null) {
            Text(
                value,
                Modifier.padding(start = 8.dp),
                fontSize = 13.sp,
                color = c.textSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(Modifier.width(4.dp))
            Icon(PuIcons.ChevronRight, null, tint = c.textSub.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
        }
    }
}

/** A small pastel badge: "연결됨", "새 기능", a count. Tones: accent, lavender, peach, sage, pink, money, danger. */
@Composable
fun DaisyBadge(text: String, tone: String = "accent") {
    val c = pu
    val (fill, ink) = when (tone) {
        "danger", "pink" -> c.dangerSoft to c.danger
        "money", "peach" -> c.moneySoft to c.money
        "sage" -> c.sageSoft to c.sage
        "lavender" -> c.lavenderSoft to c.lavender
        else -> c.accentSoft to c.accentText
    }
    Text(
        text,
        Modifier
            .clip(RoundedCornerShape(DaisyStyle.Pill))
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = ink,
        maxLines = 1,
    )
}

/** A row that turns one setting on or off: the same height as [DaisyRow] and the app's own switch. */
@Composable
fun DaisyToggleRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    detail: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    first: Boolean = false,
) {
    val c = pu
    val toggle = { onChange(!checked) }
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (icon != null) 67.dp else 16.dp).height(1.dp).background(c.lineSoft))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clickable(enabled = enabled, role = Role.Switch, onClick = toggle)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(c.accentSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = c.accentText, modifier = Modifier.size(19.dp)) }
                Spacer(Modifier.width(13.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.15).sp, color = c.text)
                if (detail != null) {
                    Text(detail, fontSize = 12.5.sp, lineHeight = 17.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            PuSwitch(checked = checked, onCheckedChange = { if (enabled) onChange(it) }, label = title, enabled = enabled)
        }
    }
}

/** A page with nothing on it yet: a quiet icon, one line of what goes here, and how to start. */
@Composable
fun DaisyEmpty(icon: ImageVector?, title: String, body: String, modifier: Modifier = Modifier) {
    val c = pu
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = c.accentText, modifier = Modifier.size(28.dp)) }
            Spacer(Modifier.height(16.dp))
        }
        Text(title, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, fontSize = 15.sp, lineHeight = 22.sp, color = c.textSub, textAlign = TextAlign.Center)
    }
}

/** A round, quiet button on the page: white, hairline, a soft shadow — the header's own controls. */
@Composable
fun RoundGlassButton(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = pu.text) {
    val c = pu
    Box(
        Modifier
            .size(46.dp)
            .shadow(8.dp, CircleShape, ambientColor = c.text.copy(alpha = 0.06f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(CircleShape)
            .background(c.surface)
            .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.8f), CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * The app's pill at the top of the main screens: the mint tile with the seven-petal daisy, then the name. Tapping it
 * opens the model sheet on the chat and does nothing elsewhere.
 */
@Composable
fun DaisyLogoPill(onClick: (() -> Unit)? = null, label: String? = null, spinning: Boolean = false) {
    val c = pu
    val shape = RoundedCornerShape(DaisyStyle.Pill)
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier
            .height(44.dp)
            .shadow(10.dp, shape, ambientColor = c.text.copy(alpha = 0.06f), spotColor = c.text.copy(alpha = 0.08f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.8f), shape)
            .then(click)
            .padding(start = 5.dp, end = if (onClick != null) 8.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            DaisyLogo(size = 24.dp, description = null, spinning = spinning)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label ?: DaisyBrand.name(),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.25).sp,
            color = c.text,
            maxLines = 1,
        )
        if (onClick != null) {
            Spacer(Modifier.width(2.dp))
            Icon(PuIcons.ChevronDown, null, tint = c.textSub, modifier = Modifier.size(15.dp))
        }
    }
}

/** A rounded category chip: quiet white when off, deep ink with white text when on. */
@Composable
fun DaisyChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(DaisyStyle.Pill)
    Text(
        text,
        Modifier
            .clip(shape)
            .background(if (selected) c.primary else c.surface)
            .border(1.dp, if (selected) c.primary else c.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        letterSpacing = (-0.1).sp,
        color = if (selected) c.onPrimary else c.text2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A Korean app's real launcher icon in a rounded tile, with a soft letter tile when the app is not installed on this
 * phone: the ideas screen shows the apps the phone is used through, installed or not.
 */
@Composable
fun AppIconTile(packageName: String, label: String, size: Dp = 38.dp) {
    val context = LocalContext.current
    val c = pu
    val icon = produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName, context) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
        }
    }.value
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(c.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(icon, contentDescription = label, modifier = Modifier.size(size * 0.86f))
        } else {
            Text(
                label.take(1),
                fontSize = (size.value * 0.38f).sp,
                fontWeight = FontWeight.Bold,
                color = c.accentText,
            )
        }
    }
}

/** Whether an app is installed, so a card can say "설치" without pretending the icon is there. */
fun installedApp(context: android.content.Context, packageName: String): Boolean = runCatching {
    context.packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
}.isSuccess
