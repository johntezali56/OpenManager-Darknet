/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableDexFile
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction31c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DexEngineTest {

    private fun buildSampleDex(dir: File, apiLevel: Int = 28): File {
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
                this.apiLevel = apiLevel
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
            assertEquals(
                listOf("Lcom/pairip/licensecheck/LicenseClient;" to "onServiceConnected"),
                parsed.searchClasses("onserviceCONNECTED").map { it.model.descriptor to it.matchedMember }
            )
            // Found by its own name: the member that matches too ("main") is not given.
            assertEquals(
                listOf("Lcom/example/AppMain;" to null),
                parsed.searchClasses("main").map { it.model.descriptor to it.matchedMember }
            )
            val mainClass = parsed.classes.single { it.simpleName == "AppMain" }
            assertTrue(
                "A class's descriptor is the string of the pool, not a copy",
                parsed.strings.any { it.value === mainClass.descriptor }
            )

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

    // Package actions (a848/a850): search in package, add class, export Smali, rename package.

    private fun classesOf(dex: File) =
        me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dex).classes.associateBy { it.type }

    private inline fun withSampleDex(block: (File, File) -> Unit) {
        val dir = Files.createTempDirectory("dex_pkg_test").toFile()
        try {
            block(buildSampleDex(dir), dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a giant string is found in every method that uses it`() {
        val dir = Files.createTempDirectory("dex_giant_test").toFile()
        try {
            val dex = dir.resolve("classes.dex")
            val giant = "QUJD".repeat(250_000) + "Needle"
            val methods = (0 until 40).map { i ->
                val code = ImmutableMethodImplementation(
                    1,
                    listOf(
                        ImmutableInstruction31c(Opcode.CONST_STRING_JUMBO, 0, ImmutableStringReference(giant)),
                        ImmutableInstruction10x(Opcode.RETURN_VOID)
                    ),
                    null,
                    null
                )
                ImmutableMethod("La/A;", "m$i", emptyList(), "V", 9, null, null, code)
            }
            val cls = ImmutableClassDef("La/A;", 1, "Ljava/lang/Object;", null, null, null, null, methods)
            DexPool.writeTo(dex.absolutePath, ImmutableDexFile(Opcodes.forApi(28), listOf(cls)))

            assertTrue(DexEngine.searchCodeAndMembers(dex, "not there").isEmpty())
            val hits = DexEngine.searchCodeAndMembers(dex, "needle")
            assertEquals(40, hits.size)
            assertTrue(hits.all { it.snippet.length <= 122 })
            assertEquals(40, DexEngine.findStringUsages(dex, giant, exactMatch = true).size)
            assertEquals(7, DexEngine.findStringUsages(dex, giant, exactMatch = true, limit = 7).size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `searching the code stops once cancelled`() = withSampleDex { dex, _ ->
        assertTrue(DexEngine.searchCodeAndMembers(dex, "pairip") { true }.isEmpty())
        assertTrue(DexEngine.findStringUsages(dex, "pairip_guard", exactMatch = true) { true }.isEmpty())
        var checks = 0
        val hits = DexEngine.searchCodeAndMembers(dex, "L") { ++checks > 1 }
        assertEquals(1, hits.map { it.classDescriptor }.distinct().size)
    }

    @Test
    fun `searchCodeAndMembers only searches the given package and its subpackages`() = withSampleDex { dex, _ ->
        val all = DexEngine.searchCodeAndMembers(dex, "pairip")
        assertTrue(all.any { it.classDescriptor == "Lcom/pairip2/Other;" })
        val inPackage = DexEngine.searchCodeAndMembers(dex, "pairip", packageName = "com.pairip")
        assertEquals(
            setOf("Lcom/pairip/SignatureCheck;", "Lcom/pairip/licensecheck/LicenseClient;"),
            inPackage.mapTo(HashSet()) { it.classDescriptor }
        )
        // Code of another package that calls into it is not part of it.
        assertTrue(DexEngine.searchCodeAndMembers(dex, "verify").any { it.classDescriptor == "Lcom/example/AppMain;" })
        assertTrue(DexEngine.searchCodeAndMembers(dex, "verify", packageName = "com.pairip")
            .none { it.classDescriptor == "Lcom/example/AppMain;" })
        assertTrue(DexEngine.searchCodeAndMembers(dex, "license_fail", packageName = "com.example").isEmpty())
        assertEquals(1, DexEngine.searchCodeAndMembers(dex, "license_fail", packageName = "com.pairip.licensecheck").size)
    }

    @Test
    fun `addEmptyClass adds a class with a constructor and refuses duplicates and bad names`() = withSampleDex { dex, dir ->
        val desc = DexEngine.addEmptyClass(dex, "com.example", "Helper", File(dir, "work"))
        assertEquals("Lcom/example/Helper;", desc)
        val classes = classesOf(dex)
        assertEquals(5, classes.size)
        val helper = classes.getValue(desc)
        assertEquals("Ljava/lang/Object;", helper.superclass)
        assertTrue(helper.methods.any { it.name == "<init>" })
        // The other classes are untouched.
        assertTrue(DexEngine.disassembleClassDef(classes.getValue("Lcom/example/AppMain;")).contains("z_tail_marker"))
        assertEquals(5, DexEngine.parseDexFull(dex).classes.size)

        for ((pkg, name) in listOf("com.example" to "Helper", "com.example" to "1Bad", "com..x" to "Ok", "com.example" to "a.b")) {
            assertTrue("$pkg/$name", runCatching { DexEngine.addEmptyClass(dex, pkg, name, File(dir, "w2")) }.isFailure)
        }
        assertEquals(5, classesOf(dex).size)
    }

    @Test
    fun `exportPackageSmali writes one smali entry per class of the package`() = withSampleDex { dex, _ ->
        val out = java.io.ByteArrayOutputStream()
        // The same DEX twice: each class is written once.
        val count = DexEngine.exportPackageSmali(listOf(dex, dex), "com.pairip", out)
        assertEquals(2, count)
        val entries = LinkedHashMap<String, String>()
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                entries[e.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        assertEquals(setOf("com/pairip/SignatureCheck.smali", "com/pairip/licensecheck/LicenseClient.smali"), entries.keys)
        assertTrue(entries.getValue("com/pairip/SignatureCheck.smali").contains(".class public Lcom/pairip/SignatureCheck;"))
        assertTrue(entries.getValue("com/pairip/SignatureCheck.smali").contains("pairip_guard"))
    }

    @Test
    fun `renamePackageInSmali moves only types of the package`() {
        val smali = """
            .method a(ILcom/a/B;[Lcom/a/C;J[[Lcom/a/sub/D;)Lcom/a/E;
            invoke-static {}, Lcom/a/B;->go(Lcom/ab/X;ZLcom/a/B;)V
            .field f:Lorg/xLcom/a/B;
        """.trimIndent()
        val renamed = DexEngine.renamePackageInSmali(smali, "com.a", "net.z")
        assertEquals(
            """
            .method a(ILnet/z/B;[Lnet/z/C;J[[Lnet/z/sub/D;)Lnet/z/E;
            invoke-static {}, Lnet/z/B;->go(Lcom/ab/X;ZLnet/z/B;)V
            .field f:Lorg/xLcom/a/B;
            """.trimIndent(),
            renamed
        )
        assertEquals("Lnet/z/sub/D;", DexEngine.renamedDescriptor("Lcom/a/sub/D;", "com.a", "net.z"))
        assertEquals("Lcom/ab/D;", DexEngine.renamedDescriptor("Lcom/ab/D;", "com.a", "net.z"))
    }

    @Test
    fun `renamePackage moves classes and rewrites references in other packages`() = withSampleDex { dex, dir ->
        val count = DexEngine.renamePackage(dex, "com.pairip", "org.guard", File(dir, "work"))
        // Its two classes plus AppMain, which calls SignatureCheck.verify().
        assertEquals(3, count)
        val classes = classesOf(dex)
        assertEquals(
            setOf("Lorg/guard/SignatureCheck;", "Lorg/guard/licensecheck/LicenseClient;", "Lcom/pairip2/Other;", "Lcom/example/AppMain;"),
            classes.keys
        )
        val main = DexEngine.disassembleClassDef(classes.getValue("Lcom/example/AppMain;"))
        assertTrue(main.contains("Lorg/guard/SignatureCheck;->verify()V"))
        assertFalse(main.contains("Lcom/pairip/"))
        assertTrue(DexEngine.disassembleClassDef(classes.getValue("Lorg/guard/SignatureCheck;")).contains("pairip_guard"))
        // Strings and the look-alike package are kept.
        assertTrue(DexEngine.parseDexFull(dex).strings.any { it.value == "Привет мир" })

        // Nothing left to rename; a package inside itself or a bad name is refused.
        assertEquals(0, DexEngine.renamePackage(dex, "com.pairip", "org.other", File(dir, "w2")))
        assertTrue(runCatching { DexEngine.renamePackage(dex, "org.guard", "org.guard.inner", File(dir, "w3")) }.isFailure)
        assertTrue(runCatching { DexEngine.renamePackage(dex, "org.guard", "org..x", File(dir, "w4")) }.isFailure)
        assertEquals(4, classesOf(dex).size)
    }

    @Test
    fun `renamePackage refuses to overwrite an existing class`() = withSampleDex { dex, dir ->
        DexEngine.addEmptyClass(dex, "com.pairip2", "SignatureCheck", File(dir, "w1"))
        val before = dex.readBytes()
        assertTrue(runCatching { DexEngine.renamePackage(dex, "com.pairip", "com.pairip2", File(dir, "w2")) }.isFailure)
        assertTrue(before.contentEquals(dex.readBytes()))
    }

    // a973: every edit wrote the DEX as 040 (API 34), which Android 10 and older refuse.

    private fun dexVersion(dex: File): String = String(dex.readBytes(), 4, 3, Charsets.US_ASCII)

    private fun mainSmali(body: String) = """
        .class public Lcom/example/AppMain;
        .super Ljava/lang/Object;

        .method public static main([Ljava/lang/String;)V
            .registers 3
            $body
            return-void
        .end method
    """.trimIndent()

    @Test
    fun `edits keep the DEX format of the file and move up only for an instruction it lacks`() {
        val dir = Files.createTempDirectory("dex_version_test").toFile()
        try {
            val dex = buildSampleDex(dir, apiLevel = 23)
            assertEquals("035", dexVersion(dex))

            assertEquals(1, DexEngine.replaceString(dex, "pairip_guard", "clean_ok", File(dir, "w1")))
            assertEquals("035", dexVersion(dex))
            DexEngine.addEmptyClass(dex, "com.example", "Helper", File(dir, "w2"))
            assertEquals("035", dexVersion(dex))
            assertEquals(1, DexEngine.deleteClasses(dex, setOf("Lcom/pairip2/Other;")))
            assertEquals("035", dexVersion(dex))
            // The Toast cleaner writes the classes it changed over the rest.
            val plain = DexEngine.assembleClasses(
                mapOf("Lcom/example/AppMain;" to mainSmali("const-string v0, \"no_toast\"")),
                File(dir, "w3").apply { mkdirs() }
            )
            assertEquals(1, plain.size)
            DexEngine.writeWithReplacedClasses(
                me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dex), plain, dex
            )
            assertEquals("035", dexVersion(dex))
            assertEquals(4, classesOf(dex).size)

            // const-method-handle came with 039: the lowest format that has it.
            val handle = DexEngine.assembleClasses(
                mapOf(
                    "Lcom/example/AppMain;" to mainSmali(
                        "const-method-handle v0, invoke-static@Ljava/lang/Integer;->toString(I)Ljava/lang/String;"
                    )
                ),
                File(dir, "w4").apply { mkdirs() }
            )
            assertEquals(1, handle.size)
            DexEngine.writeWithReplacedClasses(
                me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dex), handle, dex
            )
            assertEquals("039", dexVersion(dex))
            assertTrue(DexEngine.disassembleClassDef(classesOf(dex).getValue("Lcom/example/AppMain;"))
                .contains("const-method-handle"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a DEX made for newer Android stays in its format`() {
        for ((api, version) in listOf(28 to "039", 30 to "040")) {
            val dir = Files.createTempDirectory("dex_version_test").toFile()
            try {
                val dex = buildSampleDex(dir, apiLevel = api)
                assertEquals(version, dexVersion(dex))
                assertEquals(1, DexEngine.replaceString(dex, "z_tail_marker", "tail", File(dir, "w")))
                assertEquals(version, dexVersion(dex))
            } finally {
                dir.deleteRecursively()
            }
        }
    }
}
