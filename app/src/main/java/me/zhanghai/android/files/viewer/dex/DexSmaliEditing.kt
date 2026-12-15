/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import android.content.Context
import android.content.Intent
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.provider.archive.ArchiveWriteBack
import me.zhanghai.android.files.provider.common.newOutputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * A class of a DEX opened as smali in the full code editor, like MT Manager does (users found the
 * class screen's plain text box "raw": no colors, line numbers, search, undo…). The smali goes to
 * a file of its own in the cache, with a small `.target` file next to it naming the DEX and the
 * class; saving it in the editor compiles it back into that DEX ([compile]).
 */
object DexSmaliEditing {
    data class Target(val dex: File, val classDescriptor: String)

    /** The smali did not compile; [line] is the first line smali named (0: none). */
    class CompileException(message: String, val line: Int) : Exception(message)

    private const val DIR = "dex_smali"
    private const val TARGET_SUFFIX = ".target"
    private const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000

    /** The DEX as the user opened it, when it is not a plain local file (written back on save). */
    private val originals = ConcurrentHashMap<String, Path>()

    /** Writes the class's smali for the editor; call off the main thread. */
    fun prepare(context: Context, dex: File, classDescriptor: String, original: Path?, text: String? = null): File {
        val root = File(context.cacheDir, DIR).apply { mkdirs() }
        val now = System.currentTimeMillis()
        root.listFiles()?.forEach { if (now - it.lastModified() > MAX_AGE_MS) it.deleteRecursively() }
        // One folder per DEX and class, so the editor shows the class's own name.
        val folder = File(root, Integer.toHexString((dex.absolutePath + "|" + classDescriptor).hashCode()))
        folder.mkdirs()
        val file = File(folder, simpleName(classDescriptor) + ".smali")
        file.writeText(text ?: DexEngine.disassembleClass(dex, classDescriptor))
        File(folder, file.name + TARGET_SUFFIX).writeText(dex.absolutePath + "\n" + classDescriptor + "\n")
        if (original != null && !original.isLinuxPath) originals[file.absolutePath] = original
        else originals.remove(file.absolutePath)
        return file
    }

    fun editorIntent(context: Context, smali: File, line: Int = 0): Intent =
        Intent(context, TextEditorActivity::class.java).apply {
            extraPath = Paths.get(smali.absolutePath)
            if (line > 0) putExtra("EXTRA_GOTO_LINE", line)
        }

    /** The class a smali file of [prepare] stands for, or null for any other file. */
    fun targetFor(path: Path): Target? {
        if (!path.isLinuxPath) return null
        val file = runCatching { path.toFile() }.getOrNull() ?: return null
        if (!file.name.endsWith(".smali") || file.parentFile?.parentFile?.name != DIR) return null
        val lines = runCatching { File(file.parentFile, file.name + TARGET_SUFFIX).readLines() }.getOrNull()
            ?: return null
        if (lines.size < 2 || lines[1].isBlank()) return null
        val dex = File(lines[0])
        return if (dex.isFile) Target(dex, lines[1]) else null
    }

    /**
     * Compiles [smali] into the target's DEX (and the DEX the user opened, when it is not a local
     * file); throws [CompileException] with smali's own messages.
     */
    fun compile(context: Context, smaliFile: File, target: Target, smali: String) {
        val (ok, message) = DexEngine.assembleClassSmali(context, target.dex, smali, target.classDescriptor)
        if (!ok) throw CompileException(message, DexEngine.firstErrorLine(message))
        originals[smaliFile.absolutePath]?.let { original ->
            if (ArchiveWriteBack.isSupported(original)) {
                ArchiveWriteBack.writeFiles(context, listOf(original to target.dex))
            } else {
                FileInputStream(target.dex).use { input ->
                    original.newOutputStream().use { output -> input.copyTo(output) }
                }
            }
        }
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.i("OMDex", "Compiled ${target.classDescriptor} into ${target.dex.name}")
        }
    }

    /** The line of `.method … name(` in [smali], 1-based, or 0. */
    fun methodLine(smali: String, name: String): Int {
        var number = 0
        for (line in smali.lineSequence()) {
            number++
            val t = line.trimStart()
            if (t.startsWith(".method ") && t.contains(" $name(")) return number
        }
        return 0
    }

    /** The line of `.field … name:` in [smali], 1-based, or 0. */
    fun fieldLine(smali: String, name: String): Int {
        var number = 0
        for (line in smali.lineSequence()) {
            number++
            val t = line.trimStart()
            if (t.startsWith(".field ") && t.contains(" $name:")) return number
        }
        return 0
    }

    private fun simpleName(descriptor: String): String {
        val clean = descriptor.removePrefix("L").removeSuffix(";")
        return clean.substringAfterLast('/').ifEmpty { "Class" }.replace(Regex("[^A-Za-z0-9_$.-]"), "_")
    }
}
