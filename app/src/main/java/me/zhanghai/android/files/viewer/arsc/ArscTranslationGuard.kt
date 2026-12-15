/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

/**
 * Placeholder/HTML tag protection and non-translatable string heuristics for ARSC translation mode.
 */
object ArscTranslationGuard {

    // Matches:
    //  1) literal "%%"
    //  2) Android printf placeholders (%s, %1$s, %2$d, %.2f, %02X, etc.)
    //  3) ICU / MessageFormat brace placeholders ({0}, {1,number}, etc.)
    //  4) XML/HTML inline tags (<b>, </b>, <br/>, <xliff:g ...>, etc.)
    //  5) Control linebreaks/tabs inside strings (\n, \t)
    private val TOKEN_REGEX = Regex(
        """%%|%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[bcdfghnostxXeEaAsS]|\{\d+(?:,[^}]*)?\}|</?[a-zA-Z][\w:.-]*(?:\s+[^>]*)?/?>|\n|\t"""
    )

    private val PLACEHOLDER_ONLY_REGEX = Regex(
        """%%|%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[bcdfghnostxXeEaAsS]|\{\d+(?:,[^}]*)?\}|</?[a-zA-Z][\w:.-]*(?:\s+[^>]*)?/?>"""
    )

    private val RESTORE_TOKEN_REGEX = Regex("""(?i)\bOMPH\s*(\d+)\s*X\b""")
    private val HEX_COLOR_REGEX = Regex("""^#[0-9a-fA-F]{3,8}$""")
    private val NUMERIC_OR_PUNCT_REGEX = Regex("""^[\d\s.,:;!?+\-*/=()\[\]{}<>~`@#$%^&|\\"'_]+$""")
    private val TECH_EXT_REGEX = Regex("""\.(xml|json|png|jpg|jpeg|webp|svg|ttf|otf|so|dex|arsc|apk|zip|txt|html|css|js)$""", RegexOption.IGNORE_CASE)

    data class ProtectedText(
        val masked: String,
        val tokens: List<String>
    )

    /** Extracts placeholders and inline markup tags (excluding literal `%%`, whitespace) sorted stably. */
    fun extractPlaceholders(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return PLACEHOLDER_ONLY_REGEX.findAll(text)
            .map { it.value }
            .filter { it != "%%" }
            .sorted()
            .toList()
    }

    /** True when [translated] is non-blank and has a different placeholder/tag signature from [source]. */
    fun hasPlaceholderMismatch(source: String, translated: String): Boolean {
        if (translated.isBlank()) return false
        return extractPlaceholders(source) != extractPlaceholders(translated)
    }

    /** Replaces placeholders, HTML tags, newlines and tabs with `OMPH{n}X` tokens before MT requests. */
    fun protect(text: String): ProtectedText {
        if (text.isEmpty()) return ProtectedText("", emptyList())
        val tokens = ArrayList<String>(4)
        val out = StringBuilder(text.length + 16)
        var last = 0
        for (match in TOKEN_REGEX.findAll(text)) {
            if (match.range.first > last) {
                out.append(text, last, match.range.first)
            }
            val tokenIdx = tokens.size
            tokens.add(match.value)
            out.append("OMPH").append(tokenIdx).append('X')
            last = match.range.last + 1
        }
        if (last < text.length) {
            out.append(text, last, text.length)
        }
        return ProtectedText(out.toString(), tokens)
    }

    /**
     * Restores `OMPH{n}X` tokens in [translated]. Returns `null` if any expected token disappeared
     * or an invalid index was injected by the translator.
     */
    fun restore(translated: String, protected: ProtectedText): String? {
        val tokens = protected.tokens
        if (tokens.isEmpty()) return translated
        val seen = HashSet<Int>(tokens.size)
        val out = StringBuilder(translated.length + 16)
        var last = 0
        for (match in RESTORE_TOKEN_REGEX.findAll(translated)) {
            val idx = match.groupValues[1].toIntOrNull() ?: return null
            if (idx !in tokens.indices) return null
            if (match.range.first > last) {
                out.append(translated, last, match.range.first)
            }
            out.append(tokens[idx])
            seen.add(idx)
            last = match.range.last + 1
        }
        if (seen.size != tokens.size) return null
        if (last < translated.length) {
            out.append(translated, last, translated.length)
        }
        return out.toString()
    }

    /**
     * Heuristic filter (MT Manager style) for technical values that generally should not be
     * translated: URLs, file/class paths, hex colors, pure numbers/symbols, placeholder-only text,
     * and identifier-like preference keys.
     */
    fun isLikelyNonTranslatable(key: String, text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (HEX_COLOR_REGEX.matches(trimmed)) return true
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("market://") ||
            lower.startsWith("content://") ||
            lower.startsWith("file://")
        ) {
            return true
        }
        if (NUMERIC_OR_PUNCT_REGEX.matches(trimmed)) return true
        val withoutPlaceholders = PLACEHOLDER_ONLY_REGEX.replace(trimmed, "").trim()
        if (withoutPlaceholders.isEmpty() || NUMERIC_OR_PUNCT_REGEX.matches(withoutPlaceholders)) {
            return true
        }
        if (' ' !in trimmed) {
            if (trimmed.startsWith("/") || trimmed.startsWith("res/") || TECH_EXT_REGEX.containsMatchIn(trimmed)) {
                return true
            }
            if ((trimmed.startsWith("androidx.") || trimmed.startsWith("com.android.") ||
                    trimmed.startsWith("android.") || trimmed.startsWith("java.") ||
                    trimmed.startsWith("me.zhanghai.")) && '.' in trimmed
            ) {
                return true
            }
            if ((key.startsWith("pref_key_") || key.startsWith("key_")) && trimmed == key) {
                return true
            }
            if (trimmed == key && '_' in trimmed && trimmed.any { it.isLetter() }) {
                return true
            }
        }
        return false
    }
}
