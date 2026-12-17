/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager

object TextEditorSettings {
    private const val PREF_FONT_SIZE = "text_editor_font_size"
    private const val PREF_WORD_WRAP = "text_editor_word_wrap"
    private const val PREF_SHOW_LINE_NUMBERS = "text_editor_show_line_numbers"
    private const val PREF_SHOW_INVISIBLES = "text_editor_show_invisibles"
    private const val PREF_THEME = "text_editor_theme"
    private const val PREF_SHOW_WRAP_ARROWS = "text_editor_show_wrap_arrows"
    private const val PREF_HIGHLIGHT_CURRENT_LINE = "text_editor_highlight_current_line"
    private const val PREF_SYNTAX_HIGHLIGHTING = "text_editor_syntax_highlighting"
    private const val PREF_SHOW_SYMBOL_BAR = "text_editor_show_symbol_bar"
    private const val PREF_AUTO_INDENT = "text_editor_auto_indent"
    private const val PREF_AUTO_CLOSE_PAIRS = "text_editor_auto_close_pairs"
    private const val PREF_AUTO_COMPLETE = "text_editor_auto_complete"
    private const val PREF_PINCH_TO_ZOOM = "text_editor_pinch_to_zoom"
    private const val PREF_READ_ONLY_DEFAULT = "text_editor_read_only_default"
    private const val PREF_CONFIRM_ON_EXIT = "text_editor_confirm_on_exit"
    private const val PREF_BACKUP_ON_SAVE = "text_editor_backup_on_save"
    private const val PREF_AXML_ID2NAME = "text_editor_axml_id2name"
    private const val PREF_LAST_SEARCH_QUERY = "text_editor_last_search_query"
    private const val PREF_LAST_REPLACE_TEXT = "text_editor_last_replace_text"
    private const val PREF_SEARCH_CASE_SENSITIVE = "text_editor_search_case_sensitive"
    private const val PREF_SEARCH_WHOLE_WORD = "text_editor_search_whole_word"
    private const val PREF_SEARCH_REGEX = "text_editor_search_regex"

    const val DEFAULT_FONT_SIZE = 14f
    const val MIN_FONT_SIZE = 8f
    const val MAX_FONT_SIZE = 38f

    fun getFontSize(context: Context): Float {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getFloat(PREF_FONT_SIZE, DEFAULT_FONT_SIZE).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
    }

    fun setFontSize(context: Context, size: Float) {
        val clamped = size.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putFloat(PREF_FONT_SIZE, clamped)
        }
    }

    fun isWordWrap(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_WORD_WRAP, true)
    }

    fun setWordWrap(context: Context, wrap: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_WORD_WRAP, wrap)
        }
    }

    fun isShowLineNumbers(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_SHOW_LINE_NUMBERS, true)
    }

    fun setShowLineNumbers(context: Context, show: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SHOW_LINE_NUMBERS, show)
        }
    }

    fun isShowInvisibles(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_SHOW_INVISIBLES, false)

    fun setShowInvisibles(context: Context, show: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SHOW_INVISIBLES, show)
        }
    }

    fun getTheme(context: Context): EditorTheme {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        // The app's own theme unless one of the fixed themes was picked.
        val id = sp.getString(PREF_THEME, EditorTheme.APP_ID) ?: EditorTheme.APP_ID
        // With the colors the user set over it (MT's editor colors).
        return EditorTheme.fromId(context, id).withOverrides(getColorOverrides(context))
    }

    fun setTheme(context: Context, theme: EditorTheme) = setThemeId(context, theme.id)

    fun setThemeId(context: Context, id: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putString(PREF_THEME, id)
        }
    }

    fun isShowWrapArrows(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_SHOW_WRAP_ARROWS, true)
    }

    fun setShowWrapArrows(context: Context, show: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SHOW_WRAP_ARROWS, show)
        }
    }

    fun isHighlightCurrentLine(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_HIGHLIGHT_CURRENT_LINE, true)
    }

    fun setHighlightCurrentLine(context: Context, highlight: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_HIGHLIGHT_CURRENT_LINE, highlight)
        }
    }

    fun isSyntaxHighlighting(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_SYNTAX_HIGHLIGHTING, true)
    }

    fun setSyntaxHighlighting(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SYNTAX_HIGHLIGHTING, enabled)
        }
    }

    fun isShowSymbolBar(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_SHOW_SYMBOL_BAR, true)
    }

    fun setShowSymbolBar(context: Context, show: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SHOW_SYMBOL_BAR, show)
        }
    }

    fun isAutoIndent(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_AUTO_INDENT, true)
    }

    fun setAutoIndent(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_AUTO_INDENT, enabled)
        }
    }

    fun isAutoClosePairs(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_AUTO_CLOSE_PAIRS, true)
    }

    fun setAutoClosePairs(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_AUTO_CLOSE_PAIRS, enabled)
        }
    }

    /** MT-style suggestions while typing XML/Smali. On by default. */
    fun isAutoComplete(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_AUTO_COMPLETE, true)
    }

    fun setAutoComplete(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_AUTO_COMPLETE, enabled)
        }
    }

    fun isPinchToZoom(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_PINCH_TO_ZOOM, true)
    }

    fun setPinchToZoom(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_PINCH_TO_ZOOM, enabled)
        }
    }

    fun isReadOnlyDefault(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_READ_ONLY_DEFAULT, false)
    }

    fun setReadOnlyDefault(context: Context, readOnly: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_READ_ONLY_DEFAULT, readOnly)
        }
    }

    fun isConfirmOnExit(context: Context): Boolean {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return sp.getBoolean(PREF_CONFIRM_ON_EXIT, true)
    }

    fun setConfirmOnExit(context: Context, confirm: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_CONFIRM_ON_EXIT, confirm)
        }
    }

    /** MT's "Backup on save": the file as it was is kept next to it as name.bak. Off by default. */
    fun isBackupOnSave(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_BACKUP_ON_SAVE, false)

    fun setBackupOnSave(context: Context, backup: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_BACKUP_ON_SAVE, backup)
        }
    }

    /** Translates binary AXML resource IDs (@0x7F...) to @type/name via resources.arsc. */
    fun isAxmlId2Name(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_AXML_ID2NAME, true)

    fun setAxmlId2Name(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_AXML_ID2NAME, enabled)
        }
    }

    fun getLastSearchQuery(context: Context): String =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(PREF_LAST_SEARCH_QUERY, "") ?: ""

    fun setLastSearchQuery(context: Context, query: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putString(PREF_LAST_SEARCH_QUERY, query)
        }
    }

    fun getLastReplaceText(context: Context): String =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(PREF_LAST_REPLACE_TEXT, "") ?: ""

    fun setLastReplaceText(context: Context, text: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putString(PREF_LAST_REPLACE_TEXT, text)
        }
    }

    fun isSearchCaseSensitive(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(PREF_SEARCH_CASE_SENSITIVE, false)

    fun setSearchCaseSensitive(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SEARCH_CASE_SENSITIVE, enabled)
        }
    }

    fun isSearchWholeWord(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(PREF_SEARCH_WHOLE_WORD, false)

    fun setSearchWholeWord(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SEARCH_WHOLE_WORD, enabled)
        }
    }

    fun isSearchRegex(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(PREF_SEARCH_REGEX, false)

    fun setSearchRegex(context: Context, enabled: Boolean) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(PREF_SEARCH_REGEX, enabled)
        }
    }

    private const val PREF_PART_SIZE = "text_editor_part_size"

    /** Size of one part of a file too big to open whole (see [TextFilePages]). */
    fun getPartSize(context: Context): Long {
        val size = PreferenceManager.getDefaultSharedPreferences(context)
            .getLong(PREF_PART_SIZE, TextFilePages.DEFAULT_PART_SIZE)
        return if (size in TextFilePages.PART_SIZES) size else TextFilePages.DEFAULT_PART_SIZE
    }

    fun setPartSize(context: Context, size: Long) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putLong(PREF_PART_SIZE, size)
        }
    }

    private const val PREF_FLOATING_ACTIONS = "text_editor_floating_actions"

    /** Extra buttons of the floating selection menu (see [OmTextActionWindow]); all by default. */
    fun getFloatingActions(context: Context): Set<String> =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getStringSet(PREF_FLOATING_ACTIONS, null)?.toSet() ?: OmTextActionWindow.DEFAULT_ENABLED

    fun setFloatingActions(context: Context, actions: Set<String>) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putStringSet(PREF_FLOATING_ACTIONS, actions.toSet())
        }
    }

    private const val PREF_FLOATING_HIDDEN_BASE = "text_editor_floating_hidden_base"

    /** sora's own buttons of the floating menu turned off (none by default). */
    fun getHiddenBaseActions(context: Context): Set<String> =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getStringSet(PREF_FLOATING_HIDDEN_BASE, null)?.toSet() ?: emptySet()

    fun setHiddenBaseActions(context: Context, actions: Set<String>) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putStringSet(PREF_FLOATING_HIDDEN_BASE, actions.toSet())
        }
    }

    // Font, line spacing and colors (MT Manager's editor appearance settings).

    const val FONT_MONO = "mono"
    const val FONT_MT = "mt"
    const val FONT_SYSTEM_MONO = "system_mono"
    const val FONT_SANS = "sans"
    const val FONT_SERIF = "serif"
    const val FONT_CUSTOM = "custom"
    val FONTS = listOf(FONT_MONO, FONT_MT, FONT_SYSTEM_MONO, FONT_SANS, FONT_SERIF, FONT_CUSTOM)

    private const val PREF_FONT = "text_editor_font"
    private const val PREF_LINE_SPACING = "text_editor_line_spacing"
    private const val PREF_COLOR_PREFIX = "text_editor_color_"
    private const val CUSTOM_FONT_FILE = "editor_font.ttf"

    const val DEFAULT_LINE_SPACING = 1.1f
    val LINE_SPACINGS = floatArrayOf(1.0f, 1.1f, 1.25f, 1.4f, 1.6f, 1.8f, 2.0f)

    fun getFont(context: Context): String {
        val font = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_FONT, FONT_MONO)
        return if (font in FONTS && (font != FONT_CUSTOM || customFontFile(context).isFile)) font!! else FONT_MONO
    }

    fun setFont(context: Context, font: String) {
        PreferenceManager.getDefaultSharedPreferences(context).edit { putString(PREF_FONT, font) }
    }

    /** The .ttf/.otf the user picked, copied into the app's own files. */
    fun customFontFile(context: Context): java.io.File = java.io.File(context.filesDir, CUSTOM_FONT_FILE)

    fun getLineSpacing(context: Context): Float =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getFloat(PREF_LINE_SPACING, DEFAULT_LINE_SPACING).coerceIn(1.0f, 2.0f)

    fun setLineSpacing(context: Context, spacing: Float) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putFloat(PREF_LINE_SPACING, spacing.coerceIn(1.0f, 2.0f))
        }
    }

    /** Colors set over the theme, by [EditorTheme.ColorRole] key. */
    fun getColorOverrides(context: Context): Map<String, Int> {
        val sp = PreferenceManager.getDefaultSharedPreferences(context)
        return EditorTheme.ColorRole.entries.mapNotNull { role ->
            val key = PREF_COLOR_PREFIX + role.key
            if (sp.contains(key)) role.key to sp.getInt(key, 0) else null
        }.toMap()
    }

    fun setColorOverride(context: Context, role: EditorTheme.ColorRole, color: Int?) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            if (color == null) remove(PREF_COLOR_PREFIX + role.key) else putInt(PREF_COLOR_PREFIX + role.key, color)
        }
    }

    fun clearColorOverrides(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            EditorTheme.ColorRole.entries.forEach { remove(PREF_COLOR_PREFIX + it.key) }
        }
    }
}
