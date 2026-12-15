/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app icon styles (3.0.2): Classic, 3D and Modern for the side bar and the bars. */
class UiIconStylesTest {

    @Test
    fun styleValuesAreReadSafely() {
        assertEquals(UiIconStyles.CLASSIC, UiIconStyles.parse(null))
        assertEquals(UiIconStyles.CLASSIC, UiIconStyles.parse("9"))
        assertEquals(UiIconStyles.THREE_D, UiIconStyles.parse("1"))
        assertEquals(UiIconStyles.MODERN, UiIconStyles.parse(" 2 "))
        assertEquals(UiIconStyles.SIMPLE, UiIconStyles.parse("3"))
        assertEquals(UiIconStyles.LINEAR, UiIconStyles.parse("4"))
    }

    @Test
    fun everySideBarRowAndBarButtonHasItsOwn3dAndModernIcon() {
        val rows = intArrayOf(
            R.id.drawerItemRoot, R.id.drawerItemInternal, R.id.drawerItemDownloads, R.id.drawerItemAndroidData,
            R.id.drawerItemAddStorage, R.id.drawerItemApktool, R.id.drawerItemInstalledApps,
            R.id.drawerItemRunningApps, R.id.drawerItemTextEditor, R.id.drawerItemTerminal,
            R.id.drawerItemConnections, R.id.drawerItemRecycleBin
        )
        for (style in listOf(UiIconStyles.THREE_D, UiIconStyles.MODERN, UiIconStyles.SIMPLE, UiIconStyles.LINEAR)) {
            val icons = rows.map { UiIconStyles.drawerIcon(it, style) }
            assertTrue("a row has no icon in style $style", icons.all { it != null })
            assertEquals("two rows share an icon in style $style", icons.size, icons.toSet().size)
        }
        for (row in rows) {
            assertNotEquals(UiIconStyles.drawerIcon(row, UiIconStyles.CLASSIC), UiIconStyles.drawerIcon(row, UiIconStyles.THREE_D))
            assertNotEquals(UiIconStyles.drawerIcon(row, UiIconStyles.THREE_D), UiIconStyles.drawerIcon(row, UiIconStyles.MODERN))
            assertNotEquals(UiIconStyles.drawerIcon(row, UiIconStyles.CLASSIC), UiIconStyles.drawerIcon(row, UiIconStyles.SIMPLE))
        }
        val buttons = intArrayOf(R.id.btnBottomBack, R.id.btnBottomForward, R.id.btnBottomAdd, R.id.btnBottomSwap, R.id.btnBottomHome)
        for (style in listOf(UiIconStyles.THREE_D, UiIconStyles.MODERN, UiIconStyles.SIMPLE, UiIconStyles.LINEAR)) {
            val icons = buttons.map { UiIconStyles.barIcon(it, style) }
            assertTrue(icons.all { it != null })
            assertEquals(icons.size, icons.toSet().size)
        }
        assertEquals(R.drawable.arrow_back_chevron_white_24dp, UiIconStyles.barIcon(R.id.btnBottomBack, UiIconStyles.CLASSIC))
    }

    @Test
    fun simpleUsesBackgroundFreeDuotoneIcons() {
        assertFalse(UiIconStyles.usesClassicGlyphs(UiIconStyles.SIMPLE))
        assertEquals(R.drawable.uisimple_terminal, UiIconStyles.drawerIcon(R.id.drawerItemTerminal, UiIconStyles.SIMPLE))
        assertEquals(R.drawable.uisimple_bar_home, UiIconStyles.barIcon(R.id.btnBottomHome, UiIconStyles.SIMPLE))
        val res = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        val drawn = File(res, "drawable").listFiles { f -> f.name.startsWith("uisimple_") && f.name.endsWith(".xml") }!!
        assertEquals(17, drawn.size)
        assertFalse(File(res, "drawable/ui_style_simple.xml").exists())
        assertFalse(File(res, "drawable-v24/ui_style_simple.xml").exists())
        for (file in drawn) {
            val text = file.readText()
            assertFalse("${file.name} must not have gradient/aapt:attr", text.contains("aapt:attr") || text.contains("<gradient"))
            for (path in Regex("pathData=\"([^\"]*)\"").findAll(text)) {
                assertTrue("${file.name}: bad path ${path.groupValues[1]}", Regex("^[MmLlHhVvCcSsQqTtAaZz0-9.,\\- ]+$").matches(path.groupValues[1]))
            }
        }
    }

    @Test
    fun drawnIconsWorkOnAndroid6AndThe3dOnesHaveTheirGradientsFromAndroid7() {
        val res = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        val drawn = File(res, "drawable").listFiles { f -> f.name.startsWith("ui3d_") || f.name.startsWith("uimodern_") }!!
        assertTrue("drawn app icons missing: ${drawn.size}", drawn.size >= 34)
        for (file in drawn) {
            assertFalse("${file.name} has a gradient in drawable/ (needs API 24)", file.readText().contains("aapt:attr"))
            assertTrue("${file.name} has no drawable-v24 version", File(res, "drawable-v24/${file.name}").isFile)
        }
        assertTrue(File(res, "drawable-v24/ui3d_terminal.xml").readText().contains("<gradient"))
    }

    @Test
    fun linearUsesLucideStrokesTintedByTheApp() {
        assertTrue(UiIconStyles.isTintedLineStyle(UiIconStyles.LINEAR))
        assertFalse(UiIconStyles.usesClassicGlyphs(UiIconStyles.LINEAR))
        val res = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        val drawn = File(res, "drawable").listFiles { f -> f.name.startsWith("uilucide_") }!!
        assertEquals(17, drawn.size)
        for (file in drawn) {
            val text = file.readText()
            // One stroke width everywhere, white (the app tints it), never a fill.
            assertTrue(file.name, text.contains("android:strokeWidth=\"2\""))
            assertFalse(file.name, Regex("strokeWidth=\"(?!2\")").containsMatchIn(text))
            assertFalse(file.name, text.contains("fillColor"))
            assertTrue(file.name, text.contains("#FFFFFFFF"))
        }
    }
}
