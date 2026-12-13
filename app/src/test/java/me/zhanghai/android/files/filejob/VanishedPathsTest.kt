/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import java8.nio.file.AccessDeniedException
import java8.nio.file.FileVisitResult
import java8.nio.file.NoSuchFileException
import java8.nio.file.Path
import java8.nio.file.attribute.BasicFileAttributes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/**
 * The crash log of v3.5.6 (SM-A075M, Android 16): deleting from the SD card ended with
 * `NoSuchFileException: /storage/3457-A081/Android/data/mark.via.gp: opendir: No such file or
 * directory` thrown out of FileJobsKt.scan, and the whole DeleteFileJob failed.
 */
class VanishedPathsTest {
    private val sdPath = "/storage/3457-A081/Android/data/mark.via.gp"

    private fun path(name: String): Path = Proxy.newProxyInstance(
        Path::class.java.classLoader, arrayOf(Path::class.java)
    ) { proxy, method, args ->
        when (method.name) {
            "toString" -> name
            "hashCode" -> name.hashCode()
            "equals" -> proxy === args?.get(0)
            else -> throw UnsupportedOperationException(method.name)
        }
    } as Path

    private fun attributes(directory: Boolean): BasicFileAttributes = Proxy.newProxyInstance(
        BasicFileAttributes::class.java.classLoader, arrayOf(BasicFileAttributes::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "isDirectory" -> directory
            "isRegularFile" -> !directory
            "size" -> 10L
            else -> false
        }
    } as BasicFileAttributes

    private fun opendirFailed() = NoSuchFileException(sdPath, null, "opendir: No such file or directory")

    @Test
    fun theScanSkipsAFolderThatOpendirCannotFind() {
        // The walk as Files.walkFileTree runs it over /storage/3457-A081/Android/data: the
        // folder is listed, then opening mark.via.gp fails with ENOENT.
        var counted = 0
        val visitor = ScanVisitor { counted++ }
        val parent = path("/storage/3457-A081/Android/data")
        val gone = path(sdPath)
        val kept = path("/storage/3457-A081/Android/data/other.txt")
        assertEquals(FileVisitResult.CONTINUE, visitor.preVisitDirectory(parent, attributes(true)))
        assertEquals(FileVisitResult.CONTINUE, visitor.visitFileFailed(gone, opendirFailed()))
        assertEquals(FileVisitResult.CONTINUE, visitor.visitFile(kept, attributes(false)))
        assertEquals(FileVisitResult.CONTINUE, visitor.postVisitDirectory(parent, opendirFailed()))
        assertEquals(2, counted)
        assertEquals(listOf(gone), visitor.skipped)
    }

    @Test
    fun otherScanErrorsStillStopTheJob() {
        val visitor = ScanVisitor { }
        val denied = AccessDeniedException("/data/data/x")
        try {
            visitor.visitFileFailed(path("/data/data/x"), denied)
            fail("an access error must not be skipped silently")
        } catch (e: IOException) {
            assertSame(denied, e)
        }
    }

    @Test
    fun deletingAPathAlreadyGoneIsDone() {
        assertNull(VanishedPaths.deleteFailure(path(sdPath), opendirFailed(), stillExists = false) { it })
    }

    @Test
    fun aHiddenAppFolderGivesAClearErrorNotAStack() {
        val failure = VanishedPaths.deleteFailure(path(sdPath), opendirFailed(), stillExists = true) {
            "$it: hidden by Android"
        }
        assertTrue(failure is ProtectedFolderException)
        assertEquals("$sdPath: hidden by Android", failure.toString())
        assertTrue(failure!!.cause is NoSuchFileException)
    }

    @Test
    fun otherDeleteErrorsAreKept() {
        val denied = AccessDeniedException("/sdcard/a")
        assertSame(denied, VanishedPaths.deleteFailure(path("/sdcard/a"), denied, stillExists = true) { it })
        val missing = NoSuchFileException("/sdcard/Download/x")
        assertSame(missing, VanishedPaths.deleteFailure(path("/sdcard/Download/x"), missing, stillExists = true) { it })
    }

    @Test
    fun protectedFoldersOnEveryVolume() {
        assertTrue(VanishedPaths.isProtectedAppFolder(sdPath))
        assertTrue(VanishedPaths.isProtectedAppFolder("$sdPath/files/a.txt"))
        assertTrue(VanishedPaths.isProtectedAppFolder("/storage/emulated/0/Android/obb/com.game"))
        assertFalse(VanishedPaths.isProtectedAppFolder("/storage/emulated/0/Android/data"))
        assertFalse(VanishedPaths.isProtectedAppFolder("/storage/emulated/0/Download/Android/data/x"))
        assertFalse(VanishedPaths.isProtectedAppFolder("/data/data/com.x"))
    }
}
