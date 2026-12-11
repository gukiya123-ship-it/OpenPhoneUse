package com.phoneuse.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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

/** The tab's mark in the bar: a chat bubble, a compass, and the little daisy of the hub. */
fun tabIcon(tab: MainTab): ImageVector = when (tab) {
    MainTab.CHAT -> PuIcons.Chat
    MainTab.EXPLORE -> PuIcons.Compass
    MainTab.MINE -> PuIcons.Daisy
}

/**
 * The bottom navigation as a floating pill: a soft, almost-white capsule lifted off the page with a faint shadow, the
 * open tab a mint lozenge inside it. It floats over the page rather than sitting in a band under it, so the content
 * runs to the bottom edge and the bar reads as one object with the app's other rounded cards.
 */
@Composable
fun DaisyBottomBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = pu
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 10.dp),
    ) {
        val shape = RoundedCornerShape(26.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .height(62.dp)
                .shadow(18.dp, shape, ambientColor = c.text.copy(alpha = 0.10f), spotColor = c.text.copy(alpha = 0.12f))
                .clip(shape)
                .background(c.surface.copy(alpha = 0.96f))
                .border(1.dp, c.line, shape)
                .padding(horizontal = 7.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in DaisyTabs.order) {
                val on = tab == selected
                val label = DaisyTabs.label(tab)
                val pill = RoundedCornerShape(20.dp)
                Column(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(pill)
                        .background(if (on) c.accentSoft else Color.Transparent)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                        .semantics {
                            contentDescription = label
                            this.selected = on
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        tabIcon(tab),
                        contentDescription = null,
                        tint = if (on) c.accentText else c.textSub,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        label,
                        fontSize = 10.5.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) c.accentText else c.textSub,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
