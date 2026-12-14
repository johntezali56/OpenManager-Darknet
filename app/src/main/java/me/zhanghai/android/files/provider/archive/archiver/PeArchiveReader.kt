/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java8.nio.channels.SeekableByteChannel
import java8.nio.file.Path
import java8.nio.file.attribute.FileTime
import me.zhanghai.android.files.provider.common.PosixFileMode
import me.zhanghai.android.files.provider.common.PosixFileType
import me.zhanghai.android.files.provider.common.newByteChannel

/**
 * Minimal bounds-checked PE/COFF (.exe / .dll) section reader so the archive viewer shows real
 * sections (`.text`, `.rdata`, `.data`, `.bss`, `COFF_SYMBOLS`, `CERTIFICATE`, etc.) instead of
 * libarchive's single `data (0 B)` raw fallback, while leaving SFX archives to libarchive.
 */
object PeArchiveReader {
    private const val MAX_SECTIONS = 1024
    private const val MAX_STRING_TABLE_BYTES = 2 * 1024 * 1024L
    private const val IMAGE_NT_SIGNATURE = 0x00004550L // "PE\0\0" LE
    private const val PE32_MAGIC = 0x010B
    private const val PE32_PLUS_MAGIC = 0x020B
    private const val SECURITY_DIR_INDEX = 4

    data class PeSection(
        val name: String,
        val offset: Long,
        val size: Long,
        val modifiedTime: FileTime?
    )

    fun readEntries(file: Path): List<ReadArchive.Entry>? {
        val sections = try {
            file.newByteChannel().use { parseSections(it) }
        } catch (_: Throwable) {
            null
        } ?: return null
        return sections.map { section ->
            ReadArchive.Entry(
                section.name,
                false,
                section.modifiedTime,
                null,
                null,
                PosixFileType.REGULAR_FILE,
                section.size,
                null,
                null,
                PosixFileMode.FILE_DEFAULT,
                null
            )
        }
    }

    fun openEntryInputStream(file: Path, entryName: String): InputStream? {
        var channel: SeekableByteChannel? = null
        var ownershipTransferred = false
        return try {
            channel = file.newByteChannel()
            val sections = parseSections(channel) ?: return null
            val normalizedName = entryName.trimStart('/')
            val section = sections.firstOrNull { it.name == normalizedName } ?: return null
            if (section.size <= 0L) {
                return ByteArrayInputStream(ByteArray(0))
            }
            channel.position(section.offset)
            val stream = BoundedChannelInputStream(channel, section.size, closeChannel = true)
            ownershipTransferred = true
            stream
        } catch (_: Throwable) {
            null
        } finally {
            if (!ownershipTransferred) {
                try { channel?.close() } catch (_: Throwable) {}
            }
        }
    }

    internal fun openEntryInputStream(channel: SeekableByteChannel, entryName: String): InputStream? {
        val sections = parseSections(channel) ?: return null
        val normalizedName = entryName.trimStart('/')
        val section = sections.firstOrNull { it.name == normalizedName } ?: return null
        if (section.size <= 0L) {
            return ByteArrayInputStream(ByteArray(0))
        }
        channel.position(section.offset)
        return BoundedChannelInputStream(channel, section.size, closeChannel = false)
    }

    internal fun parseSections(channel: SeekableByteChannel): List<PeSection>? {
        val fileSize = channel.size()
        if (fileSize < 64L) return null

        val dosHeader = readFullyAt(channel, 0L, 64) ?: return null
        if (dosHeader[0].toInt() != 'M'.code || dosHeader[1].toInt() != 'Z'.code) return null

        val peOffset = u32(dosHeader, 60)
        if (peOffset < 64L || peOffset > fileSize - 24L) return null

        val coffHeader = readFullyAt(channel, peOffset, 24) ?: return null
        if (u32(coffHeader, 0) != IMAGE_NT_SIGNATURE) return null

        val numberOfSections = u16(coffHeader, 6)
        if (numberOfSections !in 1..MAX_SECTIONS) return null

        val timeDateStamp = u32(coffHeader, 8)
        val modTime = if (timeDateStamp > 0L) FileTime.fromMillis(timeDateStamp * 1000L) else null
        val pointerToSymbolTable = u32(coffHeader, 12)
        val numberOfSymbols = u32(coffHeader, 16)
        val sizeOfOptionalHeader = u16(coffHeader, 20)

        val optOffset = peOffset + 24L
        if (sizeOfOptionalHeader.toLong() > fileSize - optOffset) return null

        val secTableOffset = optOffset + sizeOfOptionalHeader.toLong()
        val secTableBytesLen = numberOfSections.toLong() * 40L
        if (secTableBytesLen > fileSize - secTableOffset) return null

        var coffSymbolsSize = 0L
        var stringTable: ByteArray? = null
        if (pointerToSymbolTable > 0L && numberOfSymbols > 0L) {
            val symBytes = numberOfSymbols * 18L
            if (pointerToSymbolTable <= fileSize - symBytes) {
                val strPos = pointerToSymbolTable + symBytes
                var strTableSize = 0L
                if (strPos <= fileSize - 4L) {
                    val lenBytes = readFullyAt(channel, strPos, 4)
                    val declared = if (lenBytes != null) u32(lenBytes, 0) else 0L
                    if (declared >= 4L) {
                        strTableSize = minOf(declared, fileSize - strPos)
                        val readLen = minOf(strTableSize, MAX_STRING_TABLE_BYTES).toInt()
                        stringTable = readFullyAt(channel, strPos, readLen)
                    }
                }
                coffSymbolsSize = minOf(symBytes + strTableSize, fileSize - pointerToSymbolTable)
            }
        }

        val secTableBytes = readFullyAt(channel, secTableOffset, secTableBytesLen.toInt()) ?: return null
        val sections = ArrayList<PeSection>(numberOfSections + 2)
        val seenNames = HashSet<String>(numberOfSections + 2)

        for (i in 0 until numberOfSections) {
            val off = i * 40
            val rawName = decodeSectionName(secTableBytes, off, i, stringTable)
            val unique = uniqueName(rawName, seenNames)
            val sizeOfRawData = u32(secTableBytes, off + 16)
            val pointerToRawData = u32(secTableBytes, off + 20)
            val (dataOffset, dataSize) = if (
                sizeOfRawData > 0L &&
                pointerToRawData > 0L &&
                pointerToRawData < fileSize
            ) {
                pointerToRawData to minOf(sizeOfRawData, fileSize - pointerToRawData)
            } else {
                0L to 0L
            }
            sections += PeSection(unique, dataOffset, dataSize, modTime)
        }

        if (coffSymbolsSize > 0L) {
            sections += PeSection(
                uniqueName("COFF_SYMBOLS", seenNames),
                pointerToSymbolTable,
                coffSymbolsSize,
                modTime
            )
        }

        if (sizeOfOptionalHeader >= 96) {
            val optBytes = readFullyAt(channel, optOffset, minOf(sizeOfOptionalHeader, 240))
            if (optBytes != null) {
                val magic = u16(optBytes, 0)
                val (rvaCountOff, dataDirStart) = when (magic) {
                    PE32_MAGIC -> 92 to 96
                    PE32_PLUS_MAGIC -> 108 to 112
                    else -> -1 to -1
                }
                val certDirOff = dataDirStart + SECURITY_DIR_INDEX * 8
                if (rvaCountOff >= 0 && optBytes.size >= certDirOff + 8) {
                    val rvaCount = u32(optBytes, rvaCountOff)
                    if (rvaCount > SECURITY_DIR_INDEX.toLong()) {
                        val certFileOff = u32(optBytes, certDirOff)
                        val certSize = u32(optBytes, certDirOff + 4)
                        if (certFileOff > 0L && certSize > 0L && certFileOff < fileSize) {
                            sections += PeSection(
                                uniqueName("CERTIFICATE", seenNames),
                                certFileOff,
                                minOf(certSize, fileSize - certFileOff),
                                modTime
                            )
                        }
                    }
                }
            }
        }

        return sections
    }

    private fun readFullyAt(channel: SeekableByteChannel, offset: Long, size: Int): ByteArray? {
        if (offset < 0L || size < 0) return null
        if (size == 0) return ByteArray(0)
        val bytes = ByteArray(size)
        val buffer = ByteBuffer.wrap(bytes)
        channel.position(offset)
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer)
            if (read <= 0) return null
        }
        return bytes
    }

    private fun decodeSectionName(
        secTable: ByteArray,
        offset: Int,
        index: Int,
        stringTable: ByteArray?
    ): String {
        var end = 0
        while (end < 8 && secTable[offset + end].toInt() != 0) end++
        var raw = String(secTable, offset, end, StandardCharsets.UTF_8)
        if (raw.startsWith('/') && raw.length > 1 && stringTable != null) {
            val tableOff = raw.substring(1).toIntOrNull()
            if (tableOff != null && tableOff in 4 until stringTable.size) {
                var strEnd = tableOff
                while (strEnd < stringTable.size && stringTable[strEnd].toInt() != 0) strEnd++
                raw = String(stringTable, tableOff, strEnd - tableOff, StandardCharsets.UTF_8)
            }
        }
        val sanitized = raw.replace('/', '_').replace('\\', '_').trim('\u0000')
        return if (sanitized.isEmpty() || sanitized == "." || sanitized == "..") {
            "section_$index"
        } else {
            sanitized
        }
    }

    private fun uniqueName(candidate: String, seen: MutableSet<String>): String {
        if (seen.add(candidate)) return candidate
        var suffix = 2
        while (true) {
            val next = "${candidate}_$suffix"
            if (seen.add(next)) return next
            suffix++
        }
    }

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private class BoundedChannelInputStream(
        private val channel: SeekableByteChannel,
        totalBytes: Long,
        private val closeChannel: Boolean
    ) : InputStream() {
        private var remaining = totalBytes
        private val singleByte = ByteArray(1)

        @Throws(IOException::class)
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val n = read(singleByte, 0, 1)
            return if (n == -1) -1 else (singleByte[0].toInt() and 0xFF)
        }

        @Throws(IOException::class)
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || len > b.size - off) {
                throw IndexOutOfBoundsException()
            }
            if (len == 0) return 0
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val buf = ByteBuffer.wrap(b, off, toRead)
            val n = channel.read(buf)
            if (n <= 0) {
                remaining = 0L
                return -1
            }
            remaining -= n.toLong()
            return n
        }

        @Throws(IOException::class)
        override fun close() {
            if (closeChannel) {
                channel.close()
            }
        }
    }
}
