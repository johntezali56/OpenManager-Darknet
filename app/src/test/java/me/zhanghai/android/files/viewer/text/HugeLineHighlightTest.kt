/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * a861 "Syntax have no colors?": one line over [FastSyntaxScanner.HUGE_LINE_CHARS] (an inline
 * base64 image in an HTML page) turned off the colors of the whole file. Now only that line is
 * left in the text color and costs no tokenizing; the lines before and after it are colored.
 */
class HugeLineHighlightTest {

    private val theme = EditorTheme.ONE_DARK
    private val hugeLine = "<img src=\"data:image/png;base64," + "QUJD".repeat(5_000) + "\">"

    private val html = buildString {
        append("<html>\n")
        append("<body class=\"main\">\n")
        append(hugeLine).append('\n')
        append("<script>\n")
        append("const x = 42; // answer\n")
        append("</script>\n")
        append("</body>")
    }

    private fun lineRange(text: String, line: Int): IntRange {
        var start = 0
        repeat(line) { start = text.indexOf('\n', start) + 1 }
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        return start until end
    }

    @Test
    fun hugeLineIsFoundAndOthersAreNot() {
        assertTrue(hugeLine.length > FastSyntaxScanner.HUGE_LINE_CHARS)
        val ranges = FastSyntaxScanner.hugeLineRanges(html)
        val huge = lineRange(html, 2)
        assertArrayEquals(intArrayOf(huge.first, huge.last + 1), ranges)
        assertEquals(0, FastSyntaxScanner.hugeLineRanges("short\nlines\r\nonly\r").size)
    }

    @Test
    fun hugeLinesAreFoundWithEveryLineEnding() {
        val long = "x".repeat(FastSyntaxScanner.HUGE_LINE_CHARS + 1)
        for (eol in listOf("\n", "\r\n", "\r")) {
            val text = "a$eol$long${eol}b$eol$long"
            val ranges = FastSyntaxScanner.hugeLineRanges(text)
            assertEquals("eol=${eol.map { it.code }}", 4, ranges.size)
            assertEquals(long, text.substring(ranges[0], ranges[1]))
            assertEquals(long, text.substring(ranges[2], ranges[3]))
        }
    }

    @Test
    fun normalLinesAroundHugeLineAreColored() {
        val tokens = FastSyntaxScanner.scanSkippingHugeLines(html, SyntaxLanguage.HTML, theme)
        val huge = lineRange(html, 2)
        // Nothing on the huge line itself.
        assertTrue(tokens.none { it.start < huge.last + 1 && it.end > huge.first })
        // Lines before it: the <body> tag and its attribute string.
        val before = lineRange(html, 1)
        assertTrue(tokens.any { it.start in before && it.color == theme.tagColor })
        assertTrue(tokens.any { it.start in before && it.color == theme.stringColor })
        // Lines after it: the </body> tag on the last line.
        val after = lineRange(html, 6)
        assertTrue(tokens.any { it.start in after && it.color == theme.tagColor })
    }

    @Test
    fun hugeLineIsNotTokenized() {
        // The same HTML scanned whole gives the huge line its tags, strings and operators.
        val whole = FastSyntaxScanner.scanPart(html, SyntaxLanguage.HTML, theme)
        val huge = lineRange(html, 2)
        assertTrue(whole.any { it.start in huge })
        val skipped = FastSyntaxScanner.scanSkippingHugeLines(html, SyntaxLanguage.HTML, theme)
        assertTrue(skipped.size < whole.size)
        // Outside the huge line both scans agree.
        assertEquals(whole.filter { it.end <= huge.first || it.start > huge.last }, skipped)
    }

    @Test
    fun manyHugeLinesStayFastAndPlain() {
        // A minified bundle: many huge JS lines between normal ones.
        val js = buildString {
            repeat(40) { i ->
                append("function f$i() { return \"ok\"; } // line\n")
                append("var b=").append("1+".repeat(6_000)).append("0;\n")
            }
        }
        val ranges = FastSyntaxScanner.hugeLineRanges(js)
        assertEquals(80, ranges.size)
        val started = System.nanoTime()
        val tokens = FastSyntaxScanner.scanSkippingHugeLines(js, SyntaxLanguage.JAVASCRIPT, theme)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 5_000)
        for (r in ranges.indices step 2) {
            assertTrue(tokens.none { it.start < ranges[r + 1] && it.end > ranges[r] })
        }
        // Each normal line: keyword, string and comment.
        assertTrue(tokens.count { it.color == theme.keywordColor } >= 40)
        assertTrue(tokens.count { it.color == theme.stringColor } >= 40)
        assertTrue(tokens.count { it.color == theme.commentColor } >= 40)
    }

    @Test
    fun tokenRunningIntoHugeLineIsCutAndResumes() {
        val tokens = listOf(FastSyntaxScanner.SyntaxToken(0, 100, theme.commentColor, true))
        val cut = FastSyntaxScanner.withoutRanges(tokens, intArrayOf(10, 20, 30, 40))
        assertEquals(
            listOf(
                FastSyntaxScanner.SyntaxToken(0, 10, theme.commentColor, true),
                FastSyntaxScanner.SyntaxToken(20, 30, theme.commentColor, true),
                FastSyntaxScanner.SyntaxToken(40, 100, theme.commentColor, true)
            ),
            cut
        )
        // Tokens fully inside a range are dropped.
        assertTrue(FastSyntaxScanner.withoutRanges(listOf(FastSyntaxScanner.SyntaxToken(12, 18, 1)), intArrayOf(10, 20)).isEmpty())
    }

    @Test
    fun maskKeepsOffsetsAndLineBreaks() {
        val text = "ab\n" + "x".repeat(20) + "\ncd"
        val ranges = FastSyntaxScanner.hugeLineRanges(text, maxLineChars = 10)
        val mask = FastSyntaxScanner.HugeLineMask(text, ranges)
        assertEquals(text.length, mask.length)
        assertEquals("ab\n" + " ".repeat(20) + "\ncd", mask.toString())
        // Read backwards too (the scanner looks behind at times).
        for (i in text.indices.reversed()) {
            val expected = if (i in 3 until 23) ' ' else text[i]
            assertEquals(expected, mask[i])
        }
        assertFalse(mask.toString().contains('x'))
    }

    @Test
    fun safeLineStartsSkipHugeLines() {
        val js = buildString {
            repeat(200) { append("var a$it = \"s\"; // c\n") }
            append("var big=").append("2*".repeat(30_000)).append("1;\n")
            repeat(200) { append("var b$it = 1;\n") }
        }
        val ranges = FastSyntaxScanner.hugeLineRanges(js)
        val starts = FastSyntaxScanner.safeLineStarts(FastSyntaxScanner.HugeLineMask(js, ranges), SyntaxLanguage.JAVASCRIPT, 1024)
        assertEquals(0, starts[0])
        assertTrue(starts.size > 2)
        for (i in 1 until starts.size) assertTrue(starts[i] > starts[i - 1])
    }
}
