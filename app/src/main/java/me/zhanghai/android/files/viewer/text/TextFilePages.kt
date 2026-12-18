/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * A text file too big for the editor, opened in parts as MT Manager does: each part is about
 * [partSize] bytes, ends after a line break (or, in a line longer than the search window, on a
 * UTF-8 character boundary), so no character and, when possible, no line is cut in two. Only the
 * part on screen is in memory; saving a part splices its new bytes into the file.
 */
object TextFilePages {
    /** Part sizes offered in the editor's Preferences. */
    val PART_SIZES = longArrayOf(512 * 1024L, 1024 * 1024L, 2 * 1024 * 1024L)
    const val DEFAULT_PART_SIZE = 1024 * 1024L

    /** How far past the nominal cut a line break is looked for. */
    internal const val LINE_SEARCH = 64 * 1024

    /**
     * Start offsets of every part of a file of [size] bytes. [readAt] fills the buffer from a
     * position and returns how many bytes it read (-1 at the end).
     */
    fun partStarts(size: Long, partSize: Long, readAt: (Long, ByteArray) -> Int): LongArray {
        require(partSize > 0)
        val starts = ArrayList<Long>()
        starts += 0L
        val window = ByteArray(LINE_SEARCH)
        var nominal = partSize
        while (nominal < size) {
            val prev = starts.last()
            // Never before the previous part's start: a part is at least one byte.
            val from = maxOf(nominal, prev + 1)
            if (from >= size) break
            val cut = cutAfter(from, size, window, readAt)
            if (cut >= size) break
            if (cut > prev) starts += cut
            nominal = cut + partSize
        }
        return starts.toLongArray()
    }

    /** The first offset at or after [from] where a part may start. */
    private fun cutAfter(from: Long, size: Long, window: ByteArray, readAt: (Long, ByteArray) -> Int): Long {
        val n = readAt(from, window)
        if (n <= 0) return size
        for (i in 0 until n) {
            if (window[i] == '\n'.code.toByte()) return from + i + 1
        }
        // One very long line: cut it on a character boundary (never inside a UTF-8 sequence).
        for (i in 0 until minOf(n, 4)) {
            if (window[i].toInt() and 0xC0 != 0x80) return from + i
        }
        return from
    }

    /** True if the first 8 KB of [file] hold a NUL byte (not text, or UTF-16, which parts would cut). */
    fun looksBinary(file: File): Boolean =
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(8192)
            val n = raf.read(head)
            (0 until maxOf(n, 0)).any { head[it] == 0.toByte() }
        }

    /**
     * True if [file] holds a line longer than [maxLineBytes] (minified JSON, inline base64): such
     * a file opens in parts; ordinary text up to the editor's limit is loaded whole, as before.
     */
    fun hasLongLine(file: File, maxLineBytes: Int): Boolean =
        java.io.FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            var run = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                for (i in 0 until n) {
                    if (buffer[i] == '\n'.code.toByte()) {
                        run = 0
                    } else if (++run > maxLineBytes) {
                        return@use true
                    }
                }
            }
            false
        }

    /** For each part start, how many line breaks come before it (part i begins after that many lines). */
    fun linesBefore(file: File, starts: LongArray): IntArray =
        java.io.FileInputStream(file).use { input ->
            val result = IntArray(starts.size)
            val buffer = ByteArray(64 * 1024)
            var pos = 0L
            var lines = 0
            var next = 1
            while (next < starts.size) {
                val n = input.read(buffer)
                if (n < 0) break
                for (i in 0 until n) {
                    while (next < starts.size && pos + i == starts[next]) result[next++] = lines
                    if (buffer[i] == '\n'.code.toByte()) lines++
                }
                pos += n
            }
            while (next < starts.size) result[next++] = lines
            result
        }

    /**
     * The part holding file line [line] (1-based) and the line's number inside that part, from
     * [linesBefore]'s counts.
     */
    fun partOfLine(linesBefore: IntArray, line: Int): Pair<Int, Int> {
        var index = linesBefore.size - 1
        for (i in 0 until linesBefore.size - 1) {
            // Lines 1..linesBefore[i + 1] end before part i + 1 starts.
            if (linesBefore[i + 1] >= line) {
                index = i
                break
            }
        }
        return index to (line - linesBefore[index]).coerceAtLeast(1)
    }

    /** End offset (exclusive) of part [index]. */
    fun partEnd(starts: LongArray, index: Int, size: Long): Long =
        if (index + 1 < starts.size) starts[index + 1] else size

    /** [starts] after part [index] changed length by [delta] bytes. */
    fun shiftAfter(starts: LongArray, index: Int, delta: Long): LongArray =
        LongArray(starts.size) { if (it > index) starts[it] + delta else starts[it] }

    fun partStarts(file: File, partSize: Long): LongArray =
        RandomAccessFile(file, "r").use { raf ->
            partStarts(raf.length(), partSize) { pos, buffer ->
                raf.seek(pos)
                var read = 0
                while (read < buffer.size) {
                    val n = raf.read(buffer, read, buffer.size - read)
                    if (n < 0) break
                    read += n
                }
                if (read == 0) -1 else read
            }
        }

    fun readPart(file: File, start: Long, end: Long): ByteArray =
        RandomAccessFile(file, "r").use { raf ->
            val length = (end - start).coerceAtLeast(0)
            if (length > Int.MAX_VALUE) throw IOException("Part too large: $length")
            val bytes = ByteArray(length.toInt())
            raf.seek(start)
            raf.readFully(bytes)
            bytes
        }

    /**
     * Replaces bytes [start, end) of [file] with [bytes]: the result is written next to the
     * file and renamed over it, so a failure leaves the file as it was. Same length: in place.
     */
    fun splice(file: File, start: Long, end: Long, bytes: ByteArray) {
        if (bytes.size.toLong() == end - start) {
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(start)
                raf.write(bytes)
            }
            return
        }
        val temp = File(file.parentFile, "." + file.name + ".om-part")
        try {
            RandomAccessFile(file, "r").use { input ->
                java.io.FileOutputStream(temp).use { output ->
                    val src = input.channel
                    val dst = output.channel
                    transfer(src, 0, start, dst)
                    dst.write(java.nio.ByteBuffer.wrap(bytes))
                    transfer(src, end, src.size() - end, dst)
                    output.fd.sync()
                }
            }
            if (!temp.renameTo(file)) throw IOException("Cannot replace ${file.path}")
        } finally {
            temp.delete()
        }
    }

    private fun transfer(src: java.nio.channels.FileChannel, from: Long, count: Long, dst: java.nio.channels.FileChannel) {
        var pos = from
        var left = count
        while (left > 0) {
            val n = src.transferTo(pos, left, dst)
            if (n <= 0) throw IOException("Short transfer at $pos")
            pos += n
            left -= n
        }
    }
}
