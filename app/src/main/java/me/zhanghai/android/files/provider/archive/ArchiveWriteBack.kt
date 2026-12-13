/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import android.content.Context
import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.archive.FileInputSource
import com.reandroid.archive.writer.ZipAligner
import java8.nio.file.Files
import java8.nio.file.Path
import me.zhanghai.android.files.file.AxmlDecoder
import me.zhanghai.android.files.filelist.XmlCompiler
import me.zhanghai.android.files.provider.linux.LinuxPath
import me.zhanghai.android.files.provider.linux.isLinuxPath
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry

/**
 * Saves a file edited inside a ZIP-family archive (APK, ZIP, JAR, AAR) back into it, as MT
 * Manager does. The archive file system is read only, so saving there failed with
 * "UnsupportedOperationException: WRITE" (user logs, v2.0.55-2.0.56).
 *
 * Only the edited entry changes: every other entry is copied as it is (same bytes, same
 * compression), stored entries are aligned as in an APK (4 bytes, native libraries 16 KB). An
 * entry that was binary XML (AndroidManifest.xml, res XML) is compiled from the edited text with
 * the archive's own resources.arsc. An APK loses its signature, which no longer matches: the
 * caller offers to sign it.
 */
object ArchiveWriteBack {
    private val ZIP_EXTENSIONS = setOf("apk", "zip", "jar", "aar")

    data class Result(val archive: File, val entryName: String, val isApk: Boolean, val compiledXml: Boolean)

    /** A file inside an archive this class can write back into. */
    fun isSupported(path: Path): Boolean =
        try {
            path is ArchivePath && path.archiveFile.isLinuxPath &&
                path.archiveFile.toFile().let { it.isFile && it.extension.lowercase() in ZIP_EXTENSIONS }
        } catch (_: Throwable) {
            false
        }

    private fun entryName(path: Path): String =
        (0 until path.nameCount).joinToString("/") { path.getName(it).toString() }

    @Throws(IOException::class)
    fun write(context: Context, path: Path, bytes: ByteArray): Result {
        if (!isSupported(path)) throw IOException("not inside a ZIP, APK, JAR or AAR")
        val archive = path.archiveFile.toFile()
        val name = entryName(path)
        val isApk = archive.extension.equals("apk", true)
        var compiled = false
        val module = ApkModule.loadApkFile(archive)
        val temp = try {
            File.createTempFile(".${archive.name}.", ".om-tmp", archive.parentFile)
        } catch (_: IOException) {
            File.createTempFile("archive_", ".om-tmp", context.cacheDir)
        }
        try {
            val map = module.zipEntryMap
            val old = map.getInputSource(name)
            var data = bytes
            if (old != null && XmlCompiler.isCompiledXmlPath(name) && XmlCompiler.isTextXml(bytes)) {
                val oldBytes = old.openStream().use { it.readBytes() }
                if (AxmlDecoder.isAxml(oldBytes)) {
                    val arsc = map.getInputSource("resources.arsc")?.openStream()?.use { it.readBytes() }
                    // A protected APK's resources.arsc may not parse ("Offset … is out of
                    // range", a350) while Android still reads it: the XML is then compiled with
                    // the framework only (android:… attributes and @android: references), and
                    // resources.arsc stays as it is.
                    val table = try {
                        XmlCompiler.loadTable(arsc)
                    } catch (e: Exception) {
                        android.util.Log.w("OMWriteBack", "resources.arsc unreadable, framework only", e)
                        XmlCompiler.loadTable(null as ByteArray?)
                    }
                    data = XmlCompiler.compile(String(bytes, Charsets.UTF_8), table)
                    compiled = true
                }
            }
            val source = ByteInputSource(data, name)
            source.method = old?.method ?: ZipEntry.DEFLATED
            map.add(source)
            if (isApk) runCatching { module.setApkSignatureBlock(null) }
            module.createApkFileWriter(temp).use { writer ->
                writer.zipAligner = if (isApk) {
                    ZipAligner.apkAligner().apply {
                        clearFileAlignment()
                        setDefaultAlignment(4)
                        setFileAlignment(ZipAligner.PREDICATE_NATIVE_LIBS, 16384)
                    }
                } else {
                    ZipAligner.noAlignment()
                }
                writer.write()
            }
        } catch (t: Throwable) {
            temp.delete()
            throw if (t is IOException) t else IOException(t.message ?: t.javaClass.simpleName, t)
        } finally {
            runCatching { module.close() }
        }
        // Same folder: an atomic rename; otherwise copy over the archive.
        if (temp.parentFile == archive.parentFile) {
            if (!temp.renameTo(archive)) {
                temp.copyTo(archive, overwrite = true)
                temp.delete()
            }
        } else {
            temp.copyTo(archive, overwrite = true)
            temp.delete()
        }
        runCatching { path.archiveRefresh() }
        return Result(archive, name, isApk, compiled)
    }

    data class AddResult(val archive: File, val names: List<String>, val isApk: Boolean)

    /** The entry name of [name] made in the folder [targetDir] of an archive: "dir/name[/]". */
    fun newEntryName(targetDir: Path, name: String, directory: Boolean): String {
        val prefix = entryName(targetDir).trim('/').let { if (it.isEmpty()) "" else "$it/" }
        return prefix + name.trim('/') + if (directory) "/" else ""
    }

    /**
     * "New" inside a ZIP-family archive: a folder (an entry "name/") or a file holding [data]
     * (empty by default) in [targetDir]. The other entries are not rewritten, the archive is
     * replaced atomically and the listing refreshed.
     */
    @Throws(IOException::class)
    fun createEntry(
        context: Context,
        targetDir: Path,
        name: String,
        directory: Boolean,
        data: ByteArray = ByteArray(0)
    ): AddResult {
        if (!isSupported(targetDir)) throw IOException("not inside a ZIP, APK, JAR or AAR")
        if (name.isEmpty() || name == "." || name == ".." || name.contains('/')) {
            throw IOException("invalid name: $name")
        }
        val archive = targetDir.archiveFile.toFile()
        val entry = newEntryName(targetDir, name, directory)
        ZipEntryAppender.add(archive, entry, if (directory) ByteArray(0) else data, context.cacheDir)
        runCatching { targetDir.archiveRefresh() }
        return AddResult(archive, listOf(entry), archive.extension.equals("apk", true))
    }

    /**
     * Zip method for a new entry: an APK keeps resources.arsc and native libraries stored (Android
     * maps them in place: targetSdk 30+ refuses a compressed resources.arsc), the rest deflated.
     */
    fun methodFor(name: String, isApk: Boolean): Int =
        if (isApk && (name == "resources.arsc" || (name.startsWith("lib/") && name.endsWith(".so")))) {
            ZipEntry.STORED
        } else {
            ZipEntry.DEFLATED
        }

    /** The entry names [sources] get inside [targetDir]: folders walked, "dir/sub/file". */
    fun entryNamesFor(targetDir: Path, sources: List<Path>): List<Pair<Path, String>> {
        val prefix = entryName(targetDir).trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val out = mutableListOf<Pair<Path, String>>()
        fun walk(src: Path, name: String) {
            if (Files.isDirectory(src)) {
                Files.newDirectoryStream(src).use { children ->
                    for (child in children) walk(child, "$name/${child.fileName}")
                }
            } else {
                out += src to name
            }
        }
        for (source in sources) walk(source, prefix + source.fileName.toString())
        return out
    }

    /**
     * Copies files and folders into a folder of a ZIP-family archive, as MT Manager does (user
     * report a612: copying index.android.bundle into an APK's assets was refused). An entry with
     * the same name is replaced and keeps its compression; the other entries stay as they are.
     */
    @Throws(IOException::class)
    fun addFiles(context: Context, targetDir: Path, sources: List<Path>): AddResult {
        if (!isSupported(targetDir)) throw IOException("not inside a ZIP, APK, JAR or AAR")
        val archive = targetDir.archiveFile.toFile()
        val isApk = archive.extension.equals("apk", true)
        val entries = entryNamesFor(targetDir, sources)
        val module = ApkModule.loadApkFile(archive)
        val copies = mutableListOf<File>()
        val temp = try {
            File.createTempFile(".${archive.name}.", ".om-tmp", archive.parentFile)
        } catch (_: IOException) {
            File.createTempFile("archive_", ".om-tmp", context.cacheDir)
        }
        try {
            val map = module.zipEntryMap
            for ((src, name) in entries) {
                // A readable local file is read in place while writing; anything else (root only,
                // another archive, a server) is copied to the cache first.
                val local = (src as? LinuxPath)?.toFile()?.takeIf { it.isFile && it.canRead() }
                val file = local ?: File.createTempFile("add_", ".om-tmp", context.cacheDir).also { copy ->
                    copies += copy
                    Files.newInputStream(src).use { input -> copy.outputStream().use { input.copyTo(it) } }
                }
                val old = map.getInputSource(name)
                val source = FileInputSource(file, name)
                source.method = old?.method ?: methodFor(name, isApk)
                map.add(source)
            }
            if (isApk) runCatching { module.setApkSignatureBlock(null) }
            module.createApkFileWriter(temp).use { writer ->
                writer.zipAligner = if (isApk) {
                    ZipAligner.apkAligner().apply {
                        clearFileAlignment()
                        setDefaultAlignment(4)
                        setFileAlignment(ZipAligner.PREDICATE_NATIVE_LIBS, 16384)
                    }
                } else {
                    ZipAligner.noAlignment()
                }
                writer.write()
            }
        } catch (t: Throwable) {
            temp.delete()
            throw if (t is IOException) t else IOException(t.message ?: t.javaClass.simpleName, t)
        } finally {
            runCatching { module.close() }
            for (copy in copies) copy.delete()
        }
        if (temp.parentFile == archive.parentFile) {
            if (!temp.renameTo(archive)) {
                temp.copyTo(archive, overwrite = true)
                temp.delete()
            }
        } else {
            temp.copyTo(archive, overwrite = true)
            temp.delete()
        }
        runCatching { targetDir.archiveRefresh() }
        return AddResult(archive, entries.map { it.second }, isApk)
    }
}
