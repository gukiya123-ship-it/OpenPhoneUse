package com.phoneuse.files.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Markdown-lite the model writes becomes blocks: headings, one line a paragraph, lists and tables. */
class DocBlocksTest {
    @Test
    fun headingsListsAndTablesBecomeBlocks() {
        val blocks = DocBlocks.parse(
            """
            # 보고서 제목
            ## 1. 배경

            첫 문단입니다.
            둘째 줄은 다른 문단입니다.
            - 항목 하나
            - 항목 둘

            1. 순서 하나
            2. 순서 둘

            | 이름 | 값 |
            | --- | --- |
            | 사과 | 1,000원 |
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                DocBlock.Heading(0, "보고서 제목"),
                DocBlock.Heading(1, "1. 배경"),
                DocBlock.Paragraph("첫 문단입니다."),
                DocBlock.Paragraph("둘째 줄은 다른 문단입니다."),
                DocBlock.Bullets(listOf("항목 하나", "항목 둘")),
                DocBlock.Numbers(listOf("순서 하나", "순서 둘")),
                DocBlock.Table(listOf(listOf("이름", "값"), listOf("사과", "1,000원"))),
            ),
            blocks,
        )
    }

    @Test
    fun inlineMarksAreDropped() {
        val blocks = DocBlocks.parse("**굵은** 글씨와 `코드`는 표시 없이 남습니다.")
        assertEquals(listOf(DocBlock.Paragraph("굵은 글씨와 코드는 표시 없이 남습니다.")), blocks)
    }

    @Test
    fun bulletsWrittenWithAsterisksOrMiddleDotsCount() {
        assertEquals(
            listOf(DocBlock.Bullets(listOf("a", "b"))),
            DocBlocks.parse("* a\n• b"),
        )
    }

    @Test
    fun markdownReadsBackAsTheSameBlocks() {
        val blocks = listOf(
            DocBlock.Heading(0, "제목"),
            DocBlock.Paragraph("문단"),
            DocBlock.Bullets(listOf("하나", "둘")),
            DocBlock.Numbers(listOf("첫째", "둘째")),
            DocBlock.Table(listOf(listOf("가", "나"), listOf("1", "2"))),
        )
        assertEquals(blocks, DocBlocks.parse(DocBlocks.markdown(blocks)))
    }

    @Test
    fun aBlankContentHasNoBlocks() {
        assertTrue(DocBlocks.parse("   \n\n ").isEmpty())
    }

    @Test
    fun veryLongContentIsCutAtTheBlockCap() {
        val many = (1..2000).joinToString("\n") { "문단 $it" }
        assertEquals(DocBlocks.MAX_BLOCKS, DocBlocks.parse(many).size)
    }
}
