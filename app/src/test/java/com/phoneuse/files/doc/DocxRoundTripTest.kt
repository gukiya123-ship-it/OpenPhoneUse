package com.phoneuse.files.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A document written as .docx and read back says the same thing: Korean text, the title and headings, paragraphs,
 * bullet and numbered lists and a table. This is the promise the chat makes ("문서 만들어줘"), so it is checked on
 * the JVM without Word.
 */
class DocxRoundTripTest {
    private val blocks = listOf(
        DocBlock.Heading(0, "2026년 2학기 경영학 과제 보고서"),
        DocBlock.Heading(1, "1. 서론"),
        DocBlock.Paragraph("이 문서는 데이지가 만든 워드 문서입니다. 한글이 그대로 열리고 고쳐져야 합니다."),
        DocBlock.Paragraph("두 번째 문단: 괄호(이렇게)와 특수문자 <, >, &, \", ' 도 그대로 남아야 합니다."),
        DocBlock.Bullets(listOf("첫 번째 항목", "두 번째 항목 — 줄표와 이모지 🐶")),
        DocBlock.Numbers(listOf("자료를 모은다", "표로 정리한다", "검토받는다")),
        DocBlock.Table(
            listOf(
                listOf("항목", "금액", "비고"),
                listOf("식비", "120,000원", "학식 포함"),
                listOf("교통", "35,500원", "지하철"),
            ),
        ),
        DocBlock.Heading(2, "2. 마무리"),
        DocBlock.Paragraph("이상입니다."),
    )

    @Test
    fun koreanDocumentReadsBackAsItWasWritten() {
        val read = DocxReader.read(DocxWriter.bytes(blocks))
        assertNotNull(read)
        assertEquals(blocks, read)
    }

    @Test
    fun theTitleGoesInWhenTheContentHasNone() {
        val read = DocxReader.read(DocxWriter.bytes(listOf(DocBlock.Paragraph("본문만 있어요.")), title = "제목만 따로"))
        assertEquals(listOf(DocBlock.Heading(0, "제목만 따로"), DocBlock.Paragraph("본문만 있어요.")), read)
    }

    @Test
    fun theZipHoldsThePartsWordNeeds() {
        val names = entries(DocxWriter.bytes(blocks))
        for (part in listOf("[Content_Types].xml", "word/document.xml", "word/styles.xml", "word/numbering.xml", "_rels/.rels", "word/_rels/document.xml.rels")) {
            assertTrue(part, part in names)
        }
    }

    @Test
    fun everyPartIsWellFormedXml() {
        val bytes = DocxWriter.bytes(blocks)
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name.endsWith(".xml") || entry.name.endsWith(".rels")) {
                    assertNotNull(entry.name, parse(zip.readBytes()))
                }
                zip.closeEntry()
            }
        }
    }

    @Test
    fun textIsMarkdownLiteAgain() {
        val text = DocxReader.text(DocxWriter.bytes(blocks))
        assertNotNull(text)
        assertTrue(text!!, text.startsWith("# 2026년 2학기 경영학 과제 보고서"))
        assertTrue(text, "## 1. 서론" in text)
        assertTrue(text, "- 첫 번째 항목" in text)
        assertTrue(text, "1. 자료를 모은다" in text)
        assertTrue(text, "| 항목 | 금액 | 비고 |" in text)
    }

    @Test
    fun somethingThatIsNotADocxReadsAsNothing() {
        assertEquals(null, DocxReader.read("그냥 텍스트".toByteArray()))
        assertEquals(null, DocxReader.read(ByteArray(0)))
    }

    private fun entries(bytes: ByteArray): Set<String> {
        val names = HashSet<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names += entry.name
                zip.closeEntry()
            }
        }
        return names
    }

    private fun parse(bytes: ByteArray): Any? = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    } catch (e: Exception) {
        null
    }
}
