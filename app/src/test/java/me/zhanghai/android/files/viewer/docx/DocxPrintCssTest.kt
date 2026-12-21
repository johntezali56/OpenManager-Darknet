/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A book printed to PDF from a dark reading theme must come out as plain black-on-white text (a972). */
class DocxPrintCssTest {

    private fun printBlock(html: String): String {
        val start = html.indexOf("@media print {")
        assertTrue("the page has print rules", start >= 0)
        var depth = 0
        for (i in start until html.length) {
            when (html[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return html.substring(start, i + 1)
            }
        }
        error("the print rules are not closed")
    }

    @Test
    fun everyThemePrintsBlackTextOnWhite() {
        for (theme in DocxReadingTheme.values()) {
            val html = DocxDocumentEngine.buildFullHtml("Книга", "<p>Привет</p>", theme)
            val print = printBlock(html)
            assertTrue(theme.name, print.contains("background: #FFFFFF !important"))
            assertTrue(theme.name, print.contains("color: #000000 !important"))
            // After the theme's own rules, so it wins over them.
            assertTrue(theme.name, html.indexOf("@media print") > html.indexOf(":root.theme-night {"))
            assertTrue(theme.name, html.indexOf("@media print") < html.indexOf("</style>"))
        }
    }

    @Test
    fun nothingThatChromiumPrintsAsAPictureIsLeft() {
        val print = printBlock(DocxDocumentEngine.buildFullHtml("Doc", "<p>x</p>", DocxReadingTheme.NIGHT))
        for (rule in listOf(
            "text-shadow: none !important",
            "box-shadow: none !important",
            "filter: none !important",
            "backdrop-filter: none !important",
            "opacity: 1 !important",
            "mix-blend-mode: normal !important",
            "background: transparent !important"
        )) {
            assertTrue(rule, print.contains(rule))
        }
        // A plain system serif: not the variable Roboto the screen uses.
        val body = Regex("""body \{([^}]*)\}""").find(print)!!.groupValues[1]
        assertTrue(body, body.contains("serif !important"))
        assertFalse(body, body.contains("Roboto"))
        assertTrue(print.contains("monospace !important"))
        // The blurred card shadow and its padding go away on paper.
        assertTrue(Regex("""\.doc-paper \{[^}]*border-radius: 0 !important""").containsMatchIn(print))
    }

    @Test
    fun theScreenStylesStayAsTheyWere() {
        val html = DocxDocumentEngine.buildFullHtml("Doc", "<p>x</p>", DocxReadingTheme.SEPIA)
        val screen = html.substring(0, html.indexOf("@media print"))
        assertTrue(screen.contains("box-shadow: var(--shadow);"))
        assertTrue(screen.contains("--bg-body: #EFE4D0;"))
        assertEquals(1, Regex("""@media print""").findAll(html).count())
    }
}
