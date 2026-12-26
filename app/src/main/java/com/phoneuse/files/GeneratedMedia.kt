package com.phoneuse.files

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Where pictures and videos made by create_image / create_video live (v0.0.96): the app's own folder
 * `files/generated`, so nothing needs a storage permission. A [com.phoneuse.cards.MediaCard] names the file by its
 * name here and draws it from there. Another app gets one through the same FileProvider (`<package>.attachments`,
 * the `files/generated` path of `res/xml/attachment_paths.xml`), and "갤러리 저장" copies it into the phone's
 * gallery (`Pictures/Daisy`, `Movies/Daisy`) through MediaStore.
 */
object GeneratedMedia {
    const val DIR = "generated"
    const val AUTHORITY_SUFFIX = ".attachments"
    const val MAX_NAME = 90

    /** The gallery album the generated pictures and videos are saved into. */
    const val ALBUM = "Daisy"

    fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** [raw] as a single file name inside [DIR]: a path, a stray folder or ".." never escapes it. */
    fun nameOf(raw: String): String? {
        val base = File(raw.trim().replace('\\', '/')).name.trim()
        if (base.isEmpty() || base == "." || base == "..") return null
        val cleaned = base.replace(Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]"), "_")
        return cleaned.take(MAX_NAME).trim().ifEmpty { null }
    }

    /** The file of [name] directly in [DIR]; null when the name is not one or would leave the folder. */
    fun file(context: Context, name: String): File? {
        val safe = nameOf(name) ?: return null
        return try {
            val root = dir(context).canonicalFile
            File(root, safe).canonicalFile.takeIf { it.parentFile == root }
        } catch (e: java.io.IOException) {
            null
        }
    }

    /** A content URI another app can read; null when the file is gone. */
    fun uri(context: Context, name: String): Uri? {
        val file = file(context, name)?.takeIf { it.isFile } ?: return null
        return try {
            FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        } catch (e: Exception) {
            null
        }
    }

    /** The file extension for a type: jpg / png / webp / mp4 / webm. */
    fun extFor(mime: String, kind: String): String = when {
        mime.contains("jpeg", ignoreCase = true) || mime.contains("jpg", ignoreCase = true) -> "jpg"
        mime.contains("png", ignoreCase = true) -> "png"
        mime.contains("webp", ignoreCase = true) -> "webp"
        mime.contains("webm", ignoreCase = true) -> "webm"
        mime.contains("mp4", ignoreCase = true) -> "mp4"
        kind == "video" -> "mp4"
        else -> "jpg"
    }

    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }

    /** Writes [bytes] as `daisy-image-20261226-131502.jpg` (a second picture in the same second gets `-2`) and answers the name. */
    fun save(context: Context, bytes: ByteArray, mime: String, kind: String, at: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(at))
        val ext = extFor(mime, kind)
        val base = "daisy-$kind-$stamp"
        var name = "$base.$ext"
        var n = 2
        while (File(dir(context), name).exists()) {
            name = "$base-${n}.${ext}"
            n++
        }
        val out = File(dir(context), name)
        out.writeBytes(bytes)
        return name
    }

    /** Width to height read from the picture's header; null when it cannot be decoded. */
    fun dimensions(context: Context, name: String): Pair<Int, Int>? {
        val f = file(context, name)?.takeIf { it.isFile } ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    /**
     * Copies the file into the phone's gallery: Pictures/Daisy for a picture, Movies/Daisy for a video. On
     * Android 10+ (this app's minimum is 30) this needs no permission. Returns true when it was saved.
     */
    fun saveToGallery(context: Context, name: String, mime: String): Boolean {
        val f = file(context, name)?.takeIf { it.isFile } ?: return false
        return try {
            val video = mime.startsWith("video/")
            val resolver = context.contentResolver
            val collection = if (video) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime.ifBlank { mimeOf(name) })
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$ALBUM")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: return false
            val copied = try {
                resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null
            } catch (e: Exception) {
                false
            }
            if (!copied) {
                runCatching { resolver.delete(uri, null, null) }
                return false
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            false
        }
    }
}
