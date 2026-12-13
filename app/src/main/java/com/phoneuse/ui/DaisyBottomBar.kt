package com.phoneuse.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * The bottom navigation: one clean band across the page, the open tab's mark in a soft aqua lozenge with its name
 * under it and the other three quiet, a hairline over the whole band so it reads as the page's floor rather than a
 * floating object. Four places, one weight each, so the bar is the map of the app at a glance.
 */
@Composable
fun DaisyBottomBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    Column(
        modifier
            .fillMaxWidth()
            .background(c.surface)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
    ) {
        // The hairline that separates the page from the bar (drawn as a 1dp band, so it survives a rounded screen).
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(
            Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in DaisyTabs.order) {
                val on = tab == selected
                val label = DaisyTabs.label(tab)
                val pill = RoundedCornerShape(18.dp)
                val tint by animateColorAsState(if (on) c.accentText else c.textSub, label = "tabTint")
                val lift by animateDpAsState(if (on) 0.dp else 1.dp, label = "tabLift")
                Column(
                    Modifier
                        .weight(1f)
                        .height(50.dp)
                        .clip(pill)
                        .background(if (on) c.accentSoft else c.surface)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                        .semantics {
                            contentDescription = label
                            this.selected = on
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(tabIcon(tab), contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                        if (on) {
                            // A small aqua dot at the mark's shoulder: the tab that is open, without a second colour.
                            Box(
                                Modifier
                                    .padding(start = 20.dp, bottom = 16.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(c.accent),
                            )
                        }
                    }
                    Spacer(Modifier.height(if (lift == 0.dp) 3.dp else 2.dp))
                    Text(
                        label,
                        fontSize = 10.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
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
