package com.phoneuse.share

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.PuMetrics
import com.phoneuse.ui.theme.pu

/**
 * The sheet that opens when another app shares something into Daisy: the words that came with it (short) and the one
 * tap that starts a task on them. It asks rather than guesses — a shared link could be a price to compare, an
 * appointment to save or a message to answer — and "그냥 물어보기" leaves the text in the field for anything else.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareSheet(
    content: SharedContent,
    onPick: (ShareAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = pu
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = PuMetrics.cardShape,
        title = {
            Text(
                tr("Shared with Daisy", "데이지에게 공유됨"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = c.text,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content.subject?.let {
                    Text(it, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (content.text.isNotBlank()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(c.sunken)
                            .border(1.dp, c.line, RoundedCornerShape(14.dp))
                            .padding(12.dp),
                    ) {
                        Text(
                            content.text,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = c.text2,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (content.images > 0) {
                    Text(
                        tr("${content.images} picture(s) with it", "사진 ${content.images}장 포함"),
                        fontSize = 12.5.sp,
                        color = c.textSub,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShareAction.offered(content).forEach { action ->
                        Row(
                            Modifier
                                .height(PuMetrics.CHIP_HEIGHT)
                                .clip(PuMetrics.chipShape)
                                .background(if (action == ShareAction.ASK) c.sunken else c.accentSoft)
                                .border(1.dp, if (action == ShareAction.ASK) c.line else c.accentBorder, PuMetrics.chipShape)
                                .clickable(role = Role.Button, onClickLabel = action.label) { onPick(action) }
                                .padding(horizontal = 14.dp),
                        ) {
                            Text(
                                action.label,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (action == ShareAction.ASK) c.text else c.accentText,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(tr("Close", "닫기"), color = c.text, fontSize = 15.sp) }
        },
    )
}
