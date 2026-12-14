/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageBoundaryTest {
    @Test
    fun isStorageRoot_stopsAtCanonicalAndPrimaryAliases() {
        val roots = listOf("/storage/emulated/0", "/storage/ABCD-1234")
        assertTrue(StorageBoundary.isStorageRoot("/storage/emulated/0", "/storage/emulated/0", roots))
        assertTrue(StorageBoundary.isStorageRoot("/storage/emulated/0/", null, roots))
        assertTrue(StorageBoundary.isStorageRoot("/sdcard", "/storage/emulated/0", roots))
        assertTrue(StorageBoundary.isStorageRoot("/sdcard", null, emptyList()))
        assertTrue(StorageBoundary.isStorageRoot("/storage/self/primary", null, emptyList()))
        assertTrue(StorageBoundary.isStorageRoot("/storage/ABCD-1234", "/mnt/media_rw/ABCD-1234", roots))
        assertTrue(StorageBoundary.isStorageRoot("/mnt/media_rw/ABCD-1234", "/storage/ABCD-1234", roots))

        assertFalse(StorageBoundary.isStorageRoot("/storage/emulated/0/Download", "/storage/emulated/0/Download", roots))
        assertFalse(StorageBoundary.isStorageRoot("/storage", "/storage", roots))
        assertFalse(StorageBoundary.isStorageRoot("/", "/", roots))
        assertFalse(StorageBoundary.isStorageRoot("/data/local/tmp", "/data/local/tmp", roots))
    }

    @Test
    fun sanitizePastedName_stripsNewlinesControlsAndOuterWhitespace() {
        assertEquals("", NameDialogFragment.sanitizePastedName(null))
        assertEquals("", NameDialogFragment.sanitizePastedName("   \r\n\t  "))
        assertEquals("report 2026", NameDialogFragment.sanitizePastedName("  report\r\n2026\n"))
        assertEquals("clean_file.txt", NameDialogFragment.sanitizePastedName("\u0000clean_\u0007file.txt\u007F"))
        assertEquals("two words", NameDialogFragment.sanitizePastedName("two\t\nwords"))
    }
}
