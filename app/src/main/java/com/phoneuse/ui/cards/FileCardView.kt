package com.phoneuse.ui.cards

import com.phoneuse.i18n.tr
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.cards.FileCard
import com.phoneuse.files.DocumentFiles
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu

/**
 * A document the app made (the document tool's .docx/.pdf/text): its name and size, then 열기 / 공유. Both hand the
 * file to another app as a FileProvider content URI with read permission for that one file, so Word, 한컴오피스, a PDF
 * viewer or a chat app opens it without this app's folder ever being shared.
 */
@Composable
internal fun FileCardView(card: FileCard, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    CardBox(modifier, label = card.name) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(c.sunken),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PuIcons.File, contentDescription = null, tint = c.text, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    card.title?.takeIf { it.isNotBlank() } ?: card.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(subtitle(card), fontSize = 12.5.sp, color = c.textSub, maxLines = 1)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CardButton(tr("Open", "열기"), { openDocument(context, card.name) }, Modifier.weight(1f), primary = true)
            CardButton(tr("Share", "공유"), { shareDocument(context, card.mime.ifBlank { DocumentFiles.mimeOf(card.name) }, card.name) }, Modifier.weight(1f))
        }
    }
}

/** "Word · 24.6 KB" */
private fun subtitle(card: FileCard): String {
    val kind = when (card.name.substringAfterLast('.', "").lowercase()) {
        "docx" -> tr("Word document", "워드 문서")
        "pdf" -> "PDF"
        "txt" -> tr("Text file", "텍스트 파일")
        "md" -> "Markdown"
        "csv" -> "CSV"
        else -> tr("Document", "문서")
    }
    return "$kind · ${DocumentFiles.sizeText(card.size)}"
}

private fun openDocument(context: Context, name: String) {
    val uri = DocumentFiles.uri(context, name)
    if (uri == null) {
        Toast.makeText(context, tr("The file is gone", "파일이 없어졌어요"), Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, DocumentFiles.mimeOf(name))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    if (!start(context, intent)) {
        // No viewer for that type: offer the share sheet instead of nothing.
        shareDocument(context, DocumentFiles.mimeOf(name), name)
    }
}

private fun shareDocument(context: Context, mime: String, name: String) {
    val uri = DocumentFiles.uri(context, name)
    if (uri == null) {
        Toast.makeText(context, tr("The file is gone", "파일이 없어졌어요"), Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime.ifBlank { DocumentFiles.mimeOf(name) }
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, name)
        // A content URI in the clip as well: the receiving app then certainly has a readable grant.
        clipData = ClipData.newUri(context.contentResolver, name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, tr("Send this document", "이 문서 보내기"))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    start(context, chooser)
}

private fun start(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}
