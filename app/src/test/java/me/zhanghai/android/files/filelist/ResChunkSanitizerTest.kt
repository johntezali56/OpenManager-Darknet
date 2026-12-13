/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import me.zhanghai.android.files.file.AxmlDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * a548: Quick edit of an APK under NP Manager's newer protection stopped with "Offset 7077893 is
 * out of range 11556": its manifest's string pool declares more strings than its offset table
 * holds, so the table runs into the string data (which Android never reads as offsets).
 */
class ResChunkSanitizerTest {

    private val manifest = """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android"
            package="com.example.protected" android:versionCode="7" android:versionName="1.0">
            <uses-sdk android:minSdkVersion="21" android:targetSdkVersion="34" />
            <application android:label="Protected" android:debuggable="false" />
        </manifest>
    """.trimIndent()

    private fun compiled(): ByteArray =
        XmlCompiler.compile(manifest, XmlCompiler.loadTable(null as ByteArray?))

    /** Position of the manifest's string pool chunk. */
    private fun poolAt(bytes: ByteArray): Int {
        val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = le.getShort(2).toInt() and 0xFFFF
        while (pos < bytes.size) {
            if ((le.getShort(pos).toInt() and 0xFFFF) == 0x0001) return pos
            pos += le.getInt(pos + 4)
        }
        throw AssertionError("no string pool")
    }

    /** The compiled manifest with its string count raised by [extra], the table left as it is. */
    private fun protectedManifest(extra: Int): ByteArray {
        val bytes = compiled()
        val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val pool = poolAt(bytes)
        le.putInt(pool + 8, le.getInt(pool + 8) + extra)
        return bytes
    }

    @Test
    fun aStringCountPastTheOffsetTableIsTrimmedAndTheManifestReads() {
        val bytes = protectedManifest(extra = 6)
        try {
            AndroidManifestBlock.load(bytes.inputStream())
            fail("ARSCLib read the protected manifest as it is; the test no longer reproduces a548")
        } catch (expected: Exception) {
        }
        val fixed = ResChunkSanitizer.sanitize(bytes)
        assertNotSame(bytes, fixed)
        val le = ByteBuffer.wrap(fixed).order(ByteOrder.LITTLE_ENDIAN)
        val pool = poolAt(fixed)
        val original = ByteBuffer.wrap(compiled()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(original.getInt(poolAt(compiled()) + 8), le.getInt(pool + 8))

        val doc = AndroidManifestBlock.load(fixed.inputStream())
        assertEquals("com.example.protected", doc.packageName)
        assertEquals(7, doc.versionCode)
        assertEquals("Protected", doc.applicationLabelString)
        // And quick edit writes it back.
        doc.versionCode = 42
        doc.refresh()
        val again = AndroidManifestBlock.load(doc.bytes.inputStream())
        assertEquals(42, again.versionCode)
        assertEquals(34, again.targetSdkVersion)
        // The viewer decodes it too.
        assertTrue(AxmlDecoder.decode(bytes).contains("com.example.protected"))
    }

    @Test
    fun quickEditReadsAndRewritesAProtectedApk() {
        val dir = File(System.getProperty("java.io.tmpdir"), "om_protected_${System.nanoTime()}")
            .apply { mkdirs() }
        val apk = File(dir, "protected.apk")
        try {
            ZipOutputStream(FileOutputStream(apk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(protectedManifest(extra = 9))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write("dex\n035\u0000".toByteArray())
                zos.closeEntry()
            }
            // What the user saw: "Offset … is out of range …" before the dialog opened.
            val info = ApkQuickEditEngine.loadQuickEditInfo(apk)
            assertEquals("com.example.protected", info.packageName)
            assertEquals(7, info.versionCode)
            assertEquals(34, info.targetSdkVersion)

            val edited = ApkQuickEditEngine.applyQuickEdit(
                apk, File(dir, "edited.apk"),
                ApkQuickEditEngine.QuickEditOptions(
                    versionCode = 8, versionName = "1.1", debuggable = true, autoSign = false
                )
            )
            val again = ApkQuickEditEngine.loadQuickEditInfo(edited)
            assertEquals(8, again.versionCode)
            assertEquals("1.1", again.versionName)
            assertTrue(again.isDebuggable)
            // The edited APK carries a clean manifest: plain ARSCLib reads it as it is.
            val written = ZipFile(edited).use { zip ->
                zip.getInputStream(zip.getEntry("AndroidManifest.xml")).use { it.readBytes() }
            }
            assertSame(written, ResChunkSanitizer.sanitize(written))
            assertEquals("com.example.protected", AndroidManifestBlock.load(written.inputStream()).packageName)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun anOffsetOutsideTheStringDataPointsAtTheFirstString() {
        val bytes = compiled()
        val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val pool = poolAt(bytes)
        val headerSize = le.getShort(pool + 2).toInt() and 0xFFFF
        val count = le.getInt(pool + 8)
        // Whatever the last string is, the file still reads (with the first string in its place).
        val unusedIndex = count - 1
        le.putInt(pool + headerSize + unusedIndex * 4, 7077893)
        val fixed = ResChunkSanitizer.sanitize(bytes)
        assertNotSame(bytes, fixed)
        val fixedLe = ByteBuffer.wrap(fixed).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, fixedLe.getInt(pool + headerSize + unusedIndex * 4))
        assertEquals(count, fixedLe.getInt(pool + 8))
        AndroidManifestBlock.load(fixed.inputStream())
    }

    @Test
    fun aTotalSizePastTheFileIsTheFilesSize() {
        val bytes = compiled()
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(4, bytes.size + 4096)
        val fixed = ResChunkSanitizer.sanitize(bytes)
        assertEquals(bytes.size, ByteBuffer.wrap(fixed).order(ByteOrder.LITTLE_ENDIAN).getInt(4))
    }

    @Test
    fun aNormalFileIsLeftAlone() {
        val bytes = compiled()
        assertSame(bytes, ResChunkSanitizer.sanitize(bytes))
        val text = "<manifest/>".toByteArray()
        assertSame(text, ResChunkSanitizer.sanitize(text))
    }

    /**
     * The compiled manifest with every start element laid out the way obfuscators do it: six junk
     * bytes between the element header and its attributes (attributeStart 26) and four after
     * each attribute (attributeSize 24). Android and apksig read that; ARSCLib keeps the numbers.
     */
    private fun obfuscatedManifest(): ByteArray {
        val bytes = compiled()
        val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = java.io.ByteArrayOutputStream()
        val header = le.getShort(2).toInt() and 0xFFFF
        out.write(bytes, 0, header)
        var p = header
        while (p < bytes.size) {
            val size = le.getInt(p + 4)
            if ((le.getShort(p).toInt() and 0xFFFF) != 0x0102) {
                out.write(bytes, p, size)
                p += size
                continue
            }
            val count = le.getShort(p + 16 + 12).toInt() and 0xFFFF
            val chunk = ByteBuffer.allocate(16 + 20 + 6 + count * 24).order(ByteOrder.LITTLE_ENDIAN)
            chunk.put(bytes, p, 36)
            chunk.putShort(2, 16)
            chunk.putInt(4, chunk.capacity())
            chunk.putShort(16 + 8, 26)
            chunk.putShort(16 + 10, 24)
            chunk.put(byteArrayOf(0x4F, 0x4D, 0x4A, 0x55, 0x4E, 0x4B))
            for (i in 0 until count) {
                chunk.put(bytes, p + 36 + i * 20, 20)
                chunk.put(byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F))
            }
            out.write(chunk.array())
            p += size
        }
        val result = out.toByteArray()
        ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).putInt(4, result.size)
        return result
    }

    private fun apksigMinSdk(manifest: ByteArray): Int =
        com.android.apksig.apk.ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(
            ByteBuffer.wrap(manifest).order(ByteOrder.LITTLE_ENDIAN)
        )

    @Test
    fun obfuscatedElementsAreRewrittenTheWayAndroidReadsThem() {
        val obfuscated = obfuscatedManifest()
        // apksig (like Android) reads the obfuscated layout as it is.
        assertEquals(21, apksigMinSdk(obfuscated))
        val fixed = ResChunkSanitizer.sanitize(obfuscated)
        assertNotSame(obfuscated, fixed)
        // Standard layout again: byte for byte the manifest the compiler wrote.
        assertTrue(compiled().contentEquals(fixed))
        assertEquals(21, apksigMinSdk(fixed))
        assertSame(fixed, ResChunkSanitizer.sanitize(fixed))
    }

    @Test
    fun quickEditOfAnObfuscatedManifestSignsAndStaysReadable() {
        val dir = File(System.getProperty("java.io.tmpdir"), "om_obfuscated_${System.nanoTime()}")
            .apply { mkdirs() }
        val apk = File(dir, "obfuscated.apk")
        try {
            ZipOutputStream(FileOutputStream(apk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(obfuscatedManifest())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write("dex\n035\u0000".toByteArray())
                zos.closeEntry()
            }
            // What the user hit: new attributes (installLocation, debuggable) on elements that
            // kept the obfuscated layout, then "Attributes end offset out of bounds" at signing.
            val edited = ApkQuickEditEngine.applyQuickEdit(
                apk, File(dir, "edited.apk"),
                ApkQuickEditEngine.QuickEditOptions(
                    versionCode = 9, installLocation = 0, debuggable = true, autoSign = true
                )
            )
            val written = ZipFile(edited).use { zip ->
                zip.getInputStream(zip.getEntry("AndroidManifest.xml")).use { it.readBytes() }
            }
            assertEquals(21, apksigMinSdk(written))
            val again = ApkQuickEditEngine.loadQuickEditInfo(edited)
            assertEquals(9, again.versionCode)
            assertEquals(0, again.installLocation)
            assertTrue(again.isDebuggable)
            assertTrue(
                com.android.apksig.ApkVerifier.Builder(edited).build().verify().isVerified
            )
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun signingFallsBackToAReadableMinSdkWhenApksigCannotParseTheManifest() {
        val dir = File(System.getProperty("java.io.tmpdir"), "om_badmanifest_${System.nanoTime()}")
            .apply { mkdirs() }
        val apk = File(dir, "bad.apk")
        try {
            // An element that claims more attribute bytes than its chunk holds: apksig throws
            // MinSdkVersionException; signing must not.
            val bytes = compiled()
            val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var p = le.getShort(2).toInt() and 0xFFFF
            while ((le.getShort(p).toInt() and 0xFFFF) != 0x0102) p += le.getInt(p + 4)
            le.putShort(p + 16 + 8, 22)
            ZipOutputStream(FileOutputStream(apk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(bytes)
                zos.closeEntry()
            }
            try {
                apksigMinSdk(bytes)
                fail("apksig read the broken manifest; the test no longer reproduces the crash")
            } catch (expected: com.android.apksig.apk.MinSdkVersionException) {
            }
            val out = File(dir, "signed.apk")
            ApkSignerHelper.signFileDirect(apk, out, minSdkHint = 21)
            assertTrue(out.length() > 0)
            val out2 = File(dir, "signed2.apk")
            ApkSignerHelper.signFileDirect(apk, out2)
            assertTrue(out2.length() > 0)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
