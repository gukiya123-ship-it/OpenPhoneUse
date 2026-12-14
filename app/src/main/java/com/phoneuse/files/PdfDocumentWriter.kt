package com.phoneuse.files

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.phoneuse.files.doc.DocBlock
import com.phoneuse.files.doc.TextWrap
import java.io.File
import java.io.FileOutputStream

/**
 * Writes a .pdf with Android's own [PdfDocument] — no library, and the system font, so Hangul draws and wraps
 * properly. A4 pages, title, headings, paragraphs, lists and tables; a page break comes by itself when a page fills.
 */
object PdfDocumentWriter {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 46f
    private const val CELL_PAD = 5f

    private const val BODY_SIZE = 10.5f
    private const val CELL_SIZE = 9.5f

    fun write(file: File, blocks: List<DocBlock>, title: String? = null) {
        val document = PdfDocument()
        val layout = Layout(document)
        try {
            val name = title?.trim().orEmpty()
            if (name.isNotEmpty() && (blocks.firstOrNull() as? DocBlock.Heading)?.level != 0) layout.heading(0, name)
            for (block in blocks) {
                when (block) {
                    is DocBlock.Heading -> layout.heading(block.level, block.text)
                    is DocBlock.Paragraph -> layout.text(BODY_SIZE, block.text)
                    is DocBlock.Bullets -> block.items.forEachIndexed { i, item -> layout.listLine(i + 1, item, bullet = true) }
                    is DocBlock.Numbers -> block.items.forEachIndexed { i, item -> layout.listLine(i + 1, item, bullet = false) }
                    is DocBlock.Table -> layout.table(block.rows)
                }
            }
            layout.finish()
            FileOutputStream(file).use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }

    private class Layout(private val document: PdfDocument) {
        private var page: PdfDocument.Page? = null
        private var canvas: android.graphics.Canvas? = null
        private var y = MARGIN
        private var pageNumber = 0
        private val contentWidth = PAGE_WIDTH - MARGIN * 2

        private fun paint(size: Float, bold: Boolean = false): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = size
            typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
        }

        private fun newPage() {
            page?.let { document.finishPage(it) }
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            canvas = page?.canvas
            y = MARGIN
        }

        /** Room for [height] more points on this page, a new page when there is none. */
        private fun ensure(height: Float) {
            if (page == null) newPage()
            if (y + height > PAGE_HEIGHT - MARGIN) newPage()
        }

        fun finish() {
            page?.let { document.finishPage(it) }
            page = null
            canvas = null
        }

        fun heading(level: Int, text: String) {
            val size = when (level) {
                0 -> 20f
                1 -> 15f
                2 -> 13f
                else -> 12f
            }
            paragraph(paint(size, bold = true), text, before = if (level == 0) 18f else 12f, after = 6f)
        }

        fun text(size: Float, text: String) = paragraph(paint(size), text, before = 0f, after = 4f)

        private fun paragraph(font: Paint, text: String, before: Float, after: Float) {
            val lineHeight = font.textSize * 1.6f
            val lines = TextWrap.lines(text, contentWidth) { s -> font.measureText(s) }
            if (lines.isEmpty()) return
            y += before
            if (y + lineHeight > PAGE_HEIGHT - MARGIN) {
                newPage()
                y = MARGIN + before
            }
            for (line in lines) {
                ensure(lineHeight)
                val c = canvas ?: return
                c.drawText(line, MARGIN, y + font.textSize, font)
                y += lineHeight
            }
            y += after
        }

        fun listLine(number: Int, text: String, bullet: Boolean) {
            val font = paint(BODY_SIZE)
            val indent = 16f
            val marker = if (bullet) "•" else "$number."
            val lineHeight = font.textSize * 1.6f
            val lines = TextWrap.lines(text, contentWidth - indent) { s -> font.measureText(s) }
            if (lines.isEmpty()) return
            ensure(lineHeight)
            lines.forEachIndexed { i, line ->
                ensure(lineHeight)
                val c = canvas ?: return
                if (i == 0) c.drawText(marker, MARGIN, y + font.textSize, font)
                c.drawText(line, MARGIN + indent, y + font.textSize, font)
                y += lineHeight
            }
            y += 2f
        }

        fun table(rows: List<List<String>>) {
            if (rows.isEmpty()) return
            val cols = rows.maxOf { it.size }.coerceIn(1, 8)
            val colWidth = contentWidth / cols
            val font = paint(CELL_SIZE)
            val lineHeight = font.textSize * 1.45f
            val border = Paint().apply {
                color = Color.rgb(150, 150, 150)
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
            }
            y += 8f
            for (row in rows) {
                val wrapped = (0 until cols).map { i ->
                    TextWrap.lines(row.getOrNull(i).orEmpty(), colWidth - CELL_PAD * 2) { s -> font.measureText(s) }
                }
                val rowHeight = (wrapped.maxOf { it.size }.coerceAtLeast(1)) * lineHeight + CELL_PAD * 2
                ensure(rowHeight)
                val c = canvas ?: return
                for (i in 0 until cols) {
                    val left = MARGIN + colWidth * i
                    c.drawRect(left, y, left + colWidth, y + rowHeight, border)
                    wrapped[i].forEachIndexed { line, text ->
                        c.drawText(text, left + CELL_PAD, y + CELL_PAD + lineHeight * line + font.textSize, font)
                    }
                }
                y += rowHeight
            }
            y += 10f
        }
    }
}
