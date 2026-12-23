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
import java.io.File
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

    private fun copyFiles() = File(folder.root, "apk_icon").list()!!.size

    @Test
    fun aCopyLivesUntilItIsClosed() {
        val bytes = ByteArray(200_000) { (it * 7).toByte() }
        val copy = runBlocking {
            ReadableApkCopy.copy(bytes.size.toLong(), folder.root) { bytes.inputStream() }
        }
        assertArrayEquals(bytes, copy.file.readBytes())
        assertEquals(false, copy.file.canWrite())
        // Another copy cleans the folder without touching the one still open.
        val other = runBlocking { ReadableApkCopy.copy(1, folder.root) { ByteArray(1).inputStream() } }
        assertArrayEquals(bytes, copy.file.readBytes())
        copy.close()
        copy.close()
        assertEquals(false, copy.file.exists())
        assertTrue(other.file.exists())
        other.close()
        assertEquals(0, copyFiles())
    }

    @Test
    fun leftoversOfAKilledProcessAreDeleted() {
        val leftover = File(folder.newFolder("apk_icon"), "icon123.apk")
        leftover.writeText("old")
        runBlocking { ReadableApkCopy.copy(1, folder.root) { ByteArray(1).inputStream() } }.close()
        assertEquals(false, leftover.exists())
    }

    @Test
    fun aFailedCopyLeavesNothing() {
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("broken")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("broken")
        }
        assertThrows(IOException::class.java) {
            runBlocking { ReadableApkCopy.copy(10, folder.root) { broken } }
        }
        assertThrows(IOException::class.java) {
            runBlocking { ReadableApkCopy.copy(10, folder.root) { throw IOException("no root") } }
        }
        assertEquals(0, copyFiles())
    }

    @Test
    fun anApkOverTheLimitIsNotOpened() {
        var opened = false
        assertThrows(IOException::class.java) {
            runBlocking {
                ReadableApkCopy.copy(ReadableApkCopy.MAX_BYTES + 1, folder.root) {
                    opened = true
                    ByteArray(1).inputStream()
                }
            }
        }
        assertEquals(false, opened)
        assertEquals(0, copyFiles())
    }
}
