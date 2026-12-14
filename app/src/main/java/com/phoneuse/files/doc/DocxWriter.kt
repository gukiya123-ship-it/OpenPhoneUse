package com.phoneuse.files.doc

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a .docx (Word OOXML) with nothing but `java.util.zip`: no Apache POI, so the APK stays small and R8 has no
 * reflection to keep. Title, headings, paragraphs, bullet and numbered lists and tables carry real Word styles, so
 * Word, 한컴오피스, Google Docs and WPS open it as a normal document and it stays editable.
 */
object DocxWriter {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    /** A4 text width in twips (11906 minus two 1134 margins), the basis of a table's columns. */
    private const val TEXT_WIDTH = 96_38

    const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

    fun bytes(blocks: List<DocBlock>, title: String? = null, created: Instant = Instant.now()): ByteArray {
        val body = ArrayList<DocBlock>(blocks.size + 1)
        val heading = title?.trim().orEmpty()
        if (heading.isNotEmpty() && (blocks.firstOrNull() as? DocBlock.Heading)?.level != 0) {
            body += DocBlock.Heading(0, heading)
        }
        body += blocks
        val stamp = created.toString()
        val entries = listOf(
            "[Content_Types].xml" to CONTENT_TYPES,
            "_rels/.rels" to ROOT_RELS,
            "docProps/core.xml" to core(heading, stamp),
            "docProps/app.xml" to APP,
            "word/document.xml" to document(body),
            "word/_rels/document.xml.rels" to DOCUMENT_RELS,
            "word/styles.xml" to STYLES,
            "word/numbering.xml" to NUMBERING,
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun document(blocks: List<DocBlock>): String = buildString {
        append(XML_DECL)
        append("<w:document xmlns:w=\"").append(W).append("\" xmlns:r=\"").append(R).append("\"><w:body>")
        for (block in blocks) {
            when (block) {
                is DocBlock.Heading -> append(paragraph(style = styleOf(block.level), text = block.text))
                is DocBlock.Paragraph -> append(paragraph(style = null, text = block.text))
                is DocBlock.Bullets -> block.items.forEach { append(paragraph(style = "ListParagraph", text = it, numId = BULLET_NUM)) }
                is DocBlock.Numbers -> block.items.forEach { append(paragraph(style = "ListParagraph", text = it, numId = NUMBER_NUM)) }
                is DocBlock.Table -> {
                    append(table(block.rows))
                    // Word wants a paragraph after a table that ends the section.
                    append("<w:p/>")
                }
            }
        }
        append("<w:p/><w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
        append("<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/>")
        append("</w:sectPr></w:body></w:document>")
    }

    /** Title (level 0) or Heading1..3. */
    private fun styleOf(level: Int): String = when (level) {
        0 -> "Title"
        1 -> "Heading1"
        2 -> "Heading2"
        else -> "Heading3"
    }

    private fun paragraph(style: String?, text: String, numId: Int? = null): String = buildString {
        append("<w:p><w:pPr>")
        if (style != null) append("<w:pStyle w:val=\"").append(style).append("\"/>")
        if (numId != null) append("<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"").append(numId).append("\"/></w:numPr>")
        append("</w:pPr>")
        if (text.isEmpty()) {
            // An empty paragraph: pPr alone is a valid paragraph.
        } else {
            append("<w:r>")
            text.split('\n').forEachIndexed { i, line ->
                if (i > 0) append("<w:br/>")
                append("<w:t xml:space=\"preserve\">").append(esc(line)).append("</w:t>")
            }
            append("</w:r>")
        }
        append("</w:p>")
    }

    private fun table(rows: List<List<String>>): String {
        val cols = (rows.maxOfOrNull { it.size } ?: 1).coerceIn(1, DocBlocks.MAX_TABLE_COLS)
        val width = TEXT_WIDTH / cols
        return buildString {
            append("<w:tbl><w:tblPr><w:tblStyle w:val=\"TableGrid\"/>")
            append("<w:tblW w:w=\"0\" w:type=\"auto\"/>")
            append("<w:tblLook w:val=\"04A0\" w:firstRow=\"1\" w:lastRow=\"0\" w:firstColumn=\"1\" w:lastColumn=\"0\" w:noHBand=\"0\" w:noVBand=\"1\"/>")
            append("</w:tblPr><w:tblGrid>")
            repeat(cols) { append("<w:gridCol w:w=\"").append(width).append("\"/>") }
            append("</w:tblGrid>")
            for (row in rows) {
                append("<w:tr>")
                for (c in 0 until cols) {
                    val cell = row.getOrNull(c).orEmpty()
                    append("<w:tc><w:tcPr><w:tcW w:w=\"").append(width).append("\" w:type=\"dxa\"/></w:tcPr>")
                    append(paragraph(style = null, text = cell))
                    append("</w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl>")
        }
    }

    private fun core(title: String, stamp: String): String = buildString {
        append(XML_DECL)
        append("<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\"")
        append(" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\"")
        append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">")
        if (title.isNotEmpty()) append("<dc:title>").append(esc(title)).append("</dc:title>")
        append("<dc:creator>Daisy</dc:creator><cp:lastModifiedBy>Daisy</cp:lastModifiedBy>")
        append("<dcterms:created xsi:type=\"dcterms:W3CDTF\">").append(stamp).append("</dcterms:created>")
        append("<dcterms:modified xsi:type=\"dcterms:W3CDTF\">").append(stamp).append("</dcterms:modified>")
        append("</cp:coreProperties>")
    }

    /** XML text with the five predefined entities escaped; control characters are dropped (they are not valid XML). */
    fun esc(text: String): String = buildString(text.length + 8) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\t' -> append('\t')
                '\n' -> append(' ')
                else -> if (ch >= ' ' || ch == '\t') append(ch)
            }
        }
    }

    private const val BULLET_NUM = 1
    private const val NUMBER_NUM = 2

    private val CONTENT_TYPES = XML_DECL +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
        "<Override PartName=\"/word/numbering.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>" +
        "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
        "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>" +
        "</Types>"

    private val ROOT_RELS = XML_DECL +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
        "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>" +
        "</Relationships>"

    private val DOCUMENT_RELS = XML_DECL +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" Target=\"numbering.xml\"/>" +
        "</Relationships>"

    private val APP = XML_DECL +
        "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">" +
        "<Application>Daisy</Application></Properties>"

    /** Malgun Gothic for Hangul and Latin alike: the font every Korean Windows has, so text does not fall back. */
    private val STYLES = XML_DECL +
        "<w:styles xmlns:w=\"$W\">" +
        "<w:docDefaults><w:rPrDefault><w:rPr>" +
        "<w:rFonts w:ascii=\"Malgun Gothic\" w:eastAsia=\"Malgun Gothic\" w:hAnsi=\"Malgun Gothic\" w:cs=\"Malgun Gothic\"/>" +
        "<w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/><w:lang w:val=\"en-US\" w:eastAsia=\"ko-KR\"/>" +
        "</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:spacing w:before=\"240\" w:after=\"240\"/><w:jc w:val=\"center\"/></w:pPr>" +
        "<w:rPr><w:b/><w:sz w:val=\"40\"/><w:szCs w:val=\"40\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr>" +
        "<w:rPr><w:b/><w:sz w:val=\"32\"/><w:szCs w:val=\"32\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:keepNext/><w:spacing w:before=\"200\" w:after=\"100\"/><w:outlineLvl w:val=\"1\"/></w:pPr>" +
        "<w:rPr><w:b/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Heading3\"><w:name w:val=\"heading 3\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:keepNext/><w:spacing w:before=\"160\" w:after=\"80\"/><w:outlineLvl w:val=\"2\"/></w:pPr>" +
        "<w:rPr><w:b/><w:sz w:val=\"24\"/><w:szCs w:val=\"24\"/></w:rPr></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"ListParagraph\"><w:name w:val=\"List Paragraph\"/><w:basedOn w:val=\"Normal\"/><w:qFormat/>" +
        "<w:pPr><w:spacing w:after=\"60\"/><w:ind w:left=\"720\"/><w:contextualSpacing/></w:pPr></w:style>" +
        "<w:style w:type=\"table\" w:styleId=\"TableGrid\"><w:name w:val=\"Table Grid\"/><w:qFormat/>" +
        "<w:tblPr><w:tblBorders>" +
        "<w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "<w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "<w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"7F7F7F\"/>" +
        "</w:tblBorders><w:tblCellMar><w:top w:w=\"60\" w:type=\"dxa\"/><w:left w:w=\"100\" w:type=\"dxa\"/>" +
        "<w:bottom w:w=\"60\" w:type=\"dxa\"/><w:right w:w=\"100\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>" +
        "</w:styles>"

    private val NUMBERING = XML_DECL +
        "<w:numbering xmlns:w=\"$W\">" +
        "<w:abstractNum w:abstractNumId=\"0\"><w:multiLevelType w:val=\"hybridMultilevel\"/>" +
        "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/><w:lvlText w:val=\"•\"/><w:lvlJc w:val=\"left\"/>" +
        "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr>" +
        "<w:rPr><w:rFonts w:ascii=\"Malgun Gothic\" w:hAnsi=\"Malgun Gothic\" w:eastAsia=\"Malgun Gothic\"/></w:rPr></w:lvl>" +
        "</w:abstractNum>" +
        "<w:abstractNum w:abstractNumId=\"1\"><w:multiLevelType w:val=\"hybridMultilevel\"/>" +
        "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/><w:lvlJc w:val=\"left\"/>" +
        "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:lvl>" +
        "</w:abstractNum>" +
        "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>" +
        "<w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num>" +
        "</w:numbering>"
}
