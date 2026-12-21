/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading themes for HTML and MHTML pages (Telegram ag14381761688380458). */
class HtmlReadingThemeTest {

    private val themed = HtmlReadingTheme.values().filter { it != HtmlReadingTheme.ORIGINAL }

    @Test
    fun theOriginalThemeLeavesThePageAlone() {
        assertEquals("", HtmlReadingTheme.ORIGINAL.css())
        assertNull(HtmlReadingTheme.ORIGINAL.backgroundColor)
        // Going back to it takes the last theme's sheet off the page.
        val script = HtmlReadingTheme.ORIGINAL.script()
        assertTrue(script.contains("var css='';"))
        assertTrue(script.contains("removeChild(s)"))
    }

    @Test
    fun everyThemeColorsTheTextPartsOfThePage() {
        for (theme in themed) {
            val css = theme.css()
            val bg = requireNotNull(theme.backgroundColor)
            assertTrue(theme.name, css.contains("html,body{background-color:$bg!important;"))
            for (part in listOf("h1,h2,h3", "a,a *{color:", "a:visited", "pre,code", "th,thead td", "td,", "blockquote",
                "border-color:", "hr{")) {
                assertTrue("${theme.name}: $part", css.contains(part))
            }
            assertTrue(theme.name, css.contains(":root{color-scheme:" + if (theme.isDark) "dark;" else "light;"))
        }
        assertTrue(HtmlReadingTheme.AMOLED.css().contains("background-color:#000000!important"))
        assertTrue(HtmlReadingTheme.DARK.isDark && HtmlReadingTheme.AMOLED.isDark)
        assertFalse(HtmlReadingTheme.LIGHT.isDark || HtmlReadingTheme.SEPIA.isDark)
    }

    @Test
    fun picturesSvgAndVideoAreNeverInvertedNorRecolored() {
        for (theme in themed) {
            val css = theme.css()
            assertFalse(theme.name, css.contains("invert"))
            assertFalse(theme.name, css.contains("filter"))
            val selectors = Regex("""(?:^|\})([^{}]+)\{""").findAll(css).flatMap { m ->
                m.groupValues[1].split(',').map { it.trim() }
            }.toList()
            for (media in listOf("img", "svg", "video", "canvas", "picture", "iframe", "*")) {
                assertFalse("${theme.name} styles $media", selectors.any { it == media })
            }
        }
    }

    @Test
    fun theReadAloudHighlightStillWins() {
        // Plain element selectors only: `.om-tts-active` (a class, also !important) outranks them.
        for (theme in themed) {
            val css = theme.css()
            assertFalse(theme.name, Regex("""\.[A-Za-z]""").containsMatchIn(css.replace(Regex("#[0-9A-Fa-f]{6}"), "")))
            assertFalse(theme.name, css.contains(":not("))
            assertFalse(theme.name, css.contains("#om"))
            assertFalse(theme.name, css.contains("om-tts"))
        }
    }

    @Test
    fun aPickedThemeStaysWhateverTheSystemMode() {
        assertEquals(HtmlReadingTheme.SEPIA, HtmlReadingTheme.initial("sepia", systemDark = true))
        assertEquals(HtmlReadingTheme.LIGHT, HtmlReadingTheme.initial("light", systemDark = true, amoled = true))
        assertEquals(HtmlReadingTheme.ORIGINAL, HtmlReadingTheme.initial("original", systemDark = true))
        assertEquals(HtmlReadingTheme.DARK, HtmlReadingTheme.initial("dark", systemDark = false))
        // Nothing picked yet: the system's mode.
        assertEquals(HtmlReadingTheme.DARK, HtmlReadingTheme.initial(null, systemDark = true))
        assertEquals(HtmlReadingTheme.AMOLED, HtmlReadingTheme.initial(null, systemDark = true, amoled = true))
        assertEquals(HtmlReadingTheme.ORIGINAL, HtmlReadingTheme.initial(null, systemDark = false))
        assertEquals(HtmlReadingTheme.DARK, HtmlReadingTheme.initial("gone", systemDark = true))
        assertEquals(HtmlReadingTheme.values().size, HtmlReadingTheme.values().map { it.key }.toSet().size)
        for (theme in HtmlReadingTheme.values()) assertEquals(theme, HtmlReadingTheme.fromKey(theme.key))
    }

    @Test
    fun theScriptReplacesOneStyleElementAndQuotesTheSheet() {
        val script = HtmlReadingTheme.DARK.script()
        assertTrue(script.contains("getElementById(id)"))
        assertTrue(script.contains("'${HtmlReadingTheme.STYLE_ID}'"))
        assertTrue(script.contains("s.textContent=css"))
        assertFalse("one line of JavaScript", script.contains('\n'))
        assertFalse(script.contains("</"))
        assertEquals("'a\\'b\\\\c\\n\\u003C/style>'", HtmlReadingTheme.jsString("a'b\\c\n</style>"))
    }
}
