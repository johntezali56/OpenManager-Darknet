/*
 * OpenManager - Android Binary XML (AXML) Decoder
 * Decodes compiled binary Android XML (AndroidManifest.xml, layout, resources) into readable formatted XML text,
 * delegating to Rust (#![forbid(unsafe_code)]) in production with a pure-Kotlin fallback for JVM tests.
 */

package me.zhanghai.android.files.file

import me.zhanghai.android.files.filelist.ResChunkSanitizer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

object AxmlDecoder {

    private const val AXML_MAGIC = 0x00080003

    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_RESOURCE_MAP = 0x0180
    private const val CHUNK_START_NAMESPACE = 0x0100
    private const val CHUNK_END_NAMESPACE = 0x0101
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val CHUNK_END_ELEMENT = 0x0103
    private const val CHUNK_CDATA = 0x0104

    // TypedValue types
    private const val TYPE_NULL = 0x00
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_ATTRIBUTE = 0x02
    private const val TYPE_STRING = 0x03
    private const val TYPE_FLOAT = 0x04
    private const val TYPE_DIMENSION = 0x05
    private const val TYPE_FRACTION = 0x06
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12
    private const val TYPE_INT_COLOR_ARGB8 = 0x1c
    private const val TYPE_INT_COLOR_RGB8 = 0x1d
    private const val TYPE_INT_COLOR_ARGB4 = 0x1e
    private const val TYPE_INT_COLOR_RGB4 = 0x1f

    private val RADIX_MULTS = floatArrayOf(1f, 1f / 128f, 1f / 32768f, 1f / 8388608f)
    private val FRAMEWORK_REF_REGEX = Regex("""([@?])0x(01[0-9A-Fa-f]{6})""")
    private val frameworkCache = ConcurrentHashMap<Int, String>()

    fun androidFrameworkResolver(): (Int) -> String? = { resId ->
        if ((resId ushr 24) != 0x01) {
            null
        } else {
            val cached = frameworkCache[resId]
            if (cached != null) {
                cached.ifEmpty { null }
            } else {
                val resolved = try {
                    val res = android.content.res.Resources.getSystem()
                    val pkg = res.getResourcePackageName(resId)
                    val type = res.getResourceTypeName(resId)
                    val entry = res.getResourceEntryName(resId)
                    if (pkg.isNotEmpty() && type.isNotEmpty() && entry.isNotEmpty()) "$pkg:$type/$entry" else ""
                } catch (_: Throwable) {
                    ""
                }
                frameworkCache[resId] = resolved
                resolved.ifEmpty { null }
            }
        }
    }

    fun isAxml(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return buffer.int == AXML_MAGIC
    }

    fun decode(bytes: ByteArray): String =
        decode(bytes, arscBytes = null, id2Name = false, frameworkResolver = null)

    fun decode(
        bytes: ByteArray,
        arscBytes: ByteArray?,
        id2Name: Boolean,
        frameworkResolver: ((Int) -> String?)? = if (id2Name) androidFrameworkResolver() else null
    ): String {
        if (!isAxml(bytes)) {
            return String(bytes, StandardCharsets.UTF_8)
        }

        val nativeText = NativeAxml.decode(bytes, if (id2Name) arscBytes else null, id2Name)
        val xml = nativeText ?: try {
            val sanitized = ResChunkSanitizer.sanitize(bytes)
            val arscMap = if (id2Name && arscBytes != null) ArscNameIndex.parse(arscBytes) else null
            decodeInternal(sanitized, arscMap)
        } catch (_: Throwable) {
            return String(bytes, StandardCharsets.UTF_8)
        }

        if (!id2Name || frameworkResolver == null || !xml.contains("0x01")) {
            return xml
        }
        return resolveFrameworkRefs(xml, frameworkResolver)
    }

    internal fun resolveFrameworkRefs(xml: String, resolver: (Int) -> String?): String =
        FRAMEWORK_REF_REGEX.replace(xml) { match ->
            val prefix = match.groupValues[1]
            val id = match.groupValues[2].toLongOrNull(16)?.toInt() ?: return@replace match.value
            val name = resolver(id) ?: return@replace match.value
            "$prefix$name"
        }

    private fun decodeInternal(bytes: ByteArray, arsc: ArscNameIndex?): String {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.int
        val headerSizeRoot = (magic ushr 16) and 0xFFFF
        val fileSize = buffer.int
        val docEnd = if (fileSize in headerSizeRoot..bytes.size) fileSize else bytes.size
        buffer.position(headerSizeRoot.coerceIn(8, docEnd))

        var stringPool: List<String> = emptyList()
        var resourceIds = IntArray(0)
        val namespaces = LinkedHashMap<String, String>() // uri -> prefix
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        var indent = 0

        while (buffer.position() + 8 <= docEnd) {
            val chunkPos = buffer.position()
            val chunkType = buffer.short.toInt() and 0xFFFF
            val headerSize = buffer.short.toInt() and 0xFFFF
            val chunkSize = buffer.int

            if (chunkSize < 8 || headerSize < 8 || headerSize > chunkSize || chunkPos.toLong() + chunkSize > docEnd) {
                break
            }

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    stringPool = parseStringPool(bytes, chunkPos, headerSize, chunkSize)
                }
                CHUNK_RESOURCE_MAP -> {
                    val count = ((chunkSize - headerSize) / 4).coerceAtLeast(0)
                    resourceIds = IntArray(count) { buffer.getInt(chunkPos + headerSize + it * 4) }
                }
                CHUNK_START_NAMESPACE -> {
                    val ext = chunkPos + headerSize.coerceAtLeast(16)
                    if (ext + 8 <= chunkPos + chunkSize) {
                        val prefixIdx = buffer.getInt(ext)
                        val uriIdx = buffer.getInt(ext + 4)
                        val prefix = poolGet(stringPool, prefixIdx) ?: ""
                        val uri = poolGet(stringPool, uriIdx) ?: ""
                        if (uri.isNotEmpty()) {
                            namespaces[uri] = prefix
                        }
                    }
                }
                CHUNK_END_NAMESPACE -> {}
                CHUNK_START_ELEMENT -> {
                    val ext = chunkPos + headerSize.coerceAtLeast(16)
                    if (ext + 20 <= chunkPos + chunkSize && indent < 512) {
                        val nameIdx = buffer.getInt(ext + 4)
                        val attrStart = buffer.getShort(ext + 8).toInt() and 0xFFFF
                        val attrSize = buffer.getShort(ext + 10).toInt() and 0xFFFF
                        val attrCount = (buffer.getShort(ext + 12).toInt() and 0xFFFF).coerceAtMost(4096)

                        val tagName = xmlName(poolGet(stringPool, nameIdx)) ?: "unknown"

                        appendIndent(sb, indent)
                        sb.append("<").append(tagName)

                        if (indent == 0) {
                            for ((uri, prefix) in namespaces) {
                                if (prefix.isNotEmpty() && xmlName(prefix) == null) continue
                                sb.append("\n    xmlns")
                                if (prefix.isNotEmpty()) {
                                    sb.append(":").append(prefix)
                                }
                                sb.append("=\"").append(escapeXml(uri)).append("\"")
                            }
                            if (namespaces[ANDROID_NS] != "android") {
                                sb.append("\n    xmlns:android=\"").append(ANDROID_NS).append("\"")
                            }
                        }

                        val seen = HashSet<String>()
                        if (attrSize >= 20) {
                            for (i in 0 until attrCount) {
                                val attrOffset = ext + attrStart + i * attrSize
                                if (attrOffset + 20 > chunkPos + chunkSize) break
                                val aNsIdx = buffer.getInt(attrOffset)
                                val aNameIdx = buffer.getInt(attrOffset + 4)
                                val aValStringIdx = buffer.getInt(attrOffset + 8)
                                val aTypeAndFlags = buffer.getInt(attrOffset + 12)
                                val aData = buffer.getInt(attrOffset + 16)

                                val resId = if (aNameIdx in resourceIds.indices) resourceIds[aNameIdx] else 0
                                val frameworkName = if (resId ushr 24 == 0x01) FrameworkAttributes.name(resId) else null
                                val qualified = if (frameworkName != null) {
                                    "android:$frameworkName"
                                } else {
                                    val aNs = poolGet(stringPool, aNsIdx)
                                    val name = xmlName(poolGet(stringPool, aNameIdx))
                                        ?: if (resId != 0) "attr_0x%08x".format(resId) else "attr$i"
                                    val prefix = if (!aNs.isNullOrEmpty()) namespaces[aNs]?.let { "$it:" } ?: "" else ""
                                    prefix + name
                                }
                                if (!seen.add(qualified)) continue

                                val aVal = formatAttributeValue(
                                    aTypeAndFlags ushr 24,
                                    aData,
                                    poolGet(stringPool, aValStringIdx),
                                    stringPool,
                                    arsc
                                )

                                sb.append("\n")
                                appendIndent(sb, indent + 1)
                                sb.append(qualified).append("=\"").append(escapeXml(aVal)).append("\"")
                            }
                        }

                        sb.append(">\n")
                        indent++
                    }
                }
                CHUNK_END_ELEMENT -> {
                    indent = maxOf(0, indent - 1)
                    val ext = chunkPos + headerSize.coerceAtLeast(16)
                    val nameIdx = if (ext + 8 <= chunkPos + chunkSize) buffer.getInt(ext + 4) else -1
                    val tagName = xmlName(poolGet(stringPool, nameIdx)) ?: "unknown"
                    appendIndent(sb, indent)
                    sb.append("</").append(tagName).append(">\n")
                }
                CHUNK_CDATA -> {
                    val ext = chunkPos + headerSize.coerceAtLeast(16)
                    val dataIdx = if (ext + 4 <= chunkPos + chunkSize) buffer.getInt(ext) else -1
                    val cdata = poolGet(stringPool, dataIdx) ?: ""
                    appendIndent(sb, indent)
                    sb.append(escapeXml(cdata)).append("\n")
                }
            }
            buffer.position(chunkPos + chunkSize)
        }

        return sb.toString()
    }

    private fun poolGet(pool: List<String>, index: Int): String? =
        if (index in pool.indices) pool[index] else null

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    private val XML_NAME = Regex("[A-Za-z_][A-Za-z0-9._\\-]*(:[A-Za-z_][A-Za-z0-9._\\-]*)?")

    private fun xmlName(name: String?): String? = name?.takeIf { it.length <= 512 && XML_NAME.matches(it) }

    internal fun parseStringPool(bytes: ByteArray, chunkPos: Int, headerSize: Int, chunkSize: Int): List<String> {
        if (headerSize < 28 || chunkSize < 28 || chunkPos + chunkSize > bytes.size) return emptyList()

        val stringCountRaw = i32(bytes, chunkPos + 8).toLong() and 0xFFFFFFFFL
        val styleCountRaw = i32(bytes, chunkPos + 12).toLong() and 0xFFFFFFFFL
        val flags = i32(bytes, chunkPos + 16)
        val stringsStartRel = i32(bytes, chunkPos + 20)
        val stylesStartRel = i32(bytes, chunkPos + 24)
        val isUtf8 = (flags and (1 shl 8)) != 0
        if (stringCountRaw == 0L) return emptyList()

        val chunkEnd = chunkPos + chunkSize
        val tableEnd = chunkPos + if (stringsStartRel in headerSize..chunkSize) stringsStartRel else chunkSize
        val slots = ((tableEnd - (chunkPos + headerSize)) / 4).coerceAtLeast(0)
        val count = minOf(stringCountRaw, slots.toLong(), 500_000L).toInt()
        if (count == 0 || stringsStartRel < 0 || chunkPos + stringsStartRel >= chunkEnd) return emptyList()

        val stringsStart = chunkPos + stringsStartRel
        val dataEnd = if (styleCountRaw > 0 && stylesStartRel in (stringsStartRel + 1)..chunkSize) {
            chunkPos + stylesStartRel
        } else {
            chunkEnd
        }

        val result = ArrayList<String>(count)
        for (i in 0 until count) {
            val off = i32(bytes, chunkPos + headerSize + i * 4).toLong() and 0xFFFFFFFFL
            val posLong = stringsStart.toLong() + off
            if (posLong >= dataEnd) {
                result.add("")
                continue
            }
            var pos = posLong.toInt()
            if (isUtf8) {
                if (pos >= dataEnd) {
                    result.add("")
                    continue
                }
                pos += if ((bytes[pos].toInt() and 0x80) != 0) 2 else 1
                if (pos >= dataEnd) {
                    result.add("")
                    continue
                }
                val b0 = bytes[pos].toInt() and 0xFF
                val len: Int
                if ((b0 and 0x80) != 0) {
                    if (pos + 1 >= dataEnd) {
                        result.add("")
                        continue
                    }
                    val b1 = bytes[pos + 1].toInt() and 0xFF
                    len = ((b0 and 0x7F) shl 8) or b1
                    pos += 2
                } else {
                    len = b0
                    pos += 1
                }
                result.add(
                    if (len >= 0 && pos + len <= dataEnd) String(bytes, pos, len, StandardCharsets.UTF_8) else ""
                )
            } else {
                if (pos + 2 > dataEnd) {
                    result.add("")
                    continue
                }
                val w0 = u16(bytes, pos)
                val charLen: Int
                if ((w0 and 0x8000) != 0) {
                    if (pos + 4 > dataEnd) {
                        result.add("")
                        continue
                    }
                    val w1 = u16(bytes, pos + 2)
                    charLen = ((w0 and 0x7FFF) shl 16) or w1
                    pos += 4
                } else {
                    charLen = w0
                    pos += 2
                }
                val byteLenLong = charLen.toLong() * 2L
                result.add(
                    if (byteLenLong >= 0 && pos.toLong() + byteLenLong <= dataEnd) {
                        String(bytes, pos, byteLenLong.toInt(), StandardCharsets.UTF_16LE)
                    } else {
                        ""
                    }
                )
            }
        }
        return result
    }

    private fun complexToFloat(complex: Int): Float {
        val mantissa = (complex shr 8).toFloat()
        val radix = (complex shr 4) and 0x3
        return mantissa * RADIX_MULTS[radix]
    }

    private fun formatCleanFloat(v: Float): String {
        val s = v.toString()
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }

    private fun formatAttributeValue(
        type: Int,
        data: Int,
        rawString: String?,
        stringPool: List<String>,
        arsc: ArscNameIndex?
    ): String {
        if (!rawString.isNullOrEmpty()) {
            return rawString
        }
        return when (type) {
            TYPE_STRING -> poolGet(stringPool, data) ?: ""
            TYPE_ATTRIBUTE -> arsc?.resolve(data)?.let { "?$it" } ?: String.format("?0x%08X", data)
            TYPE_REFERENCE -> if (data == 0) {
                "@null"
            } else {
                arsc?.resolve(data)?.let { "@$it" } ?: String.format("@0x%08X", data)
            }
            TYPE_FLOAT -> formatCleanFloat(java.lang.Float.intBitsToFloat(data))
            TYPE_INT_HEX -> String.format("0x%08X", data)
            TYPE_INT_BOOLEAN -> if (data != 0) "true" else "false"
            TYPE_DIMENSION -> "${formatCleanFloat(complexToFloat(data))}${getDimensionUnit(data and 0x0F)}"
            TYPE_FRACTION -> "${formatCleanFloat(complexToFloat(data) * 100f)}${getFractionUnit(data and 0x0F)}"
            TYPE_INT_COLOR_ARGB8, TYPE_INT_COLOR_RGB8,
            TYPE_INT_COLOR_ARGB4, TYPE_INT_COLOR_RGB4 -> String.format("#%08X", data)
            TYPE_INT_DEC -> data.toString()
            else -> if (data != 0) data.toString() else ""
        }
    }

    private fun getDimensionUnit(unit: Int): String = when (unit) {
        0 -> "px"
        1 -> "dp"
        2 -> "sp"
        3 -> "pt"
        4 -> "in"
        5 -> "mm"
        else -> ""
    }

    private fun getFractionUnit(unit: Int): String = when (unit) {
        0 -> "%"
        1 -> "%p"
        else -> ""
    }

    private fun appendIndent(sb: StringBuilder, indent: Int) {
        for (i in 0 until indent) {
            sb.append("    ")
        }
    }

    private fun escapeXml(str: String): String =
        str.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun u16(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun i32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
}

/**
 * Pure-Kotlin `resources.arsc` resource-ID index mirroring Rust `arsc.rs` for JVM unit tests and
 * fallback decoding when native libs aren't loaded. Supports standard, sparse, offset16, and compact entries,
 * and omits colliding obfuscated duplicate names so rebuilt manifests stay safe.
 */
internal class ArscNameIndex private constructor(private val names: Map<Int, String>) {
    fun resolve(resId: Int): String? = names[resId]

    val size: Int get() = names.size

    companion object {
        private const val RES_STRING_POOL_TYPE = 0x0001
        private const val RES_TABLE_TYPE = 0x0002
        private const val RES_TABLE_PACKAGE_TYPE = 0x0200
        private const val RES_TABLE_TYPE_TYPE = 0x0201

        private const val FLAG_SPARSE = 0x01
        private const val FLAG_OFFSET16 = 0x02
        private const val ENTRY_FLAG_COMPACT = 0x0008

        private val RES_SEGMENT = Regex("[A-Za-z_][A-Za-z0-9_.\\-]{0,255}")

        fun parse(bytes: ByteArray): ArscNameIndex? {
            if (bytes.size < 12) return null
            if (u16(bytes, 0) != RES_TABLE_TYPE) return null
            val headerSize = u16(bytes, 2)
            if (headerSize < 12 || headerSize > bytes.size) return null
            val declared = i32(bytes, 4)
            val tableEnd = if (declared in headerSize..bytes.size) declared else bytes.size

            val byId = HashMap<Int, EntryRecord>()
            var firstAppPkg: Int? = null
            var pos = headerSize
            while (pos + 8 <= tableEnd) {
                val ctype = u16(bytes, pos)
                val chdr = u16(bytes, pos + 2)
                val csize = i32(bytes, pos + 4)
                if (csize < 8 || chdr < 8 || chdr > csize || pos.toLong() + csize > tableEnd) break
                if (ctype == RES_TABLE_PACKAGE_TYPE) {
                    val pkgByte = parsePackageChunk(bytes, pos, chdr, pos + csize, byId)
                    if (pkgByte != null && firstAppPkg == null && pkgByte != 0x01) {
                        firstAppPkg = pkgByte
                    }
                }
                pos += csize
            }

            if (byId.isEmpty()) return ArscNameIndex(emptyMap())

            val counts = HashMap<Triple<Int, String, String>, Int>(byId.size)
            for (rec in byId.values) {
                val key = Triple(rec.pkgByte, rec.typeName, rec.entryName)
                counts[key] = (counts[key] ?: 0) + 1
            }

            val primary = firstAppPkg ?: 0x7F
            val resolved = HashMap<Int, String>(byId.size)
            for ((resId, rec) in byId) {
                if (counts[Triple(rec.pkgByte, rec.typeName, rec.entryName)] != 1) continue
                resolved[resId] = when {
                    rec.pkgByte == 0x01 -> "android:${rec.typeName}/${rec.entryName}"
                    rec.pkgByte == primary || rec.pkgName.isEmpty() || !RES_SEGMENT.matches(rec.pkgName) ->
                        "${rec.typeName}/${rec.entryName}"
                    else -> "${rec.pkgName}:${rec.typeName}/${rec.entryName}"
                }
            }
            return ArscNameIndex(resolved)
        }

        private class EntryRecord(
            val pkgByte: Int,
            val pkgName: String,
            val typeName: String,
            val entryName: String
        )

        private fun parsePackageChunk(
            bytes: ByteArray,
            pkgStart: Int,
            headerSize: Int,
            pkgEnd: Int,
            byId: MutableMap<Int, EntryRecord>
        ): Int? {
            if (headerSize < 280 || pkgStart + headerSize > pkgEnd) return null
            val pkgByte = i32(bytes, pkgStart + 8) and 0xFF
            val pkgName = decodeFixedUtf16(bytes, pkgStart + 12, pkgStart + 268)
            val typeOff = i32(bytes, pkgStart + 268)
            val keyOff = i32(bytes, pkgStart + 276)
            val typeIdOffset = if (headerSize >= 288) {
                i32(bytes, pkgStart + 284).takeIf { it in 0..255 } ?: return null
            } else {
                0
            }

            var typePool = parsePoolAt(bytes, pkgStart, typeOff, headerSize, pkgEnd)
            var keyPool = parsePoolAt(bytes, pkgStart, keyOff, headerSize, pkgEnd)

            var childPools = 0
            var pos = pkgStart + headerSize
            while (pos + 8 <= pkgEnd) {
                val ctype = u16(bytes, pos)
                val chdr = u16(bytes, pos + 2)
                val csize = i32(bytes, pos + 4)
                if (csize < 8 || chdr < 8 || chdr > csize || pos.toLong() + csize > pkgEnd) break
                when (ctype) {
                    RES_STRING_POOL_TYPE -> {
                        if (childPools == 0 && typePool == null) {
                            typePool = AxmlDecoder.parseStringPool(bytes, pos, chdr, csize)
                        } else if (childPools == 1 && keyPool == null) {
                            keyPool = AxmlDecoder.parseStringPool(bytes, pos, chdr, csize)
                        }
                        childPools++
                    }
                    RES_TABLE_TYPE_TYPE -> {
                        val tp = typePool
                        val kp = keyPool
                        if (tp != null && kp != null) {
                            parseTypeChunk(bytes, pos, chdr, csize, pkgByte, pkgName, typeIdOffset, tp, kp, byId)
                        }
                    }
                }
                pos += csize
            }
            return pkgByte
        }

        private fun parsePoolAt(
            bytes: ByteArray,
            pkgStart: Int,
            relOff: Int,
            headerSize: Int,
            pkgEnd: Int
        ): List<String>? {
            if (relOff < headerSize) return null
            val pos = pkgStart + relOff
            if (pos + 28 > pkgEnd) return null
            if (u16(bytes, pos) != RES_STRING_POOL_TYPE) return null
            val chdr = u16(bytes, pos + 2)
            val csize = i32(bytes, pos + 4)
            if (csize < 28 || chdr < 28 || chdr > csize || pos.toLong() + csize > pkgEnd) return null
            return AxmlDecoder.parseStringPool(bytes, pos, chdr, csize)
        }

        private fun parseTypeChunk(
            bytes: ByteArray,
            pos: Int,
            headerSize: Int,
            chunkSize: Int,
            pkgByte: Int,
            pkgName: String,
            typeIdOffset: Int,
            typePool: List<String>,
            keyPool: List<String>,
            byId: MutableMap<Int, EntryRecord>
        ) {
            val chunkEnd = pos + chunkSize
            if (headerSize < 20 || pos + headerSize > chunkEnd || chunkSize < 20) return
            val typeId = bytes[pos + 8].toInt() and 0xFF
            if (typeId == 0) return
            val typeIdx = typeId - 1 - typeIdOffset
            val typeName = typePool.getOrNull(typeIdx) ?: return
            if (!RES_SEGMENT.matches(typeName)) return

            val flags = bytes[pos + 9].toInt() and 0xFF
            val entryCount = i32(bytes, pos + 12).toLong() and 0xFFFFFFFFL
            val entriesStartRel = i32(bytes, pos + 16)
            if (entriesStartRel < 0 || entriesStartRel > chunkSize) return

            val offsetsStart = pos + headerSize
            val entriesStart = pos + entriesStartRel
            if (offsetsStart > entriesStart) return
            val avail = entriesStart - offsetsStart

            if ((flags and FLAG_SPARSE) != 0) {
                val count = minOf(entryCount, (avail / 4).toLong()).toInt()
                for (i in 0 until count) {
                    val p = offsetsStart + i * 4
                    val eid = u16(bytes, p)
                    val off16 = u16(bytes, p + 2)
                    if (off16 == 0xFFFF) continue
                    extractEntry(bytes, entriesStart, off16 * 4, chunkEnd, pkgByte, pkgName, typeId, typeName, eid, keyPool, byId)
                }
            } else if ((flags and FLAG_OFFSET16) != 0) {
                val count = minOf(entryCount, (avail / 2).toLong()).toInt()
                for (i in 0 until count) {
                    val off16 = u16(bytes, offsetsStart + i * 2)
                    if (off16 == 0xFFFF) continue
                    extractEntry(bytes, entriesStart, off16 * 4, chunkEnd, pkgByte, pkgName, typeId, typeName, i, keyPool, byId)
                }
            } else {
                val count = minOf(entryCount, (avail / 4).toLong()).toInt()
                for (i in 0 until count) {
                    val off32 = i32(bytes, offsetsStart + i * 4).toLong() and 0xFFFFFFFFL
                    if (off32 == 0xFFFFFFFFL || off32 > chunkSize) continue
                    extractEntry(bytes, entriesStart, off32.toInt(), chunkEnd, pkgByte, pkgName, typeId, typeName, i, keyPool, byId)
                }
            }
        }

        private fun extractEntry(
            bytes: ByteArray,
            entriesStart: Int,
            entryOff: Int,
            chunkEnd: Int,
            pkgByte: Int,
            pkgName: String,
            typeId: Int,
            typeName: String,
            entryId: Int,
            keyPool: List<String>,
            byId: MutableMap<Int, EntryRecord>
        ) {
            val entryPos = entriesStart.toLong() + entryOff
            if (entryPos + 8 > chunkEnd) return
            val p = entryPos.toInt()
            val entryFlags = u16(bytes, p + 2)
            val keyIdx = if ((entryFlags and ENTRY_FLAG_COMPACT) != 0) {
                u16(bytes, p)
            } else {
                i32(bytes, p + 4)
            }
            val entryName = keyPool.getOrNull(keyIdx) ?: return
            if (!RES_SEGMENT.matches(entryName)) return
            val resId = (pkgByte shl 24) or (typeId shl 16) or (entryId and 0xFFFF)
            byId.putIfAbsent(resId, EntryRecord(pkgByte, pkgName, typeName, entryName))
        }

        private fun decodeFixedUtf16(bytes: ByteArray, from: Int, to: Int): String {
            val sb = StringBuilder()
            var p = from
            while (p + 2 <= to) {
                val ch = u16(bytes, p)
                if (ch == 0) break
                sb.append(ch.toChar())
                p += 2
            }
            return sb.toString()
        }

        private fun u16(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        private fun i32(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
                ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
    }
}
