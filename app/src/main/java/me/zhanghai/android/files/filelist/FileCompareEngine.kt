/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * Compares two files: a line diff (Myers' algorithm, the one `diff` and git use) for text, and
 * size, first differing byte and SHA-256 for binaries. Pure and stream-based, for any file system.
 */
object FileCompareEngine {

    /** Larger text files are compared as binaries (keeps memory bounded on a phone). */
    const val MAX_TEXT_BYTES = 8L * 1024 * 1024
    /** Above this many changed lines the diff is not worth showing line by line. */
    const val MAX_EDITS = 2000
    const val CONTEXT_LINES = 3
    /** The whole file, nothing folded (the compare screen, like MT Manager). */
    const val WHOLE_FILE = 1_000_000_000

    enum class Kind { SAME, ADDED, REMOVED, GAP }

    data class Row(val kind: Kind, val oldNo: Int, val newNo: Int, val text: String)

    sealed class Result {
        data class Text(
            val rows: List<Row>,
            val added: Int,
            val removed: Int,
            /** Same lines, different bytes: only the line endings (CRLF/LF) or a final newline differ. */
            val onlyLineEndings: Boolean,
            val identical: Boolean
        ) : Result()

        data class TooDifferent(val oldLines: Int, val newLines: Int) : Result()

        data class Binary(
            val sizeA: Long,
            val sizeB: Long,
            val identical: Boolean,
            /** Offset of the first byte that differs, or the end of the shorter file. */
            val firstDifference: Long?,
            /** Differing bytes within the common length. */
            val differingBytes: Long,
            val sha256A: String,
            val sha256B: String
        ) : Result()
    }

    fun looksBinary(head: ByteArray, length: Int = head.size): Boolean {
        for (i in 0 until minOf(length, 8000)) if (head[i] == 0.toByte()) return true
        return false
    }

    fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        return if (text.endsWith('\n')) lines.dropLast(1) else lines
    }

    fun compareText(bytesA: ByteArray, bytesB: ByteArray, context: Int = CONTEXT_LINES): Result {
        val linesA = splitLines(String(bytesA, Charsets.UTF_8))
        val linesB = splitLines(String(bytesB, Charsets.UTF_8))
        val ops = diff(linesA, linesB, MAX_EDITS) ?: return Result.TooDifferent(linesA.size, linesB.size)
        val added = ops.count { it == Kind.ADDED }
        val removed = ops.count { it == Kind.REMOVED }
        val identicalBytes = bytesA.contentEquals(bytesB)
        return Result.Text(
            rows = rows(linesA, linesB, ops, context),
            added = added,
            removed = removed,
            onlyLineEndings = added == 0 && removed == 0 && !identicalBytes,
            identical = identicalBytes
        )
    }

    /**
     * Edit script turning [a] into [b] as SAME/REMOVED/ADDED steps, or null if more than [maxEdits]
     * lines changed. Common prefix and suffix are skipped first, so a small change in a big file
     * costs almost nothing.
     */
    fun diff(a: List<String>, b: List<String>, maxEdits: Int = MAX_EDITS): List<Kind>? {
        var prefix = 0
        while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < a.size - prefix && suffix < b.size - prefix &&
            a[a.size - 1 - suffix] == b[b.size - 1 - suffix]
        ) suffix++
        val ids = HashMap<String, Int>()
        val x = IntArray(a.size - prefix - suffix) { ids.getOrPut(a[prefix + it]) { ids.size } }
        val y = IntArray(b.size - prefix - suffix) { ids.getOrPut(b[prefix + it]) { ids.size } }
        val middle = myers(x, y, maxEdits) ?: return null
        return List(prefix) { Kind.SAME } + middle + List(suffix) { Kind.SAME }
    }

    private fun myers(a: IntArray, b: IntArray, maxEdits: Int): List<Kind>? {
        val n = a.size
        val m = b.size
        if (n == 0) return if (m > maxEdits) null else List(m) { Kind.ADDED }
        if (m == 0) return if (n > maxEdits) null else List(n) { Kind.REMOVED }
        val max = n + m
        val offset = max + 1
        val v = IntArray(2 * max + 3)
        val trace = ArrayList<IntArray>()
        var found = -1
        loop@ for (d in 0..minOf(max, maxEdits)) {
            var k = -d
            while (k <= d) {
                var xx = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                    v[offset + k + 1]
                } else {
                    v[offset + k - 1] + 1
                }
                var yy = xx - k
                while (xx < n && yy < m && a[xx] == b[yy]) { xx++; yy++ }
                v[offset + k] = xx
                if (xx >= n && yy >= m) {
                    trace += v.copyOfRange(offset - d, offset + d + 1)
                    found = d
                    break@loop
                }
                k += 2
            }
            trace += v.copyOfRange(offset - d, offset + d + 1)
        }
        if (found < 0) return null

        val out = ArrayList<Kind>(n + m)
        var xx = n
        var yy = m
        for (d in found downTo 1) {
            val prev = trace[d - 1]
            fun at(k: Int) = prev[k + d - 1]
            val k = xx - yy
            val prevK = if (k == -d || (k != d && at(k - 1) < at(k + 1))) k + 1 else k - 1
            val prevX = at(prevK)
            val prevY = prevX - prevK
            while (xx > prevX && yy > prevY) { out += Kind.SAME; xx--; yy-- }
            if (prevK == k + 1) { out += Kind.ADDED; yy-- } else { out += Kind.REMOVED; xx-- }
        }
        while (xx > 0 && yy > 0) { out += Kind.SAME; xx--; yy-- }
        out.reverse()
        return out
    }

    /**
     * The part of two versions of a line that differs, as [startA, endA, startB, endB] (end
     * exclusive): what is left after their common beginning and end. Highlighted inside a changed line.
     */
    fun changedSpan(a: String, b: String): IntArray {
        var prefix = 0
        val max = minOf(a.length, b.length)
        while (prefix < max && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < max - prefix && a[a.length - 1 - suffix] == b[b.length - 1 - suffix]) suffix++
        return intArrayOf(prefix, a.length - suffix, prefix, b.length - suffix)
    }

    /** Rows to display: changes with [context] lines around them, long equal runs folded. */
    fun rows(a: List<String>, b: List<String>, ops: List<Kind>, context: Int): List<Row> {
        val full = ArrayList<Row>(ops.size)
        var i = 0
        var j = 0
        for (op in ops) {
            when (op) {
                Kind.SAME -> { full += Row(Kind.SAME, i + 1, j + 1, a[i]); i++; j++ }
                Kind.REMOVED -> { full += Row(Kind.REMOVED, i + 1, 0, a[i]); i++ }
                Kind.ADDED -> { full += Row(Kind.ADDED, 0, j + 1, b[j]); j++ }
                Kind.GAP -> Unit
            }
        }
        if (full.none { it.kind != Kind.SAME }) return emptyList()
        val keep = BooleanArray(full.size)
        full.forEachIndexed { index, row ->
            if (row.kind != Kind.SAME) {
                for (c in maxOf(0, index - context)..minOf(full.size - 1, index + context)) keep[c] = true
            }
        }
        val out = ArrayList<Row>()
        var skipped = 0
        full.forEachIndexed { index, row ->
            if (keep[index]) {
                if (skipped > 0) { out += Row(Kind.GAP, skipped, 0, ""); skipped = 0 }
                out += row
            } else {
                skipped++
            }
        }
        if (skipped > 0) out += Row(Kind.GAP, skipped, 0, "")
        return out
    }

    // ---- block actions (GitHub #22) ------------------------------------------------------------

    /**
     * One change: lines [aStart, aEnd) of the left file stand where lines [bStart, bEnd) of the
     * right one are (0-based, end exclusive). One side is empty for lines only added or removed.
     */
    data class Hunk(val aStart: Int, val aEnd: Int, val bStart: Int, val bEnd: Int) {
        fun start(left: Boolean) = if (left) aStart else bStart
        fun end(left: Boolean) = if (left) aEnd else bEnd
        fun isEmpty(left: Boolean) = start(left) == end(left)
    }

    /** The changes in [rows] (from [compareText]), each run of removed and added lines one block. */
    fun hunks(rows: List<Row>): List<Hunk> {
        val out = ArrayList<Hunk>()
        var i = 0
        var j = 0
        var r = 0
        while (r < rows.size) {
            val row = rows[r]
            when (row.kind) {
                Kind.SAME -> { i = row.oldNo; j = row.newNo; r++ }
                Kind.GAP -> { i += row.oldNo; j += row.oldNo; r++ }
                Kind.REMOVED, Kind.ADDED -> {
                    val a0 = i
                    val b0 = j
                    while (r < rows.size && (rows[r].kind == Kind.REMOVED || rows[r].kind == Kind.ADDED)) {
                        if (rows[r].kind == Kind.REMOVED) i++ else j++
                        r++
                    }
                    out += Hunk(a0, i, b0, j)
                }
            }
        }
        return out
    }

    /** The block a removed or added row belongs to; null for unchanged rows. */
    fun hunkOf(hunks: List<Hunk>, row: Row): Hunk? = when (row.kind) {
        Kind.REMOVED -> hunks.firstOrNull { row.oldNo - 1 >= it.aStart && row.oldNo - 1 < it.aEnd }
        Kind.ADDED -> hunks.firstOrNull { row.newNo - 1 >= it.bStart && row.newNo - 1 < it.bEnd }
        else -> null
    }

    /**
     * A text file as lines, each with its own line ending ("\r\n", "\n", or "" for a last line
     * without one), so lines nobody touched are written back byte for byte.
     */
    class TextDoc private constructor(val lines: List<String>, private val endings: List<String>) {

        /** The ending most lines use; new lines get it. */
        val newline: String = run {
            val crlf = endings.count { it == "\r\n" }
            val lf = endings.count { it == "\n" }
            if (crlf > lf) "\r\n" else "\n"
        }

        /** Whether the last line ends with a newline (an empty file counts as one that does). */
        val finalNewline: Boolean
            get() = endings.isEmpty() || endings.last().isNotEmpty()

        fun text(): String = buildString {
            for (k in lines.indices) append(lines[k]).append(endings[k])
        }

        fun bytes(): ByteArray = text().toByteArray(Charsets.UTF_8)

        /**
         * Lines [start, end) replaced with [newLines]. New lines take this file's line ending;
         * an empty file takes the style of [like] (the file the lines come from).
         */
        fun replace(start: Int, end: Int, newLines: List<String>, like: TextDoc? = null): TextDoc {
            require(start in 0..end && end <= lines.size) { "lines $start..$end of ${lines.size}" }
            val styleOf = if (lines.isEmpty() && like != null) like else this
            val nl = if (styleOf.endings.any { it.isNotEmpty() }) styleOf.newline else "\n"
            val final = styleOf.finalNewline
            val texts = ArrayList<String>(lines.size - (end - start) + newLines.size)
            val ends = ArrayList<String>(texts.size)
            texts += lines.subList(0, start)
            ends += endings.subList(0, start)
            texts += newLines
            repeat(newLines.size) { ends += nl }
            texts += lines.subList(end, lines.size)
            ends += endings.subList(end, lines.size)
            // Only the last line may go without a newline, and only if the file's last one did.
            for (k in 0 until ends.size - 1) if (ends[k].isEmpty()) ends[k] = nl
            if (ends.isNotEmpty()) {
                val last = ends.size - 1
                ends[last] = if (!final) "" else ends[last].ifEmpty { nl }
            }
            return TextDoc(texts, ends)
        }

        companion object {
            /** Split like [splitLines], keeping each line's ending. */
            fun parse(text: String): TextDoc {
                val lines = ArrayList<String>()
                val ends = ArrayList<String>()
                var start = 0
                while (start < text.length) {
                    val nl = text.indexOf('\n', start)
                    if (nl < 0) {
                        val piece = text.substring(start)
                        if (piece.endsWith('\r')) {
                            lines += piece.dropLast(1)
                            ends += "\r"
                        } else {
                            lines += piece
                            ends += ""
                        }
                        break
                    }
                    val cr = nl > start && text[nl - 1] == '\r'
                    lines += text.substring(start, if (cr) nl - 1 else nl)
                    ends += if (cr) "\r\n" else "\n"
                    start = nl + 1
                }
                return TextDoc(lines, ends)
            }

            /** The file as text, or null when it is not valid UTF-8 (writing it back would change it). */
            fun decode(bytes: ByteArray): TextDoc? {
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                val text = runCatching { decoder.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull() ?: return null
                return parse(text)
            }
        }
    }

    /** [to] with the block's lines on its side replaced by the other side's ([from]). */
    fun copyBlock(from: TextDoc, to: TextDoc, hunk: Hunk, toRight: Boolean): TextDoc {
        // To the right: the left lines are the source and the right ones are replaced.
        val source = from.lines.subList(hunk.start(left = toRight), hunk.end(left = toRight))
        return to.replace(hunk.start(left = !toRight), hunk.end(left = !toRight), ArrayList(source), like = from)
    }

    /** [doc] (the [left] or right file) without the block's lines. */
    fun deleteBlock(doc: TextDoc, hunk: Hunk, left: Boolean): TextDoc =
        doc.replace(hunk.start(left), hunk.end(left), emptyList())

    /** [doc] with the block's lines replaced by [text] (empty text removes them). */
    fun editBlock(doc: TextDoc, hunk: Hunk, left: Boolean, text: String): TextDoc =
        doc.replace(hunk.start(left), hunk.end(left), splitLines(text))

    /** The block's lines on one side, for copying or editing. */
    fun blockText(doc: TextDoc, hunk: Hunk, left: Boolean): String =
        doc.lines.subList(hunk.start(left), hunk.end(left)).joinToString("\n")

    fun compareBinary(a: () -> InputStream, b: () -> InputStream): Result.Binary {
        val digestA = MessageDigest.getInstance("SHA-256")
        val digestB = MessageDigest.getInstance("SHA-256")
        var sizeA = 0L
        var sizeB = 0L
        var first: Long? = null
        var differing = 0L
        a().buffered(1 shl 16).use { inA ->
            b().buffered(1 shl 16).use { inB ->
                val bufA = ByteArray(1 shl 16)
                val bufB = ByteArray(1 shl 16)
                var readA = 0
                var readB = 0
                var endA = false
                var endB = false
                while (!endA || !endB) {
                    if (!endA) {
                        readA = inA.readFully(bufA)
                        if (readA <= 0) { endA = true; readA = 0 } else digestA.update(bufA, 0, readA)
                    } else readA = 0
                    if (!endB) {
                        readB = inB.readFully(bufB)
                        if (readB <= 0) { endB = true; readB = 0 } else digestB.update(bufB, 0, readB)
                    } else readB = 0
                    val common = minOf(readA, readB)
                    for (i in 0 until common) {
                        if (bufA[i] != bufB[i]) {
                            if (first == null) first = sizeA + i
                            differing++
                        }
                    }
                    if (first == null && readA != readB) first = sizeA + common
                    sizeA += readA
                    sizeB += readB
                }
            }
        }
        val hexA = digestA.digest().joinToString("") { "%02x".format(it) }
        val hexB = digestB.digest().joinToString("") { "%02x".format(it) }
        return Result.Binary(sizeA, sizeB, sizeA == sizeB && first == null, first, differing, hexA, hexB)
    }

    /** Reads until the buffer is full or the stream ends, so both files advance in step. */
    private fun InputStream.readFully(buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return if (total == 0) -1 else total
    }
}
