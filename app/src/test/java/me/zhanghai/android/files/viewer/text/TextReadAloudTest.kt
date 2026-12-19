/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextReadAloudTest {

    private fun paragraphs(vararg lines: String): List<IntRange> =
        TextReadAloud.paragraphLines(lines.size) { lines[it] }

    @Test
    fun blankLinesSeparateParagraphsAndLinesWithoutWordsAreNotRead() {
        assertEquals(
            listOf(0..1, 3..3, 7..7),
            paragraphs(
                "Capítulo 1",
                "Era una noche oscura.",
                "",
                "Otro párrafo.",
                "   ",
                "* * *",
                "",
                "Fin"
            )
        )
    }

    @Test
    fun aLongRunOfLinesIsReadInSeveralParagraphs() {
        val line = "a".repeat(TextReadAloud.MAX_PARAGRAPH_CHARS / 2)
        assertEquals(listOf(0..1, 2..3, 4..4), paragraphs(line, line, line, line, line))
    }

    @Test
    fun anEmptyTextHasNothingToRead() {
        assertEquals(emptyList<IntRange>(), paragraphs())
        assertEquals(emptyList<IntRange>(), paragraphs("", "  ", "---"))
        assertEquals(listOf(0..0), paragraphs("一"))
    }
}
