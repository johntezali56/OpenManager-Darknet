/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import java.util.Locale

/** The target languages offered by the translation dialog of `http_translate` plugins. */
object OmTranslateLanguages {
    val CODES = listOf("es", "en", "zh-CN", "ru", "id", "pt", "vi", "ja", "ko", "fr", "de")

    private const val PREFS = "om_plugin_translate"
    private const val KEY_TARGET = "target_lang"

    /** [CODES], plus the plugin's own default when it is another language. */
    fun optionsFor(pluginDefault: String?): List<String> {
        val own = pluginDefault?.trim().orEmpty()
        return if (own.isEmpty() || match(own, CODES) != null) CODES else CODES + own
    }

    /** The last language picked if it is still offered, else the plugin's default, else English. */
    fun resolve(saved: String?, pluginDefault: String?): String {
        val options = optionsFor(pluginDefault)
        return match(saved, options) ?: match(pluginDefault, options) ?: "en"
    }

    /** The language's name in that language ("Español", "中文"), as in any language picker. */
    fun displayName(code: String): String {
        val locale = Locale.forLanguageTag(code)
        return locale.getDisplayLanguage(locale).ifEmpty { code }
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }

    fun load(context: Context, pluginDefault: String?): String = resolve(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TARGET, null), pluginDefault
    )

    fun save(context: Context, code: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TARGET, code).apply()
    }

    /** `zh` and `pt-BR` mean the `zh-CN` and `pt` offered; `zh-TW` is a language of its own. */
    private fun match(code: String?, options: List<String>): String? {
        val wanted = code?.trim().orEmpty()
        if (wanted.isEmpty()) return null
        return options.firstOrNull { it.equals(wanted, ignoreCase = true) }
            ?: options.firstOrNull { it.startsWith("$wanted-", ignoreCase = true) }
            ?: options.firstOrNull { '-' !in it && wanted.startsWith("$it-", ignoreCase = true) }
    }
}
