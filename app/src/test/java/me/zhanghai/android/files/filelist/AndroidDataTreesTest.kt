/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Users a618 / 613: on Android 16 the system picker handed back Download instead of Android/data,
 * OpenManager saved it as "Android/data" and opened Download/<package> ("Path not found"). On
 * Android 10 the folders were never opened directly.
 */
class AndroidDataTreesTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")

    @Test
    fun onlyTheAskedFolderCountsAsAGrant() {
        assertEquals("", AndroidDataTrees.relativeOf("primary:Android/data", false))
        assertEquals("com.x", AndroidDataTrees.relativeOf("primary:Android/data/com.x", false))
        assertEquals("", AndroidDataTrees.relativeOf("primary:Android/obb", true))
        assertNull(AndroidDataTrees.relativeOf("primary:Download", false))
        assertNull(AndroidDataTrees.relativeOf("primary:Android/obb", false))
        assertNull(AndroidDataTrees.relativeOf("primary:Android/database", false))
        assertNull(AndroidDataTrees.relativeOf(null, false))
        assertFalse(AndroidDataTrees.isGrantFor("primary:", false))
    }

    @Test
    fun theDownloadFallbackIsNeverUsedForAndroidData() {
        val trees = listOf("primary:Download")
        assertNull(AndroidDataTrees.pick(trees, { it }, "com.abbyy.mobile.lingvo.market", false))
        assertTrue(AndroidDataTrees.isMislabeled("Android/data", "primary:Download"))
        assertTrue(AndroidDataTrees.isMislabeled("Android/obb", "primary:"))
        assertFalse(AndroidDataTrees.isMislabeled("Android/data", "primary:Android/data"))
        assertFalse(AndroidDataTrees.isMislabeled("Android/data/com.x", "primary:Android/data/com.x"))
        assertFalse(AndroidDataTrees.isMislabeled("Download", "primary:Download"))
        assertFalse(AndroidDataTrees.isMislabeled(null, "primary:Download"))
        assertEquals("Download", AndroidDataTrees.shownName("primary:Download"))
        assertEquals("primary", AndroidDataTrees.shownName("primary:"))
    }

    @Test
    fun theDeepestTreeHoldingThePathWins() {
        val trees = listOf("primary:Android/data", "primary:Android/data/com.x", "primary:Android/data/com.y")
        assertEquals("primary:Android/data/com.x" to "files/a", AndroidDataTrees.pick(trees, { it }, "com.x/files/a", false))
        assertEquals("primary:Android/data/com.x" to "", AndroidDataTrees.pick(trees, { it }, "com.x", false))
        assertEquals("primary:Android/data" to "com.z", AndroidDataTrees.pick(trees, { it }, "com.z", false))
        assertEquals("primary:Android/data" to "", AndroidDataTrees.pick(trees, { it }, "", false))
        // A per-package grant alone does not cover a sibling.
        assertNull(AndroidDataTrees.pick(listOf("primary:Android/data/com.x"), { it }, "com.xy", false))
    }

    @Test
    fun theFragmentChecksThePickerResultAndOpensAndroid10Directly() {
        val source = File(main, "java/me/zhanghai/android/files/filelist/FileListFragment.kt").readText()
        assertTrue(source.contains("AndroidDataTrees.relativeOf(docId, isObb)"))
        assertTrue(source.contains("releasePersistableUriPermission"))
        assertTrue(source.contains("AndroidDataTrees.pick(trees"))
        assertFalse("no match by the saved name", source.contains("customName.contains(\"Android/data\""))
        assertTrue(source.contains("isDirectlyReadable(file.path)"))
    }
}
