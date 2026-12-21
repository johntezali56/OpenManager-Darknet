/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.iface.DexFile
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableDexFile
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.reandroid.archive.FileInputSource
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.localizedText
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Remove debug info (user request a331, 3.0.8): every DEX of an APK without its debug information
 * (line numbers, local variable and parameter names, source file names), as ProGuard/R8 do for a
 * release build. The code itself is untouched: same classes, methods, instructions and try blocks.
 * Stack traces then show "Unknown Source" instead of file:line.
 */
object DexDebugStripEngine {

    class Result(val dexFiles: Int, val debugItems: Long, val sourceFiles: Int, val bytesBefore: Long, val bytesAfter: Long)

    private val DEX_ENTRY = Regex("^classes[0-9]*\\.dex$")

    /** [dex] without debug info, and how many debug items and source file names it dropped. */
    fun stripDex(dex: DexFile): Triple<DexFile, Long, Int> {
        var debugItems = 0L
        var sourceFiles = 0
        val classes = dex.classes.map { cls ->
            if (cls.sourceFile != null) sourceFiles++
            val methods = cls.methods.map { m ->
                val impl = m.implementation?.let { impl ->
                    debugItems += impl.debugItems.count()
                    ImmutableMethodImplementation(impl.registerCount, impl.instructions, impl.tryBlocks, null)
                }
                ImmutableMethod(
                    m.definingClass, m.name,
                    m.parameters.map { ImmutableMethodParameter(it.type, it.annotations, null) },
                    m.returnType, m.accessFlags, m.annotations, m.hiddenApiRestrictions, impl
                )
            }
            ImmutableClassDef(
                cls.type, cls.accessFlags, cls.superclass, cls.interfaces, null, cls.annotations,
                cls.fields, methods
            )
        }
        return Triple(ImmutableDexFile(dex.opcodes, classes), debugItems, sourceFiles)
    }

    fun writeDex(dex: DexFile, out: File) {
        val store = MemoryDataStore()
        DexPool.writeTo(store, dex)
        out.outputStream().use { it.write(store.buffer, 0, store.size) }
    }

    /** Strips every classes*.dex of [inputApk] into [outputApk], signed (the old signature no longer fits). */
    fun stripApk(
        inputApk: File,
        outputApk: File,
        workDir: File,
        checkCancelled: () -> Unit = {},
        onProgress: ((String) -> Unit)? = null
    ): Result {
        workDir.mkdirs()
        try {
            val entries = ZipFile(inputApk).use { zip ->
                zip.entries().asSequence().map { it.name }.filter { DEX_ENTRY.matches(it) }.sorted().toList()
            }
            if (entries.isEmpty()) throw IOException("No classes.dex in ${inputApk.name}")
            val stripped = LinkedHashMap<String, File>()
            var items = 0L
            var sources = 0
            var before = 0L
            var after = 0L
            for (entry in entries) {
                checkCancelled()
                onProgress?.invoke(localizedText(R.string.om_apk_strip_debug_running, "Removing debug info…") + " $entry")
                val original = File(workDir, "in_$entry")
                ZipFile(inputApk).use { zip ->
                    zip.getInputStream(zip.getEntry(entry)).use { ins -> original.outputStream().use { ins.copyTo(it) } }
                }
                // null opcodes: those of the DEX's own format, so DexPool writes it back in that
                // format (a 035-039 DEX never comes out as 040, see strippedDexKeepsItsOwnFormat).
                val dex = DexFileFactory.loadDexFile(original, null)
                val (clean, n, s) = try {
                    stripDex(dex)
                } catch (e: OutOfMemoryError) {
                    throw IOException("Not enough memory to rewrite $entry", e)
                }
                val out = File(workDir, entry)
                writeDex(clean, out)
                items += n
                sources += s
                before += original.length()
                after += out.length()
                original.delete()
                stripped[entry] = out
            }
            checkCancelled()
            onProgress?.invoke(localizedText(R.string.om_prog_signing_aligning, "Signing and aligning APK…"))
            val unsigned = File(workDir, "unsigned.apk")
            ResChunkSanitizer.loadApkModule(inputApk).use { module ->
                for ((entry, file) in stripped) module.add(FileInputSource(file, entry))
                module.writeApk(unsigned)
            }
            ApkSignerHelper.signFileDirect(unsigned, outputApk)
            return Result(stripped.size, items, sources, before, after)
        } finally {
            workDir.deleteRecursively()
        }
    }
}
