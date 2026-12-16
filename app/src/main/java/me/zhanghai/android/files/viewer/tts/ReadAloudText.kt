/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.tts

/**
 * Text prepared for reading aloud (ag14378883133075338, a868): paragraphs out of extracted text,
 * paragraphs cut into pieces the speech engine accepts, and the language the text is written in.
 * Pure, so it is tested without a device.
 */
object ReadAloudText {

    /** Pieces stay short so speaking starts quickly and Pause/Resume repeats little. */
    const val DEFAULT_CHUNK_LENGTH = 600

    private val PARAGRAPH_BREAK = Regex("\n[ \t 　]*\n+")
    private val SPACES = Regex("[\\s 　]+")

    /**
     * Paragraphs of [text]: blank lines separate them; single line breaks inside one (lines of a
     * PDF page) become spaces, a word broken with a hyphen at the line end is joined back, and
     * CJK lines are joined without a space. Paragraphs without letters or digits are dropped.
     */
    fun paragraphs(text: String): List<String> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        return normalized.split(PARAGRAPH_BREAK).mapNotNull { block ->
            joinLines(block).takeIf { hasWords(it) }
        }
    }

    /** One paragraph's lines as one line. */
    fun joinLines(block: String): String {
        val sb = StringBuilder()
        for (rawLine in block.split('\n')) {
            val line = rawLine.replace(SPACES, " ").trim()
            if (line.isEmpty()) continue
            if (sb.isEmpty()) {
                sb.append(line)
                continue
            }
            val last = sb[sb.length - 1]
            val first = line[0]
            when {
                // "приме-\nр" / "exam-\nple": the hyphen only broke the word.
                last == '-' && sb.length >= 2 && sb[sb.length - 2].isLetter() && first.isLowerCase() -> {
                    sb.setLength(sb.length - 1)
                    sb.append(line)
                }
                isCjk(last) && isCjk(first) -> sb.append(line)
                else -> sb.append(' ').append(line)
            }
        }
        return sb.toString()
    }

    /**
     * [paragraph] cut into pieces of at most [maxLength] characters: whole sentences when they
     * fit, else at a comma or a space, and only as a last resort in the middle of a word.
     */
    fun chunks(paragraph: String, maxLength: Int = DEFAULT_CHUNK_LENGTH): List<String> {
        require(maxLength >= 2)
        val text = paragraph.replace(SPACES, " ").trim()
        if (text.isEmpty()) return emptyList()
        if (text.length <= maxLength) return listOf(text)
        val result = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            val piece = current.toString().trim()
            if (piece.isNotEmpty()) result += piece
            current.setLength(0)
        }
        for (sentence in sentences(text)) {
            if (current.length + sentence.length <= maxLength) {
                current.append(sentence)
                continue
            }
            flush()
            if (sentence.length <= maxLength) {
                current.append(sentence)
            } else {
                splitLong(sentence, maxLength).forEach { result += it }
            }
        }
        flush()
        return result
    }

    /** Sentences of [text], each with its end mark, closing quotes and following space. */
    fun sentences(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val fullWidth = c in FULL_WIDTH_ENDS
            if (c in SENTENCE_ENDS || fullWidth) {
                var end = i + 1
                while (end < text.length && (text[end] in SENTENCE_ENDS || text[end] in FULL_WIDTH_ENDS ||
                        text[end] in CLOSERS)) {
                    end++
                }
                // "3.5" or "e.g.x" is not the end of a sentence; CJK marks need no space after.
                val atBreak = end >= text.length || text[end] == ' ' || fullWidth
                if (atBreak) {
                    while (end < text.length && text[end] == ' ') end++
                    result += text.substring(start, end)
                    start = end
                    i = end
                    continue
                }
                i = end
                continue
            }
            i++
        }
        if (start < text.length) result += text.substring(start)
        return result
    }

    private fun splitLong(sentence: String, maxLength: Int): List<String> {
        val result = mutableListOf<String>()
        var rest = sentence.trim()
        while (rest.length > maxLength) {
            val window = rest.substring(0, maxLength)
            var cut = window.indexOfLast { it in SOFT_BREAKS }.let { if (it >= maxLength / 3) it + 1 else -1 }
            if (cut < 0) cut = window.lastIndexOf(' ').let { if (it >= maxLength / 3) it + 1 else -1 }
            if (cut < 0) {
                cut = maxLength
                // Never between the two halves of a surrogate pair (emoji, rare CJK).
                if (Character.isHighSurrogate(rest[cut - 1])) cut--
            }
            val piece = rest.substring(0, cut).trim()
            if (piece.isNotEmpty()) result += piece
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) result += rest
        return result
    }

    /**
     * The language to ask the speech engine for, from the script most of [text] is written in:
     * Cyrillic → `ru`, Han → `zh` (with kana → `ja`), Hangul → `ko`… `null` for Latin and
     * anything else, which keeps the engine's own language (Latin cannot tell en from es).
     */
    fun languageTag(text: String): String? {
        var latin = 0
        val counts = HashMap<String, Int>()
        var kana = 0
        var index = 0
        var seen = 0
        while (index < text.length && seen < LANGUAGE_SAMPLE) {
            val cp = text.codePointAt(index)
            index += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            seen++
            val tag = when (cp) {
                in 0x0041..0x024F, in 0x1E00..0x1EFF -> { latin++; null }
                in 0x0400..0x052F -> "ru"
                in 0x0370..0x03FF -> "el"
                in 0x0590..0x05FF -> "he"
                in 0x0600..0x06FF, in 0x0750..0x077F -> "ar"
                in 0x0900..0x097F -> "hi"
                in 0x0E00..0x0E7F -> "th"
                in 0x3040..0x30FF, in 0x31F0..0x31FF -> { kana++; "ja" }
                in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> "ko"
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0x20000..0x2A6DF -> "zh"
                else -> null
            }
            if (tag != null) counts[tag] = (counts[tag] ?: 0) + 1
        }
        if (kana > 0 && (counts["zh"] ?: 0) > 0) {
            counts["ja"] = (counts["ja"] ?: 0) + (counts.remove("zh") ?: 0)
        }
        val best = counts.maxByOrNull { it.value } ?: return null
        return if (best.value > latin) best.key else null
    }

    fun hasWords(text: String): Boolean = text.any { it.isLetterOrDigit() }

    private fun isCjk(c: Char): Boolean =
        c in '぀'..'ヿ' || c in '㐀'..'䶿' || c in '一'..'鿿' ||
            c in '가'..'힯' || c in '　'..'〿' || c in '＀'..'￯'

    private const val LANGUAGE_SAMPLE = 2000
    private const val SENTENCE_ENDS = ".!?…"
    private const val FULL_WIDTH_ENDS = "。！？；"
    private const val CLOSERS = "\"'»”’)]}」』）"
    private const val SOFT_BREAKS = ",;:，、；：—"
}
