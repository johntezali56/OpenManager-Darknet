/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConfirmDeleteSizeTest {

    @Test
    fun singleAndMultipleLocalFilesComputeImmediateTotals() {
        val single = DeleteSizeSummary.computeInitialSnapshot(
            listOf(DeleteSizeSummary.EntryInfo(isDirectory = false, isRemote = false, sizeBytes = 4096L))
        )
        assertEquals(4096L, single.totalBytes)
        assertEquals(1L, single.itemCount)
        assertFalse(single.hasLocalDirectories)
        assertFalse(single.isCalculating)
        assertTrue(DeleteSizeSummary.shouldShowSizeLine(single))
        assertFalse(DeleteSizeSummary.shouldShowItemCount(single, selectedCount = 1))

        val multi = DeleteSizeSummary.computeInitialSnapshot(
            listOf(
                DeleteSizeSummary.EntryInfo(isDirectory = false, isRemote = false, sizeBytes = 1000L),
                DeleteSizeSummary.EntryInfo(isDirectory = false, isRemote = false, sizeBytes = -1L)
            )
        )
        assertEquals(1000L, multi.totalBytes)
        assertEquals(2L, multi.itemCount)
        assertTrue(DeleteSizeSummary.shouldShowSizeLine(multi))
        assertTrue(DeleteSizeSummary.shouldShowItemCount(multi, selectedCount = 2))
    }

    @Test
    fun localDirectoriesTriggerCalculationWhileRemoteOnlyFoldersHideSizeLine() {
        val localDir = DeleteSizeSummary.computeInitialSnapshot(
            listOf(DeleteSizeSummary.EntryInfo(isDirectory = true, isRemote = false, sizeBytes = 4096L))
        )
        assertTrue(localDir.hasLocalDirectories)
        assertTrue(localDir.isCalculating)
        assertEquals(0L, localDir.totalBytes)
        assertTrue(DeleteSizeSummary.shouldShowSizeLine(localDir))
        assertTrue(DeleteSizeSummary.shouldShowItemCount(localDir, selectedCount = 1))

        val remoteOnlyDir = DeleteSizeSummary.computeInitialSnapshot(
            listOf(DeleteSizeSummary.EntryInfo(isDirectory = true, isRemote = true, sizeBytes = 0L))
        )
        assertFalse(remoteOnlyDir.hasLocalDirectories)
        assertTrue(remoteOnlyDir.hasUnmeasuredRemoteDirs)
        assertFalse(remoteOnlyDir.isCalculating)
        assertFalse(DeleteSizeSummary.shouldShowSizeLine(remoteOnlyDir))

        val mixedRemoteDirAndFile = DeleteSizeSummary.computeInitialSnapshot(
            listOf(
                DeleteSizeSummary.EntryInfo(isDirectory = true, isRemote = true, sizeBytes = 0L),
                DeleteSizeSummary.EntryInfo(isDirectory = false, isRemote = true, sizeBytes = 2048L)
            )
        )
        assertTrue(DeleteSizeSummary.shouldShowSizeLine(mixedRemoteDirAndFile))
        assertEquals(2048L, mixedRemoteDirAndFile.totalBytes)
    }

    @Test
    fun dialogUsesNativeWalkAndAllLocalesDefineDeleteSizeStrings() {
        val mainBase = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val dialogSrc = mainBase.resolve(
            "java/me/zhanghai/android/files/filelist/ConfirmDeleteFilesDialogFragment.kt"
        ).readText()
        assertTrue(dialogSrc.contains("NativeWalk.dirSize"))
        assertTrue(dialogSrc.contains("isRemotePath"))
        assertTrue(dialogSrc.contains("sizeJob?.cancel()"))

        val files = listOf(
            "values/strings.xml",
            "values-es/strings.xml",
            "values-zh-rCN/strings_om.xml",
            "values-pt-rBR/strings_om.xml",
            "values-ru/strings_om.xml",
            "values-vi/strings_om.xml",
            "values-in/strings_om.xml"
        )
        val keys = listOf(
            "om_delete_size_calculating",
            "om_delete_size_only",
            "om_delete_size_with_items",
            "om_delete_size_with_items_calculating"
        )
        for (rel in files) {
            val xml = mainBase.resolve("res/$rel").readText()
            for (key in keys) {
                assertTrue("Missing $key in $rel", xml.contains("name=\"$key\""))
            }
        }
    }
}
