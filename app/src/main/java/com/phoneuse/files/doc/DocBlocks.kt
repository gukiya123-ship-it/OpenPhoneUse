package com.phoneuse.files.doc

/**
 * One part of a document: what a writer lays out (a .docx or a .pdf) and what a reader gives back. Text is plain:
 * inline marks (**bold**, `code`) are dropped when the content is parsed.
 */
sealed interface DocBlock {
    /** The document's title ([level] 0) or a section heading (1 to 3). */
    data class Heading(val level: Int, val text: String) : DocBlock

    data class Paragraph(val text: String) : DocBlock

    data class Bullets(val items: List<String>) : DocBlock

    /** A numbered list; the numbers are made by the document, not written into the text. */
    data class Numbers(val items: List<String>) : DocBlock

    /** A table; [rows] hold the cells as they were written, the first row being the header. */
    data class Table(val rows: List<List<String>>) : DocBlock
}

/**
 * Turns the content the model writes into blocks, and back into text. The content is Markdown-lite, because that is
 * what a model writes without being told a format: "# 제목", "## 소제목", "- 항목", "1. 항목", "| 표 |", and every
 * other line is one paragraph (a blank line ends the block before it).
 */
object DocBlocks {
    const val MAX_BLOCKS = 600
    const val MAX_TABLE_COLS = 12

    /** Content longer than this is cut before it is parsed: a document, not a data dump. */
    const val MAX_CONTENT_CHARS = 200_000

    private val HEADING = Regex("""^(#{1,6})\s+(.+)$""")
    private val BULLET = Regex("""^[-*•·]\s+(.+)$""")
    private val NUMBERED = Regex("""^\d{1,2}[.)]\s+(.+)$""")
    private val BOLD = Regex("""\*\*(.+?)\*\*""")
    private val RULE = Regex(""":?-{3,}:?""")

    fun parse(content: String): List<DocBlock> {
        val text = content.take(MAX_CONTENT_CHARS).replace("\r\n", "\n").replace('\r', '\n')
        val blocks = ArrayList<DocBlock>()
        val bullets = ArrayList<String>()
        val numbers = ArrayList<String>()
        val table = ArrayList<List<String>>()

        fun flushLists() {
            if (bullets.isNotEmpty()) {
                blocks += DocBlock.Bullets(bullets.toList())
                bullets.clear()
            }
            if (numbers.isNotEmpty()) {
                blocks += DocBlock.Numbers(numbers.toList())
                numbers.clear()
            }
        }

        fun flushTable() {
            if (table.isNotEmpty()) {
                blocks += DocBlock.Table(table.toList())
                table.clear()
            }
        }

        fun flushAll() {
            flushLists()
            flushTable()
        }

        for (raw in text.split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) {
                flushAll()
                continue
            }
            if (isTableRow(line)) {
                val cells = cells(line)
                flushLists()
                // |---|---| is the Markdown rule under a header, not a row.
                if (cells.isEmpty() || cells.all { RULE.matches(it) }) continue
                table += cells
                continue
            }
            flushTable()
            val bulletHit = BULLET.find(line)
            if (bulletHit != null) {
                val item = plain(bulletHit.groupValues[1]).trim()
                if (numbers.isNotEmpty()) {
                    blocks += DocBlock.Numbers(numbers.toList())
                    numbers.clear()
                }
                if (item.isNotEmpty()) bullets += item
                continue
            }
            val numberHit = NUMBERED.find(line)
            if (numberHit != null) {
                val item = plain(numberHit.groupValues[1]).trim()
                if (bullets.isNotEmpty()) {
                    blocks += DocBlock.Bullets(bullets.toList())
                    bullets.clear()
                }
                if (item.isNotEmpty()) numbers += item
                continue
            }
            flushLists()
            val heading = HEADING.find(line)
            if (heading != null) {
                val body = plain(heading.groupValues[2]).trim()
                // Markdown's "#" is the document's title, "##" its first section: the level below is Word's.
                val level = (heading.groupValues[1].length - 1).coerceIn(0, 3)
                if (body.isNotEmpty()) blocks += DocBlock.Heading(level, body)
                continue
            }
            val body = plain(line.removePrefix(">").trim()).trim()
            if (body.isNotEmpty()) blocks += DocBlock.Paragraph(body)
            if (blocks.size >= MAX_BLOCKS) break
        }
        flushAll()
        return blocks.take(MAX_BLOCKS)
    }

    /** [blocks] as Markdown-lite text, the shape [parse] reads back (what read_document shows the model). */
    fun markdown(blocks: List<DocBlock>): String = blocks.joinToString("\n") { block ->
        when (block) {
            is DocBlock.Heading -> {
                val hashes = "#".repeat(block.level.coerceIn(0, 3) + 1)
                "$hashes ${block.text}"
            }
            is DocBlock.Paragraph -> block.text
            is DocBlock.Bullets -> block.items.joinToString("\n") { "- $it" }
            is DocBlock.Numbers -> block.items.mapIndexed { i, item -> "${i + 1}. $item" }.joinToString("\n")
            is DocBlock.Table -> tableMarkdown(block.rows)
        }
    }

    /** A table as Markdown, with the rule under its first row; a cell's own "|" is escaped. */
    fun tableMarkdown(rows: List<List<String>>): String {
        if (rows.isEmpty()) return ""
        val cols = rows.maxOf { it.size }.coerceIn(1, MAX_TABLE_COLS)
        fun row(cells: List<String>): String =
            (0 until cols).joinToString(" | ", prefix = "| ", postfix = " |") { i ->
                cells.getOrNull(i).orEmpty().replace("|", "\\|")
            }
        val lines = ArrayList<String>()
        lines += row(rows.first())
        lines += (0 until cols).joinToString(" | ", prefix = "| ", postfix = " |") { "---" }
        rows.drop(1).forEach { lines += row(it) }
        return lines.joinToString("\n")
    }

    private fun isTableRow(line: String) = line.length > 2 && line.startsWith("|") && line.endsWith("|")

    private fun cells(line: String): List<String> =
        line.removePrefix("|").removeSuffix("|").split("|").take(MAX_TABLE_COLS).map { plain(it).trim() }

    /** The line without its inline marks. */
    private fun plain(text: String): String = text.replace(BOLD, "$1").replace("`", "")
}
