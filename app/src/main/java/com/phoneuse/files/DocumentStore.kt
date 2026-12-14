package com.phoneuse.files

import android.content.Context
import android.util.Log
import com.phoneuse.files.doc.DocBlocks
import com.phoneuse.files.doc.DocxReader
import com.phoneuse.files.doc.DocxWriter
import com.phoneuse.files.doc.PdfText
import com.phoneuse.i18n.tr
import java.io.File

/**
 * The user's documents: the ones this app writes for them (a .docx, a .pdf or plain text the chat then offers to
 * open or share) and reading one back. They live in the app's own storage ([DocumentFiles]), so making one needs no
 * permission and it is not lost when a cache is cleared.
 */
class DocumentStore(context: Context) {
    private val context = context.applicationContext

    private val dir: File get() = DocumentFiles.dir(context)

    sealed interface Created {
        data class Ok(val name: String, val size: Long, val format: DocFormat) : Created
        data class Failed(val message: String) : Created
    }

    sealed interface Read {
        data class Text(val name: String, val text: String, val truncated: Boolean) : Read
        data class Failed(val message: String) : Read
    }

    /**
     * Writes [content] as [format]. [name] is used as the file name (its extension replaced), or [title] when there
     * is no name, or a generic one. An existing name is kept rather than overwritten unless [overwrite].
     */
    fun create(format: DocFormat, name: String?, title: String?, content: String, overwrite: Boolean): Created {
        if (content.isBlank()) return Created.Failed(EMPTY)
        val base = DocumentFiles.nameOf(name?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() } ?: DEFAULT_NAME)
            ?: return Created.Failed(BAD_NAME)
        val fileName = fileNameFor(base, format, overwrite)
        val file = File(dir, fileName)
        val blocks = DocBlocks.parse(content)
        return try {
            when (format) {
                DocFormat.DOCX -> file.writeBytes(DocxWriter.bytes(blocks, title?.trim()?.takeIf { it.isNotEmpty() }))
                DocFormat.PDF -> PdfDocumentWriter.write(file, blocks, title?.trim()?.takeIf { it.isNotEmpty() })
                DocFormat.TXT, DocFormat.MD, DocFormat.CSV -> file.writeText(content.trimEnd() + "\n", Charsets.UTF_8)
            }
            if (!file.isFile || file.length() <= 0L) {
                file.delete()
                Created.Failed(tr("The document came out empty", "문서가 비어 나왔어요"))
            } else {
                Created.Ok(file.name, file.length(), format)
            }
        } catch (e: Exception) {
            Log.w(TAG, "create document failed", e)
            runCatching { file.delete() }
            Created.Failed(tr("Couldn't write the document", "문서를 만들지 못했어요"))
        }
    }

    /** The text of a document this app made (or one copied into its folder), at most [MAX_READ_CHARS] characters. */
    fun read(pathOrName: String): Read {
        val name = DocumentFiles.nameOf(pathOrName) ?: return Read.Failed(NOT_FOUND)
        val file = DocumentFiles.file(context, name)?.takeIf { it.isFile } ?: return Read.Failed(NOT_FOUND)
        val format = DocFormat.of(file.name) ?: DocFormat.TXT
        return try {
            when (format) {
                DocFormat.DOCX -> {
                    val blocks = DocxReader.read(readUpTo(file, MAX_READ_BYTES)) ?: return Read.Failed(UNREADABLE)
                    val text = DocBlocks.markdown(blocks)
                    Read.Text(file.name, text.take(MAX_READ_CHARS), text.length > MAX_READ_CHARS)
                }
                DocFormat.PDF -> {
                    val text = PdfText.extract(readUpTo(file, MAX_READ_BYTES), MAX_READ_CHARS)
                        ?: return Read.Failed(NO_TEXT)
                    Read.Text(file.name, text, text.length >= MAX_READ_CHARS)
                }
                else -> {
                    val text = TextDecoding.decode(readUpTo(file, MAX_READ_BYTES)) ?: return Read.Failed(UNREADABLE)
                    Read.Text(file.name, text.take(MAX_READ_CHARS), text.length > MAX_READ_CHARS)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "read document failed", e)
            Read.Failed(tr("Couldn't read the document", "문서를 읽지 못했어요"))
        }
    }

    /** The documents in the folder, newest first, one line each; "(none)" when there are none. */
    fun list(): String {
        val files = (dir.listFiles() ?: emptyArray())
            .filter { it.isFile && !it.name.startsWith(".") }
            .sortedByDescending { it.lastModified() }
        if (files.isEmpty()) return "(none)"
        return files.take(MAX_LISTED).joinToString("\n") { file ->
            "${file.name} · ${DocumentFiles.sizeText(file.length())}"
        }
    }

    /** [base] with [format]'s extension, and " (2)" when that name is taken and [overwrite] is false. */
    private fun fileNameFor(base: String, format: DocFormat, overwrite: Boolean): String {
        val stem = base.substringBeforeLast('.', base).ifEmpty { DEFAULT_NAME }
        val wanted = "$stem.${format.ext}"
        var candidate = wanted
        runCatching { dir.mkdirs() }
        if (overwrite) return candidate
        var n = 2
        while (File(dir, candidate).exists() && n < 1000) {
            candidate = "$stem ($n).${format.ext}"
            n++
        }
        return candidate
    }

    private fun readUpTo(file: File, limit: Int): ByteArray {
        file.inputStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var read = 0
            while (read < limit) {
                val n = input.read(buffer, 0, minOf(buffer.size, limit - read))
                if (n < 0) break
                out.write(buffer, 0, n)
                read += n
            }
            return out.toByteArray()
        }
    }

    companion object {
        private const val TAG = "DocumentStore"
        const val DEFAULT_NAME = "문서"
        const val MAX_READ_CHARS = 20_000
        const val MAX_READ_BYTES = 12 * 1024 * 1024
        private const val MAX_LISTED = 40

        val EMPTY get() = tr("There is nothing to put in the document", "문서에 넣을 내용이 없어요")
        val BAD_NAME get() = tr("That file name cannot be used", "쓸 수 없는 파일 이름이에요")
        val NOT_FOUND get() = tr("No such document in Daisy's folder", "데이지 폴더에 그 문서가 없어요")
        val UNREADABLE get() = tr("The text in this document can't be read", "이 문서의 글자를 읽을 수 없어요")
        val NO_TEXT get() = tr(
            "This PDF has no text (a scan or an image): its pages cannot be read as words",
            "이 PDF에는 글자가 없어요(스캔본). 페이지를 글로 읽을 수 없어요",
        )
    }
}

