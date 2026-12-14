package com.phoneuse.files.doc

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads a .docx back into [DocBlock]s: the title and headings by their Word style, bullet and numbered lists by
 * their numbering, tables cell by cell. A document written by [DocxWriter] reads back the way it was written; one
 * from Word, 한컴오피스 or Google Docs reads as its text, its heading structure and its lists.
 */
object DocxReader {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    /** Unzipped parts this large are not a document's text; a zip bomb is refused rather than read. */
    private const val MAX_PART_BYTES = 24 * 1024 * 1024

    /** The document's blocks, or null when [bytes] is not a .docx (or its main part cannot be parsed). */
    fun read(bytes: ByteArray): List<DocBlock>? {
        val parts = unzip(bytes) ?: return null
        val document = parts["word/document.xml"] ?: return null
        val numbering = parts["word/numbering.xml"]?.let { numberedIds(it) } ?: emptyMap()
        return blocks(document, numbering)
    }

    /** The document as Markdown-lite text; null when [bytes] is not a .docx. */
    fun text(bytes: ByteArray): String? = read(bytes)?.let { DocBlocks.markdown(it) }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray>? {
        val parts = HashMap<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (name == "word/document.xml" || name == "word/numbering.xml") {
                        parts[name] = zip.readBytes().let { it.take(MAX_PART_BYTES).toByteArray() }
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: Exception) {
            return null
        }
        return parts
    }

    /**
     * Which numId draws numbers (true) and which draws bullets (false), from `word:numbering.xml`: a document of
     * another program numbers its lists its own way, so this is read rather than assumed.
     */
    private fun numberedIds(xml: ByteArray): Map<String, Boolean> {
        val root = parse(xml) ?: return emptyMap()
        val formats = HashMap<String, Boolean>()
        val abstractIds = HashMap<String, String>()
        val abstracts = root.getElementsByTagNameNS(W, "abstractNum")
        for (i in 0 until abstracts.length) {
            val abstract = abstracts.item(i) as? Element ?: continue
            val id = valOf(abstract, "abstractNumId") ?: continue
            val lvl = children(abstract).firstOrNull { it.localName == "lvl" } ?: continue
            val format = children(lvl).firstOrNull { it.localName == "numFmt" }?.let { valOf(it, "val") }
            abstractIds[id] = format.orEmpty()
        }
        val nums = root.getElementsByTagNameNS(W, "num")
        for (i in 0 until nums.length) {
            val num = nums.item(i) as? Element ?: continue
            val id = valOf(num, "numId") ?: continue
            val abstractId = children(num).firstOrNull { it.localName == "abstractNumId" }?.let { valOf(it, "val") }
            formats[id] = abstractIds[abstractId.orEmpty()]?.contains("decimal") == true
        }
        return formats
    }

    private fun blocks(xml: ByteArray, numbering: Map<String, Boolean>): List<DocBlock>? {
        val root = parse(xml) ?: return null
        val body = root.getElementsByTagNameNS(W, "body").item(0) as? Element ?: return null
        val out = ArrayList<DocBlock>()
        // A run of list paragraphs becomes one Bullets/Numbers block, as it was written.
        val listItems = ArrayList<String>()
        var listNumbered = false

        fun flushList() {
            if (listItems.isEmpty()) return
            out += if (listNumbered) DocBlock.Numbers(listItems.toList()) else DocBlock.Bullets(listItems.toList())
            listItems.clear()
        }

        for (child in children(body)) {
            when (child.localName) {
                "p" -> {
                    val text = textOf(child)
                    val properties = children(child).firstOrNull { it.localName == "pPr" }
                    val style = properties?.let { pPr -> children(pPr).firstOrNull { it.localName == "pStyle" }?.let { valOf(it, "val") } }
                    val numId = properties?.let { pPr ->
                        children(pPr).firstOrNull { it.localName == "numPr" }
                            ?.let { numPr -> children(numPr).firstOrNull { it.localName == "numId" } }
                            ?.let { valOf(it, "val") }
                    }
                    val level = headingLevel(style)
                    when {
                        numId != null && text.isNotBlank() -> {
                            val numbered = numbering[numId] ?: false
                            if (listItems.isNotEmpty() && numbered != listNumbered) flushList()
                            listNumbered = numbered
                            listItems += text.trim()
                        }
                        level != null && text.isNotBlank() -> {
                            flushList()
                            out += DocBlock.Heading(level, text.trim())
                        }
                        text.isBlank() -> {
                            flushList()
                        }
                        else -> {
                            flushList()
                            out += DocBlock.Paragraph(text.trim())
                        }
                    }
                }
                "tbl" -> {
                    flushList()
                    val rows = children(child).filter { it.localName == "tr" }.map { row ->
                        children(row).filter { it.localName == "tc" }.map { cell ->
                            children(cell).filter { it.localName == "p" }.joinToString(" ") { textOf(it).trim() }.trim()
                        }
                    }.filter { it.isNotEmpty() }
                    if (rows.isNotEmpty()) out += DocBlock.Table(rows)
                }
                else -> Unit
            }
            if (out.size >= DocBlocks.MAX_BLOCKS) break
        }
        flushList()
        return out
    }

    /** Title is 0, Heading1..3 are 1..3; a numeric style id ("1".."9") is Word's own heading scheme. */
    private fun headingLevel(style: String?): Int? {
        if (style == null) return null
        val name = style.trim()
        if (name.equals("Title", ignoreCase = true)) return 0
        val heading = Regex("""(?i)^heading\s*([1-9])$""").find(name)
        if (heading != null) return heading.groupValues[1].toInt().coerceIn(1, 3)
        if (name.length == 1 && name[0] in '1'..'9') return (name[0] - '0').coerceIn(1, 3)
        return null
    }

    /** The text of a paragraph or cell: w:t runs in order, a tab as a tab and a break as a newline. */
    private fun textOf(element: Element): String {
        val text = StringBuilder()
        val nodes = element.getElementsByTagNameNS(W, "*")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            when (node.localName) {
                "t" -> text.append(node.textContent.orEmpty())
                "tab" -> text.append('\t')
                "br", "cr" -> text.append('\n')
                else -> Unit
            }
        }
        return text.toString()
    }

    private fun children(element: Element): List<Element> {
        val out = ArrayList<Element>()
        val nodes = element.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) (node as? Element)?.let { out += it }
        }
        return out
    }

    /** w:val, with or without the namespace prefix the writer used. */
    private fun valOf(element: Element, attribute: String): String? {
        val namespaced = element.getAttributeNS(W, attribute)
        val value = namespaced.ifEmpty { element.getAttribute("w:$attribute") }
        return value.takeIf { it.isNotEmpty() }
    }

    private fun parse(xml: ByteArray): Element? = try {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.newDocumentBuilder().parse(ByteArrayInputStream(xml)).documentElement
    } catch (e: Exception) {
        null
    }
}
