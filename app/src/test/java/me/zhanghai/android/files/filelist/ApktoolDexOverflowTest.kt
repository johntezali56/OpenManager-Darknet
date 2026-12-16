/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import me.zhanghai.android.files.viewer.dex.DexEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipFile

class ApktoolDexOverflowTest {

    private fun writeOverflowSmaliClass(file: File, descriptor: String, methods: Int, fieldsPerMethod: Int) {
        val totalFields = methods * fieldsPerMethod
        val sb = StringBuilder(totalFields * 56)
        sb.append(".class public ").append(descriptor).append('\n')
        sb.append(".super Ljava/lang/Object;\n\n")
        for (i in 0 until totalFields) {
            sb.append(".field public static f").append(i).append(":I\n")
        }
        sb.append('\n')
        var idx = 0
        for (m in 0 until methods) {
            sb.append(".method public static m").append(m).append("()V\n")
            sb.append("    .registers 1\n")
            for (f in 0 until fieldsPerMethod) {
                sb.append("    sget v0, ").append(descriptor).append("->f").append(idx++).append(":I\n")
            }
            sb.append("    return-void\n")
            sb.append(".end method\n\n")
        }
        file.parentFile?.mkdirs()
        file.writeText(sb.toString(), StandardCharsets.UTF_8)
    }

    @Test
    fun `recompileApk auto-splits smali exceeding 65536 fields pins manifest class and cleans stale splits`() {
        val root = Files.createTempDirectory("apktool_overflow_test").toFile()
        try {
            val projectDir = File(root, "project").apply { mkdirs() }
            val manifestXml = """
                <manifest package="com.example" xmlns:android="http://schemas.android.com/apk/res/android">
                    <application android:name=".ZMainApp"/>
                </manifest>
            """.trimIndent()
            File(projectDir, "AndroidManifest.xml").writeText(manifestXml, StandardCharsets.UTF_8)
            File(projectDir, "AndroidManifest.xml.orig").writeText(manifestXml, StandardCharsets.UTF_8)
            File(projectDir, "apktool.yml").writeText("version: 2.9.3\n", StandardCharsets.UTF_8)

            val smaliDir = File(projectDir, "smali").apply { mkdirs() }
            val expectedDescriptors = LinkedHashSet<String>()
            val assembledInputs = ArrayList<String>()

            // 8 * 9 * 920 = 66,240 unique field_ids (> 65,535 limit in one DEX).
            for (c in 0 until 8) {
                val desc = "LC$c;"
                expectedDescriptors += desc
                val f = File(smaliDir, "C$c.smali")
                writeOverflowSmaliClass(f, desc, methods = 9, fieldsPerMethod = 920)
                assembledInputs += f.absolutePath
            }
            // Alphabetically sorts after C0..C7, yet must stay in primary classes.dex via AndroidManifest.
            val mainAppDesc = "Lcom/example/ZMainApp;"
            expectedDescriptors += mainAppDesc
            val mainAppFile = File(smaliDir, "com/example/ZMainApp.smali").apply {
                parentFile?.mkdirs()
                writeText(
                    """
                    .class public $mainAppDesc
                    .super Ljava/lang/Object;

                    .method public constructor <init>()V
                        .registers 1
                        invoke-direct {p0}, Ljava/lang/Object;-><init>()V
                        return-void
                    .end method
                    """.trimIndent(),
                    StandardCharsets.UTF_8
                )
            }
            assembledInputs += mainAppFile.absolutePath

            // Confirm single-DEX assembly fails with 64K overflow detected by isDex64kOverflow.
            val rawDex = File(root, "raw_single.dex")
            var overflowCaught: Throwable? = null
            try {
                Smali.assemble(
                    SmaliOptions().apply {
                        apiLevel = 26
                        outputDexFile = rawDex.absolutePath
                        jobs = ApktoolEngine.safeSmaliJobs()
                    },
                    assembledInputs
                )
            } catch (t: Throwable) {
                overflowCaught = t
            }
            assertNotNull("Expected single-DEX assembly to overflow >65535 field_ids", overflowCaught)
            assertTrue("isDex64kOverflow should recognize $overflowCaught", ApktoolEngine.isDex64kOverflow(overflowCaught!!))

            // 1. Recompile must recover cleanly by auto-splitting across classes.dex & classes2.dex.
            val outApk1 = File(root, "out1.apk")
            ApktoolEngine.recompileApk(projectDir, outApk1)
            assertTrue("Rebuilt APK must exist", outApk1.isFile && outApk1.length() > 0L)

            val extractDir = File(root, "extract1").apply { mkdirs() }
            ZipFile(outApk1).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toSet()
                assertFalse("Internal state file must not be packed", ApktoolEngine.SMALI_STATE_FILE in entries)
                assertFalse("Internal overflow map must not be packed", ApktoolEngine.SMALI_OVERFLOW_FILE in entries)
                assertTrue("Expected classes.dex in rebuilt APK", "classes.dex" in entries)
                assertTrue("Expected auto-split classes2.dex in rebuilt APK", "classes2.dex" in entries)

                val allLoaded = HashSet<String>()
                var primaryClasses = emptySet<String>()
                for (name in listOf("classes.dex", "classes2.dex")) {
                    val outDex = File(extractDir, name)
                    zip.getInputStream(zip.getEntry(name)).use { ins -> outDex.outputStream().use { ins.copyTo(it) } }
                    val classTypes = ApktoolEngine.loadDexSafely(outDex).classes.mapTo(HashSet()) { it.type }
                    if (name == "classes.dex") primaryClasses = classTypes
                    allLoaded += classTypes
                }
                assertTrue("Manifest Application class must stay in primary classes.dex", mainAppDesc in primaryClasses)
                assertEquals("Union of split DEX classes must match input classes", expectedDescriptors, allLoaded)
            }

            // 2. Second unchanged recompile preserves both DEXes cleanly.
            val outApk2 = File(root, "out2.apk")
            ApktoolEngine.recompileApk(projectDir, outApk2)
            ZipFile(outApk2).use { zip ->
                assertNotNull(zip.getEntry("classes.dex"))
                assertNotNull(zip.getEntry("classes2.dex"))
                assertEquals(null, zip.getEntry("classes3.dex"))
            }

            // 3. Modifying a smali file cleans stale overflow DEXes rather than leaking classes3.dex.
            Thread.sleep(1100)
            val c0 = File(smaliDir, "C0.smali")
            c0.writeText(c0.readText(StandardCharsets.UTF_8) + "\n# edited\n", StandardCharsets.UTF_8)
            val outApk3 = File(root, "out3.apk")
            ApktoolEngine.recompileApk(projectDir, outApk3)
            ZipFile(outApk3).use { zip ->
                val dexEntries = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".dex") }.sorted().toList()
                assertEquals(listOf("classes.dex", "classes2.dex"), dexEntries)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `jumbo promotion safeSmaliJobs and smaliDirOrder behave deterministically`() {
        val smali = """
            .method public static f()V
                .registers 2
                const-string v0, "const-string v1, inside literal"
                	const-string p0, "tabbed"
                return-void
            .end method
        """.trimIndent()
        val promoted = DexEngine.promoteConstStringToJumbo(smali)
        assertTrue(promoted.contains("    const-string/jumbo v0, \"const-string v1, inside literal\""))
        assertTrue(promoted.contains("\tconst-string/jumbo p0, \"tabbed\""))
        assertFalse(promoted.contains("\"const-string/jumbo v1"))

        assertEquals(1, ApktoolEngine.safeSmaliJobs(512L * 1024 * 1024, 8))
        assertEquals(2, ApktoolEngine.safeSmaliJobs(1024L * 1024 * 1024, 8))
        assertEquals(1, ApktoolEngine.safeSmaliJobs(1024L * 1024 * 1024, 1))

        val orderedDirs = listOf("smali_classes10", "smali_classes2", "smali", "smali_classes3")
            .sortedBy { ApktoolEngine.smaliDirOrder(it) }
        assertEquals(listOf("smali", "smali_classes2", "smali_classes3", "smali_classes10"), orderedDirs)
    }
}
