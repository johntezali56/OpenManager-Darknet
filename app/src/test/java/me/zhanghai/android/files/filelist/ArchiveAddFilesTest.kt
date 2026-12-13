/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.provider.archive.ArchiveWriteBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry

/** User report a612: copying a file into a folder of an APK worked in MT Manager, not here. */
class ArchiveAddFilesTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")

    @Test
    fun anApkKeepsWhatAndroidMapsStored() {
        assertEquals(ZipEntry.STORED, ArchiveWriteBack.methodFor("resources.arsc", true))
        assertEquals(ZipEntry.STORED, ArchiveWriteBack.methodFor("lib/arm64-v8a/libx.so", true))
        assertEquals(ZipEntry.DEFLATED, ArchiveWriteBack.methodFor("assets/index.android.bundle", true))
        assertEquals(ZipEntry.DEFLATED, ArchiveWriteBack.methodFor("resources.arsc", false))
    }

    @Test
    fun copyPasteAndTheOtherPanelButtonGoIntoTheArchive() {
        val fragment = File(main, "java/me/zhanghai/android/files/filelist/FileListFragment.kt").readText()
        val copy = fragment.substring(fragment.indexOf("fun copyFilesTo("))
        assertTrue(copy.indexOf("copyIntoArchiveIfPossible(") < copy.indexOf("R.string.om_err_copy_into_archive"))
        assertTrue(fragment.contains("pasteState.copy && copyIntoArchiveIfPossible("))
        assertTrue(fragment.contains("ArchiveWriteBack.addFiles(context, target, sources)"))
        assertTrue(fragment.contains("R.string.om_archive_added_apk_message"))
        val activity = File(main, "java/me/zhanghai/android/files/filelist/FileListActivity.kt").readText()
        assertTrue(activity.contains("ArchiveWriteBack.isSupported(opposite.currentPath)"))
    }
}
