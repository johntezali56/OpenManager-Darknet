/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import androidx.preference.PreferenceManager
import java8.nio.channels.SeekableByteChannel
import java8.nio.charset.StandardCharsets
import java8.nio.file.Path
import java8.nio.file.attribute.FileTime
import me.zhanghai.android.files.R
import me.zhanghai.android.files.provider.common.DelegateForceableSeekableByteChannel
import me.zhanghai.android.files.provider.common.DelegateInputStream
import me.zhanghai.android.files.provider.common.DelegateNonForceableSeekableByteChannel
import me.zhanghai.android.files.provider.common.ForceableChannel
import me.zhanghai.android.files.provider.common.PosixFileMode
import me.zhanghai.android.files.provider.common.PosixFileType
import me.zhanghai.android.files.provider.common.newByteChannel
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.root.isRunningAsRoot
import me.zhanghai.android.files.provider.root.rootContext
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset

object ArchiveReader {
    @Throws(IOException::class)
    fun readEntries(
        file: Path,
        passwords: List<String>,
        rootPath: Path
    ): Pair<Map<Path, ReadArchive.Entry>, Map<Path, List<Path>>> {
        val entries = mutableMapOf<Path, ReadArchive.Entry>()
        val rawEntries = readEntries(file, passwords)
        for (entry in rawEntries) {
            var path = rootPath.resolve(entry.name)
            // Normalize an absolute path to prevent path traversal attack.
            if (!path.isAbsolute) {
                // TODO: Will this actually happen?
                throw AssertionError("Path must be absolute: $path")
            }
            if (path.nameCount > 0) {
                path = path.normalize()
                if (path.nameCount == 0) {
                    // Don't allow a path to become the root path only after normalization.
                    continue
                }
            } else {
                if (!entry.isDirectory) {
                    // Ignore a root path that's not a directory
                    continue
                }
            }
            entries.getOrPut(path) { entry }
        }
        entries.getOrPut(rootPath) { createDirectoryEntry("") }
        val tree = mutableMapOf<Path, MutableList<Path>>()
        tree[rootPath] = mutableListOf()
        val implicit = mutableSetOf<Path>()
        val paths = entries.keys.toList()
        for (path in paths) {
            var path = path
            while (true) {
                val parentPath = path.parent ?: break
                val entry = entries[path]!!
                if (entry.isDirectory) {
                    tree.getOrPut(path) { mutableListOf() }
                }
                tree.getOrPut(parentPath) { mutableListOf() }.add(path)
                if (entries.containsKey(parentPath)) {
                    break
                }
                entries[parentPath] = createDirectoryEntry(parentPath.toString())
                implicit.add(parentPath)
                path = parentPath
            }
        }
        // A folder the archive has no entry for (APKEditor writes none) showed 1970: it takes the
        // time of its newest entry, as 7-Zip and MT Manager show it. filter, not `- rootPath`: a
        // Path is an Iterable, so minus would iterate its names (ArchivePath does not support it).
        val times = newestChildTimes(implicit.filter { it != rootPath }, { it.nameCount }, { tree[it] }) {
            entries[it]?.lastModifiedTime
        }
        for ((path, time) in times) {
            entries[path] = ReadArchive.Entry(
                entries[path]!!.name, false, time, null, null, PosixFileType.DIRECTORY, 0, null,
                null, PosixFileMode.DIRECTORY_DEFAULT, null
            )
        }
        return entries to tree
    }

    /**
     * The newest time among the children of each of [directories], deepest first so a folder
     * inside another counts with the time it just got. Folders with no dated child are left out.
     */
    internal fun <K> newestChildTimes(
        directories: Collection<K>,
        depth: (K) -> Int,
        children: (K) -> List<K>?,
        time: (K) -> FileTime?
    ): Map<K, FileTime> {
        val result = mutableMapOf<K, FileTime>()
        for (directory in directories.sortedByDescending(depth)) {
            // By millis: retrofile's FileTime.compareTo throws UnsupportedOperationException.
            val newest = children(directory).orEmpty().mapNotNull { result[it] ?: time(it) }
                .maxByOrNull { it.toMillis() } ?: continue
            result[directory] = newest
        }
        return result
    }

    private fun createDirectoryEntry(name: String): ReadArchive.Entry {
        require(!name.endsWith("/")) { "name $name should not end with a slash" }
        return ReadArchive.Entry(
            name, false, null, null, null, PosixFileType.DIRECTORY, 0, null, null,
            PosixFileMode.DIRECTORY_DEFAULT, null
        )
    }

    @Throws(IOException::class)
    private fun readEntries(file: Path, passwords: List<String>): List<ReadArchive.Entry> =
        withGzipOriginalSize(file, readEntriesUnsized(file, passwords))

    /**
     * A bare .gz holds one file and libarchive cannot know its size without decompressing it all,
     * so it showed 0 B (user report). Gzip keeps the original size modulo 4 GiB in its last four
     * bytes (ISIZE): that, lifted by 4 GiB steps until it is at least the compressed size.
     */
    private fun withGzipOriginalSize(file: Path, entries: List<ReadArchive.Entry>): List<ReadArchive.Entry> {
        val entry = entries.singleOrNull() ?: return entries
        if (entry.isDirectory || entry.size > 0) return entries
        val name = file.fileName?.toString()?.lowercase() ?: return entries
        if (!name.endsWith(".gz") || name.endsWith(".tar.gz")) return entries
        val size = try {
            file.newByteChannel().use { channel ->
                val compressed = channel.size()
                if (compressed < 18) return entries
                val buffer = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                channel.position(compressed - 4)
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer) < 0) return entries
                }
                buffer.flip()
                gzipOriginalSize(buffer.int.toLong() and 0xFFFFFFFFL, compressed)
            }
        } catch (e: Exception) {
            return entries
        }
        return listOf(
            ReadArchive.Entry(
                entry.name, entry.isEncrypted, entry.lastModifiedTime, entry.lastAccessTime,
                entry.creationTime, entry.type, size, entry.owner, entry.group, entry.mode,
                entry.symbolicLinkTarget
            )
        )
    }

    /** [isize] is the size modulo 2^32; the real size is never below the compressed size minus
     *  the gzip header and trailer. */
    internal fun gzipOriginalSize(isize: Long, compressedSize: Long): Long {
        var size = isize
        val floor = compressedSize - 64
        while (size < floor) size += 1L shl 32
        return size
    }

    internal fun isRawSingleDataFallback(entries: List<ReadArchive.Entry>): Boolean =
        entries.size == 1 &&
            entries[0].name == "data" &&
            entries[0].size == 0L &&
            entries[0].lastModifiedTime == null &&
            !entries[0].isDirectory

    private fun readEntriesUnsized(file: Path, passwords: List<String>): List<ReadArchive.Entry> {
        val charset = archiveFileNameCharset
        return try {
            val (archive, closeable) = openArchive(file, passwords)
            closeable.use {
                buildList {
                    while (true) {
                        this += archive.readEntry(charset) ?: break
                    }
                }
            }.let { entries ->
                if (isRawSingleDataFallback(entries)) {
                    PeArchiveReader.readEntries(file)?.takeIf { it.isNotEmpty() } ?: entries
                } else {
                    entries
                }
            }
        } catch (e: Exception) {
            // If reading entries failed (for example, channel mode opened, but readEntry failed
            // due to central directory seek issues, Zip64 seek incompatibility, or an appended OTA/ROM
            // signature block), fall back to pure sequential streaming mode to read the entries.
            try {
                tryReadingEntriesViaStream(file, passwords, charset, e).let { entries ->
                    if (isRawSingleDataFallback(entries)) {
                        PeArchiveReader.readEntries(file)?.takeIf { it.isNotEmpty() } ?: entries
                    } else {
                        entries
                    }
                }
            } catch (streamError: Exception) {
                // If libarchive failed completely on secondary storage (e.g. MicroSD/USB),
                // fall back to Android's built-in ZipFile / ZipInputStream engine for ZIP/APK/JAR formats.
                try {
                    tryReadingEntriesViaZip(file, charset, streamError)
                } catch (zipError: Exception) {
                    PeArchiveReader.readEntries(file)?.takeIf { it.isNotEmpty() } ?: throw zipError
                }
            }
        }
    }

    private fun tryReadingEntriesViaStream(
        file: Path,
        passwords: List<String>,
        charset: Charset,
        originalException: Exception
    ): List<ReadArchive.Entry> {
        val inputStream = file.newInputStream()
        val archive = ReadArchive(inputStream, passwords)
        return ArchiveCloseable(archive, inputStream).use {
            buildList {
                while (true) {
                    this += archive.readEntry(charset) ?: break
                }
            }
        }
    }

    private fun tryReadingEntriesViaZip(
        file: Path,
        charset: Charset,
        originalException: Exception
    ): List<ReadArchive.Entry> {
        val fileName = file.fileName?.toString()?.lowercase() ?: ""
        val isLikelyZip = fileName.endsWith(".zip") || fileName.endsWith(".apk") ||
            fileName.endsWith(".jar") || fileName.endsWith(".kmz") || fileName.endsWith(".xpi")

        val javaFile = try { file.toFile() } catch (_: Throwable) { null }
        if (javaFile != null && javaFile.exists() && javaFile.canRead()) {
            try {
                java.util.zip.ZipFile(javaFile, charset).use { zipFile ->
                    val entries = zipFile.entries()
                    return buildList {
                        while (entries.hasMoreElements()) {
                            val ze = entries.nextElement()
                            val isDir = ze.isDirectory
                            val size = if (ze.size >= 0) ze.size else 0L
                            val mtime = if (ze.time >= 0) {
                                FileTime.fromMillis(ze.time)
                            } else {
                                null
                            }
                            this += ReadArchive.Entry(
                                ze.name,
                                false,
                                mtime,
                                null,
                                null,
                                if (isDir) PosixFileType.DIRECTORY else PosixFileType.REGULAR_FILE,
                                size,
                                null,
                                null,
                                if (isDir) PosixFileMode.DIRECTORY_DEFAULT else PosixFileMode.FILE_DEFAULT,
                                null
                            )
                        }
                    }
                }
            } catch (zipError: Exception) {
                originalException.addSuppressed(zipError)
            }
        }

        if (isLikelyZip) {
            try {
                file.newInputStream().use { rawIn ->
                    java.util.zip.ZipInputStream(rawIn, charset).use { zipIn ->
                        return buildList {
                            while (true) {
                                val ze = zipIn.nextEntry ?: break
                                val isDir = ze.isDirectory
                                val size = if (ze.size >= 0) ze.size else 0L
                                val mtime = if (ze.time >= 0) {
                                    FileTime.fromMillis(ze.time)
                                } else {
                                    null
                                }
                                this += ReadArchive.Entry(
                                    ze.name,
                                    false,
                                    mtime,
                                    null,
                                    null,
                                    if (isDir) PosixFileType.DIRECTORY else PosixFileType.REGULAR_FILE,
                                    size,
                                    null,
                                    null,
                                    if (isDir) PosixFileMode.DIRECTORY_DEFAULT else PosixFileMode.FILE_DEFAULT,
                                    null
                                )
                                zipIn.closeEntry()
                            }
                        }
                    }
                }
            } catch (streamError: Exception) {
                originalException.addSuppressed(streamError)
            }
        }

        if (originalException is IOException) throw originalException
        throw IOException(originalException)
    }

    @Throws(IOException::class)
    fun newInputStream(file: Path, passwords: List<String>, entry: ReadArchive.Entry): InputStream? {
        val charset = archiveFileNameCharset
        val stream = try {
            openEntryInputStream(file, passwords, entry, charset, forceStreamMode = false)
        } catch (e: Exception) {
            try {
                openEntryInputStream(file, passwords, entry, charset, forceStreamMode = true)
            } catch (e2: Exception) {
                openEntryInputStreamViaZip(file, entry, charset)
                    ?: PeArchiveReader.openEntryInputStream(file, entry.name)
                    ?: throw e
            }
        }
        return stream ?: PeArchiveReader.openEntryInputStream(file, entry.name)
    }

    private fun openEntryInputStreamViaZip(
        file: Path,
        entry: ReadArchive.Entry,
        charset: Charset
    ): InputStream? {
        val javaFile = try { file.toFile() } catch (_: Throwable) { null }
        if (javaFile != null && javaFile.exists() && javaFile.canRead()) {
            var zip: java.util.zip.ZipFile? = null
            var ownershipTransferred = false
            try {
                zip = java.util.zip.ZipFile(javaFile, charset)
                val ze = zip.getEntry(entry.name)
                if (ze != null) {
                    val rawIn = zip.getInputStream(ze)
                    val ownedZip = zip
                    ownershipTransferred = true
                    return object : InputStream() {
                        override fun read(): Int = rawIn.read()
                        override fun read(b: ByteArray, off: Int, len: Int): Int = rawIn.read(b, off, len)
                        override fun available(): Int = rawIn.available()
                        override fun skip(n: Long): Long = rawIn.skip(n)
                        override fun close() {
                            try { rawIn.close() } finally { ownedZip.close() }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                if (!ownershipTransferred) {
                    try { zip?.close() } catch (_: Throwable) {}
                }
            }
        }
        return null
    }

    private fun openEntryInputStream(
        file: Path,
        passwords: List<String>,
        entry: ReadArchive.Entry,
        charset: Charset,
        forceStreamMode: Boolean
    ): InputStream? {
        val (archive, closeable) = if (forceStreamMode) {
            val inputStream = file.newInputStream()
            var successful = false
            try {
                val archive = ReadArchive(inputStream, passwords)
                successful = true
                archive to ArchiveCloseable(archive, inputStream)
            } finally {
                if (!successful) {
                    try { inputStream.close() } catch (_: Throwable) {}
                }
            }
        } else {
            openArchive(file, passwords)
        }
        var successful = false
        return try {
            while (true) {
                val currentEntry = archive.readEntry(charset) ?: break
                if (currentEntry.name != entry.name) {
                    continue
                }
                successful = true
                break
            }
            if (successful) {
                CloseableInputStream(archive.newDataInputStream(), closeable)
            } else {
                null
            }
        } finally {
            if (!successful) {
                try { closeable.close() } catch (_: Throwable) {}
            }
        }
    }

    @Throws(IOException::class)
    private fun openArchive(
        file: Path,
        passwords: List<String>
    ): Pair<ReadArchive, ArchiveCloseable> {
        // RAR5: reject damaged or tampered headers before the native reader sees them (defense in
        // depth for CVE-2026-14164, already fixed in the bundled libarchive).
        try {
            val headerBytes = ByteArray(8)
            val bytesRead = file.newInputStream().use { it.read(headerBytes) }
            if (bytesRead >= 8 && ArchiveSecuritySanitizer.isRar5Header(headerBytes)) {
                val validation = file.newInputStream().use { ArchiveSecuritySanitizer.validateRar5(it) }
                if (validation is ArchiveSecuritySanitizer.Rar5ValidationResult.Corrupt) {
                    ArchiveSecurityPreferences.recordCve2026_14164Blocked()
                    android.util.Log.w("OMArchive", "RAR5 rejected: ${validation.reason}")
                    throw me.zhanghai.android.files.provider.archive.ArchiveSecurityException(
                        file,
                        damagedRarMessage(),
                        "CVE-2026-14164"
                    )
                }
            }
        } catch (e: me.zhanghai.android.files.provider.archive.ArchiveSecurityException) {
            throw e
        } catch (_: Throwable) {}

        val channel = try {
            CacheSizeSeekableByteChannel(file.newByteChannel())
        } catch (e: Throwable) {
            null
        }
        if (channel != null) {
            var successful = false
            try {
                val archive = ReadArchive(channel, passwords)
                successful = true
                return archive to ArchiveCloseable(archive, channel)
            } catch (e: Throwable) {
                // If opening via SeekableByteChannel fails (e.g. invalid central directory,
                // SD card seek error, or unsupported seek format), cleanly fall back to streaming InputStream.
            } finally {
                if (!successful) {
                    try { channel.close() } catch (_: Throwable) {}
                }
            }
        }
        val inputStream = file.newInputStream()
        var successful = false
        try {
            val archive = ReadArchive(inputStream, passwords)
            successful = true
            return archive to ArchiveCloseable(archive, inputStream)
        } finally {
            if (!successful) {
                try { inputStream.close() } catch (_: Throwable) {}
            }
        }
    }

    // size() may be called repeatedly for ZIP and 7Z, so make it cached to improve performance.
    private fun CacheSizeSeekableByteChannel(channel: SeekableByteChannel): SeekableByteChannel =
        if (channel is ForceableChannel) {
            CacheSizeForceableSeekableByteChannel(channel)
        } else {
            CacheSizeNonForceableSeekableByteChannel(channel)
        }

    private class CacheSizeNonForceableSeekableByteChannel(
        channel: SeekableByteChannel
    ) : DelegateNonForceableSeekableByteChannel(channel) {
        private val size: Long by lazy { super.size() }

        override fun size(): Long = size
    }

    private class CacheSizeForceableSeekableByteChannel(
        channel: SeekableByteChannel
    ) : DelegateForceableSeekableByteChannel(channel) {
        private val size: Long by lazy { super.size() }

        override fun size(): Long = size
    }

    private val archiveFileNameCharset: Charset
        get() =
            if (isRunningAsRoot) {
                try {
                    val sharedPreferences =
                        PreferenceManager.getDefaultSharedPreferences(rootContext)
                    val key = rootContext.getString(R.string.pref_key_archive_file_name_encoding)
                    val defaultValue = rootContext.getString(
                        R.string.pref_default_value_archive_file_name_encoding
                    )
                    Charset.forName(sharedPreferences.getString(key, defaultValue)!!)
                } catch (e: Exception) {
                    e.printStackTrace()
                    StandardCharsets.UTF_8
                }
            } else {
                Charset.forName(Settings.ARCHIVE_FILE_NAME_ENCODING.valueCompat)
            }

    private class ArchiveCloseable(
        private val archive: ReadArchive,
        private val closeable: Closeable
    ) : Closeable {
        override fun close() {
            @Suppress("ConvertTryFinallyToUseCall")
            try {
                archive.close()
            } finally {
                closeable.close()
            }
        }
    }

    private class CloseableInputStream(
        inputStream: InputStream,
        private val closeable: Closeable
    ) : DelegateInputStream(inputStream) {
        @Throws(IOException::class)
        override fun close() {
            super.close()

            closeable.close()
        }
    }

    private fun damagedRarMessage(): String =
        try {
            me.zhanghai.android.files.app.application.getString(
                me.zhanghai.android.files.R.string.om_archive_rar_damaged
            )
        } catch (_: Throwable) {
            "This RAR archive is damaged, so it was not opened to keep your phone safe."
        }
}
