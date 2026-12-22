/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.coil

import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream

class ReadableApkCopyTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun copiesOnlyWhatFits() {
        val free = 10L * 1024 * 1024 * 1024
        assertTrue(ReadableApkCopy.canCopy(24L * 1024 * 1024, free))
        assertTrue(ReadableApkCopy.canCopy(ReadableApkCopy.MAX_BYTES, free))
        assertEquals(false, ReadableApkCopy.canCopy(ReadableApkCopy.MAX_BYTES + 1, free))
        assertEquals(false, ReadableApkCopy.canCopy(0, free))
        // Never the last of the storage.
        assertEquals(false, ReadableApkCopy.canCopy(24L * 1024 * 1024, ReadableApkCopy.MIN_FREE_BYTES))
    }

    @Test
    fun copiesTheWholeFileInShortReads() {
        val bytes = ByteArray(300_000) { (it * 31).toByte() }
        // A root stream may give less than asked.
        val slow = object : InputStream() {
            private val source = bytes.inputStream()
            override fun read(): Int = source.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, minOf(len, 1000))
        }
        val target = folder.newFile()
        runBlocking { ReadableApkCopy.copyTo(slow, target) }
        assertArrayEquals(bytes, target.readBytes())
    }

    @Test
    fun stopsAtTheLimitAndWhenCancelled() {
        val target = folder.newFile()
        assertThrows(IOException::class.java) {
            runBlocking { ReadableApkCopy.copyTo(ByteArray(2000).inputStream(), target, maxBytes = 1999) }
        }
        var reads = 0
        val endless = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                return len
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                coroutineContext[Job]!!.cancel()
                ReadableApkCopy.copyTo(endless, target)
            }
        }
        assertEquals(0, reads)
    }
}
