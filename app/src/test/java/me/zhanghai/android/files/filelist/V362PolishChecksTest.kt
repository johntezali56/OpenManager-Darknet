/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.viewer.text.TextEditorSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression checks for 3.6.2 polish fixes: crescent moon drawable, direct terminal close
 * button without Ctrl+C menu, MT-style Roboto editor font, and visible Replace bar by default.
 */
class V362PolishChecksTest {

    private fun mainDir(): File =
        File("src/main").takeIf { it.isDirectory }
            ?: File("app/src/main").takeIf { it.isDirectory }
            ?: error("Could not locate app/src/main from ${File(".").absolutePath}")

    @Test
    fun nightModeMoonUsesCrescentVectorPath() {
        val moon = File(mainDir(), "res/drawable/ic_night_mode_24dp.xml").readText()
        assertFalse("Old broken arc path must be replaced", moon.contains("12.3,2a10,10"))
        assertTrue("Clean Material crescent cubic curve expected", moon.contains("M12,3c-4.97,0"))
    }

    @Test
    fun terminalPowerButtonClosesSessionDirectlyWithoutCtrlCMenu() {
        val source = File(mainDir(), "java/me/zhanghai/android/files/terminal/TerminalActivity.kt").readText()
        assertFalse("showStopSignalMenu should be removed", source.contains("showStopSignalMenu"))
        val clickSection = source.substringAfter("btnStopSession?.setOnClickListener").substringBefore("btnScriptAudit?.setOnClickListener")
        assertTrue("btnStopSession click should call closeCurrentSession()", clickSection.contains("closeCurrentSession()"))
    }

    @Test
    fun textEditorIncludesMtRobotoFontAcrossLocales() {
        assertTrue(TextEditorSettings.FONT_MT in TextEditorSettings.FONTS)
        val fontFile = File(mainDir(), "assets/RobotoMT.ttf")
        assertTrue("RobotoMT.ttf asset must exist", fontFile.isFile)
        assertTrue("RobotoMT.ttf must be non-trivial TrueType", fontFile.length() > 100_000L)
        val header = fontFile.inputStream().use { ByteArray(4).also { b -> it.read(b) } }
        assertTrue(header[0] == 0x00.toByte() && header[1] == 0x01.toByte() && header[2] == 0x00.toByte() && header[3] == 0x00.toByte())

        val resDir = File(mainDir(), "res")
        for (valuesDir in listOf("values", "values-es", "values-zh-rCN", "values-pt-rBR", "values-ru", "values-vi", "values-in")) {
            val strings = File(resDir, "$valuesDir/strings.xml").readText()
            assertTrue("Missing om_editor_font_mt in $valuesDir/strings.xml", strings.contains("name=\"om_editor_font_mt\""))
        }
    }

    @Test
    fun textEditorReplaceBarVisibleByDefaultWhenEditable() {
        val layout = File(mainDir(), "res/layout/text_editor_fragment.xml").readText()
        val replaceRowBlock = layout.substringAfter("android:id=\"@+id/replaceRow\"").substringBefore(">")
        assertTrue("replaceRow must be visible by default", replaceRowBlock.contains("android:visibility=\"visible\""))
        val fragmentSrc = File(mainDir(), "java/me/zhanghai/android/files/viewer/text/TextEditorFragment.kt").readText()
        assertTrue(fragmentSrc.contains("private var isReplaceRowExpanded = true"))
        assertTrue(fragmentSrc.contains("setReplaceRowExpanded(true)"))
    }
}
