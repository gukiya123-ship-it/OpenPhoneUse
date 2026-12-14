package com.phoneuse.files

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** The document formats this app writes, with the extension and type Android needs to hand them to another app. */
enum class DocFormat(val ext: String, val mime: String) {
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PDF("pdf", "application/pdf"),
    TXT("txt", "text/plain"),
    MD("md", "text/markdown"),
    CSV("csv", "text/csv"),
    ;

    /** What the model's `format` may be: "docx|pdf|txt|md|csv". */
    val label: String get() = ext

    companion object {
        val ALL: String = entries.joinToString("|") { it.ext }

        /** The format of a file name ("보고서.docx"), or null for anything else. */
        fun of(name: String): DocFormat? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { it.ext == ext }
        }

        /** The model's `format` argument: "docx", ".DOCX", "word" (its usual slip) or "excel"/"sheet" for csv. */
        fun parse(raw: String?): DocFormat? {
            val value = raw?.trim()?.lowercase()?.removePrefix(".") ?: return null
            return when (value) {
                "word", "doc", "document" -> DOCX
                "excel", "sheet", "spreadsheet", "xls" -> CSV
                "markdown", "text", "plain" -> if (value == "markdown") MD else TXT
                else -> entries.firstOrNull { it.ext == value }
            }
        }
    }
}

/**
 * Where the documents this app writes live — its own storage (`files/documents`), so nothing needs the all-files
 * permission — and how another app gets one: a FileProvider content URI (`<package>.attachments`, the
 * `files/documents` path of `res/xml/attachment_paths.xml`) with read permission for that one file.
 */
object DocumentFiles {
    const val DIR = "documents"
    const val AUTHORITY_SUFFIX = ".attachments"
    const val MAX_NAME = 90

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

    fun mimeOf(name: String): String = DocFormat.of(name)?.mime ?: "application/octet-stream"

    /** "24.6 KB", "1.2 MB": a file's size for a card, where a person reads it. */
    fun sizeText(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
