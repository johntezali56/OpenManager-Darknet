/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import me.zhanghai.android.files.theme.custom.OpenManagerPalette

/**
 * Resolved colors for the text editor's bottom search & replace bar across every editor theme
 * and every app theme (Light / White, Default Dark, and True Black AMOLED).
 */
data class EditorSearchBarColors(
    val panelBg: Int,
    val dividerColor: Int,
    val inputBg: Int,
    val inputBorderColor: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val iconTint: Int,
    val accentBg: Int,
    val onAccentText: Int,
    val pillInactiveBg: Int,
    val pillInactiveBorder: Int
) {
    companion object {
        fun contrastOn(bg: Int): Int {
            val dark = 0xFF121212.toInt()
            val light = 0xFFFFFFFF.toInt()
            return if (EditorTheme.contrast(dark, bg) >= EditorTheme.contrast(light, bg)) {
                dark
            } else {
                light
            }
        }

        fun from(theme: EditorTheme, palette: OpenManagerPalette?): EditorSearchBarColors =
            if (palette != null) {
                resolve(
                    theme = theme,
                    isAppTheme = theme.id == EditorTheme.APP_ID,
                    isAppDark = palette.isDark,
                    isAppAmoled = palette.isAmoled,
                    appBottomBarBg = palette.bottomBarBg,
                    appCardBg = palette.cardBg,
                    appDivider = palette.dividerLineColor,
                    appTextPrimary = palette.textPrimary,
                    appTextSecondary = palette.textSecondary,
                    appIconTint = palette.iconTint,
                    appAccent = palette.accentColor
                )
            } else {
                resolve(theme = theme)
            }

        fun resolve(
            theme: EditorTheme,
            isAppTheme: Boolean = theme.id == EditorTheme.APP_ID,
            isAppDark: Boolean = EditorTheme.luminance(theme.backgroundColor) < 0.5,
            isAppAmoled: Boolean = false,
            appBottomBarBg: Int = theme.gutterColor,
            appCardBg: Int = theme.backgroundColor,
            appDivider: Int = theme.gutterDividerColor,
            appTextPrimary: Int = theme.textColor,
            appTextSecondary: Int = theme.commentColor,
            appIconTint: Int = theme.textColor,
            appAccent: Int = theme.gutterCurrentLineColor,
            appOnAccent: Int = contrastOn(appAccent)
        ): EditorSearchBarColors {
            if (isAppTheme) {
                val panelBg = if (isAppAmoled) 0xFF000000.toInt() else appBottomBarBg
                val rawInputBg = when {
                    isAppAmoled -> 0xFF141414.toInt()
                    !isAppDark -> 0xFFFFFFFF.toInt()
                    else -> appCardBg
                }
                val inputBg = if (rawInputBg == panelBg) {
                    EditorTheme.blend(panelBg, appTextPrimary, 0.07f)
                } else {
                    rawInputBg
                }
                val dividerColor = if (isAppAmoled) 0xFF262626.toInt() else appDivider
                val inputBorderColor = when {
                    isAppAmoled -> 0xFF2E2E2E.toInt()
                    !isAppDark -> 0xFFD0D5DD.toInt()
                    else -> EditorTheme.blend(panelBg, appTextPrimary, 0.16f)
                }
                val pillInactiveBg = EditorTheme.blend(
                    panelBg,
                    appTextPrimary,
                    if (isAppDark) 0.09f else 0.06f
                )
                return EditorSearchBarColors(
                    panelBg = panelBg,
                    dividerColor = dividerColor,
                    inputBg = inputBg,
                    inputBorderColor = inputBorderColor,
                    textPrimary = appTextPrimary,
                    textSecondary = appTextSecondary,
                    iconTint = appIconTint,
                    accentBg = appAccent,
                    onAccentText = appOnAccent,
                    pillInactiveBg = pillInactiveBg,
                    pillInactiveBorder = inputBorderColor
                )
            }
            val pillInactiveBg = EditorTheme.blend(theme.gutterColor, theme.textColor, 0.08f)
            return EditorSearchBarColors(
                panelBg = theme.gutterColor,
                dividerColor = theme.gutterDividerColor,
                inputBg = theme.backgroundColor,
                inputBorderColor = theme.gutterDividerColor,
                textPrimary = theme.textColor,
                textSecondary = theme.commentColor,
                iconTint = theme.textColor,
                accentBg = theme.gutterCurrentLineColor,
                onAccentText = contrastOn(theme.gutterCurrentLineColor),
                pillInactiveBg = pillInactiveBg,
                pillInactiveBorder = theme.gutterDividerColor
            )
        }
    }
}
