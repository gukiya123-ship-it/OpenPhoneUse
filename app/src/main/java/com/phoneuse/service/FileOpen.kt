package com.phoneuse.service

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.phoneuse.update.UpdateInstaller
import java.io.File

/**
 * Opening a local file for another app without a `file://` URI (v0.0.80).
 *
 * Android 7+ throws `FileUriExposedException` when an app hands another app a `file://` URI — and that exception is
 * a `RuntimeException` thrown straight out of `startActivity`, which is how opening a downloaded APK
 * (`zafiro-release.apk`) stopped a task at its own 10th step. Everything local now goes through the app's
 * [FileProvider]:
 *  - an **APK** is copied into `cache/updates` and installed through [UpdateInstaller] (a PackageInstaller session,
 *    or the `updates` provider's content URI) — the system installer's own "설치?" dialog, never a file URI;
 *  - **any other file** is copied into `cache/shared` and opened as a content URI (`<package>.attachments`, with
 *    `cache/shared` declared in `res/xml/attachment_paths.xml`) with read permission for that one file only, in the
 *    data URI, the clip data and the grant flag. When no app claims the type, the share sheet is offered instead.
 *
 * Every launch catches what `startActivity` can throw (`ActivityNotFoundException`, `SecurityException`, and any
 * other `RuntimeException`), so an unopenable file returns false instead of taking the service down with it.
 */
object FileOpen {
    const val SHARED_DIR = "shared"

    fun isApk(file: File): Boolean = file.isFile && file.name.endsWith(".apk", ignoreCase = true)

    /** A file name that cannot climb out of the cache folder. */
    fun safeName(name: String): String =
        name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").take(80).ifEmpty { "file" }

    fun mimeOf(name: String): String =
        when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "apk" -> UpdateInstaller.APK_TYPE
            "json" -> "application/json"
            "txt", "log", "md" -> "text/plain"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "xml" -> "text/xml"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> "application/octet-stream"
        }

    /** The content URI a shared copy of [file] gets; null when it cannot be copied or the provider refuses it. */
    fun share(context: Context, file: File): Pair<android.net.Uri, String>? {
        val app = context.applicationContext
        if (!file.isFile) return null
        val shared = File(app.cacheDir, SHARED_DIR).apply { mkdirs() }
        val target = File(shared, safeName(file.name))
        if (target.canonicalFile != file.canonicalFile) {
            val copied = runCatching {
                file.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
            }.isSuccess
            if (!copied) return null
        }
        val uri = runCatching { FileProvider.getUriForFile(app, "${app.packageName}.attachments", target) }.getOrNull()
            ?: return null
        return uri to mimeOf(file.name)
    }

    /** Opens [file] for the user: an APK through the installer, anything else through its FileProvider content URI. */
    fun open(context: Context, file: File): Boolean {
        val app = context.applicationContext
        if (!file.isFile) return false
        if (isApk(file)) return installApk(app, file)
        val (uri, mime) = share(app, file) ?: return false
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            clipData = ClipData.newUri(app.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            app.startActivity(view)
            true
        } catch (_: ActivityNotFoundException) {
            shareSheet(app, uri, mime, file.name)
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            // A provider or a viewer that throws at launch must not take the accessibility service down with it.
            false
        }
    }

    /** Copies the APK into the updates folder (the provider's only path) and hands it to the system installer. */
    fun installApk(context: Context, file: File): Boolean {
        val app = context.applicationContext
        val dir = UpdateInstaller.folder(app).apply { mkdirs() }
        val target = File(dir, safeName(file.name))
        if (target.canonicalFile != file.canonicalFile) {
            val copied = runCatching {
                file.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
            }.isSuccess
            if (!copied) return false
        }
        return runCatching { UpdateInstaller.openInstaller(app, target) }.getOrDefault(false)
    }

    private fun shareSheet(context: Context, uri: android.net.Uri, mime: String, name: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, name)
            clipData = ClipData.newUri(context.contentResolver, name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(send, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
