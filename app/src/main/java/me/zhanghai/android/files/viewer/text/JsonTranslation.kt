/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

/**
 * The text values of a JSON file (a language file such as es.json) with their key paths and
 * where they are in the text, for the translation mode. Only the edited values are written back,
 * each in place: keys, order, spacing, escapes of the untouched values and comments-free layout
 * stay byte for byte as they were.
 */
object JsonTranslation {

    /** A string value: [key] such as "menu.file.open" or "items[2].title", [start]..[end] its quoted token. */
    data class Entry(val key: String, val start: Int, val end: Int, val value: String)

    class ParseException(message: String, val offset: Int) : Exception("$message (offset $offset)")

    /**
     * The translation language a file's name stands for, as an online translator spells it:
     * `vi.json` → `vi`, `zh_CN.json` → `zh-CN`, `pt-BR.json` → `pt`, `in.json` → `id`. Null when
     * the name is not a language code.
     */
    fun targetLangFromFileName(name: String): String? {
        val base = name.substringBeforeLast('.')
        val match = Regex("""([A-Za-z]{2,3})(?:[-_]r?([A-Za-z]{2,4}))?""").matchEntire(base) ?: return null
        val lang = match.groupValues[1].lowercase()
        val region = match.groupValues[2].lowercase()
        return when (lang) {
            "zh" -> if (region in setOf("tw", "hk", "mo", "hant")) "zh-TW" else "zh-CN"
            "in" -> "id"
            "iw" -> "he"
            else -> lang
        }
    }

    fun scan(text: String): List<Entry> {
        val out = ArrayList<Entry>()
        val parser = Parser(text, out)
        parser.skipWs()
        if (parser.pos < text.length && text[parser.pos] == '﻿') {
            parser.pos++
            parser.skipWs()
        }
        parser.value("")
        parser.skipWs()
        if (parser.pos != text.length) throw ParseException("unexpected text after the JSON", parser.pos)
        return out
    }

    /** [text] with the values in [changes] (entry index to new value) written in place. */
    fun apply(text: String, entries: List<Entry>, changes: Map<Int, String>): String {
        if (changes.isEmpty()) return text
        val sb = StringBuilder(text.length + 64)
        var last = 0
        for ((index, entry) in entries.withIndex()) {
            val value = changes[index] ?: continue
            if (value == entry.value) continue
            sb.append(text, last, entry.start)
            sb.append(encode(value))
            last = entry.end
        }
        sb.append(text, last, text.length)
        return sb.toString()
    }

    fun encode(value: String): String = buildString(value.length + 2) {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private class Parser(val s: String, val out: MutableList<Entry>) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) pos++
        }

        fun value(path: String) {
            skipWs()
            if (pos >= s.length) throw ParseException("unexpected end", pos)
            when (s[pos]) {
                '{' -> obj(path)
                '[' -> array(path)
                '"' -> {
                    val start = pos
                    val v = string()
                    out += Entry(path, start, pos, v)
                }
                else -> literal()
            }
        }

        private fun obj(path: String) {
            pos++
            skipWs()
            if (peek() == '}') { pos++; return }
            while (true) {
                skipWs()
                if (peek() != '"') throw ParseException("expected a key", pos)
                val key = string()
                skipWs()
                if (peek() != ':') throw ParseException("expected ':'", pos)
                pos++
                value(if (path.isEmpty()) key else "$path.$key")
                skipWs()
                when (peek()) {
                    ',' -> {
                        pos++
                        skipWs()
                        if (peek() == '}') { pos++; return } // trailing comma
                    }
                    '}' -> { pos++; return }
                    else -> throw ParseException("expected ',' or '}'", pos)
                }
            }
        }

        private fun array(path: String) {
            pos++
            skipWs()
            if (peek() == ']') { pos++; return }
            var i = 0
            while (true) {
                value("$path[$i]")
                i++
                skipWs()
                when (peek()) {
                    ',' -> {
                        pos++
                        skipWs()
                        if (peek() == ']') { pos++; return }
                    }
                    ']' -> { pos++; return }
                    else -> throw ParseException("expected ',' or ']'", pos)
                }
            }
        }

        private fun literal() {
            val start = pos
            while (pos < s.length && s[pos] !in ",}] \n\r\t") pos++
            val word = s.substring(start, pos)
            if (word.isEmpty() || !(word == "true" || word == "false" || word == "null" ||
                    word.matches(Regex("""-?\d+(\.\d+)?([eE][+-]?\d+)?""")))
            ) {
                throw ParseException("unexpected '${word.take(20)}'", start)
            }
        }

        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'

        /** Reads a quoted string at [pos] and returns it decoded; [pos] ends after the closing quote. */
        fun string(): String {
            val open = pos
            pos++
            val sb = StringBuilder()
            while (true) {
                if (pos >= s.length) throw ParseException("unterminated string", open)
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) throw ParseException("unterminated string", open)
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw ParseException("bad \\u escape", pos)
                                val code = s.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: throw ParseException("bad \\u escape", pos)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw ParseException("bad escape \\$e", pos - 1)
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }
    }
}
