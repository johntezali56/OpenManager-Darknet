/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.filelist.CreateItemDialogFragment.Kind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class CreateItemKindTest {

    @Test
    fun theNameSaysWhatIsCreated() {
        assertEquals(Kind.DIRECTORY, CreateItemDialogFragment.kindOf("g"))
        assertEquals(Kind.FILE, CreateItemDialogFragment.kindOf("g.txt"))
        assertEquals(Kind.FILE, CreateItemDialogFragment.kindOf(".nomedia"))
        assertEquals(Kind.JKS, CreateItemDialogFragment.kindOf("release.jks"))
        assertEquals(Kind.JKS, CreateItemDialogFragment.kindOf("debug.KEYSTORE"))
        assertEquals(Kind.BKS, CreateItemDialogFragment.kindOf("g.bks"))
        assertEquals(Kind.EMPTY_ZIP, CreateItemDialogFragment.kindOf("g.zip"))
    }

    @Test
    fun theIconPickWinsOverTheName() {
        // The icon shows what the name suggests until the user taps it.
        assertEquals(true, CreateItemDialogFragment.isDirectory("assets"))
        assertEquals(false, CreateItemDialogFragment.isDirectory("index.html"))
        assertEquals(true, CreateItemDialogFragment.isDirectory("index.html", forced = true))
        assertEquals(false, CreateItemDialogFragment.isDirectory("Makefile", forced = false))
        // Folder picked: a dotted name is still a folder ("v1.2", "res.bak").
        assertEquals(Kind.DIRECTORY, CreateItemDialogFragment.kindOf("v1.2", true))
        assertEquals(Kind.DIRECTORY, CreateItemDialogFragment.kindOf("release.jks", true))
        // File picked: no extension is still a file; a keystore name makes a plain file.
        assertEquals(Kind.FILE, CreateItemDialogFragment.kindOf("Makefile", false))
        assertEquals(Kind.FILE, CreateItemDialogFragment.kindOf("release.jks", false))
        assertEquals(Kind.EMPTY_ZIP, CreateItemDialogFragment.kindOf("g.zip", false))
        // No pick: the name decides, as before.
        assertEquals(Kind.DIRECTORY, CreateItemDialogFragment.kindOf("g", null))
    }

    @Test
    fun theEmptyZipIsAValidZip() {
        ZipInputStream(ByteArrayInputStream(CreateItemDialogFragment.EMPTY_ZIP)).use {
            assertEquals(null, it.nextEntry)
        }
    }
}
