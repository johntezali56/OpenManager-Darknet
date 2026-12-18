/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TextFilePagesTest {

    private fun tempFile(bytes: ByteArray): File =
        File.createTempFile("om_pages_", ".txt").apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    private fun sampleText(lines: Int): String = buildString {
        for (i in 0 until lines) {
            append("línea ").append(i).append(" — ñandú 漢字 🙂 ").append("x".repeat(i % 37)).append('\n')
        }
    }

    @Test
    fun partsEndAfterALineBreakAndCoverTheWholeFile() {
        val bytes = sampleText(5000).toByteArray()
        val file = tempFile(bytes)
        val starts = TextFilePages.partStarts(file, 4096)
        assertTrue(starts.size > 10)
        assertEquals(0L, starts[0])
        for (i in 1 until starts.size) {
            assertTrue(starts[i] > starts[i - 1])
            assertEquals('\n'.code.toByte(), bytes[(starts[i] - 1).toInt()])
        }
        val joined = (starts.indices).map { i ->
            TextFilePages.readPart(file, starts[i], TextFilePages.partEnd(starts, i, bytes.size.toLong()))
        }.reduce { a, b -> a + b }
        assertArrayEquals(bytes, joined)
        // Every part decodes on its own: no UTF-8 character is cut in two.
        for (i in starts.indices) {
            val part = TextFilePages.readPart(file, starts[i], TextFilePages.partEnd(starts, i, bytes.size.toLong()))
            assertTrue(!String(part, Charsets.UTF_8).contains('�'))
        }
    }

    @Test
    fun aLineLongerThanTheSearchWindowIsCutOnACharacterBoundary() {
        // No line break at all: 300 KB of 3-byte characters.
        val bytes = "漢".repeat(100_000).toByteArray()
        val file = tempFile(bytes)
        val starts = TextFilePages.partStarts(file, 64 * 1024 + 1)
        assertTrue(starts.size > 1)
        for (i in starts.indices) {
            val part = TextFilePages.readPart(file, starts[i], TextFilePages.partEnd(starts, i, bytes.size.toLong()))
            assertTrue(!String(part, Charsets.UTF_8).contains('�'))
        }
    }

    @Test
    fun spliceReplacesOnlyThePart() {
        val text = sampleText(3000)
        val bytes = text.toByteArray()
        val file = tempFile(bytes)
        val starts = TextFilePages.partStarts(file, 8192)
        val index = 2
        val start = starts[index]
        val end = TextFilePages.partEnd(starts, index, bytes.size.toLong())
        val newPart = "editado\nmás largo que antes\n".repeat(500).toByteArray()
        TextFilePages.splice(file, start, end, newPart)
        val expected = bytes.copyOfRange(0, start.toInt()) + newPart + bytes.copyOfRange(end.toInt(), bytes.size)
        assertArrayEquals(expected, file.readBytes())
        // The next parts moved by the difference and still start after a line break.
        val shifted = TextFilePages.shiftAfter(starts, index, newPart.size - (end - start))
        val after = file.readBytes()
        for (i in index + 1 until shifted.size) {
            assertEquals('\n'.code.toByte(), after[(shifted[i] - 1).toInt()])
        }
        // Same length: written in place.
        val same = ByteArray((shifted[index + 1] - shifted[index]).toInt()) { 'z'.code.toByte() }
        TextFilePages.splice(file, shifted[index], shifted[index + 1], same)
        assertEquals(after.size.toLong(), file.length())
        assertTrue(!File(file.parentFile, "." + file.name + ".om-part").exists())
    }

    @Test
    fun binaryFilesAreNotOpenedInParts() {
        assertTrue(TextFilePages.looksBinary(tempFile(byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00))))
        assertTrue(!TextFilePages.looksBinary(tempFile(sampleText(100).toByteArray())))
    }

    @Test
    fun aSmallFileIsOnePart() {
        val file = tempFile("hola\nmundo\n".toByteArray())
        assertArrayEquals(longArrayOf(0L), TextFilePages.partStarts(file, 1024))
    }

    @Test
    fun onlyAHugeLineMakesABigFileOpenInParts() {
        // A 9 MB log loads whole with its real line numbers; minified JSON opens in parts (3.6.3).
        val log = tempFile(sampleText(3000).toByteArray())
        assertEquals(false, TextFilePages.hasLongLine(log, 64_000))
        val json = tempFile(("{\"a\":\"" + "x".repeat(70_000) + "\"}\n").toByteArray())
        assertEquals(true, TextFilePages.hasLongLine(json, 64_000))
        // Line breaks reset the run, across read buffers too.
        val manyShort = tempFile(("y".repeat(60_000) + "\n").repeat(5).toByteArray())
        assertEquals(false, TextFilePages.hasLongLine(manyShort, 64_000))
    }

    @Test
    fun aLineOfTheFileIsFoundInItsPart() {
        val text = sampleText(5000)
        val bytes = text.toByteArray()
        val file = tempFile(bytes)
        val starts = TextFilePages.partStarts(file, 4096)
        val before = TextFilePages.linesBefore(file, starts)
        assertEquals(0, before[0])
        val lines = text.split('\n')
        for (target in intArrayOf(1, 2, 777, 2500, 4999, 5000)) {
            val (part, local) = TextFilePages.partOfLine(before, target)
            val partText = String(
                TextFilePages.readPart(file, starts[part], TextFilePages.partEnd(starts, part, bytes.size.toLong()))
            )
            assertEquals("line $target", lines[target - 1], partText.split('\n')[local - 1])
        }
        // Past the end: the last line of the last part.
        assertEquals(starts.size - 1, TextFilePages.partOfLine(before, 999_999).first)
    }
}
