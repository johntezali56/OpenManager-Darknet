/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import kotlin.random.Random

/**
 * Files that used to keep the editor from opening, or close it: a minified one-line file of
 * megabytes, binary renamed to .txt, broken UTF-8, and streams whose size is unknown or wrong
 * (content:// and some root paths say 0).
 */
class TextEditorHardFilesTest {

    private val mb = 1024 * 1024

    @Test
    fun aTwoMegabyteLineIsMeasuredAndShownWithoutColors() {
        val line = buildString(2 * mb) { repeat(2 * mb / 8) { append("{\"a\":1},") } }
        val text = "head\n$line\ntail"
        assertEquals(line.length, TextEditorViewModel.longestLineOf(text))
        assertTrue(line.length > TextEditorFragment.HUGE_LINE_CHARS)
        // Measured once, off the main thread, with the decoded text.
        val loaded = TextEditorViewModel.LoadedText(text)
        assertEquals(line.length, loaded.longestLine)
        // Also through the char-by-char path (not a String).
        assertEquals(line.length, TextEditorViewModel.longestLineOf(StringBuilder(text)))
        // A line just over 10 KB is already "huge": no coloring for minified files.
        assertTrue(10_241 > TextEditorFragment.HUGE_LINE_CHARS)
        assertEquals(0, TextEditorViewModel.longestLineOf(""))
        assertEquals(3, TextEditorViewModel.longestLineOf("abc"))
        assertEquals(0, TextEditorViewModel.longestLineOf(null))
    }

    @Test
    fun binaryRenamedToTxtDecodesWithoutThrowing() {
        val random = Random(7)
        val bytes = ByteArray(512 * 1024) { random.nextInt(256).toByte() }
        for (i in 0 until bytes.size step 97) bytes[i] = 0
        val (text, _) = TextEditorViewModel.decodeNormalizingLineEndings(bytes, StandardCharsets.UTF_8)
        assertTrue(text.isNotEmpty())
        assertTrue(text.contains('\u0000'))
        assertTrue(text.contains('�'))
        // The paging reader sees it is binary (and offers the HEX editor instead).
        val file = File.createTempFile("om_binary", ".txt")
        try {
            file.writeBytes(bytes)
            assertTrue(TextFilePages.looksBinary(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun brokenUtf8IsReplacedNotThrown() {
        val bytes = byteArrayOf(
            'o'.code.toByte(), 'k'.code.toByte(), 0xC3.toByte(), 0x28, // bad 2-byte sequence
            0xE2.toByte(), 0x82.toByte(), // truncated 3-byte sequence
            0xF0.toByte(), 0x28, 0x8C.toByte(), 0xBC.toByte(), // bad 4-byte sequence
            0xFF.toByte(), 0xFE.toByte(), '\n'.code.toByte(), 'z'.code.toByte(),
            0xC3.toByte() // cut at the end of the file
        )
        val (text, _) = TextEditorViewModel.decodeNormalizingLineEndings(bytes, StandardCharsets.UTF_8)
        assertTrue(text.startsWith("ok"))
        assertTrue(text.contains('�'))
        assertTrue(text.contains("\nz"))
        // Other charsets the user can pick do not throw on the same bytes.
        for (charset in listOf(StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE, StandardCharsets.US_ASCII)) {
            TextEditorViewModel.decodeNormalizingLineEndings(bytes, charset)
        }
    }

    @Test
    fun aLargeFileDecodesInOnePass() {
        val line = "0123456789abcdefghijklmnopqrstuvwxyz\r\n"
        val bytes = line.repeat(8 * mb / line.length).toByteArray()
        val (text, crlf) = TextEditorViewModel.decodeNormalizingLineEndings(bytes, StandardCharsets.UTF_8)
        assertTrue(crlf)
        assertFalse(text.contains('\r'))
        assertEquals(line.length - 2, TextEditorViewModel.longestLineOf(text))
    }

    @Test
    fun aStreamOfUnknownSizeIsReadOnlyUpToTheLimit() {
        val limit = 3L * mb
        // Fits: read whole although the size said 0.
        val small = ByteArray(mb + 13) { (it % 251).toByte() }
        assertArrayEquals(small, TextEditorViewModel.readBounded(ByteArrayInputStream(small), limit, 0))
        // Exactly the limit: still fine.
        val exact = ByteArray(limit.toInt()) { 1 }
        assertEquals(limit.toInt(), TextEditorViewModel.readBounded(ByteArrayInputStream(exact), limit, 0).size)
        // A size that lies (says 10 bytes): the real content is read.
        assertArrayEquals(small, TextEditorViewModel.readBounded(ByteArrayInputStream(small), limit, 10))
        // Empty file.
        assertEquals(0, TextEditorViewModel.readBounded(ByteArrayInputStream(ByteArray(0)), limit, 0).size)
        // An endless stream stops at the limit instead of filling the heap.
        val endless = object : InputStream() {
            var served = 0L
            override fun read(): Int { served++; return 'x'.code }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('x'.code.toByte(), off, off + len)
                served += len
                return len
            }
        }
        try {
            TextEditorViewModel.readBounded(endless, limit, 0)
            fail("an endless stream was read past the limit")
        } catch (e: TextEditorViewModel.FileTooLargeException) {
            assertEquals(limit, e.maxSize)
            assertTrue(endless.served <= limit + 1)
        }
    }

    @Test
    fun aStreamThatFailsMidwayIsAnErrorNotACrash() {
        val failing = object : InputStream() {
            var n = 0
            override fun read(): Int {
                if (n++ > 1000) throw java.io.IOException("Permission denied")
                return 'a'.code
            }
        }
        try {
            TextEditorViewModel.readBounded(failing, 2L * mb, 0)
            fail("the failure was swallowed")
        } catch (e: java.io.IOException) {
            assertEquals("Permission denied", e.message)
        }
    }
}
