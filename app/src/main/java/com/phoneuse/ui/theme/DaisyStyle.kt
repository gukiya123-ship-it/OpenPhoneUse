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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.phoneuse.i18n.tr

/**
 * The one design language of the app: a warm porcelain page, soft white cards with a hairline and a faint shadow,
 * pastel aqua for what matters, deep charcoal for the one action that commits, and generous inner spacing.
 *
 * Every screen draws its cards with [DaisyCard] and its header with [DaisyTopBar], so the chat, the ideas, the hub and
 * the settings read as one finished product rather than four screens that happen to share colours.
 */
object DaisyStyle {
    /** The radius every card shares. */
    val CardRadius = 20.dp

    /** Inside a card: wide enough that the content never touches the edge. */
    val CardPadding = 18.dp

    /** Between two cards on a page. */
    val PageGap = 12.dp

    /** Between rows inside a card. */
    val RowGap = 12.dp

    /** A page's side margin. */
    val PagePad = 16.dp

    /** The pill of a call-to-action, and of a tab. */
    val Pill = 999.dp
}

/** A soft white card: 20dp round, hairline border, faint shadow, content already padded unless [padded] is false. */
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
            .shadow(10.dp, shape, ambientColor = c.text.copy(alpha = 0.04f), spotColor = c.text.copy(alpha = 0.06f))
            .clip(shape)
            .background(fill)
            .border(1.dp, c.line, shape)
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
) {
    val c = pu
    Row(
        modifier.fillMaxWidth().height(64.dp).padding(start = 12.dp, end = 12.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterStart) {
            RoundGlassButton(leftIcon, leftLabel, onLeft)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            DaisyLogoPill(onClick = onCenter, label = centerLabel)
        }
        Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) {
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
        modifier.fillMaxWidth().height(64.dp).padding(start = 12.dp, end = 12.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(56.dp), contentAlignment = Alignment.CenterStart) {
            RoundGlassButton(PuIcons.Back, tr("Back", "뒤로"), onBack)
        }
        Text(
            title,
            Modifier.weight(1f),
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = c.text,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.width(56.dp), contentAlignment = Alignment.CenterEnd) { right?.invoke() }
    }
}

/**
 * A heading over a group of rows on a page: the one type size and colour every screen's sections share, with an
 * optional quiet action on the right ("전체 보기 ›").
 */
@Composable
fun DaisySectionLabel(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            Modifier.weight(1f),
            fontSize = 12.5.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp,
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
) {
    val c = pu
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(click)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (danger) c.dangerSoft else c.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = if (danger) c.danger else c.accentText, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (danger) c.danger else c.text,
                    maxLines = 1,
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
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = c.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (value != null) {
            Text(
                value,
                Modifier.padding(start = 8.dp),
                fontSize = 12.5.sp,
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
            Icon(PuIcons.ChevronRight, null, tint = c.textSub, modifier = Modifier.size(16.dp))
        }
    }
}

/** A small aqua badge: "연결됨", "새 기능", a count. */
@Composable
fun DaisyBadge(text: String, tone: String = "accent") {
    val c = pu
    val fill = when (tone) {
        "danger" -> c.dangerSoft
        "money" -> c.moneySoft
        else -> c.accentSoft
    }
    val ink = when (tone) {
        "danger" -> c.danger
        "money" -> c.money
        else -> c.accentText
    }
    Text(
        text,
        Modifier
            .clip(RoundedCornerShape(DaisyStyle.Pill))
            .background(fill)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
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
        if (!first) Box(Modifier.fillMaxWidth().padding(start = if (icon != null) 62.dp else 16.dp).height(1.dp).background(c.lineSoft))
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .clickable(enabled = enabled, role = Role.Switch, onClick = toggle)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(c.accentSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = c.accentText, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, color = c.text)
                if (detail != null) {
                    Text(detail, fontSize = 12.sp, lineHeight = 16.sp, color = c.textSub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(10.dp))
            PuSwitch(checked = checked, onCheckedChange = { if (enabled) onChange(it) }, label = title)
        }
    }
}

/** A page with nothing on it yet: a quiet icon, one line of what goes here, and how to start. */
@Composable
fun DaisyEmpty(icon: ImageVector?, title: String, body: String, modifier: Modifier = Modifier) {
    val c = pu
    Column(
        modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(c.accentSoft),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = c.accentText, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.height(14.dp))
        }
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, fontSize = 13.sp, lineHeight = 19.sp, color = c.textSub, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A round, quiet button on the page: white, hairline, a soft shadow — the header's own controls. */
@Composable
fun RoundGlassButton(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = pu.text) {
    val c = pu
    Box(
        Modifier
            .size(40.dp)
            .shadow(8.dp, CircleShape, ambientColor = c.text.copy(alpha = 0.05f), spotColor = c.text.copy(alpha = 0.07f))
            .clip(CircleShape)
            .background(c.surface)
            .border(1.dp, c.line, CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(19.dp))
    }
}

/**
 * The app's pill at the top of the main screens: the mint tile with the seven-petal daisy, then the name. Tapping it
 * opens the model sheet on the chat and does nothing elsewhere.
 */
@Composable
fun DaisyLogoPill(onClick: (() -> Unit)? = null, label: String? = null) {
    val c = pu
    val shape = RoundedCornerShape(DaisyStyle.Pill)
    val click = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier
            .height(42.dp)
            .shadow(10.dp, shape, ambientColor = c.text.copy(alpha = 0.05f), spotColor = c.text.copy(alpha = 0.06f))
            .clip(shape)
            .background(c.surface)
            .border(1.dp, c.line, shape)
            .then(click)
            .padding(start = 5.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            DaisyLogo(size = 23.dp, description = null)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            label ?: DaisyBrand.name(),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = c.text,
            maxLines = 1,
        )
    }
}

/** A rounded category chip: quiet grey when off, mint tint and a deeper aqua label when on. */
@Composable
fun DaisyChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = pu
    val shape = RoundedCornerShape(DaisyStyle.Pill)
    Text(
        text,
        Modifier
            .clip(shape)
            .background(if (selected) c.accentSoft else c.surface)
            .border(1.dp, if (selected) c.accentBorder else c.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        fontSize = 13.5.sp,
        lineHeight = 17.sp,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        color = if (selected) c.accentText else c.text2,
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
    val icon = remember(packageName) {
        val pm = context.packageManager
        runCatching { pm.getApplicationIcon(packageName) }.getOrNull()?.let { drawable ->
            runCatching { drawable.toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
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
