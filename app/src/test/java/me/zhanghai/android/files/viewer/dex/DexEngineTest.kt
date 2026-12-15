/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DexEngineTest {

    private fun buildSampleDex(dir: File): File {
        val srcPairip = dir.resolve("SignatureCheck.smali").apply {
            writeText(
                """
                .class public Lcom/pairip/SignatureCheck;
                .super Ljava/lang/Object;

                .method public static verify()V
                    .registers 1
                    const-string v0, "pairip_guard"
                    return-void
                .end method
                """.trimIndent()
            )
        }
        val srcLicense = dir.resolve("LicenseClient.smali").apply {
            writeText(
                """
                .class public Lcom/pairip/licensecheck/LicenseClient;
                .super Ljava/lang/Object;

                .method public onServiceConnected()V
                    .registers 2
                    const-string v0, "license_fail"
                    return-void
                .end method
                """.trimIndent()
            )
        }
        val srcOther = dir.resolve("Other.smali").apply {
            writeText(
                """
                .class public Lcom/pairip2/Other;
                .super Ljava/lang/Object;

                .method public static noop()V
                    .registers 0
                    return-void
                .end method
                """.trimIndent()
            )
        }
        val srcMain = dir.resolve("AppMain.smali").apply {
            writeText(
                """
                .class public Lcom/example/AppMain;
                .super Ljava/lang/Object;

                .method public static main([Ljava/lang/String;)V
                    .registers 3
                    const-string v0, "z_tail_marker"
                    const-string v1, "\u041f\u0440\u0438\u0432\u0435\u0442 \u043c\u0438\u0440"
                    invoke-static {}, Lcom/pairip/SignatureCheck;->verify()V
                    return-void
                .end method
                """.trimIndent()
            )
        }
        val dex = dir.resolve("classes.dex")
        val ok = Smali.assemble(
            SmaliOptions().apply {
                apiLevel = 28
                outputDexFile = dex.absolutePath
            },
            listOf(
                srcPairip.absolutePath,
                srcLicense.absolutePath,
                srcOther.absolutePath,
                srcMain.absolutePath
            )
        )
        assertTrue("Smali.assemble should succeed", ok)
        return dex
    }

    @Test
    fun `parseDexFull loads members mutf8 strings search hits deletion and string replacement`() {
        val dir = Files.createTempDirectory("dex_engine_test").toFile()
        try {
            val dex = buildSampleDex(dir)

            val parsed = DexEngine.parseDexFull(dex, "classes.dex")
            assertEquals(4, parsed.classes.size)
            assertTrue(parsed.membersByClass["Lcom/example/AppMain;"].orEmpty().contains("main"))
            assertTrue(parsed.membersByClass["Lcom/pairip/licensecheck/LicenseClient;"].orEmpty().contains("onServiceConnected"))

            val stringValues = parsed.strings.map { it.value }.toSet()
            assertTrue("Should read z_tail_marker", "z_tail_marker" in stringValues)
            assertTrue("Should decode non-ASCII MUTF-8", "Привет мир" in stringValues)
            assertTrue("Should read pairip_guard", "pairip_guard" in stringValues)

            val pairipDescriptors = DexEngine.descriptorsInPackage(parsed.classes, "com.pairip")
            assertEquals(
                setOf("Lcom/pairip/SignatureCheck;", "Lcom/pairip/licensecheck/LicenseClient;"),
                pairipDescriptors
            )
            assertFalse("Lcom/pairip2/Other;" in pairipDescriptors)

            val usages = DexEngine.findStringUsages(dex, "pairip_guard", exactMatch = true, sourceDexName = "classes.dex")
            assertEquals(1, usages.size)
            assertEquals("Lcom/pairip/SignatureCheck;", usages.first().classDescriptor)
            assertEquals("verify", usages.first().memberName)

            val mainHits = DexEngine.searchCodeAndMembers(dex, "main", sourceDexName = "classes.dex")
            assertTrue(mainHits.any { it.classDescriptor == "Lcom/example/AppMain;" && it.memberName == "main" })

            val pairipHits = DexEngine.searchCodeAndMembers(dex, "pairip", sourceDexName = "classes.dex")
            assertTrue(
                "MethodReference call inside AppMain.main should be found",
                pairipHits.any { it.classDescriptor == "Lcom/example/AppMain;" && it.memberName == "main" }
            )

            val workDir = dir.resolve("replace_work")
            assertEquals(1, DexEngine.replaceString(dex, "pairip_guard", "clean_ok", workDir))
            assertEquals(1, DexEngine.replaceString(dex, "Привет мир", "Hola mundo", workDir))
            val reloadedStrings = DexEngine.parseDexFull(dex, "classes.dex").strings.map { it.value }.toSet()
            assertTrue("clean_ok" in reloadedStrings)
            assertFalse("pairip_guard" in reloadedStrings)
            assertTrue("Hola mundo" in reloadedStrings)

            val removedPairip = DexEngine.deleteClasses(dex, pairipDescriptors)
            assertEquals(2, removedPairip)
            val afterDelete = DexEngine.parseDexFull(dex, "classes.dex")
            assertEquals(
                listOf("Lcom/example/AppMain;", "Lcom/pairip2/Other;"),
                afterDelete.classes.map { it.descriptor }.sorted()
            )

            val remaining = afterDelete.classes.mapTo(HashSet()) { it.descriptor }
            assertEquals(2, DexEngine.deleteClasses(dex, remaining))
            assertEquals(0, DexEngine.parseDexFull(dex, "classes.dex").classes.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `dexFileOrder sorts multi dex files numerically`() {
        val sorted = listOf("classes10.dex", "classes2.dex", "classes.dex", "classes3.dex")
            .sortedBy { DexEngine.dexFileOrder(it) }
        assertEquals(listOf("classes.dex", "classes2.dex", "classes3.dex", "classes10.dex"), sorted)
    }
}
