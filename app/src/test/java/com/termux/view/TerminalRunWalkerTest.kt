/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package com.termux.view

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalRow
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.terminal.TextStyle
import com.termux.terminal.WcWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * The renderer splits each row into runs with [TerminalRunWalker] and [TerminalGlyphCache]. These
 * check that the runs are those of the loop it had before, kept here as [OldWalker], on rows of
 * every kind, and count what a frame costs with each: calls to measure text, divisions, and calls
 * and chars handed to the text engine.
 */
class TerminalRunWalkerTest {

    /** A run or a sixel cell, as handed to the painter. */
    private data class Piece(
        val bitmap: Boolean,
        val startColumn: Int,
        val columns: Int,
        val startIndex: Int,
        val chars: Int,
        val measuredWidth: Float,
        val style: Long,
        val insideCursor: Boolean,
        val insideSelection: Boolean,
    )

    private class Recorder : TerminalRunWalker.Runs {
        val pieces = ArrayList<Piece>()

        override fun run(
            startColumn: Int, columns: Int, startIndex: Int, chars: Int, measuredWidth: Float,
            style: Long, insideCursor: Boolean, insideSelection: Boolean
        ) {
            pieces += Piece(false, startColumn, columns, startIndex, chars, measuredWidth, style, insideCursor, insideSelection)
        }

        override fun bitmap(column: Int, style: Long) {
            pieces += Piece(true, column, 1, 0, 0, 0f, style, false, false)
        }
    }

    /**
     * Widths of a Latin monospace font 10 px wide, with CJK, Braille, Powerline symbols and emoji
     * from fallback fonts that are not, as on a phone.
     */
    private class FakeFont : TerminalGlyphCache.Measurer {
        var calls = 0

        override fun measure(text: CharArray, index: Int, count: Int): Float {
            calls++
            val c = text[index]
            val cp = if (count == 2 && Character.isSurrogatePair(c, text[index + 1])) Character.toCodePoint(c, text[index + 1]) else c.code
            return widthOf(cp)
        }

        companion object {
            const val WIDTH = 10f

            fun widthOf(cp: Int): Float = when {
                cp in 0x0300..0x036F -> 0f
                cp in 0x2800..0x28FF -> 9.4f
                cp in 0x3000..0x9FFF || cp in 0xAC00..0xD7A3 || cp in 0xFF00..0xFFEF -> 16.5f
                cp in 0xE0A0..0xE0D4 -> 11.2f
                cp >= 0x1F000 -> 21f
                else -> WIDTH
            }

            fun asciiWidths(): FloatArray = FloatArray(127) { widthOf(it) }
        }
    }

    /** The loop of TerminalRenderer.render() before, with its cache by the low 11 bits. */
    private class OldWalker(private val fontWidth: Float, private val ascii: FloatArray, private val font: FakeFont) {
        private val codePoints = IntArray(2048) { -1 }
        private val widths = FloatArray(2048)
        var divisions = 0

        private fun measureCodePoint(codePoint: Int, line: CharArray, index: Int, chars: Int): Float {
            if (codePoint < ascii.size) return ascii[codePoint]
            if (chars != Character.charCount(codePoint)) return font.measure(line, index, chars)
            val slot = codePoint and 2047
            if (codePoints[slot] == codePoint) return widths[slot]
            val width = font.measure(line, index, chars)
            codePoints[slot] = codePoint
            widths[slot] = width
            return width
        }

        fun walk(lineObject: TerminalRow, columns: Int, cursorX: Int, selx1: Int, selx2: Int, runs: TerminalRunWalker.Runs) {
            val line = lineObject.mText
            val charsUsedInLine = lineObject.spaceUsed
            var lastRunStyle = 0L
            var lastRunInsideCursor = false
            var lastRunInsideSelection = false
            var lastRunStartColumn = -1
            var lastRunStartIndex = 0
            var lastRunFontWidthMismatch = false
            var lastRunJoinable = false
            var lastRunLetterWidth = 0f
            var currentCharIndex = 0
            var measuredWidthForRun = 0f
            var column = 0
            while (column < columns) {
                val charAtIndex = line[currentCharIndex]
                val charIsHighsurrogate = Character.isHighSurrogate(charAtIndex)
                val charsForCodePoint = if (charIsHighsurrogate) 2 else 1
                val codePoint = if (charIsHighsurrogate) Character.toCodePoint(charAtIndex, line[currentCharIndex + 1]) else charAtIndex.code
                val style = lineObject.getStyle(column)
                if (TextStyle.isTerminalBitmap(style)) {
                    runs.bitmap(column, style)
                    column += 1
                    measuredWidthForRun = 0f
                    lastRunStyle = 0
                    lastRunInsideCursor = false
                    lastRunStartColumn = column + 1
                    lastRunStartIndex = currentCharIndex
                    lastRunFontWidthMismatch = false
                    lastRunJoinable = false
                    currentCharIndex += charsForCodePoint
                    continue
                }
                val codePointWcWidth = WcWidth.width(codePoint)
                val insideCursor = cursorX == column || (codePointWcWidth == 2 && cursorX == column + 1)
                val insideSelection = column >= selx1 && column <= selx2
                val measuredCodePointWidth = measureCodePoint(codePoint, line, currentCharIndex, charsForCodePoint)
                divisions++
                val fontWidthMismatch = abs(measuredCodePointWidth / fontWidth - codePointWcWidth) > 0.01
                val uniformLetter = fontWidthMismatch && TerminalGlyphCache.isUniformCell(codePoint, codePointWcWidth)
                val joinsLastRun = uniformLetter && lastRunJoinable && measuredCodePointWidth == lastRunLetterWidth
                if (style != lastRunStyle || insideCursor != lastRunInsideCursor || insideSelection != lastRunInsideSelection ||
                    ((fontWidthMismatch || lastRunFontWidthMismatch) && !joinsLastRun)
                ) {
                    if (column != 0 && column != lastRunStartColumn) {
                        runs.run(
                            lastRunStartColumn, column - lastRunStartColumn, lastRunStartIndex,
                            currentCharIndex - lastRunStartIndex, measuredWidthForRun,
                            lastRunStyle, lastRunInsideCursor, lastRunInsideSelection
                        )
                    }
                    measuredWidthForRun = 0f
                    lastRunStyle = style
                    lastRunInsideCursor = insideCursor
                    lastRunInsideSelection = insideSelection
                    lastRunStartColumn = column
                    lastRunStartIndex = currentCharIndex
                    lastRunFontWidthMismatch = fontWidthMismatch
                    lastRunJoinable = uniformLetter
                    lastRunLetterWidth = measuredCodePointWidth
                }
                measuredWidthForRun += measuredCodePointWidth
                column += codePointWcWidth
                currentCharIndex += charsForCodePoint
                val endOfCodePoint = currentCharIndex
                while (currentCharIndex < charsUsedInLine && WcWidth.width(line, currentCharIndex) <= 0) {
                    currentCharIndex += if (Character.isHighSurrogate(line[currentCharIndex])) 2 else 1
                }
                if (currentCharIndex != endOfCodePoint) lastRunJoinable = false
            }
            runs.run(
                lastRunStartColumn, columns - lastRunStartColumn, lastRunStartIndex,
                currentCharIndex - lastRunStartIndex, measuredWidthForRun,
                lastRunStyle, lastRunInsideCursor, lastRunInsideSelection
            )
        }
    }

    /** A screen to paint: its rows, the cursor and a selection. */
    private class Screen(val columns: Int, val rows: List<TerminalRow>, val cursorRow: Int, val cursorCol: Int, val selection: IntArray?) {
        fun selectionOf(row: Int): Pair<Int, Int> {
            val sel = selection ?: return -1 to -1
            if (row < sel[0] || row > sel[2]) return -1 to -1
            return (if (row == sel[0]) sel[1] else -1) to (if (row == sel[2]) sel[3] else columns)
        }

        inline fun walk(walk: (TerminalRow, Int, Int, Int) -> Unit) {
            for ((row, line) in rows.withIndex()) {
                val (x1, x2) = selectionOf(row)
                walk(line, if (row == cursorRow) cursorCol else -1, x1, x2)
            }
        }
    }

    private class NoOutput : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {}
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {}
    }

    private class QuietClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    /** The screen the real emulator makes of [output]. */
    private fun emulate(columns: Int, rows: Int, output: String, selection: IntArray? = null): Screen {
        val emulator = TerminalEmulator(NoOutput(), columns, rows, 10, 20, 100, QuietClient())
        val bytes = output.toByteArray(Charsets.UTF_8)
        emulator.append(bytes, bytes.size)
        val screen = emulator.screen
        val lines = (0 until rows).map { screen.allocateFullLineIfNecessary(screen.externalToInternalRow(it)) }
        return Screen(columns, lines, emulator.cursorRow, emulator.cursorCol, selection)
    }

    private fun recordOld(screen: Screen, old: OldWalker): List<Piece> {
        val recorder = Recorder()
        screen.walk { line, cursorX, x1, x2 -> old.walk(line, screen.columns, cursorX, x1, x2, recorder) }
        return recorder.pieces
    }

    private fun recordNew(screen: Screen, walker: TerminalRunWalker): List<Piece> {
        val recorder = Recorder()
        screen.walk { line, cursorX, x1, x2 -> walker.walk(line, screen.columns, cursorX, x1, x2, recorder) }
        return recorder.pieces
    }

    private fun assertSameRuns(screen: Screen, what: String) {
        val old = OldWalker(FakeFont.WIDTH, FakeFont.asciiWidths(), FakeFont())
        val walker = TerminalRunWalker(TerminalGlyphCache(FakeFont.WIDTH, FakeFont.asciiWidths(), FakeFont()))
        // Twice: the first with the tables empty, the second with them filled.
        repeat(2) { assertEquals(what, recordOld(screen, old), recordNew(screen, walker)) }
    }

    // Screens to compare and to count with.

    private fun asciiShell(rows: Int): String = buildString {
        val random = Random(1)
        append("\u001b[1;32muser@host\u001b[0m:\u001b[1;34m~/src\u001b[0m$ ls -l\r\n")
        append("total 412\r\n")
        repeat(rows / 2 - 2) { i ->
            val size = random.nextInt(100, 99999)
            val name = if (i % 4 == 0) "\u001b[1;34mdir_$i\u001b[0m" else "file_$i.txt"
            append("-rw-r--r-- 1 user user ${size.toString().padStart(6)} Dec 21 10:${(i % 60).toString().padStart(2, '0')} $name\r\n")
        }
        append("\u001b[1;32muser@host\u001b[0m:\u001b[1;34m~/src\u001b[0m$ ")
    }

    private fun cjkText(columns: Int, rows: Int): String = buildString {
        val random = Random(2)
        val ideographs = IntArray(400) { 0x4E00 + random.nextInt(0x9FA5 - 0x4E00) }
        repeat(rows - 1) { i ->
            append("${i + 1}. ")
            var width = 4
            while (width < columns * 3 / 4) {
                when (random.nextInt(10)) {
                    0 -> { append("，"); width += 2 }
                    1 -> { append(' '); width += 1 }
                    2 -> { appendCodePoint(0x3042 + random.nextInt(80)); width += 2 }
                    else -> { appendCodePoint(ideographs[random.nextInt(ideographs.size)]); width += 2 }
                }
            }
            append("\r\n")
        }
    }

    /** A system monitor: a frame of box drawing, graphs in Braille and labels with "°C" and "ñ". */
    private fun brailleMonitor(columns: Int, rows: Int): String = buildString {
        val random = Random(3)
        append("┌─ cpu ─").append("─".repeat(columns - 10)).append("┐")
        for (r in 1 until rows - 1) {
            append("\u001b[${r + 1};1H│")
            val inner = columns - 2
            val label = " núcleo ${r} ${30 + random.nextInt(50)}°C "
            append("\u001b[38;5;${22 + r % 6 * 6}m")
            repeat(inner - label.length) { appendCodePoint(0x2800 + random.nextInt(256)) }
            append("\u001b[0m").append(label).append("│")
        }
        append("\u001b[$rows;1H└").append("─".repeat(columns - 2)).append("┘\u001b[1;1H")
    }

    /** A process viewer under a Powerline prompt: colours by column, a selected row, accents, emoji. */
    private fun ansiMixed(columns: Int, rows: Int): String = buildString {
        val random = Random(4)
        repeat(2) { cpu ->
            val used = random.nextInt(columns / 3)
            append("  ${cpu + 1}\u001b[1m[\u001b[0;32m").append("|".repeat(used / 2)).append("\u001b[31m").append("|".repeat(used / 2))
            append("\u001b[0m").append(" ".repeat(columns / 3 - used / 2 * 2)).append("${random.nextInt(100)}.${random.nextInt(10)}%\u001b[1m]\u001b[0m\r\n")
        }
        append("  Tareas: \u001b[1m${random.nextInt(300)}\u001b[0m, señal \u001b[32mlista\u001b[0m; configuración ✓\r\n")
        append("\u001b[30;42m  PID USER      PRI  NI  VIRT   RES   SHR S CPU% MEM%   TIME+  Command").append(" ".repeat(columns - 70)).append("\u001b[0m\r\n")
        val selected = 5
        for (r in 0 until rows - 7) {
            if (r == selected) append("\u001b[30;46m")
            append("${(1000 + r * 37).toString().padStart(5)} ")
            append(if (r == selected) "usuario   " else "\u001b[33musuario\u001b[0m   ")
            append(" 20   0 ${random.nextInt(999)}M ${random.nextInt(99)}M  ${random.nextInt(9)}M S ")
            append(if (r == selected) "" else "\u001b[1;31m").append("${random.nextInt(99)}.0").append(if (r == selected) "" else "\u001b[0m")
            append("  0.${random.nextInt(9)} 0:0${random.nextInt(9)}.00 ")
            append(if (r == selected) "/usr/bin/proceso_$r" else "\u001b[1;37m/usr/bin/\u001b[0mproceso_$r")
            if (r == selected) append("\u001b[K\u001b[0m")
            append("\r\n")
        }
        append("\u001b[37;44m usuario \u001b[34;43m\ue0b0\u001b[30;43m ~/código \u001b[33;49m\ue0b0\u001b[0m 🚀 ")
        append("\r\n\u001b[30;46mF1\u001b[0mAyuda \u001b[30;46mF2\u001b[0mAjustes \u001b[30;46mF10\u001b[0mSalir")
    }

    // Equivalence.

    @Test
    fun runsAreThoseOfTheOldLoopOnEveryKindOfScreen() {
        for ((columns, rows) in listOf(80 to 24, 120 to 40)) {
            assertSameRuns(emulate(columns, rows, asciiShell(rows)), "ascii $columns")
            assertSameRuns(emulate(columns, rows, cjkText(columns, rows)), "cjk $columns")
            assertSameRuns(emulate(columns, rows, brailleMonitor(columns, rows)), "braille $columns")
            assertSameRuns(emulate(columns, rows, ansiMixed(columns, rows)), "ansi $columns")
            assertSameRuns(emulate(columns, rows, ansiMixed(columns, rows), intArrayOf(3, 7, 9, 30)), "selection $columns")
        }
    }

    @Test
    fun runsAreThoseOfTheOldLoopOnRandomRows() {
        val random = Random(42)
        val pool = intArrayOf(
            'a'.code, ' '.code, '~'.code, 0x7F, 0xB0, 0xF1, 0x0301, 0x0308, 0x200B, 0x2500, 0x2588, 0x2800, 0x28B0, 0x28FF,
            0x4E2D, 0x6587, 0x3042, 0x30A2, 0xAC00, 0xFF01, 0xE0B0, 0x1F680, 0x1F600, 0x20000,
        )
        val normal = emulate(80, 1, "").rows[0].getStyle(0)
        val bitmap = TextStyle.encodeTerminalBitmap(1, 2, 3)
        val styles = longArrayOf(0, normal, bitmap) + LongArray(6) { random.nextLong() and TextStyle.TERMINAL_BITMAP.toLong().inv() }
        repeat(400) { round ->
            val columns = if (round % 2 == 0) 80 else 120
            val rows = (0 until 6).map {
                val line = TerminalRow(columns, normal)
                for (column in 0 until columns - 1) {
                    val cp = pool[random.nextInt(pool.size)]
                    val style = styles[random.nextInt(if (random.nextInt(20) == 0) styles.size else 2)]
                    line.setChar(column, cp, style)
                }
                // A high surrogate with no low one after it, as a broken pair is measured apart.
                val text = line.mText
                val at = random.nextInt(line.spaceUsed - 2)
                if (text[at].code in 0x20..0x7E && text[at + 1].code in 0x20..0x7E) text[at] = '\uD83D'
                line
            }
            val cursor = random.nextInt(-1, columns)
            val selection = if (round % 3 == 0) intArrayOf(1, random.nextInt(columns), 4, random.nextInt(columns)) else null
            assertSameRuns(Screen(columns, rows, random.nextInt(6), cursor, selection), "round $round")
        }
    }

    @Test
    fun cachedFlagsAreTheRendererTestForEveryCodePoint() {
        val font = FakeFont()
        val glyphs = TerminalGlyphCache(FakeFont.WIDTH, FakeFont.asciiWidths(), font)
        val text = CharArray(2)
        // Twice, so the second pass reads every slot back after its code point was evicted or kept.
        repeat(2) {
            for (cp in 0 until 0x30000) {
                if (cp in 0xD800..0xDFFF) continue
                val chars = Character.toChars(cp, text, 0)
                val flags = glyphs.lookup(cp, text, 0, chars)
                val width = FakeFont.widthOf(cp)
                val columns = WcWidth.width(cp)
                val mismatch = abs(width / FakeFont.WIDTH - columns) > 0.01
                assertEquals(width, glyphs.mWidth)
                assertEquals(columns, TerminalGlyphCache.columns(flags))
                assertEquals(mismatch, flags and TerminalGlyphCache.FLAG_MISMATCH != 0)
                assertEquals(mismatch && TerminalGlyphCache.isUniformCell(cp, columns), flags and TerminalGlyphCache.FLAG_UNIFORM != 0)
            }
        }
    }

    @Test
    fun trailingBlanksAreLeftOutUnlessTheyPutInk() {
        val text = "ab  c   ".toCharArray()
        assertEquals(5, TerminalGlyphCache.inkedChars(text, 0, 8, false))
        assertEquals(8, TerminalGlyphCache.inkedChars(text, 0, 8, true))
        assertEquals(0, TerminalGlyphCache.inkedChars(text, 5, 3, false))
        assertEquals(1, TerminalGlyphCache.inkedChars(text, 1, 3, false))
        assertEquals(0, TerminalGlyphCache.inkedChars(text, 2, 0, false))
        // A blank that is not ASCII, as U+3000 of CJK text, is kept: a font may draw it.
        assertEquals(2, TerminalGlyphCache.inkedChars("a\u3000".toCharArray(), 0, 2, false))
    }

    // The hash.

    /** Code points of [keys] the cache of 2048 slots by the low 11 bits measured again on a second pass. */
    private fun oldRemeasures(keys: IntArray): Int {
        val slots = IntArray(2048) { -1 }
        var misses = 0
        repeat(2) { pass ->
            for (cp in keys) {
                val slot = cp and 2047
                if (slots[slot] != cp) {
                    if (pass == 1) misses++
                    slots[slot] = cp
                }
            }
        }
        return misses
    }

    /** The mean probes of a lookup of each of [keys] in a table of 4096 slots, linear probing from [slot]. */
    private fun meanProbes(keys: IntArray, slot: (Int) -> Int): Double {
        val table = IntArray(4096) { -1 }
        for (cp in keys) {
            var i = slot(cp)
            while (table[i] != -1) i = (i + 1) and 4095
            table[i] = cp
        }
        var probes = 0L
        for (cp in keys) {
            var i = slot(cp)
            probes++
            while (table[i] != cp) { i = (i + 1) and 4095; probes++ }
        }
        return probes.toDouble() / keys.size
    }

    @Test
    fun codePointsOnScreenAreMeasuredOnceAndFoundInFewProbes() {
        val latin1 = 0xA0..0xFF
        val braille = 0x2800..0x28FF
        val cyrillic = 0x0400..0x052F
        val boxAndBlocks = 0x2500..0x259F
        val kana = 0x3041..0x30FA
        val greek = 0x0370..0x03FF
        val powerline = 0xE0A0..0xE0D4
        val random = Random(7)
        val ideographs = IntArray(1500) { 0x4E00 + random.nextInt(20902) }.distinct()

        val table = listOf(
            "Braille + Latin-1" to listOf(braille, latin1),
            "Box drawing + Cyrillic" to listOf(boxAndBlocks, cyrillic),
            "Braille + Latin-1 + box + Greek + Cyrillic" to listOf(braille, latin1, boxAndBlocks, greek, cyrillic),
            "Kana + Braille + Powerline" to listOf(kana, braille, powerline),
            "${ideographs.size} random ideographs" to ideographs.map { it..it },
        )
        println("Code points measured again on a second pass (old, low 11 bits) → kept; mean probes, low 12 bits → Fibonacci:")
        for ((name, ranges) in table) {
            val keys = ranges.flatMap { it.toList() }.toIntArray()
            val font = FakeFont()
            val glyphs = TerminalGlyphCache(FakeFont.WIDTH, FakeFont.asciiWidths(), font)
            val text = CharArray(2)
            repeat(2) { for (cp in keys) glyphs.lookup(cp, text, 0, Character.toChars(cp, text, 0)) }
            val before = oldRemeasures(keys)
            val lowBitsProbes = meanProbes(keys) { it and 4095 }
            val fibonacciProbes = meanProbes(keys, TerminalGlyphCache::slot)
            println("  %s (%d code points): %d → %d measured again; probes %.2f → %.2f".format(
                name, keys.size, before, font.calls - keys.size, lowBitsProbes, fibonacciProbes))
            assertEquals(name, keys.size, font.calls)
            assertEquals(name, 0, glyphs.mClears)
            // Half full at most, linear probing finds a key in (1 + 1/(1 - α)) / 2 probes on average.
            val load = keys.size / 4096.0
            assertTrue("$name: $fibonacciProbes", fibonacciProbes <= (1 + 1 / (1 - load)) / 2 + 0.1)
        }

        // Any block of consecutive code points, as long as Braille or kana, gets a slot each.
        for (start in intArrayOf(0x80, 0x400, 0x2500, 0x2800, 0x3041, 0x4E00, 0xAC00, 0xE000, 0x1F300)) {
            assertEquals("block at ${start.toString(16)}", 256, (start until start + 256).map(TerminalGlyphCache::slot).distinct().size)
        }
    }

    @Test
    fun tableStartsOverWhenFullAndStaysRight() {
        val font = FakeFont()
        val glyphs = TerminalGlyphCache(FakeFont.WIDTH, FakeFont.asciiWidths(), font)
        val text = CharArray(2)
        for (cp in 0x4E00 until 0x4E00 + TerminalGlyphCache.MAX_ENTRIES + 10) {
            val flags = glyphs.lookup(cp, text, 0, Character.toChars(cp, text, 0))
            assertEquals(2, TerminalGlyphCache.columns(flags))
            assertEquals(16.5f, glyphs.mWidth)
        }
        assertEquals(1, glyphs.mClears)
        // The ones met after starting over are kept.
        val calls = font.calls
        for (cp in 0x4E00 + TerminalGlyphCache.MAX_ENTRIES until 0x4E00 + TerminalGlyphCache.MAX_ENTRIES + 10) {
            glyphs.lookup(cp, text, 0, Character.toChars(cp, text, 0))
        }
        assertEquals(calls, font.calls)
    }

    // What a frame costs.

    private class Cost(
        val coldMeasures: Int,
        val warmMeasures: Int,
        val divisions: Int,
        val runs: Int,
        val textCalls: Int,
        val textChars: Int,
        val nanosPerFrame: Double,
    )

    /** Counts a frame as the painter would: one call per run, the text of those with ink. */
    private class Counter(val screen: Screen, val trim: Boolean) : TerminalRunWalker.Runs {
        var line: CharArray = CharArray(0)
        var runs = 0
        var textCalls = 0
        var textChars = 0

        override fun run(
            startColumn: Int, columns: Int, startIndex: Int, chars: Int, measuredWidth: Float,
            style: Long, insideCursor: Boolean, insideSelection: Boolean
        ) {
            runs++
            val effect = TextStyle.decodeEffect(style)
            if (effect and TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE != 0) return
            val decorated = effect and (TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE or TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0
            val inked = if (trim) TerminalGlyphCache.inkedChars(line, startIndex, chars, decorated) else chars
            if (inked > 0) {
                textCalls++
                textChars += inked
            }
        }

        override fun bitmap(column: Int, style: Long) {}
    }

    private fun costOld(screen: Screen, frames: Int): Cost {
        val font = FakeFont()
        val old = OldWalker(FakeFont.WIDTH, FakeFont.asciiWidths(), font)
        val counter = Counter(screen, trim = false)
        fun frame() = screen.walk { line, cursorX, x1, x2 -> counter.line = line.mText; old.walk(line, screen.columns, cursorX, x1, x2, counter) }
        frame()
        val cold = font.calls
        counter.runs = 0; counter.textCalls = 0; counter.textChars = 0; old.divisions = 0
        frame()
        val warm = font.calls - cold
        val cost = Cost(cold, warm, old.divisions, counter.runs, counter.textCalls, counter.textChars, 0.0)
        return Cost(cost.coldMeasures, cost.warmMeasures, cost.divisions, cost.runs, cost.textCalls, cost.textChars, time(frames) { frame() })
    }

    private fun costNew(screen: Screen, frames: Int): Cost {
        val font = FakeFont()
        val walker = TerminalRunWalker(TerminalGlyphCache(FakeFont.WIDTH, FakeFont.asciiWidths(), font))
        val counter = Counter(screen, trim = true)
        fun frame() = screen.walk { line, cursorX, x1, x2 -> counter.line = line.mText; walker.walk(line, screen.columns, cursorX, x1, x2, counter) }
        frame()
        val cold = font.calls
        counter.runs = 0; counter.textCalls = 0; counter.textChars = 0
        frame()
        val warm = font.calls - cold
        // A division is made only for a code point measured.
        return Cost(cold, warm, warm, counter.runs, counter.textCalls, counter.textChars, time(frames) { frame() })
    }

    /** The median of a few timed rounds of [frames] frames, after as many to warm up. */
    private inline fun time(frames: Int, frame: () -> Unit): Double {
        repeat(frames) { frame() }
        val rounds = DoubleArray(5) {
            val start = System.nanoTime()
            repeat(frames) { frame() }
            (System.nanoTime() - start).toDouble() / frames
        }
        rounds.sort()
        return rounds[2]
    }

    @Test
    fun benchmarkFramesBeforeAndAfter() {
        val frames = 400
        println("Per frame, old loop → walker (JVM, fake font):")
        println("  screen          measures cold/warm  divisions  runs  text calls  text chars  µs/frame")
        for ((columns, rows) in listOf(80 to 24, 120 to 40)) {
            val screens = listOf(
                "ascii" to emulate(columns, rows, asciiShell(rows)),
                "cjk" to emulate(columns, rows, cjkText(columns, rows)),
                "braille" to emulate(columns, rows, brailleMonitor(columns, rows)),
                "ansi" to emulate(columns, rows, ansiMixed(columns, rows)),
            )
            for ((name, screen) in screens) {
                val before = costOld(screen, frames)
                val after = costNew(screen, frames)
                println(
                    "  %-7s %3dx%-3d %4d/%-3d → %4d/%-3d  %5d → %-3d  %4d  %4d → %-4d  %5d → %-5d  %.1f → %.1f".format(
                        name, columns, rows, before.coldMeasures, before.warmMeasures, after.coldMeasures, after.warmMeasures,
                        before.divisions, after.divisions, after.runs, before.textCalls, after.textCalls,
                        before.textChars, after.textChars, before.nanosPerFrame / 1000, after.nanosPerFrame / 1000
                    )
                )
                assertEquals("$name: the same runs are painted", before.runs, after.runs)
                assertEquals("$name: a frame painted before measures nothing", 0, after.warmMeasures)
                assertEquals("$name: no division once every code point was met", 0, after.divisions)
                assertTrue("$name: never more text", after.textChars <= before.textChars && after.textCalls <= before.textCalls)
                assertTrue("$name: never more measures", after.coldMeasures <= before.coldMeasures)
            }
        }
    }
}
