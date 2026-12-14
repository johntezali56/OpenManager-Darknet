/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import java8.nio.channels.SeekableByteChannel
import me.zhanghai.android.files.provider.common.PosixFileMode
import me.zhanghai.android.files.provider.common.PosixFileType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class PeArchiveReaderTest {

    private class InMemorySeekableChannel(private val data: ByteArray) : SeekableByteChannel {
        private var pos = 0L
        private var open = true

        override fun read(dst: ByteBuffer): Int {
            if (!open) throw java.nio.channels.ClosedChannelException()
            if (pos >= data.size) return -1
            val n = minOf(dst.remaining(), (data.size - pos).toInt())
            dst.put(data, pos.toInt(), n)
            pos += n
            return n
        }

        override fun write(src: ByteBuffer): Int = throw UnsupportedOperationException()
        override fun position(): Long = pos
        override fun position(newPosition: Long): SeekableByteChannel {
            pos = newPosition
            return this
        }
        override fun size(): Long = data.size.toLong()
        override fun truncate(size: Long): SeekableByteChannel = throw UnsupportedOperationException()
        override fun isOpen(): Boolean = open
        override fun close() {
            open = false
        }
    }

    private fun buildSyntheticPe32Plus(
        textPayload: ByteArray,
        rdataPayload: ByteArray,
        certPayload: ByteArray
    ): ByteArray {
        val peOffset = 0x80
        val coffSize = 24
        val optSize = 240 // PE32+
        val numSections = 4
        val secTableOffset = peOffset + coffSize + optSize
        val headersEnd = secTableOffset + numSections * 40

        val textOff = 0x400
        val rdataOff = textOff + textPayload.size
        val symOff = rdataOff + rdataPayload.size
        val symCount = 1
        val symTableBytes = symCount * 18
        val longName = ".debug_info".toByteArray(StandardCharsets.UTF_8)
        val strTableBytes = 4 + longName.size + 1
        val certOff = symOff + symTableBytes + strTableBytes
        val totalSize = certOff + certPayload.size

        assertTrue(headersEnd <= textOff)
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        // DOS header
        buf.put(0, 'M'.code.toByte())
        buf.put(1, 'Z'.code.toByte())
        buf.putInt(60, peOffset)

        // NT Signature + COFF header
        buf.putInt(peOffset, 0x00004550)
        buf.putShort(peOffset + 4, 0x8664.toShort()) // AMD64
        buf.putShort(peOffset + 6, numSections.toShort())
        buf.putInt(peOffset + 8, 1_735_000_000) // TimeDateStamp
        buf.putInt(peOffset + 12, symOff)
        buf.putInt(peOffset + 16, symCount)
        buf.putShort(peOffset + 20, optSize.toShort())

        // PE32+ Optional header
        val optOff = peOffset + 24
        buf.putShort(optOff, 0x020B.toShort())
        buf.putInt(optOff + 108, 16) // NumberOfRvaAndSizes
        val secDirOff = optOff + 112 + 4 * 8
        buf.putInt(secDirOff, certOff)
        buf.putInt(secDirOff + 4, certPayload.size)

        fun putSection(index: Int, name: String, rawSize: Int, rawPtr: Int) {
            val s = secTableOffset + index * 40
            val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
            for (i in 0 until minOf(8, nameBytes.size)) {
                buf.put(s + i, nameBytes[i])
            }
            buf.putInt(s + 16, rawSize)
            buf.putInt(s + 20, rawPtr)
        }

        putSection(0, ".text", textPayload.size, textOff)
        putSection(1, ".rdata", rdataPayload.size, rdataOff)
        putSection(2, ".bss", 0, 0)
        putSection(3, "/4", rdataPayload.size, rdataOff)

        buf.position(textOff)
        buf.put(textPayload)
        buf.position(rdataOff)
        buf.put(rdataPayload)

        // 1 dummy 18-byte symbol + COFF string table [size, ".debug_info\0"]
        buf.position(symOff + symTableBytes)
        buf.putInt(strTableBytes)
        buf.put(longName)
        buf.put(0)

        buf.position(certOff)
        buf.put(certPayload)

        return buf.array()
    }

    @Test
    fun parsesPe32PlusSectionsSymbolsLongNamesAndCertificate() {
        val text = byteArrayOf(0x48, 0x89.toByte(), 0xE5.toByte(), 0xC3.toByte())
        val rdata = "HelloPE!".toByteArray(StandardCharsets.UTF_8)
        val cert = byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x00)
        val pe = buildSyntheticPe32Plus(text, rdata, cert)

        val sections = PeArchiveReader.parseSections(InMemorySeekableChannel(pe))
        assertNotNull(sections)
        sections!!
        assertEquals(
            listOf(".text", ".rdata", ".bss", ".debug_info", "COFF_SYMBOLS", "CERTIFICATE"),
            sections.map { it.name }
        )
        assertEquals(4L, sections[0].size)
        assertEquals(8L, sections[1].size)
        assertEquals(0L, sections[2].size)
        assertEquals(4L, sections[5].size)
        assertNotNull(sections[0].modifiedTime)

        fun readSection(name: String): ByteArray {
            val stream = PeArchiveReader.openEntryInputStream(InMemorySeekableChannel(pe), name)
            assertNotNull("Expected stream for $name", stream)
            val out = ByteArrayOutputStream()
            stream!!.use { it.copyTo(out) }
            return out.toByteArray()
        }

        assertArrayEquals(text, readSection(".text"))
        assertArrayEquals(rdata, readSection("/.rdata"))
        assertArrayEquals(ByteArray(0), readSection(".bss"))
        assertArrayEquals(rdata, readSection(".debug_info"))
        assertArrayEquals(cert, readSection("CERTIFICATE"))
    }

    @Test
    fun nonPeInputReturnsNullAndRawFallbackDetectionWorks() {
        assertNull(PeArchiveReader.parseSections(InMemorySeekableChannel("PK\u0003\u0004not-pe".toByteArray())))
        assertNull(PeArchiveReader.parseSections(InMemorySeekableChannel(ByteArray(32))))

        val rawFallback = listOf(
            ReadArchive.Entry(
                "data", false, null, null, null, PosixFileType.REGULAR_FILE, 0L, null, null,
                PosixFileMode.FILE_DEFAULT, null
            )
        )
        assertTrue(ArchiveReader.isRawSingleDataFallback(rawFallback))

        val normalArchive = listOf(
            ReadArchive.Entry(
                "data", false, null, null, null, PosixFileType.REGULAR_FILE, 128L, null, null,
                PosixFileMode.FILE_DEFAULT, null
            )
        )
        assertFalse(ArchiveReader.isRawSingleDataFallback(normalArchive))
    }
}
