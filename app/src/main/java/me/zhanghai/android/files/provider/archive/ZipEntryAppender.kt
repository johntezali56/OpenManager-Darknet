/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.zip.CRC32

/**
 * Adds one small stored entry (a folder "name/" or a file, empty by default) to a ZIP-family
 * archive, as MT Manager's "New" inside a ZIP does. Every existing entry keeps its bytes and its
 * offset: the new local header goes where the central directory started, the central directory is
 * copied after it with one more record, then a new end record. Alignment of stored entries in an
 * APK is untouched; its signing block, if any, is dropped (the APK must be signed again anyway).
 *
 * Atomic: the result is written to a temporary file next to the archive and renamed over it, so
 * a failure (full storage, a killed process) leaves the archive as it was.
 */
object ZipEntryAppender {
    private const val LOCAL_SIGNATURE = 0x04034b50
    private const val CENTRAL_SIGNATURE = 0x02014b50
    private const val END_SIGNATURE = 0x06054b50
    private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50
    private const val END_SIZE = 22
    private const val FLAG_UTF8 = 0x0800
    private val APK_SIG_MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)

    class Layout(
        val entries: Int,
        val centralOffset: Long,
        val centralSize: Long,
        val endOffset: Long,
        /** Where new data may start: the central directory, or the APK signing block before it. */
        val dataEnd: Long,
        val names: List<String>
    )

    /** Whether [name] (a folder ends with '/') collides with an entry, a folder or a parent. */
    fun exists(names: Collection<String>, name: String): Boolean {
        val bare = name.trimEnd('/')
        return names.any { it == bare || it == "$bare/" || it.startsWith("$bare/") }
    }

    @Throws(IOException::class)
    fun readLayout(file: RandomAccessFile): Layout {
        val length = file.length()
        if (length < END_SIZE) throw IOException("not a ZIP archive")
        val tailSize = minOf(length, END_SIZE + 0xFFFFL).toInt()
        val tail = ByteArray(tailSize)
        file.seek(length - tailSize)
        file.readFully(tail)
        val buffer = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        var end = -1
        for (i in tailSize - END_SIZE downTo 0) {
            if (buffer.getInt(i) == END_SIGNATURE &&
                i + END_SIZE + (buffer.getShort(i + 20).toInt() and 0xFFFF) == tailSize
            ) {
                end = i
                break
            }
        }
        if (end < 0) throw IOException("not a ZIP archive (no end of central directory)")
        val endOffset = length - tailSize + end
        if (end >= 20 && buffer.getInt(end - 20) == ZIP64_LOCATOR_SIGNATURE) {
            throw IOException("ZIP64 archives are not supported")
        }
        val disk = buffer.getShort(end + 4).toInt() and 0xFFFF
        val entries = buffer.getShort(end + 10).toInt() and 0xFFFF
        val centralSize = buffer.getInt(end + 12).toLong() and 0xFFFFFFFFL
        val centralOffset = buffer.getInt(end + 16).toLong() and 0xFFFFFFFFL
        if (disk != 0) throw IOException("multi-volume archives are not supported")
        if (entries == 0xFFFF || centralSize == 0xFFFFFFFFL || centralOffset == 0xFFFFFFFFL) {
            throw IOException("ZIP64 archives are not supported")
        }
        if (centralOffset + centralSize != endOffset) {
            throw IOException("damaged ZIP archive (central directory at $centralOffset+$centralSize, end at $endOffset)")
        }
        val central = ByteArray(centralSize.toInt())
        file.seek(centralOffset)
        file.readFully(central)
        val cd = ByteBuffer.wrap(central).order(ByteOrder.LITTLE_ENDIAN)
        val names = ArrayList<String>(entries)
        var pos = 0
        repeat(entries) {
            if (pos + 46 > central.size || cd.getInt(pos) != CENTRAL_SIGNATURE) {
                throw IOException("damaged ZIP archive (central directory record ${names.size})")
            }
            val nameLength = cd.getShort(pos + 28).toInt() and 0xFFFF
            val extraLength = cd.getShort(pos + 30).toInt() and 0xFFFF
            val commentLength = cd.getShort(pos + 32).toInt() and 0xFFFF
            names += String(central, pos + 46, nameLength, Charsets.UTF_8)
            pos += 46 + nameLength + extraLength + commentLength
        }
        var dataEnd = centralOffset
        if (centralOffset >= 32) {
            val footer = ByteArray(24)
            file.seek(centralOffset - 24)
            file.readFully(footer)
            if (footer.copyOfRange(8, 24).contentEquals(APK_SIG_MAGIC)) {
                val blockSize = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
                val start = centralOffset - blockSize - 8
                if (blockSize in 24..centralOffset && start >= 0) dataEnd = start
            }
        }
        return Layout(entries, centralOffset, centralSize, endOffset, dataEnd, names)
    }

    /**
     * Adds [entryName] to [archive]: a folder when it ends with '/', else a file holding [data].
     * Throws [java8.nio.file.FileAlreadyExistsException] if the name is taken.
     */
    @Throws(IOException::class)
    fun add(archive: File, entryName: String, data: ByteArray = ByteArray(0), tempDir: File? = null) {
        require(entryName.isNotEmpty() && !entryName.startsWith("/")) { "bad entry name: $entryName" }
        val directory = entryName.endsWith("/")
        require(!directory || data.isEmpty()) { "a folder has no data" }
        val temp = try {
            File.createTempFile(".${archive.name}.", ".om-tmp", archive.parentFile)
        } catch (_: IOException) {
            File.createTempFile("zip_", ".om-tmp", tempDir ?: throw IOException("cannot write next to ${archive.name}"))
        }
        try {
            RandomAccessFile(archive, "r").use { input ->
                val layout = readLayout(input)
                if (exists(layout.names, entryName)) {
                    throw java8.nio.file.FileAlreadyExistsException(entryName)
                }
                if (layout.entries + 1 > 0xFFFF) throw IOException("too many entries for a ZIP archive")
                val name = entryName.toByteArray(Charsets.UTF_8)
                if (name.size > 0xFFFF) throw IOException("name too long")
                val crc = CRC32().apply { update(data) }.value
                val (time, date) = dosTime(System.currentTimeMillis())
                val version = 20
                RandomAccessFile(temp, "rw").use { output ->
                    output.setLength(0)
                    copy(input, 0, layout.dataEnd, output)
                    val localOffset = layout.dataEnd
                    val local = ByteBuffer.allocate(30 + name.size).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(LOCAL_SIGNATURE).putShort(version.toShort()).putShort(FLAG_UTF8.toShort())
                        .putShort(0).putShort(time.toShort()).putShort(date.toShort()).putInt(crc.toInt())
                        .putInt(data.size).putInt(data.size).putShort(name.size.toShort()).putShort(0)
                        .put(name)
                    output.write(local.array())
                    output.write(data)
                    val centralOffset = localOffset + local.capacity() + data.size
                    if (centralOffset + layout.centralSize > 0xFFFFFFFFL) throw IOException("archive too large")
                    copy(input, layout.centralOffset, layout.centralSize, output)
                    // Unix mode in the high half: drwxr-xr-x for a folder (plus the MS-DOS folder
                    // bit), -rw-r--r-- for a file.
                    val external = if (directory) (0x41ED shl 16) or 0x10 else (0x81A4 shl 16)
                    val record = ByteBuffer.allocate(46 + name.size).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(CENTRAL_SIGNATURE).putShort(((3 shl 8) or version).toShort())
                        .putShort(version.toShort()).putShort(FLAG_UTF8.toShort()).putShort(0)
                        .putShort(time.toShort()).putShort(date.toShort()).putInt(crc.toInt())
                        .putInt(data.size).putInt(data.size).putShort(name.size.toShort()).putShort(0)
                        .putShort(0).putShort(0).putShort(0).putInt(external).putInt(localOffset.toInt())
                        .put(name)
                    output.write(record.array())
                    val centralSize = layout.centralSize + record.capacity()
                    // The old end record, its comment kept, with the new counts and offset.
                    val end = ByteArray((input.length() - layout.endOffset).toInt())
                    input.seek(layout.endOffset)
                    input.readFully(end)
                    ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN)
                        .putShort(8, (layout.entries + 1).toShort())
                        .putShort(10, (layout.entries + 1).toShort())
                        .putInt(12, centralSize.toInt())
                        .putInt(16, centralOffset.toInt())
                    output.write(end)
                    output.fd.sync()
                }
            }
            if (temp.parentFile == archive.parentFile) {
                if (!temp.renameTo(archive)) throw IOException("cannot replace ${archive.name}")
            } else {
                temp.copyTo(archive, overwrite = true)
                temp.delete()
            }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private fun copy(input: RandomAccessFile, from: Long, length: Long, output: RandomAccessFile) {
        val buffer = ByteArray(256 * 1024)
        input.seek(from)
        var left = length
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException("archive ended early")
            output.write(buffer, 0, n)
            left -= n
        }
    }

    private fun dosTime(millis: Long): Pair<Int, Int> {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        val year = c.get(Calendar.YEAR).coerceIn(1980, 2107)
        val time = (c.get(Calendar.HOUR_OF_DAY) shl 11) or (c.get(Calendar.MINUTE) shl 5) or (c.get(Calendar.SECOND) / 2)
        val date = ((year - 1980) shl 9) or ((c.get(Calendar.MONTH) + 1) shl 5) or c.get(Calendar.DAY_OF_MONTH)
        return time to date
    }
}
