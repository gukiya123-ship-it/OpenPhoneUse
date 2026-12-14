package com.phoneuse.files.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each character 10 points wide: a stand-in for a font, so the breaking is what is tested, not the drawing. */
private val tenPerChar: (String) -> Float = { it.length * 10f }

class TextWrapTest {
    @Test
    fun koreanBreaksBetweenCharactersToFitTheWidth() {
        val lines = TextWrap.lines("가나다라마바사", 30f, tenPerChar)
        assertEquals(listOf("가나다", "라마바", "사"), lines)
    }

    @Test
    fun latinBreaksAtSpacesSoWordsStayWhole() {
        val lines = TextWrap.lines("hello big world", 100f, tenPerChar)
        assertEquals(listOf("hello big", "world"), lines)
    }

    @Test
    fun aNewlineStartsANewLine() {
        assertEquals(listOf("첫 줄", "", "둘째"), TextWrap.lines("첫 줄\n\n둘째", 100f, tenPerChar))
    }

    @Test
    fun aWordLongerThanTheLineIsCut() {
        val lines = TextWrap.lines("abcde", 20f, tenPerChar)
        assertEquals(listOf("ab", "cd", "e"), lines)
    }

    @Test
    fun nothingIsLostInWriting() {
        val text = "한글과 English 섞인 문장이 아주 길게 이어집니다. 줄바꿈은 폭에 맞춰 일어납니다."
        val lines = TextWrap.lines(text, 70f, tenPerChar)
        assertEquals(text.replace(" ", ""), lines.joinToString("").replace(" ", ""))
        assertTrue(lines.all { it.length <= 7 })
    }
}
