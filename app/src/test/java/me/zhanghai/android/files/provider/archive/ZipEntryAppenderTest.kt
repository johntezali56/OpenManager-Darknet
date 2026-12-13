/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** "New folder" and "New file" inside a ZIP: the archive must stay valid, every entry intact. */
class ZipEntryAppenderTest {

    private val text = "hello\n".repeat(500).toByteArray()
    private val stored = ByteArray(4096) { (it * 7).toByte() }

    private fun sampleZip(dir: File, comment: String? = "kept comment"): File {
        val file = File(dir, "sample.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("docs/"))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("docs/readme.txt"))
            zip.write(text)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("lib/arm64-v8a/libx.so").apply {
                method = ZipEntry.STORED
                size = stored.size.toLong()
                crc = CRC32().apply { update(stored) }.value
            })
            zip.write(stored)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ñandú.txt"))
            zip.write("utf8".toByteArray())
            zip.closeEntry()
            if (comment != null) zip.setComment(comment)
        }
        return file
    }

    private fun entries(file: File): Map<String, ByteArray?> =
        ZipFile(file).use { zip ->
            zip.entries().toList().associate { e ->
                e.name to if (e.isDirectory) null else zip.getInputStream(e).use { it.readBytes() }
            }
        }

    private fun streamNames(file: File): List<String> =
        ZipInputStream(file.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { e -> zip.readBytes(); e.name }.toList()
        }

    private fun tempDir(): File = Files.createTempDirectory("om_zip").toFile()

    @Test
    fun aFolderAndAnEmptyFileAreAddedAndTheZipStaysValid() {
        val dir = tempDir()
        try {
            val zip = sampleZip(dir)
            val before = entries(zip)
            val oldBytes = zip.readBytes()
            val oldCentral = java.io.RandomAccessFile(zip, "r").use { ZipEntryAppender.readLayout(it).centralOffset }
            ZipEntryAppender.add(zip, "docs/new folder/")
            ZipEntryAppender.add(zip, "docs/new folder/empty.txt")
            ZipEntryAppender.add(zip, "root.txt")
            val after = entries(zip)
            // Every old entry is still there, byte for byte.
            for ((name, data) in before) {
                assertTrue(name, after.containsKey(name))
                if (data != null) assertArrayEquals(name, data, after[name])
            }
            assertEquals(before.size + 3, after.size)
            ZipFile(zip).use { z ->
                assertTrue(z.getEntry("docs/new folder/").isDirectory)
                assertEquals(0L, z.getEntry("docs/new folder/empty.txt").size)
                assertFalse(z.getEntry("docs/new folder/empty.txt").isDirectory)
                assertEquals("kept comment", z.comment)
            }
            assertArrayEquals(ByteArray(0), after["root.txt"])
            // Read front to back too (local headers), as libarchive and unzip do.
            assertEquals(after.keys.sorted(), streamNames(zip).sorted())
            // The old entries' bytes did not move: stored data keeps its alignment.
            assertArrayEquals(oldBytes.copyOfRange(0, oldCentral.toInt()), zip.readBytes().copyOfRange(0, oldCentral.toInt()))
            // No temporary file left behind.
            assertEquals(listOf("sample.zip"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aTakenNameIsRefusedAndTheArchiveIsUntouched() {
        val dir = tempDir()
        try {
            val zip = sampleZip(dir)
            val bytes = zip.readBytes()
            for (name in listOf("docs/", "docs/readme.txt", "docs/readme.txt/", "lib/", "lib/arm64-v8a")) {
                try {
                    ZipEntryAppender.add(zip, name)
                    fail("$name was added twice")
                } catch (e: java8.nio.file.FileAlreadyExistsException) {
                    // expected
                }
            }
            assertArrayEquals(bytes, zip.readBytes())
            assertEquals(listOf("sample.zip"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anEmptyZipAndAFileWithDataWork() {
        val dir = tempDir()
        try {
            val zip = File(dir, "empty.zip")
            zip.writeBytes(ByteArray(22).also { it[0] = 0x50; it[1] = 0x4b; it[2] = 0x05; it[3] = 0x06 })
            ZipEntryAppender.add(zip, "a/")
            ZipEntryAppender.add(zip, "a/inner.zip", ByteArray(22).also { it[0] = 0x50; it[1] = 0x4b; it[2] = 0x05; it[3] = 0x06 })
            val after = entries(zip)
            assertEquals(setOf("a/", "a/inner.zip"), after.keys)
            assertEquals(22, after["a/inner.zip"]!!.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun anApkSigningBlockIsDroppedAndTheApkStillReads() {
        val dir = tempDir()
        try {
            val plain = sampleZip(dir, comment = null).readBytes()
            // Insert a v2-style signing block between the last entry and the central directory.
            val end = plain.size - 22
            val cdOffset = ByteBuffer.wrap(plain, end + 16, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val payload = ByteArray(64) { 9 }
            val blockSize = 8L + payload.size + 8 + 16 // pairs + size + magic, without the first size
            val block = ByteArrayOutputStream().apply {
                val head = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(blockSize).array()
                write(head)
                write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(payload.size.toLong()).array())
                write(payload)
                write(head)
                write("APK Sig Block 42".toByteArray())
            }.toByteArray()
            val signed = plain.copyOfRange(0, cdOffset) + block + plain.copyOfRange(cdOffset, plain.size)
            ByteBuffer.wrap(signed).order(ByteOrder.LITTLE_ENDIAN).putInt(signed.size - 22 + 16, cdOffset + block.size)
            val apk = File(dir, "app.apk")
            apk.writeBytes(signed)
            java.io.RandomAccessFile(apk, "r").use {
                assertEquals(cdOffset.toLong(), ZipEntryAppender.readLayout(it).dataEnd)
            }
            ZipEntryAppender.add(apk, "assets/new/")
            val bytes = apk.readBytes()
            assertFalse(String(bytes, Charsets.ISO_8859_1).contains("APK Sig Block 42"))
            assertTrue(entries(apk).containsKey("assets/new/"))
            assertEquals(entries(File(dir, "sample.zip")).size + 1, entries(apk).size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun notAZipIsAnErrorAndNothingChanges() {
        val dir = tempDir()
        try {
            val file = File(dir, "fake.zip")
            file.writeText("not a zip at all, just text")
            try {
                ZipEntryAppender.add(file, "x/")
                fail("a text file was treated as a ZIP")
            } catch (e: java.io.IOException) {
                assertTrue(e.message!!.contains("ZIP"))
            }
            assertEquals("not a zip at all, just text", file.readText())
            assertEquals(listOf("fake.zip"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
