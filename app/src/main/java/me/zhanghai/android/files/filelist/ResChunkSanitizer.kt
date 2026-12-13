/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import java.io.File

/**
 * Protected APKs (NP Manager's newer protection, a548) ship a binary AndroidManifest.xml or
 * resources.arsc whose string pool says it holds more strings than its offset table has room
 * for: the table then runs into the string data. Android reads only the offsets of the strings
 * the file uses, so it installs; ARSCLib and OM's own readers read them all and stop with
 * "Offset 7077893 is out of range 11556" (0x006C0005: the bytes of a UTF-16 string, read as an
 * offset). This trims each pool to the offsets that really fit and points any offset outside the
 * string data at the first string, so every reader gets the file Android sees.
 *
 * Obfuscated manifests also lay their start elements out in ways only Android's own reader
 * accepts: a node header longer than 16 bytes, junk between the element header and its
 * attributes (attributeStart > 20) or attributes wider than 20 bytes (attributeSize > 20).
 * ARSCLib keeps those numbers but writes 20-byte attributes for the ones it adds, so after a
 * quick edit the element says its attributes end past the chunk and apksig refuses to sign
 * ("Attributes end offset out of bounds: 66, max: 64"), as Android would refuse to install it.
 * [normalizeElements] rewrites each such element the way Android reads it: the first 20 bytes
 * of every attribute, packed after a standard header.
 */
object ResChunkSanitizer {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_TABLE_TYPE = 0x0002
    private const val RES_XML_TYPE = 0x0003
    private const val RES_TABLE_PACKAGE_TYPE = 0x0200
    private const val STRING_POOL_HEADER_SIZE = 28
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val NODE_HEADER_SIZE = 16
    private const val ATTR_EXT_SIZE = 20
    private const val ATTRIBUTE_SIZE = 20

    /** [bytes] with the string pools repaired, or [bytes] itself when nothing needed it. */
    fun sanitize(bytes: ByteArray): ByteArray {
        if (bytes.size < 8) return bytes
        val type = u16(bytes, 0)
        if (type != RES_XML_TYPE && type != RES_TABLE_TYPE) return bytes
        val headerSize = u16(bytes, 2)
        if (headerSize < 8 || headerSize > bytes.size) return bytes
        val out = bytes.copyOf()
        var changed = false
        // A total size past the end of the file: the real end is the file's.
        val declared = i32(out, 4)
        if (declared < 0 || declared > out.size) {
            putI32(out, 4, out.size)
            changed = true
        }
        if (walk(out, headerSize, minOf(i32(out, 4), out.size))) changed = true
        if (type == RES_XML_TYPE) {
            val normalized = normalizeElements(out, headerSize)
            if (normalized != null) return normalized
        }
        return if (changed) out else bytes
    }

    /**
     * [xml] with every start element in standard form (16-byte header, attributes from byte 20,
     * 20 bytes each), or null when all of them already are. An element whose attributes do not
     * fit in its chunk is left as it is: Android rejects it too, and guessing would lose data.
     */
    internal fun normalizeElements(xml: ByteArray, headerSize: Int): ByteArray? {
        val end = minOf(i32(xml, 4), xml.size)
        if (headerSize < 8 || headerSize > end) return null
        var p = headerSize
        var needed = false
        while (p + 8 <= end) {
            val size = i32(xml, p + 4)
            val chunkHeader = u16(xml, p + 2)
            if (size < 8 || chunkHeader < 8 || chunkHeader > size || p.toLong() + size > end) break
            if (u16(xml, p) == RES_XML_START_ELEMENT_TYPE && canonicalElement(xml, p, size) == null) {
                needed = true
            }
            p += size
        }
        if (!needed) return null
        val out = java.io.ByteArrayOutputStream(xml.size)
        out.write(xml, 0, headerSize)
        p = headerSize
        var changed = false
        while (p + 8 <= end) {
            val size = i32(xml, p + 4)
            val chunkHeader = u16(xml, p + 2)
            if (size < 8 || chunkHeader < 8 || chunkHeader > size || p.toLong() + size > end) break
            val rewritten = if (u16(xml, p) == RES_XML_START_ELEMENT_TYPE) {
                rewriteElement(xml, p, size)
            } else {
                null
            }
            if (rewritten != null) {
                out.write(rewritten)
                changed = true
            } else {
                out.write(xml, p, size)
            }
            p += size
        }
        // Whatever follows the last readable chunk stays where it was.
        out.write(xml, p, xml.size - p)
        if (!changed) return null
        val result = out.toByteArray()
        val declared = i32(xml, 4)
        putI32(result, 4, declared + (result.size - xml.size))
        return result
    }

    /** Null when the element at [p] is not standard; the element itself when it is. */
    private fun canonicalElement(b: ByteArray, p: Int, size: Int): ByteArray? {
        val headerSize = u16(b, p + 2)
        if (headerSize != NODE_HEADER_SIZE || size < NODE_HEADER_SIZE + ATTR_EXT_SIZE) return null
        val ext = p + headerSize
        val attrStart = u16(b, ext + 8)
        val attrSize = u16(b, ext + 10)
        val count = u16(b, ext + 12)
        if (attrStart != ATTR_EXT_SIZE) return null
        if (count != 0 && attrSize != ATTRIBUTE_SIZE) return null
        if (size != NODE_HEADER_SIZE + ATTR_EXT_SIZE + count * ATTRIBUTE_SIZE) return null
        return b
    }

    /** The element at [p] in standard form, or null if it is standard or cannot be read safely. */
    private fun rewriteElement(b: ByteArray, p: Int, size: Int): ByteArray? {
        if (canonicalElement(b, p, size) != null) return null
        val headerSize = u16(b, p + 2)
        if (headerSize < NODE_HEADER_SIZE) return null
        val ext = p + headerSize
        if (ext.toLong() + ATTR_EXT_SIZE > p.toLong() + size) return null
        val attrStart = u16(b, ext + 8)
        val attrSize = u16(b, ext + 10)
        val count = u16(b, ext + 12)
        if (count != 0) {
            if (attrSize < ATTRIBUTE_SIZE) return null
            val last = ext.toLong() + attrStart + (count - 1).toLong() * attrSize + ATTRIBUTE_SIZE
            if (last > p.toLong() + size) return null
        }
        val newSize = NODE_HEADER_SIZE + ATTR_EXT_SIZE + count * ATTRIBUTE_SIZE
        val out = ByteArray(newSize)
        // type, headerSize, size, lineNumber, comment
        System.arraycopy(b, p, out, 0, NODE_HEADER_SIZE)
        out[2] = NODE_HEADER_SIZE.toByte()
        out[3] = 0
        putI32(out, 4, newSize)
        // ns, name, attributeStart, attributeSize, attributeCount, id/class/style indexes
        System.arraycopy(b, ext, out, NODE_HEADER_SIZE, ATTR_EXT_SIZE)
        putU16(out, NODE_HEADER_SIZE + 8, ATTR_EXT_SIZE)
        putU16(out, NODE_HEADER_SIZE + 10, ATTRIBUTE_SIZE)
        for (i in 0 until count) {
            System.arraycopy(
                b, ext + attrStart + i * attrSize,
                out, NODE_HEADER_SIZE + ATTR_EXT_SIZE + i * ATTRIBUTE_SIZE, ATTRIBUTE_SIZE
            )
            // Res_value.size: always 8 bytes in a standard attribute.
            putU16(out, NODE_HEADER_SIZE + ATTR_EXT_SIZE + i * ATTRIBUTE_SIZE + 12, 8)
        }
        return out
    }

    /**
     * Loads [apkFile] like [ApkModule.loadApkFile], with its manifest and resource table
     * repaired by [sanitize] when they need it.
     */
    fun loadApkModule(apkFile: File): ApkModule {
        val module = ApkModule.loadApkFile(apkFile)
        try {
            sanitizeEntries(module)
        } catch (e: Exception) {
            module.close()
            throw e
        }
        return module
    }

    /** Swaps [module]'s AndroidManifest.xml and resources.arsc for repaired copies if needed. */
    fun sanitizeEntries(module: ApkModule) {
        val map = module.zipEntryMap
        for (name in arrayOf("AndroidManifest.xml", "resources.arsc")) {
            val source = map.getInputSource(name) ?: continue
            val original = source.openStream().use { it.readBytes() }
            val fixed = sanitize(original)
            if (fixed !== original) {
                map.add(ByteInputSource(fixed, name).apply { method = source.method })
            }
        }
    }

    /** Repairs the string pools among the chunks in [start, end); packages are walked into. */
    private fun walk(bytes: ByteArray, start: Int, end: Int): Boolean {
        var changed = false
        var p = start
        while (p + 8 <= end) {
            val type = u16(bytes, p)
            val headerSize = u16(bytes, p + 2)
            val size = i32(bytes, p + 4)
            if (size < 8 || headerSize < 8 || headerSize > size || p.toLong() + size > end) break
            when (type) {
                RES_STRING_POOL_TYPE -> if (fixPool(bytes, p, headerSize, size)) changed = true
                RES_TABLE_PACKAGE_TYPE -> if (walk(bytes, p + headerSize, p + size)) changed = true
            }
            p += size
        }
        return changed
    }

    private fun fixPool(bytes: ByteArray, p: Int, headerSize: Int, size: Int): Boolean {
        if (headerSize < STRING_POOL_HEADER_SIZE) return false
        var changed = false
        val count = i32(bytes, p + 8).toLong() and 0xFFFFFFFFL
        val styles = i32(bytes, p + 12).toLong() and 0xFFFFFFFFL
        val stringsStart = i32(bytes, p + 20)
        var stylesStart = i32(bytes, p + 24)
        // The offsets end where the strings begin (or with the chunk when there are none).
        val tableEnd = if (count > 0 && stringsStart in headerSize..size) stringsStart else size
        val slots = ((tableEnd - headerSize) / 4).toLong()
        var newCount = count
        var newStyles = styles
        if (count + styles > slots) {
            newCount = minOf(count, slots)
            newStyles = minOf(styles, slots - newCount)
            putI32(bytes, p + 8, newCount.toInt())
            putI32(bytes, p + 12, newStyles.toInt())
            changed = true
        }
        if (newStyles > 0 && stylesStart !in stringsStart until size) {
            newStyles = 0
            stylesStart = 0
            putI32(bytes, p + 12, 0)
            putI32(bytes, p + 24, 0)
            changed = true
        }
        if (newCount > 0) {
            val dataEnd = if (newStyles > 0) stylesStart else size
            val table = p + headerSize
            for (i in 0 until newCount.toInt()) {
                val off = i32(bytes, table + i * 4)
                if (off < 0 || stringsStart.toLong() + off >= dataEnd) {
                    putI32(bytes, table + i * 4, 0)
                    changed = true
                }
            }
        }
        if (newStyles > 0) {
            val table = p + headerSize + (newCount * 4).toInt()
            for (i in 0 until newStyles.toInt()) {
                val off = i32(bytes, table + i * 4)
                if (off < 0 || stylesStart.toLong() + off >= size) {
                    // A style is only formatting: without it the string still reads.
                    putI32(bytes, p + 12, 0)
                    putI32(bytes, p + 24, 0)
                    changed = true
                    break
                }
            }
        }
        return changed
    }

    private fun u16(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun i32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

    private fun putU16(b: ByteArray, at: Int, value: Int) {
        b[at] = value.toByte()
        b[at + 1] = (value shr 8).toByte()
    }

    private fun putI32(b: ByteArray, at: Int, value: Int) {
        b[at] = value.toByte()
        b[at + 1] = (value shr 8).toByte()
        b[at + 2] = (value shr 16).toByte()
        b[at + 3] = (value shr 24).toByte()
    }
}
