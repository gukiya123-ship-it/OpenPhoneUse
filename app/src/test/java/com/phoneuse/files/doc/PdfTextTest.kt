package com.phoneuse.files.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/** A PDF whose pages are text reads as that text; one whose pages are pictures reads as nothing, not as noise. */
class PdfTextTest {
    @Test
    fun plainContentStreamsGiveTheirText() {
        val pdf = pdf(content = "BT /F1 12 Tf 72 712 Td (Hello document) Tj ET", compress = false)
        val text = PdfText.extract(pdf)
        assertEquals("Hello document", text)
    }

    @Test
    fun compressedContentStreamsAreInflated() {
        val pdf = pdf(content = "BT /F1 12 Tf 72 712 Td (압축된 PDF 문서) Tj ET", compress = true)
        val text = PdfText.extract(pdf)
        assertEquals("압축된 PDF 문서", text)
    }

    @Test
    fun severalLinesKeepTheirBreaks() {
        val content = "BT /F1 12 Tf 72 712 Td (첫 줄) Tj T* (둘째 줄) Tj T* (셋째 줄) Tj ET"
        val text = PdfText.extract(pdf(content = content, compress = false))
        assertEquals("첫 줄\n둘째 줄\n셋째 줄", text)
    }

    @Test
    fun aPdfWithoutTextGivesNothing() {
        val pdf = pdf(content = "0 0 m 100 100 l S", compress = false)
        assertNull(PdfText.extract(pdf))
        assertNull(PdfText.extract(ByteArray(64)))
    }

    @Test
    fun textIsCapped() {
        val content = "BT /F1 12 Tf 72 712 Td (" + "가".repeat(500) + ") Tj ET"
        val text = PdfText.extract(pdf(content = content, compress = false), maxChars = 100)
        assertTrue(text != null && text.length == 100)
    }

    /** A one-page PDF whose content stream is [content], Flate-compressed or raw as a real PDF would have it. */
    private fun pdf(content: String, compress: Boolean): ByteArray {
        val body = content.toByteArray(Charsets.UTF_8)
        val stream = if (compress) deflate(body) else body
        val head = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n" +
            "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj\n" +
            "4 0 obj << /Length ${stream.size}${if (compress) " /Filter /FlateDecode" else ""} >>\nstream\n"
        val tail = "\nendstream\nendobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        val out = ByteArrayOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(stream)
        out.write(tail.toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buffer)
            out.write(buffer, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }
}
