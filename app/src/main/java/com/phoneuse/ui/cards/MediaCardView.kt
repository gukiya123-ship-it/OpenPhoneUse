package com.phoneuse.ui.cards

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phoneuse.cards.MediaCard
import com.phoneuse.files.AttachmentStore
import com.phoneuse.files.GeneratedMedia
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.PuIcons
import com.phoneuse.ui.theme.pu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A picture or video made by create_image / create_video (v0.0.96), drawn right in the chat as the picture itself.
 * Tap the picture for the large view; below it, "갤러리 저장" copies the file into the phone's gallery
 * (Pictures/Daisy) and "공유" hands a FileProvider content URI to another app.
 */
@Composable
internal fun MediaCardView(card: MediaCard, modifier: Modifier = Modifier) {
    val c = pu
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    // The picture itself, read from files/generated (a preview of at most 1280 px).
    val bitmap by produceState<ImageBitmap?>(null, card.file) {
        if (card.isVideo) return@produceState
        value = withContext(Dispatchers.IO) {
            val file = GeneratedMedia.file(context, card.file) ?: return@withContext null
            AttachmentStore.thumbnail(file.path, 1280)?.asImageBitmap()
        }
    }
    val label = card.title?.takeIf { it.isNotBlank() }?.let { tr("Generated image: $it", "생성한 그림: $it") }
        ?: tr("Generated image", "생성한 그림")
    CardBox(modifier, label = label) {
        if (card.isVideo) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(c.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PuIcons.Play, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        tr("Video", "영상") + " · " + card.file,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(caption(card), fontSize = 12.5.sp, color = c.textSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            val shape = RoundedCornerShape(16.dp)
            val ratio = if (card.width > 0 && card.height > 0) card.width.toFloat() / card.height else 1f
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio.coerceIn(0.5f, 1.9f))
                    .clip(shape)
                    .background(c.sunken)
                    .border(1.dp, c.lineSoft, shape)
                    .clickable(role = Role.Button, onClickLabel = tr("View large", "크게 보기")) { open = true }
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                val b = bitmap
                if (b != null) {
                    Image(b, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(PuIcons.Photo, null, tint = c.textSub, modifier = Modifier.size(28.dp))
                }
            }
            Text(
                caption(card),
                Modifier.padding(top = 8.dp),
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = c.textSub,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CardButton(tr("Save to gallery", "갤러리 저장"), { saveToGallery(context, card) }, Modifier.weight(1f), primary = true)
            CardButton(tr("Share", "공유"), { shareMedia(context, card) }, Modifier.weight(1f))
            if (!card.isVideo) CardButton(tr("View large", "크게 보기"), { open = true }, Modifier.weight(1f))
        }
    }
    if (open && !card.isVideo) {
        MediaViewer(card, bitmap, onDismiss = { open = false })
    }
}

/** "Pollinations Sana · 768×432 · 4.1초 · 탭하면 크게 보기" — the line under the picture (the hint is left out in the viewer). */
private fun caption(card: MediaCard, viewer: Boolean = false): String = buildList {
    card.source?.takeIf { it.isNotBlank() }?.let { add(it) }
    if (card.width > 0 && card.height > 0) add("${card.width}×${card.height}")
    card.seconds?.let { add(tr("%.1fs".format(it), "%.1f초".format(it))) }
    if (!card.isVideo && !viewer) add(tr("Tap to view large", "탭하면 크게 보기"))
}.joinToString(" · ")

/** The full-screen view: the picture large on black, with 갤러리 저장 / 공유 / 닫기 underneath. */
@Composable
private fun MediaViewer(card: MediaCard, bitmap: ImageBitmap?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Color(0xF20B0C10))
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title?.takeIf { it.isNotBlank() } ?: tr("Generated image", "생성한 그림"),
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(caption(card, viewer = true), fontSize = 12.5.sp, color = Color(0xFFB9BEC9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x33FFFFFF))
                        .clickable(role = Role.Button, onClickLabel = tr("Close", "닫기"), onClick = onDismiss)
                        .semantics { contentDescription = tr("Close", "닫기") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(PuIcons.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap,
                        contentDescription = card.title ?: tr("Generated image", "생성한 그림"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)),
                    )
                } else {
                    Icon(PuIcons.Photo, null, tint = Color(0xFF8D93A1), modifier = Modifier.size(40.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ViewerButton(tr("Save to gallery", "갤러리 저장"), primary = true, modifier = Modifier.weight(1f)) { saveToGallery(context, card) }
                ViewerButton(tr("Share", "공유"), primary = false, modifier = Modifier.weight(1f)) { shareMedia(context, card) }
                ViewerButton(tr("Close", "닫기"), primary = false, modifier = Modifier.weight(1f), onClick = onDismiss)
            }
        }
    }
}

/** A 46dp button on the dark viewer. */
@Composable
private fun ViewerButton(text: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary) Color(0xFFFFFFFF) else Color(0x26FFFFFF))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color(0xFF111318) else Color.White,
            maxLines = 1,
        )
    }
}

private fun saveToGallery(context: Context, card: MediaCard) {
    val mime = card.mime.ifBlank { GeneratedMedia.mimeOf(card.file) }
    val saved = GeneratedMedia.saveToGallery(context, card.file, mime)
    val text = if (saved) {
        val folder = if (card.isVideo) "Movies/Daisy" else "Pictures/Daisy"
        tr("Saved to the gallery ($folder)", "갤러리에 저장했어요 ($folder)")
    } else {
        tr("Could not save to the gallery", "갤러리에 저장하지 못했어요")
    }
    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}

private fun shareMedia(context: Context, card: MediaCard) {
    val uri = GeneratedMedia.uri(context, card.file)
    if (uri == null) {
        Toast.makeText(context, tr("The file is gone", "파일이 없어졌어요"), Toast.LENGTH_SHORT).show()
        return
    }
    val mime = card.mime.ifBlank { GeneratedMedia.mimeOf(card.file) }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, card.file)
        // A content URI in the clip as well: the receiving app then certainly has a readable grant.
        clipData = ClipData.newUri(context.contentResolver, card.file, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, tr("Share this picture", "이 그림 보내기"))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(chooser)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, tr("No app can share this", "공유할 앱이 없어요"), Toast.LENGTH_SHORT).show()
    }
}
