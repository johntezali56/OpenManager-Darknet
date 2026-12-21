/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.filelist.FileCompareEngine.Hunk
import me.zhanghai.android.files.filelist.FileCompareEngine.Result
import me.zhanghai.android.files.filelist.FileCompareEngine.TextDoc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Copy, replace, delete and edit a change of the compare screen (GitHub #22). */
class FileCompareBlocksTest {

    private fun rows(a: String, b: String) =
        (FileCompareEngine.compareText(a.toByteArray(), b.toByteArray(), FileCompareEngine.WHOLE_FILE) as Result.Text).rows

    private fun hunks(a: String, b: String) = FileCompareEngine.hunks(rows(a, b))

    private fun doc(text: String) = TextDoc.parse(text)

    private val left = "one\ntwo\nthree\nfour\nfive\nsix\n"
    private val right = "one\nTWO\nthree\nfour\nfour and a half\nfive\n"

    @Test
    fun changesAreGroupedIntoBlocks() {
        val hunks = hunks(left, right)
        assertEquals(
            listOf(
                Hunk(1, 2, 1, 2), // two → TWO
                Hunk(4, 4, 4, 5), // added "four and a half"
                Hunk(5, 6, 6, 6) // removed "six"
            ),
            hunks
        )
        val rows = rows(left, right)
        // Every changed row finds its own block, unchanged ones none.
        for (row in rows) {
            val hunk = FileCompareEngine.hunkOf(hunks, row)
            if (row.kind == FileCompareEngine.Kind.SAME) assertNull(hunk) else assertTrue(row.toString(), hunk != null)
        }
        assertEquals(hunks[1], FileCompareEngine.hunkOf(hunks, rows.first { it.text == "four and a half" }))
        assertEquals(hunks[2], FileCompareEngine.hunkOf(hunks, rows.first { it.text == "six" }))
        assertTrue(FileCompareEngine.hunks(emptyList()).isEmpty())
        assertTrue(hunks("same\n", "same\n").isEmpty())
    }

    @Test
    fun copyingEveryBlockLeftToRightMakesTheFilesEqual() {
        var b = doc(right)
        val a = doc(left)
        // From the last block up, so the line numbers of the earlier ones stay right.
        for (hunk in hunks(left, right).reversed()) b = FileCompareEngine.copyBlock(a, b, hunk, toRight = true)
        assertEquals(left, b.text())
    }

    @Test
    fun copyingOneBlockRightToLeftTouchesOnlyIt() {
        val a = doc(left)
        val b = doc(right)
        val hunks = hunks(left, right)
        val first = FileCompareEngine.copyBlock(b, a, hunks[0], toRight = false)
        assertEquals("one\nTWO\nthree\nfour\nfive\nsix\n", first.text())
        val added = FileCompareEngine.copyBlock(b, a, hunks[1], toRight = false)
        assertEquals("one\ntwo\nthree\nfour\nfour and a half\nfive\nsix\n", added.text())
        // The right side of the last block is empty: copying it removes the left lines.
        val removed = FileCompareEngine.copyBlock(b, a, hunks[2], toRight = false)
        assertEquals("one\ntwo\nthree\nfour\nfive\n", removed.text())
        // The right file is left as it was.
        assertEquals(right, b.text())
    }

    @Test
    fun deletingABlockOnEitherSide() {
        val hunks = hunks(left, right)
        assertEquals("one\nthree\nfour\nfive\nsix\n", FileCompareEngine.deleteBlock(doc(left), hunks[0], left = true).text())
        assertEquals("one\nthree\nfour\nfour and a half\nfive\n", FileCompareEngine.deleteBlock(doc(right), hunks[0], left = false).text())
        assertEquals("one\nTWO\nthree\nfour\nfive\n", FileCompareEngine.deleteBlock(doc(right), hunks[1], left = false).text())
        // An empty side has nothing to delete: the file stays as it was.
        assertEquals(left, FileCompareEngine.deleteBlock(doc(left), hunks[1], left = true).text())
    }

    @Test
    fun editingABlock() {
        val hunks = hunks(left, right)
        assertEquals("two", FileCompareEngine.blockText(doc(left), hunks[0], left = true))
        assertEquals("", FileCompareEngine.blockText(doc(left), hunks[1], left = true))
        assertEquals(
            "one\n2\n2b\nthree\nfour\nfive\nsix\n",
            FileCompareEngine.editBlock(doc(left), hunks[0], left = true, text = "2\r\n2b").text()
        )
        // Typing into the empty side inserts the lines where the other side has them.
        assertEquals(
            "one\ntwo\nthree\nfour\n4.5\nfive\nsix\n",
            FileCompareEngine.editBlock(doc(left), hunks[1], left = true, text = "4.5").text()
        )
        // Clearing the text removes the lines.
        assertEquals("one\nthree\nfour\nfive\nsix\n", FileCompareEngine.editBlock(doc(left), hunks[0], left = true, text = "").text())
    }

    @Test
    fun lineEndingsAndTheFinalNewlineAreKept() {
        // CRLF file: copied lines take CRLF, untouched ones stay byte for byte.
        val crlf = "a\r\nb\r\nc\r\n"
        val lf = "a\nB\nc\nd\n"
        val hunks = hunks(crlf, lf)
        var a = doc(crlf)
        for (hunk in hunks.reversed()) a = FileCompareEngine.copyBlock(doc(lf), a, hunk, toRight = false)
        assertEquals("a\r\nB\r\nc\r\nd\r\n", a.text())
        var b = doc(lf)
        for (hunk in hunks.reversed()) b = FileCompareEngine.copyBlock(doc(crlf), b, hunk, toRight = true)
        assertEquals("a\nb\nc\n", b.text())

        // No newline at the end: still none after adding or removing the last lines.
        val noFinal = "x\ny"
        val longer = "x\ny\nz\n"
        val tail = hunks(noFinal, longer).single()
        assertEquals("x\ny\nz", FileCompareEngine.copyBlock(doc(longer), doc(noFinal), tail, toRight = false).text())
        assertEquals("x\ny\n", FileCompareEngine.copyBlock(doc(noFinal), doc(longer), tail, toRight = true).text())
        assertEquals("x", FileCompareEngine.deleteBlock(doc("x\ny"), Hunk(1, 2, 1, 1), left = true).text())

        // Mixed endings: only the edited line changes.
        val mixed = "a\r\nb\nc\r\n"
        assertEquals("a\r\nB\r\nc\r\n", FileCompareEngine.editBlock(doc(mixed), Hunk(1, 2, 1, 2), left = true, text = "B").text())
        assertEquals("a\r\nb\nc\r\n", FileCompareEngine.editBlock(doc(mixed), Hunk(0, 1, 0, 1), left = true, text = "a").text())

        // An empty file takes the style of the file the lines come from.
        val fromEmpty = FileCompareEngine.copyBlock(doc("p\r\nq"), doc(""), Hunk(0, 0, 0, 2), toRight = false)
        assertEquals("p\r\nq", fromEmpty.text())
    }

    @Test
    fun parsingKeepsTheFileByteForByte() {
        for (text in listOf("", "\n", "a", "a\n", "a\r\n", "a\r\nb\nc", "a\n\n\nb\r\n\r\n", "﻿bom\n", "lone\rcr\n", "end\r")) {
            val d = doc(text)
            assertEquals(text, d.text())
            assertEquals(text, FileCompareEngine.splitLines(text).size, d.lines.size)
        }
        assertEquals("\r\n", doc("a\r\nb\r\nc\n").newline)
        assertEquals("\n", doc("a\nb\r\nc\n").newline)
        assertEquals("\n", doc("").newline)
        val bytes = "Привет\r\n世界\n".toByteArray()
        assertArrayEquals(bytes, TextDoc.decode(bytes)!!.bytes())
        // Not UTF-8 (Latin-1 "café"): not editable, so it is never rewritten wrong.
        assertNull(TextDoc.decode(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte())))
    }

    @Test
    fun afterABlockIsCopiedTheDiffHasOneBlockLess() {
        val a = doc(left)
        val b = doc(right)
        val hunks = hunks(left, right)
        val newB = FileCompareEngine.copyBlock(a, b, hunks[1], toRight = true)
        val after = FileCompareEngine.hunks(
            (FileCompareEngine.compareText(a.bytes(), newB.bytes(), FileCompareEngine.WHOLE_FILE) as Result.Text).rows
        )
        assertEquals(listOf(Hunk(1, 2, 1, 2), Hunk(5, 6, 5, 5)), after)
    }
}
