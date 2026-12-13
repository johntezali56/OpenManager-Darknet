/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 3.5.8 (Telegram report): cut, copy, paste, delete and rename inside an APK as inside a ZIP. The
 * archive is rewritten with the other entries as they were.
 */
class ArchiveEditEntriesTest {
    private val dir: File = Files.createTempDirectory("om-edit").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun archive(name: String, vararg entries: Pair<String, String>, stored: Set<String> = emptySet()): File {
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, text) in entries) {
                val bytes = text.toByteArray()
                val e = ZipEntry(entry)
                if (entry in stored) {
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    e.compressedSize = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(e)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun contents(file: File): Map<String, String> = ZipFile(file).use { zip ->
        zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes().toString(Charsets.UTF_8) }
    }

    @Test
    fun namesOfAFolderAndAllInsideIt() {
        val names = listOf("a.txt", "res/", "res/x.xml", "res/v/y.xml", "resources.arsc")
        assertEquals(
            mapOf("res/" to "out/", "res/x.xml" to "out/x.xml", "res/v/y.xml" to "out/v/y.xml"),
            ArchiveWriteBack.renames(names, "res", "out")
        )
        // "res" is not a prefix of "resources.arsc".
        assertEquals(listOf("res/", "res/x.xml", "res/v/y.xml"), ArchiveWriteBack.removals(names, listOf("res")))
        assertEquals("a (1).txt", ArchiveWriteBack.copyName(names, "", "a.txt"))
        assertEquals("res (1)", ArchiveWriteBack.copyName(names, "", "res"))
        assertEquals("lib/a.txt", ArchiveWriteBack.copyName(names, "lib/", "a.txt"))
    }

    @Test
    fun deleteInsideAnApk() {
        val apk = archive(
            "app.apk", "AndroidManifest.xml" to "m", "classes.dex" to "d", "assets/a.txt" to "A",
            "assets/sub/b.txt" to "B", "resources.arsc" to "r", stored = setOf("resources.arsc")
        )
        val removed = ArchiveWriteBack.deleteIn(apk, listOf("assets/sub", "classes.dex"), dir)
        assertEquals(setOf("assets/sub/b.txt", "classes.dex"), removed.toSet())
        assertEquals(mapOf("AndroidManifest.xml" to "m", "assets/a.txt" to "A", "resources.arsc" to "r"), contents(apk))
        // resources.arsc stays stored: Android maps it in place.
        ZipFile(apk).use { assertEquals(ZipEntry.STORED, it.getEntry("resources.arsc").method) }
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".om-tmp") })
    }

    @Test
    fun renameAFileAndAFolder() {
        val zip = archive("a.zip", "x/one.txt" to "1", "x/deep/two.txt" to "2", "top.txt" to "t")
        ArchiveWriteBack.renameIn(zip, "x/one.txt", "uno.txt", dir)
        ArchiveWriteBack.renameIn(zip, "x", "y", dir)
        assertEquals(mapOf("y/uno.txt" to "1", "y/deep/two.txt" to "2", "top.txt" to "t"), contents(zip))
        try {
            ArchiveWriteBack.renameIn(zip, "top.txt", "y", dir)
            fail("a name taken by a folder")
        } catch (_: java8.nio.file.FileAlreadyExistsException) {
        }
        assertEquals(mapOf("y/uno.txt" to "1", "y/deep/two.txt" to "2", "top.txt" to "t"), contents(zip))
    }

    @Test
    fun cutAndPasteInsideTheSameApk() {
        val apk = archive("b.apk", "assets/a.txt" to "A", "res/raw/r.bin" to "R", "classes.dex" to "d")
        ArchiveWriteBack.moveIn(apk, listOf("assets/a.txt", "res/raw"), "assets/moved", dir)
        assertEquals(
            mapOf("assets/moved/a.txt" to "A", "assets/moved/raw/r.bin" to "R", "classes.dex" to "d"),
            contents(apk)
        )
        try {
            ArchiveWriteBack.moveIn(apk, listOf("assets"), "assets/moved", dir)
            fail("a folder into itself")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("into itself"))
        }
    }

    @Test
    fun copyAndPasteInsideTheSameApk() {
        val apk = archive("c.apk", "assets/a.txt" to "A", "classes.dex" to "d")
        val copied = ArchiveWriteBack.copyIn(apk, listOf("assets/a.txt"), "assets", dir)
        assertEquals(listOf("assets/a (1).txt"), copied)
        ArchiveWriteBack.copyIn(apk, listOf("assets"), "", dir)
        assertEquals(
            mapOf(
                "assets/a.txt" to "A", "assets/a (1).txt" to "A", "classes.dex" to "d",
                "assets (1)/a.txt" to "A", "assets (1)/a (1).txt" to "A"
            ),
            contents(apk)
        )
    }

    @Test
    fun aFolderWithoutItsOwnEntryTakesItsNewestTime() {
        // After a rewrite "z/" and "z/sub/" have no entry: they used to show 1970.
        val t = { millis: Long -> java8.nio.file.attribute.FileTime.fromMillis(millis) }
        val tree = mapOf("z" to listOf("z/sub", "z/a.txt"), "z/sub" to listOf("z/sub/b.txt"), "empty" to emptyList())
        // Mixed units, as libarchive gives them: FileTime.compareTo across units is unsupported.
        val seconds = java8.nio.file.attribute.FileTime.from(5, java.util.concurrent.TimeUnit.SECONDS)
        val files = mapOf("z/a.txt" to t(1_000), "z/sub/b.txt" to seconds)
        val times = me.zhanghai.android.files.provider.archive.archiver.ArchiveReader.newestChildTimes(
            listOf("z", "z/sub", "empty"), { it.count { c -> c == '/' } }, { tree[it] }, { files[it] }
        )
        assertEquals(mapOf("z" to 5_000L, "z/sub" to 5_000L), times.mapValues { it.value.toMillis() })
    }

    @Test
    fun theUiOffersTheEditsAndTheSignature() {
        val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val fragment = File(main, "java/me/zhanghai/android/files/filelist/FileListFragment.kt").readText()
        assertTrue(fragment.contains("ArchiveWriteBack.deleteEntries(context, archivePaths)"))
        assertTrue(fragment.contains("ArchiveWriteBack.renameEntry(context, file.path, newName)"))
        assertTrue(fragment.contains("ArchiveWriteBack.moveEntries(context, sources, target)"))
        assertTrue(fragment.contains("ArchiveWriteBack.copyEntries(ctx, sources, target)"))
        assertTrue(fragment.contains("offerToSignChangedApk(activity, changed.archive)"))
        val menu = File(main, "java/me/zhanghai/android/files/filelist/MtFileMenuHelper.kt").readText()
        assertTrue(menu.contains("canEditEntries"))
    }
}
