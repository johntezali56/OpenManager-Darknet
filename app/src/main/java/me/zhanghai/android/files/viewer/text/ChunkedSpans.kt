/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.Spans
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * Colors of a document too large to color at once (a big source file, a part of a file opened in
 * parts): the text is cut at [chunkStarts], lines where no token spans the cut (see
 * [FastSyntaxScanner.safeLineStarts]), and a part is scanned only when the editor draws one of
 * its lines, from the editor's own text. A few parts are kept, so memory does not grow with the
 * file. Before, such a document was shown plain: all of it in the text color.
 *
 * Read on the UI thread, where the editor draws and edits [content].
 */
internal class ChunkedSpans(
    private val lines: Int,
    private val chunkStarts: IntArray,
    private val language: SyntaxLanguage,
    private val theme: EditorTheme,
    private val content: () -> Content?,
    private val styleOf: (FastSyntaxScanner.SyntaxToken) -> Long
) : Spans {

    private val normal = EditorColorScheme.TEXT_NORMAL.toLong()
    private val plainLine: List<Span> = listOf(Span.obtain(0, normal))

    /** Spans per line of the parts scanned last, by part index (least recently used first). */
    private val cache = object : LinkedHashMap<Int, Array<List<Span>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Array<List<Span>>>?): Boolean =
            size > MAX_CACHED_PARTS
    }

    // An edit is drawn before the new analysis arrives: scan the parts again from the new text.
    override fun adjustOnInsert(start: CharPosition, end: CharPosition) = synchronized(cache) { cache.clear() }

    override fun adjustOnDelete(start: CharPosition, end: CharPosition) = synchronized(cache) { cache.clear() }

    override fun read(): Spans.Reader = object : Spans.Reader {
        private var current: List<Span> = plainLine

        override fun moveToLine(line: Int) {
            current = if (line < 0) plainLine else spansOn(line)
        }

        override fun getSpanCount(): Int = current.size

        override fun getSpanAt(index: Int): Span = current[index]

        override fun getSpansOnLine(line: Int): List<Span> = spansOn(line)
    }

    override fun supportsModify(): Boolean = false

    override fun modify(): Spans.Modifier = throw UnsupportedOperationException("Parts are scanned when drawn")

    override fun getLineCount(): Int = lines

    private fun spansOn(line: Int): List<Span> {
        val text = content() ?: return plainLine
        val lineCount = text.lineCount
        if (line < 0 || line >= lineCount) return plainLine
        var part = chunkStarts.binarySearch(line)
        if (part < 0) part = -part - 2
        if (part < 0) return plainLine
        val first = chunkStarts[part]
        // A part too long to scan here is cached empty: its lines are plain.
        val spans = synchronized(cache) { cache[part] } ?: (scanPart(text, part, first, lineCount) ?: emptyArray()).also {
            synchronized(cache) { cache[part] = it }
        }
        return spans.getOrNull(line - first) ?: plainLine
    }

    /** Spans of each line of part [part] (lines from [first] to the next part's first line). */
    private fun scanPart(text: Content, part: Int, first: Int, lineCount: Int): Array<List<Span>>? {
        val end = (if (part + 1 < chunkStarts.size) chunkStarts[part + 1] else lineCount).coerceIn(first + 1, lineCount)
        val builder = StringBuilder()
        var hugeLines: BooleanArray? = null
        for (l in first until end) {
            if (l > first) builder.append('\n')
            // A huge line (inline base64, minified script) is left out and drawn plain: the
            // lines around it keep their colors (a861).
            if (text.getColumnCount(l) > FastSyntaxScanner.HUGE_LINE_CHARS) {
                (hugeLines ?: BooleanArray(end - first).also { hugeLines = it })[l - first] = true
                continue
            }
            builder.append(text.getLine(l))
            // A part with no cut for a long way (one huge comment): plain, not a long scan here.
            if (builder.length > MAX_PART_CHARS) return null
        }
        val tokens = FastSyntaxScanner.scanPart(builder, language, theme)
        val sorted = if (tokens.zipWithNext().all { (a, b) -> a.start <= b.start }) tokens else tokens.sortedBy { it.start }
        val spans = spansPerLine(builder, sorted, end - first)
        hugeLines?.let { huge -> for (i in huge.indices) if (huge[i]) spans[i] = plainLine }
        return spans
    }

    /** [tokens] of [text] ([lineCount] lines joined by '\n') as each line's spans. */
    private fun spansPerLine(
        text: CharSequence, tokens: List<FastSyntaxScanner.SyntaxToken>, lineCount: Int
    ): Array<List<Span>> {
        val perLine = Array(lineCount) { ArrayList<Span>(4) }
        perLine[0].add(Span.obtain(0, normal))
        var line = 0
        var lineStart = 0
        var pos = 0
        var active = normal
        fun add(column: Int, style: Long) {
            val spans = perLine[line]
            val last = spans[spans.size - 1]
            if (last.style == style) return
            if (last.column == column) last.style = style else spans.add(Span.obtain(column, style))
        }
        // A token over several lines (a block comment) starts each of its lines in its color.
        fun advance(to: Int) {
            val target = to.coerceAtMost(text.length)
            while (pos < target) {
                if (text[pos] == '\n' && line + 1 < lineCount) {
                    line++
                    lineStart = pos + 1
                    perLine[line].add(Span.obtain(0, active))
                }
                pos++
            }
        }
        for (token in tokens) {
            if (token.start < pos || token.end <= token.start || token.end > text.length) continue
            advance(token.start)
            val style = styleOf(token)
            active = style
            add(token.start - lineStart, style)
            advance(token.end)
            active = normal
            add(token.end - lineStart, normal)
        }
        advance(text.length)
        @Suppress("UNCHECKED_CAST")
        return perLine as Array<List<Span>>
    }

    companion object {
        /** About this many characters per part: scanned on the UI thread in a millisecond or two. */
        const val PART_CHARS = 32 * 1024
        private const val MAX_PART_CHARS = 512 * 1024
        private const val MAX_CACHED_PARTS = 8
    }
}
