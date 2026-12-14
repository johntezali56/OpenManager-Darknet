/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class AxmlId2NameTest {
    private fun le16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun le32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    private fun buildUtf8StringPool(strings: List<String>): ByteArray {
        val header = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((idx, s) in strings.withIndex()) {
            offsets[idx] = data.size()
            val utf8 = s.toByteArray(StandardCharsets.UTF_8)
            data.write(s.length and 0x7F)
            data.write(utf8.size and 0x7F)
            data.write(utf8)
            data.write(0)
        }
        while (data.size() % 4 != 0) data.write(0)

        val stringsStart = 28 + strings.size * 4
        val total = stringsStart + data.size()
        le16(header, 0x0001)
        le16(header, 28)
        le32(header, total)
        le32(header, strings.size)
        le32(header, 0)
        le32(header, 1 shl 8) // UTF-8
        le32(header, stringsStart)
        le32(header, 0)
        for (o in offsets) le32(header, o)
        header.write(data.toByteArray())
        return header.toByteArray()
    }

    private fun buildTypeChunk(typeId: Int, keyIndices: List<Int>): ByteArray {
        val headerSize = 84
        val out = ByteArrayOutputStream()
        le16(out, 0x0201)
        le16(out, headerSize)
        val entriesStart = headerSize + keyIndices.size * 4
        val total = entriesStart + keyIndices.size * 8
        le32(out, total)
        out.write(typeId and 0xFF)
        out.write(0) // flags
        le16(out, 0)
        le32(out, keyIndices.size)
        le32(out, entriesStart)
        repeat(headerSize - 20) { out.write(0) }
        for (i in keyIndices.indices) le32(out, i * 8)
        for (k in keyIndices) {
            le16(out, 8) // entry size
            le16(out, 0) // flags
            le32(out, k) // key idx
        }
        return out.toByteArray()
    }

    private fun buildArsc(
        typeNames: List<String>,
        keyNames: List<String>,
        entries: List<Int>,
        typeId: Int = 2,
        typeIdOffset: Int? = null
    ): ByteArray {
        val tp = buildUtf8StringPool(typeNames)
        val kp = buildUtf8StringPool(keyNames)
        val tc = buildTypeChunk(typeId, entries)
        val pkgHdr = typeIdOffset?.let { 288 } ?: 284
        val pkgSize = pkgHdr + tp.size + kp.size + tc.size
        val pkg = ByteArrayOutputStream()
        le16(pkg, 0x0200)
        le16(pkg, pkgHdr)
        le32(pkg, pkgSize)
        le32(pkg, 0x7F)
        val nameUtf16 = "com.example.id2name".toByteArray(StandardCharsets.UTF_16LE)
        pkg.write(nameUtf16)
        repeat(256 - nameUtf16.size) { pkg.write(0) }
        le32(pkg, pkgHdr)
        le32(pkg, 0)
        le32(pkg, pkgHdr + tp.size)
        le32(pkg, 0)
        if (typeIdOffset != null) le32(pkg, typeIdOffset)
        pkg.write(tp)
        pkg.write(kp)
        pkg.write(tc)

        val table = ByteArrayOutputStream()
        le16(table, 0x0002)
        le16(table, 12)
        le32(table, 12 + pkg.size())
        le32(table, 1)
        table.write(pkg.toByteArray())
        return table.toByteArray()
    }

    private fun chunk(type: Int, headerSize: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        le16(out, type)
        le16(out, headerSize)
        le32(out, 8 + body.size)
        out.write(body)
        return out.toByteArray()
    }

    @Test
    fun decode_respectsId2NameToggleAndFiltersCollidingObfuscatedNames() {
        // String type index 2: entry 0 & 1 both named "dup", entry 2 named "app_title"
        val arsc = buildArsc(
            typeNames = listOf("attr", "string"),
            keyNames = listOf("dup", "app_title"),
            entries = listOf(0, 0, 1)
        )

        val strings = listOf(
            "label", "theme", "android", "http://schemas.android.com/apk/res/android",
            "manifest", "package", "com.example.id2name"
        )
        val sp = buildUtf8StringPool(strings)

        val resMapBody = ByteArrayOutputStream().apply {
            le32(this, 0x01010001) // label
            le32(this, 0x01010000) // theme
        }.toByteArray()
        val resMap = chunk(0x0180, 8, resMapBody)

        val nsBody = ByteArrayOutputStream().apply {
            le32(this, 1)
            le32(this, -1)
            le32(this, 2) // "android"
            le32(this, 3) // uri
        }.toByteArray()
        val startNs = chunk(0x0100, 16, nsBody)
        val endNs = chunk(0x0101, 16, nsBody)

        val elemBody = ByteArrayOutputStream().apply {
            le32(this, 2)
            le32(this, -1)
            le32(this, -1)
            le32(this, 4) // "manifest"
            le16(this, 20)
            le16(this, 20)
            le16(this, 3) // attrCount
            le16(this, 0)
            le16(this, 0)
            le16(this, 0)
            // package="com.example.id2name"
            le32(this, -1); le32(this, 5); le32(this, 6); le32(this, (0x03 shl 24) or 8); le32(this, 6)
            // android:label="@0x7F020002" (unique -> @string/app_title)
            le32(this, 3); le32(this, 0); le32(this, -1); le32(this, (0x01 shl 24) or 8); le32(this, 0x7F020002)
            // android:theme="@0x7F020000" (collision -> stays @0x7F020000)
            le32(this, 3); le32(this, 1); le32(this, -1); le32(this, (0x01 shl 24) or 8); le32(this, 0x7F020000)
        }.toByteArray()
        val startElem = chunk(0x0102, 16, elemBody)

        val endBody = ByteArrayOutputStream().apply {
            le32(this, 3); le32(this, -1); le32(this, -1); le32(this, 4)
        }.toByteArray()
        val endElem = chunk(0x0103, 16, endBody)

        val bodyLen = sp.size + resMap.size + startNs.size + startElem.size + endElem.size + endNs.size
        val axml = ByteArrayOutputStream().apply {
            le16(this, 0x0003)
            le16(this, 8)
            le32(this, 8 + bodyLen)
            write(sp)
            write(resMap)
            write(startNs)
            write(startElem)
            write(endElem)
            write(endNs)
        }.toByteArray()

        assertTrue(AxmlDecoder.isAxml(axml))

        val id2NameOn = AxmlDecoder.decode(axml, arsc, id2Name = true, frameworkResolver = null)
        assertTrue(id2NameOn, id2NameOn.contains("android:label=\"@string/app_title\""))
        assertTrue(id2NameOn, id2NameOn.contains("android:theme=\"@0x7F020000\""))

        val id2NameOff = AxmlDecoder.decode(axml, arsc, id2Name = false, frameworkResolver = null)
        assertTrue(id2NameOff, id2NameOff.contains("android:label=\"@0x7F020002\""))
        assertTrue(id2NameOff, id2NameOff.contains("android:theme=\"@0x7F020000\""))
        assertFalse(id2NameOff, id2NameOff.contains("@string/app_title"))
    }

    @Test
    fun arscNameIndex_honorsTypeIdOffset() {
        val arsc = buildArsc(
            typeNames = listOf("xml"),
            keyNames = listOf("paths"),
            entries = listOf(0),
            typeId = 3,
            typeIdOffset = 2
        )
        val index = ArscNameIndex.parse(arsc)
        assertTrue(index?.resolve(0x7F030000) == "xml/paths")
    }
}
