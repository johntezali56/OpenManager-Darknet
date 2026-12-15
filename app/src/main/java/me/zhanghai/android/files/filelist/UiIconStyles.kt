/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.annotation.DrawableRes
import me.zhanghai.android.files.R
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

/**
 * The style of the app's own icons: the side bar entries and the bottom bar buttons.
 * Classic draws glyphs on round theme-tinted badges. 3D and Modern (3.0.4) swap in full-color
 * objects from tools/icons/gen_ui_icons.py without a badge.
 * Simple (3.6.2) uses background-free crafted duotone objects (tools/icons/gen_simple_ui_icons.py)
 * aligned with the monochrome/graphite Duotone pack and keeping their own colors without a tile.
 * Linear (3.0.8) uses Lucide's icons (tools/icons/gen_lucide_styles.py, ISC): 2 dp monochrome
 * strokes tinted with the theme's accent or icon color, without a badge.
 */
object UiIconStyles {

    const val CLASSIC = 0
    const val THREE_D = 1
    const val MODERN = 2
    const val SIMPLE = 3
    const val LINEAR = 4

    fun parse(value: String?): Int = when (value?.trim()) {
        "1" -> THREE_D
        "2" -> MODERN
        "3" -> SIMPLE
        "4" -> LINEAR
        else -> CLASSIC
    }

    val current: Int get() = parse(Settings.UI_ICON_STYLE.valueCompat)

    /** Side bar row -> [Classic, 3D, Modern, Simple, Linear]. */
    private val DRAWER: Map<Int, IntArray> = mapOf(
        R.id.drawerItemRoot to intArrayOf(R.drawable.device_icon_white_24dp, R.drawable.ui3d_root, R.drawable.uimodern_root, R.drawable.uisimple_root, R.drawable.uilucide_root),
        R.id.drawerItemInternal to intArrayOf(R.drawable.sd_card_icon_white_24dp, R.drawable.ui3d_internal, R.drawable.uimodern_internal, R.drawable.uisimple_internal, R.drawable.uilucide_internal),
        R.id.drawerItemDownloads to intArrayOf(R.drawable.download_icon_white_24dp, R.drawable.ui3d_downloads, R.drawable.uimodern_downloads, R.drawable.uisimple_downloads, R.drawable.uilucide_downloads),
        R.id.drawerItemAndroidData to intArrayOf(R.drawable.directory_icon_white_24dp, R.drawable.ui3d_androiddata, R.drawable.uimodern_androiddata, R.drawable.uisimple_androiddata, R.drawable.uilucide_androiddata),
        R.id.drawerItemAddStorage to intArrayOf(R.drawable.add_icon_white_24dp, R.drawable.ui3d_addstorage, R.drawable.uimodern_addstorage, R.drawable.uisimple_addstorage, R.drawable.uilucide_addstorage),
        R.id.drawerItemApktool to intArrayOf(R.drawable.ic_apktool, R.drawable.ui3d_apktool, R.drawable.uimodern_apktool, R.drawable.uisimple_apktool, R.drawable.uilucide_apktool),
        R.id.drawerItemInstalledApps to intArrayOf(R.drawable.ic_apps_white_24dp, R.drawable.ui3d_installedapps, R.drawable.uimodern_installedapps, R.drawable.uisimple_installedapps, R.drawable.uilucide_installedapps),
        R.id.drawerItemRunningApps to intArrayOf(R.drawable.ic_running_apps_white_24dp, R.drawable.ui3d_runningapps, R.drawable.uimodern_runningapps, R.drawable.uisimple_runningapps, R.drawable.uilucide_runningapps),
        R.id.drawerItemTextEditor to intArrayOf(R.drawable.file_text_icon, R.drawable.ui3d_texteditor, R.drawable.uimodern_texteditor, R.drawable.uisimple_texteditor, R.drawable.uilucide_texteditor),
        R.id.drawerItemTerminal to intArrayOf(R.drawable.terminal_icon_white_24dp, R.drawable.ui3d_terminal, R.drawable.uimodern_terminal, R.drawable.uisimple_terminal, R.drawable.uilucide_terminal),
        R.id.drawerItemConnections to intArrayOf(R.drawable.ic_conn_hub, R.drawable.ui3d_connections, R.drawable.uimodern_connections, R.drawable.uisimple_connections, R.drawable.uilucide_connections),
        R.id.drawerItemRecycleBin to intArrayOf(R.drawable.delete_icon_white_24dp, R.drawable.ui3d_recyclebin, R.drawable.uimodern_recyclebin, R.drawable.uisimple_recyclebin, R.drawable.uilucide_recyclebin),
    )

    /** Bottom bar button -> [Classic, 3D, Modern, Simple, Linear]. */
    private val BAR: Map<Int, IntArray> = mapOf(
        R.id.btnBottomBack to intArrayOf(R.drawable.arrow_back_chevron_white_24dp, R.drawable.ui3d_bar_back, R.drawable.uimodern_bar_back, R.drawable.uisimple_bar_back, R.drawable.uilucide_bar_back),
        R.id.btnBottomForward to intArrayOf(R.drawable.arrow_forward_chevron_white_24dp, R.drawable.ui3d_bar_forward, R.drawable.uimodern_bar_forward, R.drawable.uisimple_bar_forward, R.drawable.uilucide_bar_forward),
        R.id.btnBottomAdd to intArrayOf(R.drawable.add_icon_white_24dp, R.drawable.ui3d_bar_add, R.drawable.uimodern_bar_add, R.drawable.uisimple_bar_add, R.drawable.uilucide_bar_add),
        R.id.btnBottomSwap to intArrayOf(R.drawable.ic_mt_swap, R.drawable.ui3d_bar_swap, R.drawable.uimodern_bar_swap, R.drawable.uisimple_bar_swap, R.drawable.uilucide_bar_swap),
        R.id.btnBottomHome to intArrayOf(R.drawable.home_icon_white_24dp, R.drawable.ui3d_bar_home, R.drawable.uimodern_bar_home, R.drawable.uisimple_bar_home, R.drawable.uilucide_bar_home),
    )

    val drawerRows: Set<Int> get() = DRAWER.keys
    val barButtons: Set<Int> get() = BAR.keys

    /** The side bar icon of [rowId] in [style]; null when the row has none. */
    @DrawableRes
    fun drawerIcon(rowId: Int, style: Int): Int? = DRAWER[rowId]?.get(column(style))

    /** The bottom bar icon of [buttonId] in [style]; null when the button has none. */
    @DrawableRes
    fun barIcon(buttonId: Int, style: Int): Int? = BAR[buttonId]?.get(column(style))

    private fun column(style: Int): Int = when (style) {
        THREE_D, MODERN, SIMPLE, LINEAR -> style
        else -> CLASSIC
    }

    /** Whether [style] draws monochrome icons the app tints (Linear), with no badge behind. */
    fun isTintedLineStyle(style: Int): Boolean = style == LINEAR

    /** Whether [style] draws the classic glyphs on round badges, tinted by the theme. */
    fun usesClassicGlyphs(style: Int): Boolean = style == CLASSIC
}
