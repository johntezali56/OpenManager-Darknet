/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DexDebugStripEngineTest {

    private val smali = """
        .class public Lcom/example/Debug;
        .super Ljava/lang/Object;
        .source "Debug.java"

        .method public static add(II)I
            .registers 3
            .param p0, "first"
            .param p1, "second"
            .line 10
            add-int v0, p0, p1
            .local v0, "sum":I
            .line 11
            return v0
        .end method
    """.trimIndent()

    @Test
    fun debugInfoIsDroppedAndTheCodeStaysTheSame() {
        val dir = Files.createTempDirectory("nodebug").toFile()
        try {
            val src = dir.resolve("Debug.smali").apply { writeText(smali) }
            val dex = dir.resolve("classes.dex")
            assertTrue(Smali.assemble(SmaliOptions().apply { apiLevel = 28; outputDexFile = dex.absolutePath }, listOf(src.absolutePath)))
            val before = DexFileFactory.loadDexFile(dex, null)
            val method = before.classes.single().methods.single()
            assertTrue("the input has debug items", method.implementation!!.debugItems.count() > 0)

            val (clean, items, sources) = DexDebugStripEngine.stripDex(before)
            val out = dir.resolve("out.dex")
            DexDebugStripEngine.writeDex(clean, out)
            val after = DexFileFactory.loadDexFile(out, null)
            val cls = after.classes.single()
            assertNull("no source file name", cls.sourceFile)
            val m = cls.methods.single()
            assertEquals(0, m.implementation!!.debugItems.count())
            assertTrue("no parameter names", m.parameters.all { it.name == null })
            assertEquals(
                method.implementation!!.instructions.map { it.opcode },
                m.implementation!!.instructions.map { it.opcode }
            )
            assertEquals(method.implementation!!.registerCount, m.implementation!!.registerCount)
            assertTrue("counted the dropped items: $items", items >= 3)
            assertEquals(1, sources)
            assertTrue("smaller: ${out.length()} < ${dex.length()}", out.length() < dex.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * Each DEX keeps its own format (a973/a976/a979): a 035-039 DEX without debug info must not
     * come out as 040, which Android 10 and older refuse.
     */
    @Test
    fun strippedDexKeepsItsOwnFormat() {
        val dir = Files.createTempDirectory("nodebugfmt").toFile()
        try {
            val src = dir.resolve("Debug.smali").apply { writeText(smali) }
            for ((api, version) in listOf(23 to "035", 25 to "037", 27 to "038", 28 to "039", 30 to "040")) {
                val dex = dir.resolve("in$api.dex")
                assertTrue(Smali.assemble(SmaliOptions().apply { apiLevel = api; outputDexFile = dex.absolutePath }, listOf(src.absolutePath)))
                assertEquals("input for API $api", version, dexVersion(dex))
                val (clean, _, _) = DexDebugStripEngine.stripDex(DexFileFactory.loadDexFile(dex, null))
                val out = dir.resolve("out$api.dex")
                DexDebugStripEngine.writeDex(clean, out)
                assertEquals("output for API $api", version, dexVersion(out))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun dexVersion(file: java.io.File): String =
        String(file.readBytes().copyOfRange(4, 7), Charsets.US_ASCII)
}
