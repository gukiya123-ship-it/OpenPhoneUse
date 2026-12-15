package com.phoneuse.overlay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu

/**
 * The × at the end of an input: clears the whole draft (typed and spoken at once) and leaves the field and the
 * keyboard where they are.
 *
 * v0.0.62: drawn in every input the dock shows — the working card's field, the paused bar and the floating order
 * sheet — and always in the same place: faint and inert while there is nothing to clear, so the row stays calm but
 * the button is exactly where a clear button is looked for, instead of appearing out of nowhere once text is typed.
 */
@Composable
internal fun ClearInputButton(enabled: Boolean, onClick: () -> Unit, size: Dp = 28.dp) {
    val c = pu
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = tr("Clear input", "입력한 내용 지우기") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            PuIcons.Close,
            contentDescription = null,
            tint = c.textSub.copy(alpha = if (enabled) 0.9f else 0.25f),
            modifier = Modifier.size(16.dp),
        )
    }
}
