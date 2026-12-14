/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LightStatusBarScrimTest {

    @Test
    fun mainLayoutAndActivityFillStatusBarWithToolbarColor() {
        val base = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val layout = base.resolve("res/layout/file_list_activity.xml").readText()
        val activity = base.resolve("java/me/zhanghai/android/files/filelist/FileListActivity.kt").readText()

        assertTrue(layout.contains("@+id/statusBarScrim"))
        assertTrue(activity.contains("drawerLayout.setStatusBarBackgroundColor(palette.toolbarBg)"))
        assertTrue(activity.contains("findViewById<View>(R.id.statusBarScrim)?.setBackgroundColor(palette.toolbarBg)"))
        assertTrue(activity.contains("updateStatusBarScrimHeight("))
        assertTrue(activity.contains("isAppearanceLightStatusBars = palette.isLightStatusBar"))
    }

    @Test
    fun lightModePaletteResolvesLightToolbarAndLightStatusBarFlag() {
        val accent = 0xFF1976D2.toInt()
        val light = OpenManagerPalette.compute(isDark = false, isAmoled = false, accentColor = accent)
        assertTrue(light.isLightStatusBar)
        assertEquals(0xFFF5F5F5.toInt(), light.toolbarBg)

        val dark = OpenManagerPalette.compute(isDark = true, isAmoled = false, accentColor = accent)
        assertFalse(dark.isLightStatusBar)
        assertEquals(0xFF151515.toInt(), dark.toolbarBg)

        val amoled = OpenManagerPalette.compute(isDark = true, isAmoled = true, accentColor = accent)
        assertFalse(amoled.isLightStatusBar)
        assertEquals(0xFF000000.toInt(), amoled.toolbarBg)
    }
}
