/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import android.content.Context
import com.android.tools.smali.baksmali.Adaptors.ClassDefinition
import com.android.tools.smali.baksmali.BaksmaliOptions
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.dexbacked.reference.DexBackedStringReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.DexFile
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.android.tools.smali.baksmali.formatter.BaksmaliWriter
import java8.nio.file.Path
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import java.io.File
import java.io.FileOutputStream
import java.io.StringWriter

object DexEngine {

    val defaultOpcodes: Opcodes by lazy { me.zhanghai.android.files.filelist.ApktoolEngine.getSafeOpcodes() }

    fun prepareLocalDexFile(context: Context, path: Path): File {
        if (path.isLinuxPath) {
            val file = path.toFile()
            if (file.exists() && file.canRead()) {
                return file
            }
        }

        val cacheDir = File(context.cacheDir, "dex_cache").apply { mkdirs() }
        try {
            val now = System.currentTimeMillis()
            cacheDir.listFiles()?.forEach { f ->
                if (now - f.lastModified() > 24 * 60 * 60 * 1000L) {
                    f.delete()
                }
            }
        } catch (ignored: Exception) {}
        val safeName = path.fileName.toString().replace(Regex("[\\\\/:*?\"<>|\\s]"), "_")
        val localFile = File(cacheDir, "${System.currentTimeMillis()}_$safeName")

        path.newInputStream().use { input ->
            FileOutputStream(localFile).use { output ->
                input.copyTo(output)
            }
        }
        return localFile
    }

    private val CLASSES_DEX_REGEX = Regex("""^classes(\d+)\.dex$""", RegexOption.IGNORE_CASE)

    fun dexFileOrder(name: String): Int {
        val base = name.substringAfterLast('/')
        if (base.equals("classes.dex", ignoreCase = true)) return 1
        return CLASSES_DEX_REGEX.matchEntire(base)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
    }

    fun descriptorsInPackage(classes: Iterable<DexClassModel>, packageName: String): Set<String> =
        classes.asSequence()
            .filter { cls -> isInPackage(cls.packageName, packageName) }
            .mapTo(LinkedHashSet()) { it.descriptor }

    /** [classPackage] is [packageName] or one of its subpackages ("" is the default package). */
    fun isInPackage(classPackage: String, packageName: String): Boolean =
        if (packageName.isEmpty()) {
            classPackage.isEmpty()
        } else {
            classPackage == packageName || classPackage.startsWith("$packageName.")
        }

    private val JAVA_IDENTIFIER = Regex("""[A-Za-z_$][A-Za-z0-9_$]*""")

    /** A Java package name such as `com.example.app` (no empty parts). */
    fun isValidPackageName(name: String): Boolean =
        name.isNotEmpty() && name.split('.').all { JAVA_IDENTIFIER.matches(it) }

    /** A simple class name such as `Helper` or `Outer$Inner`. */
    fun isValidSimpleClassName(name: String): Boolean = JAVA_IDENTIFIER.matches(name)

    /** `com.example` + `Helper` → `Lcom/example/Helper;`. */
    fun classDescriptor(packageName: String, simpleName: String): String =
        if (packageName.isEmpty()) "L$simpleName;" else "L${packageName.replace('.', '/')}/$simpleName;"

    /** Smali of a public class with only a default constructor. */
    fun defaultClassSmali(descriptor: String): String {
        val simple = getSimpleClassName(descriptor)
        return """
            |.class public $descriptor
            |.super Ljava/lang/Object;
            |.source "$simple.java"
            |
            |
            |# direct methods
            |.method public constructor <init>()V
            |    .registers 1
            |
            |    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
            |
            |    return-void
            |.end method
            |""".trimMargin()
    }

    /**
     * Adds an empty public class `packageName.simpleName` to [dexFile] (Add class, a848/a850).
     * Returns its descriptor; fails if the name is invalid or the class already exists.
     */
    fun addEmptyClass(dexFile: File, packageName: String, simpleName: String, workDir: File): String {
        require(packageName.isEmpty() || isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(isValidSimpleClassName(simpleName)) { "Invalid class name: $simpleName" }
        val descriptor = classDescriptor(packageName, simpleName)
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        require(dexBacked.classes.none { it.type == descriptor }) { "Class already exists: $descriptor" }
        workDir.mkdirs()
        val assembled = assembleClasses(mapOf(descriptor to defaultClassSmali(descriptor)), workDir)
        val newClass = assembled[descriptor] ?: throw java.io.IOException("Could not assemble $descriptor")
        val classes = LinkedHashSet<ClassDef>(dexBacked.classes)
        classes += newClass
        writeClasses(dexBacked.opcodes, classes, dexFile)
        return descriptor
    }

    /**
     * Writes the Smali of every class of [packageName] (and its subpackages) found in [dexFiles]
     * to [output] as a ZIP, one `com/example/Foo.smali` per class (Export package, a848/a850).
     * Returns the number of classes written.
     */
    fun exportPackageSmali(
        dexFiles: List<File>,
        packageName: String,
        output: java.io.OutputStream,
        checkCancelled: () -> Unit = {}
    ): Int {
        var count = 0
        val written = HashSet<String>()
        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(output)).use { zip ->
            for (dex in dexFiles) {
                val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dex)
                for (cls in dexBacked.classes) {
                    if (!isInPackage(getPackageName(cls.type), packageName)) continue
                    checkCancelled()
                    val path = cls.type.removePrefix("L").removeSuffix(";") + ".smali"
                    // The same class in two DEX files: the first one is kept, as the runtime does.
                    if (!written.add(path)) continue
                    zip.putNextEntry(java.util.zip.ZipEntry(path))
                    zip.write(disassembleClassDef(cls).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    count++
                }
            }
        }
        return count
    }

    /**
     * `Lold/pkg/` at the start of a descriptor (not inside another name), in Smali text: after a
     * non-name character, or after primitives/array marks of a prototype such as `(IJ[Lold/pkg/A;)`.
     */
    private fun packagePrefixRegex(oldPackage: String): Regex =
        Regex(
            "(?:(?<![A-Za-z0-9_$/])|(?<=[(;)\\[][ZBSCIJFD\\[]{1,64}))L" +
                Regex.escape(oldPackage.replace('.', '/') + "/")
        )

    /** [smali] with every type of [oldPackage] (and subpackages) moved to [newPackage]. */
    fun renamePackageInSmali(smali: String, oldPackage: String, newPackage: String): String =
        smali.replace(packagePrefixRegex(oldPackage), Regex.escapeReplacement("L" + newPackage.replace('.', '/') + "/"))

    /** [descriptor] moved from [oldPackage] to [newPackage], or itself if outside it. */
    fun renamedDescriptor(descriptor: String, oldPackage: String, newPackage: String): String {
        val oldPrefix = "L" + oldPackage.replace('.', '/') + "/"
        return if (descriptor.startsWith(oldPrefix)) {
            "L" + newPackage.replace('.', '/') + "/" + descriptor.substring(oldPrefix.length)
        } else {
            descriptor
        }
    }

    /**
     * Moves every class of [oldPackage] (and its subpackages) to [newPackage] in [dexFile] and
     * rewrites the references to them in every class of the file (Rename package, a848/a850).
     * Each affected class is disassembled, its descriptors moved, and assembled again; nothing is
     * written unless all of them assemble. Returns the number of classes rewritten.
     */
    fun renamePackage(
        dexFile: File,
        oldPackage: String,
        newPackage: String,
        workDir: File,
        checkCancelled: () -> Unit = {}
    ): Int {
        require(isValidPackageName(oldPackage)) { "Invalid package name: $oldPackage" }
        require(isValidPackageName(newPackage)) { "Invalid package name: $newPackage" }
        if (oldPackage == newPackage) return 0
        require(!isInPackage(newPackage, oldPackage)) { "$newPackage is inside $oldPackage" }
        val oldPrefix = "L" + oldPackage.replace('.', '/') + "/"
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val existing = dexBacked.classes.mapTo(HashSet()) { it.type }
        val affected = dexBacked.classes.filter { cls ->
            checkCancelled()
            cls.type.startsWith(oldPrefix) || DexReferenceScan.references(cls, oldPrefix)
        }
        if (affected.isEmpty()) return 0
        val smaliByNewType = LinkedHashMap<String, String>()
        for (cls in affected) {
            checkCancelled()
            val newType = renamedDescriptor(cls.type, oldPackage, newPackage)
            if (newType != cls.type && newType in existing) {
                throw IllegalStateException("Class already exists: $newType")
            }
            smaliByNewType[newType] = renamePackageInSmali(disassembleClassDef(cls), oldPackage, newPackage)
        }
        workDir.mkdirs()
        var assembled = assembleClasses(smaliByNewType, workDir, checkCancelled)
        if (assembled.size != smaliByNewType.size) {
            val failed = smaliByNewType.keys.filterNot { it in assembled }
            throw java.io.IOException("Could not assemble: " + failed.take(5).joinToString())
        }
        val affectedTypes = affected.mapTo(HashSet()) { it.type }
        val classes = LinkedHashSet<ClassDef>()
        for (cls in dexBacked.classes) {
            classes += if (cls.type in affectedTypes) {
                assembled.getValue(renamedDescriptor(cls.type, oldPackage, newPackage))
            } else {
                cls
            }
        }
        try {
            writeClasses(dexBacked.opcodes, classes, dexFile)
        } catch (t: Throwable) {
            if (!me.zhanghai.android.files.filelist.ApktoolEngine.isDex64kOverflow(t)) throw t
            val jumboDir = File(workDir, "jumbo").apply { mkdirs() }
            val jumboSmali = smaliByNewType.mapValues { promoteConstStringToJumbo(it.value) }
            assembled = assembleClasses(jumboSmali, jumboDir, checkCancelled)
            if (assembled.size != smaliByNewType.size) throw t
            val jumboClasses = LinkedHashSet<ClassDef>()
            for (cls in dexBacked.classes) {
                jumboClasses += if (cls.type in affectedTypes) {
                    assembled.getValue(renamedDescriptor(cls.type, oldPackage, newPackage))
                } else {
                    cls
                }
            }
            writeClasses(dexBacked.opcodes, jumboClasses, dexFile)
        }
        return assembled.size
    }

    /**
     * Writes [classes] as a DEX over [target], through a temporary file, in [target]'s own DEX
     * format. Written with [opcodes] (API 34) every DEX came out as 040, which Android 10 and older
     * refuse ("Dex version 040 is not supported"): apps whose Toasts were removed closed at start
     * (a973). A newer format is used only when an instruction needs it.
     */
    private fun writeClasses(opcodes: Opcodes, classes: Set<ClassDef>, target: File) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        try {
            val candidates = opcodesForWriting(opcodes, target)
            for ((i, candidate) in candidates.withIndex()) {
                val merged = object : DexFile {
                    override fun getClasses(): Set<ClassDef> = classes
                    override fun getOpcodes(): Opcodes = candidate
                }
                try {
                    temp.delete()
                    DexFileFactory.writeDexFile(temp.absolutePath, merged)
                    break
                } catch (t: Throwable) {
                    if (i == candidates.lastIndex || !isInvalidForApi(t)) throw t
                }
            }
            if (temp.length() == 0L) throw java.io.IOException("Error writing the DEX file")
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    /**
     * The opcodes to try when writing over [target]: first those of its own DEX format, then 038
     * and 039, and last [opcodes] (or API 34) for an instruction only a newer format has.
     */
    internal fun opcodesForWriting(opcodes: Opcodes, target: File): List<Opcodes> {
        val originalApi = me.zhanghai.android.files.filelist.ApktoolEngine.apiForDexVersion(target)
            ?: return listOf(opcodes)
        val newest = maxOf(opcodes.api, defaultOpcodes.api)
        return listOf(originalApi, 26, 28, newest)
            .filter { it >= originalApi }
            .distinct()
            .map { if (it == opcodes.api) opcodes else Opcodes.forApi(it) }
    }

    private fun isInvalidForApi(t: Throwable): Boolean =
        generateSequence(t) { it.cause }.take(8).any { it.message?.contains("is invalid for api") == true }

    fun parseDexFull(dexFile: File, sourceDexName: String = dexFile.name): DexIndex =
        DexIndex.Builder().also { parseDexFull(dexFile, sourceDexName, it) }.build()

    /** Adds the strings and classes of [dexFile] to [index]. */
    fun parseDexFull(dexFile: File, sourceDexName: String, index: DexIndex.Builder) {
        val dexBacked: DexBackedDexFile = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)

        runCatching {
            val section = dexBacked.stringSection
            for (i in 0 until section.size) {
                val value = runCatching { section[i] }.getOrNull() ?: continue
                if (value.isNotEmpty()) index.addString(i, value, sourceDexName)
            }
        }

        val flagStrings = HashMap<Int, String>()
        for (classDef in dexBacked.classes) {
            val desc = index.share(classDef.type)
            val flags = classDef.accessFlags

            val memberNames = LinkedHashSet<String>()
            var methodCount = 0
            for (method in classDef.methods) {
                methodCount++
                // Read once: each read decodes the name again.
                val name = method.name
                if (name.isNotBlank()) memberNames += name
            }
            var fieldCount = 0
            for (field in classDef.fields) {
                fieldCount++
                val name = field.name
                if (name.isNotBlank()) memberNames += name
            }

            index.addClass(
                DexClassModel(
                    descriptor = desc,
                    simpleName = index.share(getSimpleClassName(desc)),
                    packageName = index.share(getPackageName(desc)),
                    superclass = index.share(classDef.superclass ?: ""),
                    interfaces = classDef.interfaces.let { types ->
                        if (types.isEmpty()) emptyList() else types.map { index.share(it) }
                    },
                    accessFlags = flags,
                    accessFlagsString = flagStrings.getOrPut(flags) { formatAccessFlags(flags) },
                    isInterface = AccessFlags.INTERFACE.isSet(flags),
                    isEnum = AccessFlags.ENUM.isSet(flags),
                    isAbstract = AccessFlags.ABSTRACT.isSet(flags),
                    methodCount = methodCount,
                    fieldCount = fieldCount,
                    sourceFile = classDef.sourceFile?.let { index.share(it) },
                    sourceDexName = sourceDexName
                ),
                memberNames
            )
        }
    }

    fun parseDexClasses(dexFile: File): Pair<List<DexClassModel>, List<DexStringModel>> =
        parseDexFull(dexFile).let { it.classes to it.strings }

    fun deleteClasses(dexFile: File, descriptorsToDelete: Set<String>): Int {
        if (descriptorsToDelete.isEmpty()) return 0
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val kept = dexBacked.classes.filterNot { it.type in descriptorsToDelete }
        val removed = dexBacked.classes.size - kept.size
        if (removed == 0) return 0
        writeClasses(dexBacked.opcodes, LinkedHashSet<ClassDef>(kept), dexFile)
        return removed
    }

    /**
     * Tells whether the strings that the code of [dexFile] refers to match, each worked out once:
     * dexlib2 decodes a string again at every reference to it, slow for one of megabytes.
     */
    private class StringMatcher(dexFile: DexBackedDexFile, private val predicate: (String) -> Boolean) {
        /** By string index: 0 not looked at yet, 1 matches, -1 does not. */
        private val known = ByteArray(dexFile.stringSection.size)

        fun matches(ref: StringReference): Boolean {
            val index = (ref as? DexBackedStringReference)?.stringIndex ?: -1
            if (index !in known.indices) return predicate(ref.string)
            if (known[index] == 0.toByte()) known[index] = if (predicate(ref.string)) 1 else -1
            return known[index] == 1.toByte()
        }
    }

    /** Stops early, with what it has, once [isCancelled]; so does [searchCodeAndMembers]. */
    fun findStringUsages(
        dexFile: File,
        query: String,
        exactMatch: Boolean,
        sourceDexName: String = dexFile.name,
        limit: Int = 500,
        isCancelled: () -> Boolean = { false }
    ): List<DexSearchHit> {
        if (query.isEmpty()) return emptyList()
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val hits = mutableListOf<DexSearchHit>()
        fun matches(value: String): Boolean =
            if (exactMatch) value == query else value.contains(query, ignoreCase = true)
        val codeStrings = StringMatcher(dexBacked, ::matches)

        for (cls in dexBacked.classes) {
            if (isCancelled()) break
            val desc = cls.type
            val simple = getSimpleClassName(desc)
            val pkg = getPackageName(desc)
            for (field in cls.fields) {
                val v = (field.initialValue as? StringEncodedValue)?.value ?: continue
                if (matches(v)) {
                    hits += DexSearchHit(
                        sourceDexName = sourceDexName,
                        classDescriptor = desc,
                        simpleName = simple,
                        packageName = pkg,
                        memberName = field.name,
                        isField = true,
                        snippet = "\"${v.take(120)}\""
                    )
                    if (hits.size >= limit) return hits
                }
            }
            for (method in cls.methods) {
                val instructions = method.implementation?.instructions ?: continue
                for (insn in instructions) {
                    val ref = (insn as? ReferenceInstruction)?.reference as? StringReference ?: continue
                    if (codeStrings.matches(ref)) {
                        hits += DexSearchHit(
                            sourceDexName = sourceDexName,
                            classDescriptor = desc,
                            simpleName = simple,
                            packageName = pkg,
                            memberName = method.name,
                            isField = false,
                            snippet = "\"${ref.string.take(120)}\""
                        )
                        if (hits.size >= limit) return hits
                        break
                    }
                }
            }
        }
        return hits
    }

    /**
     * Classes, members and code matching [query]. With [packageName], only the classes of that
     * package and its subpackages are searched ("Search in package", a848/a850).
     */
    fun searchCodeAndMembers(
        dexFile: File,
        query: String,
        sourceDexName: String = dexFile.name,
        limit: Int = 500,
        packageName: String? = null,
        isCancelled: () -> Boolean = { false }
    ): List<DexSearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val hits = mutableListOf<DexSearchHit>()
        val seen = HashSet<String>()
        val codeStrings = StringMatcher(dexBacked) { it.contains(q, ignoreCase = true) }

        fun addHit(
            desc: String,
            simple: String,
            pkg: String,
            memberName: String?,
            isField: Boolean,
            snippet: String
        ): Boolean {
            val key = "$desc|$isField|${memberName.orEmpty()}"
            if (seen.add(key)) {
                hits += DexSearchHit(
                    sourceDexName = sourceDexName,
                    classDescriptor = desc,
                    simpleName = simple,
                    packageName = pkg,
                    memberName = memberName,
                    isField = isField,
                    snippet = snippet
                )
            }
            return hits.size >= limit
        }

        for (cls in dexBacked.classes) {
            if (isCancelled()) break
            val desc = cls.type
            val simple = getSimpleClassName(desc)
            val pkg = getPackageName(desc)
            if (packageName != null && !isInPackage(pkg, packageName)) continue
            if (desc.contains(q, ignoreCase = true) ||
                simple.contains(q, ignoreCase = true) ||
                pkg.contains(q, ignoreCase = true)
            ) {
                if (addHit(desc, simple, pkg, null, false, desc)) return hits
            }
            for (field in cls.fields) {
                val initVal = (field.initialValue as? StringEncodedValue)?.value
                when {
                    field.name.contains(q, ignoreCase = true) -> {
                        if (addHit(desc, simple, pkg, field.name, true, "${field.name}: ${formatType(field.type)}")) {
                            return hits
                        }
                    }
                    initVal != null && initVal.contains(q, ignoreCase = true) -> {
                        if (addHit(desc, simple, pkg, field.name, true, "${field.name} = \"${initVal.take(100)}\"")) {
                            return hits
                        }
                    }
                }
            }
            for (method in cls.methods) {
                if (method.name.contains(q, ignoreCase = true)) {
                    if (addHit(desc, simple, pkg, method.name, false, "${method.name}(...)")) return hits
                }
                val instructions = method.implementation?.instructions ?: continue
                for (insn in instructions) {
                    val ref = (insn as? ReferenceInstruction)?.reference ?: continue
                    val snippet = when (ref) {
                        is StringReference ->
                            if (codeStrings.matches(ref)) "\"${ref.string.take(120)}\"" else null
                        is MethodReference ->
                            if (ref.definingClass.contains(q, ignoreCase = true) ||
                                ref.name.contains(q, ignoreCase = true)
                            ) {
                                "${ref.definingClass}->${ref.name}"
                            } else {
                                null
                            }
                        is FieldReference ->
                            if (ref.definingClass.contains(q, ignoreCase = true) ||
                                ref.name.contains(q, ignoreCase = true)
                            ) {
                                "${ref.definingClass}->${ref.name}"
                            } else {
                                null
                            }
                        else -> null
                    }
                    if (snippet != null) {
                        if (addHit(desc, simple, pkg, method.name, false, snippet)) return hits
                        break
                    }
                }
            }
        }
        return hits
    }

    fun replaceString(dexFile: File, oldValue: String, newValue: String, workDir: File): Int {
        if (oldValue == newValue) return 0
        val dexBacked = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val matching = dexBacked.classes.filter { cls ->
            cls.fields.any { (it.initialValue as? StringEncodedValue)?.value == oldValue } ||
                cls.methods.any { m ->
                    m.implementation?.instructions?.any { insn ->
                        val ref = (insn as? ReferenceInstruction)?.reference as? StringReference
                        ref?.string == oldValue
                    } == true
                }
        }
        if (matching.isEmpty()) return 0

        val oldEscaped = "\"${escapeSmaliString(oldValue, escapeNonAscii = true)}\""
        val oldRawEscaped = "\"${escapeSmaliString(oldValue, escapeNonAscii = false)}\""
        val newEscaped = "\"${escapeSmaliString(newValue, escapeNonAscii = true)}\""

        val modifiedSmali = LinkedHashMap<String, String>()
        for (cls in matching) {
            val smali = disassembleClassDef(cls)
            val replaced = if (smali.contains(oldEscaped)) {
                smali.replace(oldEscaped, newEscaped)
            } else if (oldRawEscaped != oldEscaped && smali.contains(oldRawEscaped)) {
                smali.replace(oldRawEscaped, newEscaped)
            } else {
                smali
            }
            if (replaced != smali) {
                modifiedSmali[cls.type] = replaced
            }
        }
        if (modifiedSmali.isEmpty()) return 0

        workDir.mkdirs()
        var assembled = assembleClasses(modifiedSmali, workDir)
        if (assembled.isNotEmpty()) {
            try {
                writeWithReplacedClasses(dexBacked, assembled, dexFile)
            } catch (t: Throwable) {
                if (!me.zhanghai.android.files.filelist.ApktoolEngine.isDex64kOverflow(t)) throw t
                val jumboDir = File(workDir, "jumbo").apply { mkdirs() }
                val jumboSmali = modifiedSmali.mapValues { promoteConstStringToJumbo(it.value) }
                assembled = assembleClasses(jumboSmali, jumboDir)
                if (assembled.isNotEmpty()) {
                    writeWithReplacedClasses(dexBacked, assembled, dexFile)
                }
            }
        }
        return assembled.size
    }

    private fun escapeSmaliString(value: String, escapeNonAscii: Boolean): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000c' -> sb.append("\\f")
                else -> {
                    val code = ch.code
                    if (code < 0x20 || (escapeNonAscii && code >= 0x7f)) {
                        sb.append("\\u%04x".format(code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    fun disassembleClass(dexFile: File, classDescriptor: String): String {
        return try {
            val dexBacked: DexBackedDexFile = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
            val classDef = dexBacked.classes.find { it.type == classDescriptor }
                ?: return "# Error: Class not found: $classDescriptor"

            val options = BaksmaliOptions()
            options.deodex = false
            options.parameterRegisters = true

            val classDefinition = ClassDefinition(options, classDef)
            val sw = StringWriter()
            val writer = BaksmaliWriter(sw)
            classDefinition.writeTo(writer)
            sw.toString()
        } catch (e: Exception) {
            e.printStackTrace()
            "# Error disassembling Smali: ${e.message}\n"
        }
    }

    /** Smali of a class already loaded (no new read of the DEX). */
    fun disassembleClassDef(classDef: ClassDef): String {
        val options = BaksmaliOptions()
        options.deodex = false
        options.parameterRegisters = true
        val sw = StringWriter()
        ClassDefinition(options, classDef).writeTo(BaksmaliWriter(sw))
        return sw.toString()
    }

    private val CONST_STRING_REGEX = Regex("""^([ \t]*)const-string([ \t]+[vp]\d+[ \t]*,)""", RegexOption.MULTILINE)

    internal fun promoteConstStringToJumbo(smali: String): String =
        CONST_STRING_REGEX.replace(smali, "$1const-string/jumbo$2")

    /**
     * Assembles each class separately into [workDir] (a broken one is only skipped) and returns
     * the new classes by type. They read from files in [workDir]: keep it until the DEX is written.
     */
    fun assembleClasses(
        smaliByType: Map<String, String>,
        workDir: File,
        checkCancelled: () -> Unit = {}
    ): Map<String, ClassDef> {
        val jobsCap = me.zhanghai.android.files.filelist.ApktoolEngine.safeSmaliJobs()
        runCatching {
            val files = smaliByType.values.mapIndexed { i, smali ->
                File(workDir, "all$i.smali").apply { writeText(smali) }.absolutePath
            }
            checkCancelled()
            val outDex = File(workDir, "all.dex")
            val options = SmaliOptions().apply {
                apiLevel = 28
                outputDexFile = outDex.absolutePath
                jobs = jobsCap
            }
            if (Smali.assemble(options, files) && outDex.length() > 0L) {
                val built = DexFileFactory.loadDexFile(outDex, defaultOpcodes).classes
                    .filter { it.type in smaliByType }.associateBy { it.type }
                if (built.size == smaliByType.size) return built
            }
        }.onFailure { if (it is java.util.concurrent.CancellationException) throw it }
        val result = HashMap<String, ClassDef>()
        var index = 0
        for ((type, smali) in smaliByType) {
            checkCancelled()
            index++
            val smaliFile = File(workDir, "c$index.smali")
            val outDex = File(workDir, "c$index.dex")
            try {
                smaliFile.writeText(smali)
                val options = SmaliOptions().apply {
                    apiLevel = 28
                    outputDexFile = outDex.absolutePath
                    jobs = jobsCap
                }
                if (!Smali.assemble(options, listOf(smaliFile.absolutePath)) || outDex.length() == 0L) continue
                DexFileFactory.loadDexFile(outDex, defaultOpcodes).classes.firstOrNull()
                    ?.let { result[type] = it }
            } catch (e: Exception) {
                if (e is java.util.concurrent.CancellationException) throw e
                e.printStackTrace()
            } finally {
                smaliFile.delete()
            }
        }
        return result
    }

    /** Writes [original] with [replacements] (by type) in one pass, over [target]. */
    fun writeWithReplacedClasses(original: DexFile, replacements: Map<String, ClassDef>, target: File) {
        val classes = LinkedHashSet<ClassDef>()
        for (cls in original.classes) classes += replacements[cls.type] ?: cls
        writeClasses(original.opcodes, classes, target)
    }

    fun getClassMembers(
        dexFile: File,
        classDescriptor: String
    ): Pair<List<DexMethodModel>, List<DexFieldModel>> {
        val dexBacked: DexBackedDexFile = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(dexFile)
        val classDef = dexBacked.classes.find { it.type == classDescriptor }
            ?: return Pair(emptyList(), emptyList())

        val methods = mutableListOf<DexMethodModel>()
        for (method in classDef.methods) {
            val isCtor = method.name == "<init>" || method.name == "<clinit>"
            methods.add(
                DexMethodModel(
                    name = method.name,
                    returnType = method.returnType,
                    parameterTypes = method.parameterTypes.map { it.toString() },
                    accessFlagsString = formatAccessFlags(method.accessFlags),
                    isConstructor = isCtor
                )
            )
        }

        val fields = mutableListOf<DexFieldModel>()
        for (field in classDef.fields) {
            fields.add(
                DexFieldModel(
                    name = field.name,
                    type = field.type,
                    accessFlagsString = formatAccessFlags(field.accessFlags),
                    initialValue = field.initialValue?.toString()
                )
            )
        }

        return Pair(methods, fields)
    }

    fun assembleClassSmali(
        context: Context,
        originalDex: File,
        smaliCode: String,
        classDescriptor: String
    ): Pair<Boolean, String> {
        val workDir = File(context.cacheDir, "smali_work_${System.currentTimeMillis()}").apply { mkdirs() }
        val smaliFile = File(workDir, "temp.smali")
        val outDexFile = File(workDir, "compiled.dex")

        fun assembleSingle(code: String): Pair<Boolean, String> {
            smaliFile.writeText(code)
            val options = SmaliOptions().apply {
                apiLevel = 28
                outputDexFile = outDexFile.absolutePath
                verboseErrors = false
                jobs = me.zhanghai.android.files.filelist.ApktoolEngine.safeSmaliJobs()
            }
            // smali prints its errors ("temp.smali[7,4] mismatched input…") to System.err: they
            // are caught and shown as "7:4 …", so the editor can say what and where.
            val (success, errors) = synchronized(stderrLock) {
                val old = System.err
                val buffer = java.io.ByteArrayOutputStream()
                System.setErr(java.io.PrintStream(buffer, true, "UTF-8"))
                try {
                    Smali.assemble(options, listOf(smaliFile.absolutePath)) to buffer.toString("UTF-8")
                } finally {
                    System.setErr(old)
                }
            }
            if (!success || !outDexFile.exists() || outDexFile.length() == 0L) {
                val problems = parseSmaliErrors(errors)
                return Pair(
                    false,
                    if (problems.isEmpty()) "Smali syntax compilation error" else
                        problems.joinToString("\n") { "${it.line}:${it.column} ${it.message}" }
                )
            }
            return Pair(true, "")
        }

        return try {
            val firstAttempt = assembleSingle(smaliCode)
            if (!firstAttempt.first) return firstAttempt

            var compiledDex: DexBackedDexFile = DexFileFactory.loadDexFile(outDexFile, defaultOpcodes)
            var newClassDef = compiledDex.classes.firstOrNull()
                ?: return Pair(false, "No class definition found in compiled Smali")

            val originalDexBacked: DexBackedDexFile = me.zhanghai.android.files.filelist.ApktoolEngine.loadDexSafely(originalDex)

            fun mergeAndWrite(replacement: ClassDef) {
                val updatedClasses = mutableSetOf<ClassDef>()
                var replaced = false
                for (cls in originalDexBacked.classes) {
                    if (cls.type == replacement.type || cls.type == classDescriptor) {
                        updatedClasses.add(replacement)
                        replaced = true
                    } else {
                        updatedClasses.add(cls)
                    }
                }
                if (!replaced) updatedClasses.add(replacement)
                writeClasses(originalDexBacked.opcodes, updatedClasses, originalDex)
            }

            try {
                mergeAndWrite(newClassDef)
            } catch (t: Throwable) {
                if (!me.zhanghai.android.files.filelist.ApktoolEngine.isDex64kOverflow(t)) throw t
                val jumboCode = promoteConstStringToJumbo(smaliCode)
                if (jumboCode == smaliCode) throw t
                outDexFile.delete()
                val retry = assembleSingle(jumboCode)
                if (!retry.first) return retry
                compiledDex = DexFileFactory.loadDexFile(outDexFile, defaultOpcodes)
                newClassDef = compiledDex.classes.firstOrNull()
                    ?: return Pair(false, "No class definition found in compiled Smali")
                mergeAndWrite(newClassDef)
            }

            Pair(true, "Class saved and DEX updated successfully")
        } catch (e: Exception) {
            e.printStackTrace()
            Pair(false, "Exception during assembly: ${e.message}")
        } finally {
            workDir.deleteRecursively()
        }
    }

    private val stderrLock = Any()

    data class SmaliProblem(val line: Int, val column: Int, val message: String)

    private val SMALI_ERROR = Regex("""^.*?\[(\d+),(\d+)]\s*(.*)$""")
    private val SHOWN_ERROR = Regex("""^(\d+):(\d+) (.*)$""")

    /** smali's "file[line,col] message" lines; other lines are kept as they are, at line 0. */
    fun parseSmaliErrors(text: String): List<SmaliProblem> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            SMALI_ERROR.find(line)?.let { m ->
                SmaliProblem(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])
            } ?: SmaliProblem(0, 0, line)
        }
        .take(20)
        .toList()

    /** The first line named in a message made by [assembleClassSmali], or 0. */
    fun firstErrorLine(message: String): Int = message.lineSequence()
        .mapNotNull { SHOWN_ERROR.find(it.trim())?.groupValues?.get(1)?.toIntOrNull() }
        .firstOrNull { it > 0 } ?: 0

    private fun getSimpleClassName(descriptor: String): String {
        val clean = descriptor.trimStart('L').trimEnd(';')
        val lastSlash = clean.lastIndexOf('/')
        return if (lastSlash >= 0) clean.substring(lastSlash + 1) else clean
    }

    private fun getPackageName(descriptor: String): String {
        val clean = descriptor.trimStart('L').trimEnd(';')
        val lastSlash = clean.lastIndexOf('/')
        return if (lastSlash >= 0) clean.substring(0, lastSlash).replace('/', '.') else ""
    }

    private fun formatAccessFlags(flags: Int): String {
        val list = mutableListOf<String>()
        for (flag in AccessFlags.values()) {
            if (flag.isSet(flags)) {
                list.add(flag.toString())
            }
        }
        return list.joinToString(" ")
    }
}
