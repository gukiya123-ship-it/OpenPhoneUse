package com.phoneuse.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu

/** The tab's mark in the bar: a chat bubble, a compass, the archive folder, and the little daisy of the hub. */
fun tabIcon(tab: MainTab): ImageVector = when (tab) {
    MainTab.CHAT -> PuIcons.Chat
    MainTab.EXPLORE -> PuIcons.Compass
    MainTab.ARCHIVE -> PuIcons.Folder
    MainTab.MINE -> PuIcons.Daisy
}

/**
 * The bottom navigation (v0.0.83): a floating capsule dock that hovers over the page — white, hairline, a soft lift —
 * with the open tab in a pastel aqua lozenge (icon and name in the deep aqua ink) and the other three quiet.
 * Four places, one weight each, so the bar is the map of the app at a glance and never cuts the page with a hard band.
 */
@Composable
fun DaisyBottomBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    val dock = RoundedCornerShape(30.dp)
    Box(
        modifier
            .fillMaxWidth()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)
                .fillMaxWidth()
                .height(64.dp)
                .shadow(
                    18.dp,
                    dock,
                    ambientColor = c.text.copy(alpha = if (c.dark) 0.40f else 0.08f),
                    spotColor = c.text.copy(alpha = if (c.dark) 0.46f else 0.12f),
                )
                .clip(dock)
                .background(c.surface)
                .border(1.dp, if (c.dark) c.line else c.line.copy(alpha = 0.8f), dock)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in DaisyTabs.order) {
                val on = tab == selected
                val label = DaisyTabs.label(tab)
                val tint by animateColorAsState(if (on) c.accentText else c.textSub, label = "tabTint")
                val fill by animateColorAsState(if (on) c.accentSoft else c.surface.copy(alpha = 0f), label = "tabFill")
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(23.dp))
                        .background(fill)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                        .semantics {
                            contentDescription = label
                            this.selected = on
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(tabIcon(tab), contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(
                        label,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        letterSpacing = (-0.1).sp,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** A hairline's width for dividers inside a bar or header, kept here so no screen invents its own. */
internal val TAB_HAIRLINE = 1.dp

/** The mark of the tab whose screen this is, for a header that sits over a bar. */
@Composable
fun TabMark(tab: MainTab, modifier: Modifier = Modifier) {
    Icon(tabIcon(tab), contentDescription = null, tint = pu.textSub, modifier = modifier.size(18.dp).width(18.dp))
}
