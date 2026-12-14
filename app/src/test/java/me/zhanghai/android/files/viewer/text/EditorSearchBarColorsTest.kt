/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EditorSearchBarColorsTest {

    @Test
    fun amoledAppThemeUsesTrueBlackAndDistinctElevatedInput() {
        val appTheme = EditorTheme.fromAppColors(
            displayName = "App",
            background = 0xFF000000.toInt(),
            bar = 0xFF000000.toInt(),
            text = 0xFFFFFFFF.toInt(),
            secondaryText = 0xFFB0B0B0.toInt(),
            accent = 0xFF61AFEF.toInt()
        )
        val colors = EditorSearchBarColors.resolve(
            theme = appTheme,
            isAppTheme = true,
            isAppDark = true,
            isAppAmoled = true,
            appBottomBarBg = 0xFF000000.toInt(),
            appCardBg = 0xFF141414.toInt(),
            appDivider = 0xFF262626.toInt(),
            appTextPrimary = 0xFFFFFFFF.toInt(),
            appTextSecondary = 0xFFB0B0B0.toInt(),
            appIconTint = 0xFFFFFFFF.toInt(),
            appAccent = 0xFF61AFEF.toInt()
        )
        assertEquals(0xFF000000.toInt(), colors.panelBg)
        assertNotEquals(colors.panelBg, colors.inputBg)
        assertNotEquals(colors.panelBg, colors.dividerColor)
        assertTrue(EditorTheme.contrast(colors.textPrimary, colors.inputBg) >= 4.5)
        assertTrue(EditorTheme.contrast(colors.textPrimary, colors.panelBg) >= 4.5)
    }

    @Test
    fun lightAppThemeUsesCrispWhiteInputAndReadableDarkText() {
        val lightApp = EditorTheme.fromAppColors(
            displayName = "App",
            background = 0xFFFAFAFA.toInt(),
            bar = 0xFFEEEEEE.toInt(),
            text = 0xFF1C1C1C.toInt(),
            secondaryText = 0xFF666666.toInt(),
            accent = 0xFF1E88E5.toInt()
        )
        val colors = EditorSearchBarColors.resolve(
            theme = lightApp,
            isAppTheme = true,
            isAppDark = false,
            isAppAmoled = false,
            appBottomBarBg = 0xFFEEEEEE.toInt(),
            appCardBg = 0xFFFFFFFF.toInt(),
            appDivider = 0xFFE0E0E0.toInt(),
            appTextPrimary = 0xFF1C1C1C.toInt(),
            appTextSecondary = 0xFF666666.toInt(),
            appIconTint = 0xFF1C1C1C.toInt(),
            appAccent = 0xFF1E88E5.toInt()
        )
        assertEquals(0xFFEEEEEE.toInt(), colors.panelBg)
        assertEquals(0xFFFFFFFF.toInt(), colors.inputBg)
        assertTrue(EditorTheme.contrast(colors.textPrimary, colors.inputBg) >= 4.5)
        assertTrue(EditorTheme.contrast(colors.textPrimary, colors.panelBg) >= 4.5)
    }

    @Test
    fun defaultDarkAndFixedEditorThemesKeepContrastAndMonokaiDarkOnAccent() {
        val defaultDark = EditorTheme.fromAppColors(
            displayName = "App",
            background = 0xFF282828.toInt(),
            bar = 0xFF202020.toInt(),
            text = 0xFFEEEEEE.toInt(),
            secondaryText = 0xFFA0A0A0.toInt(),
            accent = 0xFF42A5F5.toInt()
        )
        val darkColors = EditorSearchBarColors.resolve(
            theme = defaultDark,
            isAppTheme = true,
            isAppDark = true,
            isAppAmoled = false,
            appBottomBarBg = 0xFF202020.toInt(),
            appCardBg = 0xFF2C2C2C.toInt(),
            appDivider = 0xFF3A3A3A.toInt(),
            appTextPrimary = 0xFFEEEEEE.toInt(),
            appTextSecondary = 0xFFA0A0A0.toInt(),
            appIconTint = 0xFFEEEEEE.toInt(),
            appAccent = 0xFF42A5F5.toInt()
        )
        assertTrue(EditorTheme.contrast(darkColors.textPrimary, darkColors.inputBg) >= 4.5)

        for (fixed in EditorTheme.entries) {
            val resolved = EditorSearchBarColors.resolve(theme = fixed)
            assertEquals(fixed.gutterColor, resolved.panelBg)
            assertEquals(fixed.backgroundColor, resolved.inputBg)
            assertTrue(
                "Readable text on ${fixed.id}",
                EditorTheme.contrast(resolved.textPrimary, resolved.inputBg) >= 4.5
            )
            assertTrue(
                "Readable on-accent text on ${fixed.id}",
                EditorTheme.contrast(resolved.onAccentText, resolved.accentBg) >= 3.0
            )
        }

        val monokai = EditorSearchBarColors.resolve(theme = EditorTheme.MONOKAI)
        assertEquals(0xFF121212.toInt(), monokai.onAccentText)
    }

    @Test
    fun textEditorPersistsLastSearchAndRemovesHardcodedPillColors() {
        val base = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val fragment = base.resolve("java/me/zhanghai/android/files/viewer/text/TextEditorFragment.kt").readText()
        assertTrue(fragment.contains("TextEditorSettings.getLastSearchQuery"))
        assertTrue(fragment.contains("TextEditorSettings.setLastSearchQuery"))
        assertTrue(fragment.contains("applySearchPanelTheme("))
        assertFalse(fragment.contains("#2196F3"))
        assertFalse(fragment.contains("#ABB2BF"))
    }
}
