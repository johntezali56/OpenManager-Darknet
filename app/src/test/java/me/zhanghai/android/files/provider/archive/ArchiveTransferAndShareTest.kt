/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * GitHub Issue #8: dual-pane direct archive-to-archive push (copy/move without manual extraction)
 * and sharing files directly from inside an archive.
 */
class ArchiveTransferAndShareTest {
    private val dir: File = Files.createTempDirectory("om-xfer-share").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun archive(
        name: String,
        vararg entries: Pair<String, String>,
        stored: Set<String> = emptySet()
    ): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, text) in entries) {
                val bytes = text.toByteArray()
                val e = ZipEntry(entry)
                if (entry in stored || entry.endsWith("/")) {
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    e.compressedSize = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(e)
                if (bytes.isNotEmpty()) zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun contents(file: File): Map<String, String> = ZipFile(file).use { zip ->
        zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes().toString(Charsets.UTF_8) }
    }

    @Test
    fun transferBetweenZipFilesCopiesEntriesAndFoldersWithoutChangingSource() {
        val src = archive(
            "a.zip",
            "doc/readme.txt" to "hello world",
            "empty/" to "",
            "keep.txt" to "unchanged"
        )
        val dst = archive(
            "b.zip",
            "existing.txt" to "base"
        )

        val result = ArchiveWriteBack.transferBetweenZipFiles(
            sourceArchive = src,
            sourceEntries = listOf("doc", "empty"),
            targetArchive = dst,
            targetDirEntry = "imported",
            move = false,
            tempDir = dir
        )

        assertFalse(result.targetIsApk)
        assertEquals(null, result.sourceArchive)
        assertTrue(result.removedFromSource.isEmpty())
        assertEquals(
            mapOf(
                "existing.txt" to "base",
                "imported/doc/readme.txt" to "hello world",
                "imported/empty/" to ""
            ),
            contents(dst)
        )
        assertEquals(
            mapOf(
                "doc/readme.txt" to "hello world",
                "empty/" to "",
                "keep.txt" to "unchanged"
            ),
            contents(src)
        )
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".om-tmp") })
    }

    @Test
    fun transferBetweenZipFilesMovesIntoApkPreservingStoredEntries() {
        val src = archive(
            "mod.zip",
            "lib/arm64-v8a/libnative.so" to "ELF_DATA",
            "assets/patch.bin" to "PATCH",
            "stay.txt" to "keep-me"
        )
        val dstApk = archive(
            "target.apk",
            "resources.arsc" to "ARSC",
            "classes.dex" to "DEX",
            stored = setOf("resources.arsc")
        )

        val result = ArchiveWriteBack.transferBetweenZipFiles(
            sourceArchive = src,
            sourceEntries = listOf("lib", "assets/patch.bin"),
            targetArchive = dstApk,
            targetDirEntry = "",
            move = true,
            tempDir = dir
        )

        assertTrue(result.targetIsApk)
        assertFalse(result.sourceIsApk)
        assertEquals(src, result.sourceArchive)
        assertEquals(
            mapOf(
                "resources.arsc" to "ARSC",
                "classes.dex" to "DEX",
                "lib/arm64-v8a/libnative.so" to "ELF_DATA",
                "assets/patch.bin" to "PATCH"
            ),
            contents(dstApk)
        )
        ZipFile(dstApk).use { zip ->
            assertEquals(ZipEntry.STORED, zip.getEntry("resources.arsc").method)
            assertEquals(ZipEntry.STORED, zip.getEntry("lib/arm64-v8a/libnative.so").method)
        }
        assertEquals(mapOf("stay.txt" to "keep-me"), contents(src))
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".om-tmp") })
    }

    @Test
    fun shareHelperSanitizesNamesIsolatesDuplicatesAndCleansStaleSessions() {
        assertEquals("photo.png", ArchiveShareHelper.sanitizeFileName("../../evil\u0001/photo.png"))
        assertEquals("file", ArchiveShareHelper.sanitizeFileName(".."))

        val session = File(dir, "${ArchiveShareHelper.SHARE_CACHE_DIR}/s_new").apply { mkdirs() }
        val first = ArchiveShareHelper.stageStreamToSession(
            session,
            "folder/report.pdf",
            ByteArrayInputStream("first-pdf".toByteArray())
        )
        val second = ArchiveShareHelper.stageStreamToSession(
            session,
            "other/report.pdf",
            ByteArrayInputStream("second-pdf".toByteArray())
        )

        assertEquals("report.pdf", first.name)
        assertEquals("report.pdf", second.name)
        assertTrue(first.canonicalPath != second.canonicalPath)
        assertEquals("first-pdf", first.readText())
        assertEquals("second-pdf", second.readText())

        val stale = File(dir, "${ArchiveShareHelper.SHARE_CACHE_DIR}/s_old").apply {
            mkdirs()
            File(this, "old.txt").writeText("stale")
            setLastModified(System.currentTimeMillis() - ArchiveShareHelper.STALE_MS - 60_000L)
        }
        ArchiveShareHelper.cleanStaleSessions(dir)
        assertFalse("Stale share session should be deleted", stale.exists())
        assertTrue("Fresh share session must remain", session.exists())
    }

    @Test
    fun uiAndFileProviderWireArchiveTransferAndShareSafely() {
        val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val fragment = File(main, "java/me/zhanghai/android/files/filelist/FileListFragment.kt").readText()
        val activity = File(main, "java/me/zhanghai/android/files/filelist/FileListActivity.kt").readText()
        val menu = File(main, "java/me/zhanghai/android/files/filelist/MtFileMenuHelper.kt").readText()
        val provider = File(main, "java/me/zhanghai/android/files/file/FileProvider.kt").readText()

        assertTrue(fragment.contains("ArchiveWriteBack.transferBetweenArchives("))
        assertTrue(fragment.contains("ArchiveShareHelper.stagePathsForShare("))
        assertTrue(activity.contains("oppositeIsEditableArchive"))
        assertTrue(menu.contains("isOppositeEditableArchive"))
        assertTrue(provider.contains("if (path.isArchivePath)"))
    }
}
