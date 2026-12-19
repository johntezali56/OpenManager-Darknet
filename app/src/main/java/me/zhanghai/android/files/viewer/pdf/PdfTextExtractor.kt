/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.pdf

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater

/**
 * Lightweight pure-Kotlin PDF page text extractor for API levels below 35 (where
 * `PdfRenderer.Page.getTextContents()` is unavailable) and as a fallback.
 *
 * Supports uncompressed and FlateDecode content streams, nested `/Pages` trees,
 * `/ObjStm` object streams (PDF 1.5+), inherited `/Resources`, and `/ToUnicode` CMaps.
 */
object PdfTextExtractor {

    private const val MAX_PDF_BYTES = 64L * 1024 * 1024
    private const val MAX_STREAM_DECOMPRESSED_BYTES = 4 * 1024 * 1024
    private const val MAX_RANGE_ENTRIES = 4096

    internal data class RawPdfObject(
        val id: Int,
        val header: String,
        val streamStart: Int,
        val streamEnd: Int,
        val virtualText: String? = null
    )

    internal data class PageEntry(
        val id: Int,
        val dict: String,
        val resources: String
    )

    internal class CMap(
        val oneByte: Map<Int, String>,
        val twoByte: Map<Int, String>
    ) {
        fun decodeHex(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            val sb = StringBuilder(bytes.size)
            var i = 0
            val preferTwo = twoByte.isNotEmpty()
            while (i < bytes.size) {
                if (preferTwo && i + 1 < bytes.size) {
                    val code2 = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                    val mapped2 = twoByte[code2]
                    if (mapped2 != null) {
                        sb.append(mapped2)
                        i += 2
                        continue
                    }
                }
                val code1 = bytes[i].toInt() and 0xFF
                val mapped1 = oneByte[code1]
                if (mapped1 != null) {
                    sb.append(mapped1)
                } else if (!preferTwo && code1 in 0x20..0xFF) {
                    sb.append(winAnsiChar(code1))
                } else if (preferTwo && i + 1 < bytes.size) {
                    val code2 = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                    if (code2 in 0x20..0xFFFF && code2 !in 0xD800..0xDFFF) {
                        sb.append(code2.toChar())
                    }
                    i += 2
                    continue
                }
                i++
            }
            return sb.toString()
        }
    }

    /**
     * A document parsed once, so that the text of every page (search, copy all pages) does not
     * read and parse the whole file again. Use it from one thread at a time: its font maps are
     * filled in as pages ask for them.
     */
    class ParsedPdf internal constructor(
        internal val bytes: ByteArray,
        internal val objects: Map<Int, RawPdfObject>,
        internal val pages: List<PageEntry>
    ) {
        internal val cmaps = HashMap<Int, CMap?>()
        /** Each page's text once read: searching again does not inflate its streams again. */
        internal val texts = arrayOfNulls<String>(pages.size)
        val pageCount: Int
            get() = pages.size
    }

    fun extractPageText(file: File, pageIndex: Int): String {
        if (pageIndex < 0) return ""
        val parsed = parse(file) ?: return ""
        return extractPageText(parsed, pageIndex)
    }

    fun extractPageText(bytes: ByteArray, pageIndex: Int): String {
        if (pageIndex < 0) return ""
        val parsed = parse(bytes) ?: return ""
        return extractPageText(parsed, pageIndex)
    }

    fun parse(file: File): ParsedPdf? {
        if (!file.canRead()) return null
        val len = file.length()
        if (len <= 0L || len > MAX_PDF_BYTES) return null
        return try {
            parse(file.readBytes())
        } catch (_: Throwable) {
            null
        }
    }

    /** Null when there is nothing to read in it, or it does not fit in memory. */
    fun parse(bytes: ByteArray): ParsedPdf? {
        if (bytes.size < 8) return null
        return try {
            val raw = Latin1Text(bytes)
            val objects = parseIndirectObjects(raw, bytes)
            if (objects.isEmpty()) return null
            expandObjectStreams(objects, bytes)
            val pages = collectPages(raw, objects)
            if (pages.isEmpty()) return null
            ParsedPdf(bytes, objects, pages)
        } catch (_: Throwable) {
            // OutOfMemoryError or a stack overflow on a broken file: no text rather than a crash.
            null
        }
    }

    fun extractPageText(parsed: ParsedPdf, pageIndex: Int): String {
        if (pageIndex !in parsed.pages.indices) return ""
        parsed.texts[pageIndex]?.let { return it }
        return try {
            extractParsedPageText(parsed, parsed.pages[pageIndex]).also { parsed.texts[pageIndex] = it }
        } catch (_: Throwable) {
            // Not kept: with more memory free, the next try may read it.
            ""
        }
    }

    private fun extractParsedPageText(parsed: ParsedPdf, page: PageEntry): String {
        val objects = parsed.objects
        val bytes = parsed.bytes
        val contentIds = extractContentObjectIds(page.dict)
        if (contentIds.isEmpty()) return ""

        val fontCmaps = extractFontCmaps(page.resources, parsed)
        val combined = StringBuilder()
        for (cid in contentIds) {
            val obj = objects[cid] ?: continue
            val streamBytes = readStreamBytes(obj, objects, bytes) ?: continue
            val streamText = String(streamBytes, Charsets.ISO_8859_1)
            val extracted = parseContentStream(streamText, fontCmaps)
            if (extracted.isNotEmpty()) {
                if (combined.isNotEmpty() && !combined.endsWith('\n')) {
                    combined.append('\n')
                }
                combined.append(extracted)
            }
        }
        return normalizeWhitespace(combined.toString())
    }

    private fun parseIndirectObjects(raw: Latin1Text, bytes: ByteArray): MutableMap<Int, RawPdfObject> {
        val map = LinkedHashMap<Int, RawPdfObject>()
        var m = findObjHeader(raw, 0)
        while (m != null) {
            var next = findObjHeader(raw, m.end)
            val id = m.id
            if (id == null) {
                m = next
                continue
            }
            val bodyStart = m.end
            val nextLimit = next?.start ?: raw.length
            val dictEnd = findDictionaryEnd(raw, bodyStart, nextLimit)
            val searchFrom = if (dictEnd > 0) dictEnd else bodyStart
            val endObjBeforeStream = raw.indexOf("endobj", bodyStart, nextLimit).takeIf { it >= 0 }
            val streamTokenIdx = findStreamKeyword(raw, searchFrom, endObjBeforeStream ?: nextLimit)

            if (streamTokenIdx >= 0) {
                var dataStart = streamTokenIdx + "stream".length
                if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
                if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
                val header = raw.substring(bodyStart, streamTokenIdx)
                val declaredLen = Regex("""/Length\s+(\d+)\b(?!\s+\d+\s+R)""")
                    .find(header)?.groupValues?.get(1)?.toIntOrNull()
                val streamEnd = findStreamEnd(raw, bytes.size, dataStart, declaredLen, nextLimit)
                map[id] = RawPdfObject(id, header, dataStart, streamEnd)
                // Picture data can hold "1 0 obj" by chance: what its length covers is not a header.
                if (next != null && next.start < streamEnd) next = findObjHeader(raw, streamEnd)
            } else {
                val endObj = endObjBeforeStream ?: nextLimit
                map[id] = RawPdfObject(id, raw.substring(bodyStart, endObj), -1, -1)
            }
            m = next
        }
        return map
    }

    /**
     * The file's bytes read as ISO-8859-1 characters without a copy: as a String, a scanned
     * PDF's picture data takes two bytes a character, three times the file in memory at once.
     * Only plain loops read it, as Android's regex turns any other CharSequence into a String.
     */
    internal class Latin1Text(private val bytes: ByteArray) : CharSequence {
        override val length: Int
            get() = bytes.size

        override fun get(index: Int): Char = (bytes[index].toInt() and 0xFF).toChar()

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = substring(startIndex, endIndex)

        fun substring(startIndex: Int, endIndex: Int): String =
            String(bytes, startIndex, endIndex - startIndex, Charsets.ISO_8859_1)

        override fun toString(): String = substring(0, bytes.size)

        fun startsWithAt(index: Int, token: String): Boolean {
            if (index < 0 || index + token.length > bytes.size) return false
            for (k in token.indices) {
                if ((bytes[index + k].toInt() and 0xFF) != token[k].code) return false
            }
            return true
        }

        /** Where [token] starts at [from] or later and before [limit], or -1. */
        fun indexOf(token: String, from: Int, limit: Int = bytes.size): Int {
            var i = maxOf(from, 0)
            val last = minOf(bytes.size - token.length, limit - 1)
            while (i <= last) {
                if (startsWithAt(i, token)) return i
                i++
            }
            return -1
        }

        fun lastIndexOf(token: String, from: Int): Int {
            var i = minOf(from, bytes.size - token.length)
            while (i >= 0) {
                if (startsWithAt(i, token)) return i
                i--
            }
            return -1
        }
    }

    /** An `N G obj` header, where the regex `(?:^|\s)(\d+)\s+(\d+)\s+obj\b` would match it. */
    internal class ObjHeader(val id: Int?, val start: Int, val end: Int)

    private fun isPdfSpace(c: Char): Boolean =
        c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\u000C' || c == '\u000B'

    private fun isWordChar(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    internal fun findObjHeader(raw: Latin1Text, from: Int): ObjHeader? {
        var at = raw.indexOf("obj", from)
        while (at >= 0) {
            val header = objHeaderEndingAt(raw, at)
            if (header != null && header.start >= from) return header
            at = raw.indexOf("obj", at + 3)
        }
        return null
    }

    private fun objHeaderEndingAt(raw: Latin1Text, objAt: Int): ObjHeader? {
        val end = objAt + 3
        if (end < raw.length && isWordChar(raw[end])) return null
        var i = objAt - 1
        if (i < 0 || !isPdfSpace(raw[i])) return null
        while (i >= 0 && isPdfSpace(raw[i])) i--
        val genEnd = i + 1
        while (i >= 0 && raw[i] in '0'..'9') i--
        if (i + 1 == genEnd || i < 0 || !isPdfSpace(raw[i])) return null
        while (i >= 0 && isPdfSpace(raw[i])) i--
        val idEnd = i + 1
        while (i >= 0 && raw[i] in '0'..'9') i--
        val idStart = i + 1
        if (idStart == idEnd || (i >= 0 && !isPdfSpace(raw[i]))) return null
        return ObjHeader(raw.substring(idStart, idEnd).toIntOrNull(), maxOf(i, 0), end)
    }

    /** The object number of the last `/Root N G R` in the file, as the regex's last match. */
    internal fun findLastRootId(raw: Latin1Text): Int? {
        var at = raw.lastIndexOf("/Root", raw.length)
        while (at >= 0) {
            val digits = rootReferenceAt(raw, at + 5)
            if (digits != null) return digits.toIntOrNull()
            at = raw.lastIndexOf("/Root", at - 1)
        }
        return null
    }

    private fun rootReferenceAt(raw: Latin1Text, start: Int): String? {
        var i = start
        fun skipSpaces(): Boolean {
            val from = i
            while (i < raw.length && isPdfSpace(raw[i])) i++
            return i > from
        }
        fun skipDigits(): Boolean {
            val from = i
            while (i < raw.length && raw[i] in '0'..'9') i++
            return i > from
        }
        if (!skipSpaces()) return null
        val idStart = i
        if (!skipDigits()) return null
        val idEnd = i
        if (!skipSpaces() || !skipDigits() || !skipSpaces()) return null
        return if (i < raw.length && raw[i] == 'R') raw.substring(idStart, idEnd) else null
    }

    private fun findDictionaryEnd(raw: CharSequence, start: Int, limit: Int): Int {
        var i = start
        while (i < limit && raw[i].isWhitespace()) i++
        if (i + 1 >= limit || raw[i] != '<' || raw[i + 1] != '<') return -1
        var depth = 0
        while (i + 1 < limit) {
            val c = raw[i]
            if (c == '(') {
                i = skipLiteralString(raw, i, limit)
                continue
            }
            if (c == '<' && raw[i + 1] == '<') {
                depth++
                i += 2
                continue
            }
            if (c == '>' && raw[i + 1] == '>') {
                depth--
                i += 2
                if (depth <= 0) return i
                continue
            }
            i++
        }
        return -1
    }

    private fun skipLiteralString(raw: CharSequence, start: Int, limit: Int): Int {
        var i = start + 1
        var parens = 1
        while (i < limit && parens > 0) {
            val c = raw[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '(') parens++ else if (c == ')') parens--
            i++
        }
        return i
    }

    private fun findStreamKeyword(raw: Latin1Text, from: Int, limit: Int): Int {
        var i = from
        while (i < limit && raw[i].isWhitespace()) i++
        if (i + 6 < limit && raw.startsWithAt(i, "stream")) {
            val after = raw[i + 6]
            if (after == '\r' || after == '\n') return i
        }
        return -1
    }

    private fun findStreamEnd(
        raw: Latin1Text,
        totalBytes: Int,
        dataStart: Int,
        declaredLen: Int?,
        nextLimit: Int
    ): Int {
        if (declaredLen != null && declaredLen >= 0 && dataStart + declaredLen <= totalBytes) {
            val candidate = dataStart + declaredLen
            val probeEnd = minOf(totalBytes, candidate + 32)
            val tail = raw.substring(candidate, probeEnd)
            if (tail.trimStart().startsWith("endstream")) {
                return candidate
            }
        }
        val endStreamIdx = raw.indexOf("endstream", dataStart, nextLimit)
        if (endStreamIdx in dataStart until nextLimit) {
            var end = endStreamIdx
            if (end > dataStart && raw[end - 1] == '\n') end--
            if (end > dataStart && raw[end - 1] == '\r') end--
            return end
        }
        return dataStart
    }

    private fun expandObjectStreams(objects: MutableMap<Int, RawPdfObject>, bytes: ByteArray) {
        val snapshot = objects.values.toList()
        for (obj in snapshot) {
            if (obj.streamStart < 0 || !Regex("""/Type\s*/ObjStm\b""").containsMatchIn(obj.header)) {
                continue
            }
            val first = Regex("""/First\s+(\d+)""").find(obj.header)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val count = Regex("""/N\s+(\d+)""").find(obj.header)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val data = readStreamBytes(obj, objects, bytes) ?: continue
            if (first <= 0 || first > data.size) continue
            val decoded = String(data, Charsets.ISO_8859_1)
            val headerTokens = decoded.substring(0, first).trim().split(Regex("""\s+"""))
            if (headerTokens.size < count * 2) continue
            val entries = ArrayList<Pair<Int, Int>>(count)
            for (i in 0 until count) {
                val oid = headerTokens[i * 2].toIntOrNull() ?: continue
                val offset = headerTokens[i * 2 + 1].toIntOrNull() ?: continue
                entries.add(oid to (first + offset))
            }
            for (i in entries.indices) {
                val (oid, start) = entries[i]
                val end = if (i + 1 < entries.size) entries[i + 1].second else decoded.length
                if (start in 0..end && end <= decoded.length && oid !in objects) {
                    objects[oid] = RawPdfObject(oid, decoded.substring(start, end), -1, -1, decoded.substring(start, end))
                }
            }
        }
    }

    private fun collectPages(raw: Latin1Text, objects: Map<Int, RawPdfObject>): List<PageEntry> {
        val result = ArrayList<PageEntry>()
        val rootId = findLastRootId(raw)
            ?: objects.values.firstOrNull { Regex("""/Type\s*/Catalog\b""").containsMatchIn(it.header) }?.id

        if (rootId != null) {
            val rootObj = objects[rootId]
            val pagesId = rootObj?.header?.let { Regex("""/Pages\s+(\d+)\s+\d+\s+R""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
            if (pagesId != null) {
                walkPageTree(pagesId, "", objects, HashSet(), result)
            }
        }

        if (result.isEmpty()) {
            for (obj in objects.values) {
                if (Regex("""/Type\s*/Page(?![a-zA-Z])""").containsMatchIn(obj.header)) {
                    val res = resolveResourcesDict(obj.header, "", objects)
                    result.add(PageEntry(obj.id, obj.header, res))
                }
            }
        }
        return result
    }

    private fun walkPageTree(
        nodeId: Int,
        inheritedResources: String,
        objects: Map<Int, RawPdfObject>,
        visited: MutableSet<Int>,
        out: MutableList<PageEntry>
    ) {
        if (!visited.add(nodeId)) return
        val obj = objects[nodeId] ?: return
        val dict = obj.header
        val resources = resolveResourcesDict(dict, inheritedResources, objects)
        val kidsMatch = Regex("""/Kids\s*\[([^\]]*)\]""", RegexOption.DOT_MATCHES_ALL).find(dict)
        if (kidsMatch != null || Regex("""/Type\s*/Pages\b""").containsMatchIn(dict)) {
            val kidsStr = kidsMatch?.groupValues?.get(1) ?: return
            for (m in Regex("""(\d+)\s+\d+\s+R""").findAll(kidsStr)) {
                val kidId = m.groupValues[1].toIntOrNull() ?: continue
                walkPageTree(kidId, resources, objects, visited, out)
            }
        } else if (dict.contains("/Contents") || Regex("""/Type\s*/Page(?![a-zA-Z])""").containsMatchIn(dict)) {
            out.add(PageEntry(nodeId, dict, resources))
        }
    }

    private fun resolveResourcesDict(
        dict: String,
        fallback: String,
        objects: Map<Int, RawPdfObject>
    ): String {
        val refMatch = Regex("""/Resources\s+(\d+)\s+\d+\s+R""").find(dict)
        if (refMatch != null) {
            val refId = refMatch.groupValues[1].toIntOrNull()
            val resolved = refId?.let { objects[it]?.header }
            if (!resolved.isNullOrBlank()) return resolved
        }
        val inlineIdx = dict.indexOf("/Resources")
        if (inlineIdx >= 0) {
            val sub = extractInlineDict(dict, inlineIdx + "/Resources".length)
            if (!sub.isNullOrBlank()) return sub
        }
        return fallback
    }

    private fun extractInlineDict(text: String, from: Int): String? {
        var i = from
        while (i < text.length && text[i].isWhitespace()) i++
        if (i + 1 >= text.length || text[i] != '<' || text[i + 1] != '<') return null
        val start = i
        var depth = 0
        while (i + 1 < text.length) {
            val c = text[i]
            if (c == '(') {
                i = skipLiteralString(text, i, text.length)
                continue
            }
            if (c == '<' && text[i + 1] == '<') {
                depth++
                i += 2
                continue
            }
            if (c == '>' && text[i + 1] == '>') {
                depth--
                i += 2
                if (depth <= 0) return text.substring(start, i)
                continue
            }
            i++
        }
        return null
    }

    private fun extractContentObjectIds(pageDict: String): List<Int> {
        val arrayMatch = Regex("""/Contents\s*\[([^\]]*)\]""", RegexOption.DOT_MATCHES_ALL).find(pageDict)
        if (arrayMatch != null) {
            return Regex("""(\d+)\s+\d+\s+R""").findAll(arrayMatch.groupValues[1])
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
        }
        val singleMatch = Regex("""/Contents\s+(\d+)\s+\d+\s+R""").find(pageDict)
        if (singleMatch != null) {
            val id = singleMatch.groupValues[1].toIntOrNull()
            if (id != null) return listOf(id)
        }
        return emptyList()
    }

    private fun extractFontCmaps(resources: String, parsed: ParsedPdf): Map<String, CMap> {
        val objects = parsed.objects
        val bytes = parsed.bytes
        if (resources.isBlank()) return emptyMap()
        val fontSection = run {
            val refMatch = Regex("""/Font\s+(\d+)\s+\d+\s+R""").find(resources)
            if (refMatch != null) {
                val fid = refMatch.groupValues[1].toIntOrNull()
                fid?.let { objects[it]?.header } ?: ""
            } else {
                val idx = resources.indexOf("/Font")
                if (idx >= 0) extractInlineDict(resources, idx + "/Font".length) ?: "" else ""
            }
        }
        if (fontSection.isBlank()) return emptyMap()

        val result = HashMap<String, CMap>()
        for (m in Regex("""/([A-Za-z0-9_+.\-]+)\s+(\d+)\s+\d+\s+R""").findAll(fontSection)) {
            val fontName = m.groupValues[1]
            val fontObjId = m.groupValues[2].toIntOrNull() ?: continue
            // Pages share their fonts: each map is read once per document.
            val cmap = (if (parsed.cmaps.containsKey(fontObjId)) parsed.cmaps[fontObjId] else run {
                val fontDict = objects[fontObjId]?.header
                val toUnicodeId = fontDict?.let {
                    Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""").find(it)?.groupValues?.get(1)?.toIntOrNull()
                }
                val cmapBytes = toUnicodeId?.let { id -> objects[id]?.let { readStreamBytes(it, objects, bytes) } }
                cmapBytes?.let { parseToUnicodeCMap(String(it, Charsets.ISO_8859_1)) }
                    .also { parsed.cmaps[fontObjId] = it }
            }) ?: continue
            result[fontName] = cmap
        }
        return result
    }

    private fun parseToUnicodeCMap(cmapText: String): CMap {
        val oneByte = HashMap<Int, String>()
        val twoByte = HashMap<Int, String>()

        val bfCharBlock = Regex("""beginbfchar\b(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfCharBlock.findAll(cmapText)) {
            val pairs = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""").findAll(block.groupValues[1])
            for (p in pairs) {
                val srcHex = p.groupValues[1]
                val dstHex = p.groupValues[2]
                val code = srcHex.toIntOrNull(16) ?: continue
                val unicode = decodeUtf16BeHex(dstHex)
                if (srcHex.length <= 2) oneByte[code] = unicode else twoByte[code] = unicode
            }
        }

        val bfRangeBlock = Regex("""beginbfrange\b(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfRangeBlock.findAll(cmapText)) {
            val body = block.groupValues[1]
            val rangeArrayPattern = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[([^\]]*)\]""", RegexOption.DOT_MATCHES_ALL)
            for (m in rangeArrayPattern.findAll(body)) {
                val startHex = m.groupValues[1]
                val endHex = m.groupValues[2]
                val start = startHex.toIntOrNull(16) ?: continue
                val end = endHex.toIntOrNull(16) ?: continue
                val targetMap = if (startHex.length <= 2) oneByte else twoByte
                val dsts = Regex("""<([0-9A-Fa-f]+)>""").findAll(m.groupValues[3]).toList()
                val count = minOf(end - start + 1, dsts.size, MAX_RANGE_ENTRIES)
                for (i in 0 until count) {
                    targetMap[start + i] = decodeUtf16BeHex(dsts[i].groupValues[1])
                }
            }
            val rangeLinearPattern = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
            for (m in rangeLinearPattern.findAll(body)) {
                val startHex = m.groupValues[1]
                val endHex = m.groupValues[2]
                val dstStartHex = m.groupValues[3]
                val start = startHex.toIntOrNull(16) ?: continue
                val end = endHex.toIntOrNull(16) ?: continue
                val dstStart = decodeUtf16BeHex(dstStartHex)
                if (dstStart.isEmpty()) continue
                val targetMap = if (startHex.length <= 2) oneByte else twoByte
                val baseCodePoint = dstStart.codePointAt(0)
                val count = minOf(end - start + 1, MAX_RANGE_ENTRIES)
                for (i in 0 until count) {
                    targetMap[start + i] = String(Character.toChars(baseCodePoint + i))
                }
            }
        }
        return CMap(oneByte, twoByte)
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = if (hex.length % 2 == 1) hex + "0" else hex
        val bytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        return if (bytes.size == 1) {
            (bytes[0].toInt() and 0xFF).toChar().toString()
        } else {
            String(bytes, Charsets.UTF_16BE)
        }
    }

    private fun readStreamBytes(
        obj: RawPdfObject,
        objects: Map<Int, RawPdfObject>,
        bytes: ByteArray
    ): ByteArray? {
        if (obj.streamStart < 0 || obj.streamEnd < obj.streamStart || obj.streamEnd > bytes.size) {
            return null
        }
        val slice = bytes.copyOfRange(obj.streamStart, obj.streamEnd)
        val isFlate = Regex("""/Filter\b[^>\]]*/FlateDecode\b""").containsMatchIn(obj.header)
        if (!isFlate) {
            // Skip unknown binary filters such as DCTDecode / JBIG2Decode.
            if (Regex("""/Filter\s*/(?!FlateDecode\b)[A-Za-z0-9]+""").containsMatchIn(obj.header)) {
                return null
            }
            return slice
        }
        return inflateFlate(slice)
    }

    private fun inflateFlate(compressed: ByteArray): ByteArray? {
        return inflateWith(compressed, nowrap = false) ?: inflateWith(compressed, nowrap = true)
    }

    private fun inflateWith(compressed: ByteArray, nowrap: Boolean): ByteArray? {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inflater.finished() && out.size() < MAX_STREAM_DECOMPRESSED_BYTES) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
            if (out.size() > 0) out.toByteArray() else null
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private sealed interface Token {
        data class Str(val bytes: ByteArray, val isHex: Boolean) : Token
        data class Num(val value: Float) : Token
        data class Name(val value: String) : Token
        data class Arr(val items: List<Token>) : Token
        data class Op(val value: String) : Token
    }

    private fun parseContentStream(stream: String, fontCmaps: Map<String, CMap>): String {
        val out = StringBuilder()
        val stack = ArrayList<Token>(16)
        var currentFont = ""
        var inText = false
        var blockHasText = false
        var hasTm = false
        var lastTmX = 0f
        var lastTmY = 0f

        fun ensureSpace() {
            if (out.isNotEmpty() && !out.last().isWhitespace()) {
                out.append(' ')
            }
        }

        fun ensureNewline() {
            if (out.isNotEmpty() && out.last() != '\n') {
                while (out.isNotEmpty() && out.last() == ' ') {
                    out.setLength(out.length - 1)
                }
                out.append('\n')
            }
        }

        fun decodeTokenStr(tok: Token.Str): String {
            val b = tok.bytes
            if (b.isEmpty()) return ""
            if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) {
                return String(b, 2, b.size - 2, Charsets.UTF_16BE)
            }
            val cmap = fontCmaps[currentFont]
            if (cmap != null) {
                return cmap.decodeHex(b)
            }
            val sb = StringBuilder(b.size)
            for (byte in b) {
                val code = byte.toInt() and 0xFF
                if (code == 0) continue
                if (code >= 0x20 || code == 0x09) {
                    sb.append(winAnsiChar(code))
                }
            }
            return sb.toString()
        }

        var i = 0
        val n = stream.length

        fun skipWsAndComments() {
            while (i < n) {
                val c = stream[i]
                if (c.isWhitespace()) {
                    i++
                } else if (c == '%') {
                    while (i < n && stream[i] != '\n' && stream[i] != '\r') i++
                } else {
                    break
                }
            }
        }

        fun readLiteralStr(): Token.Str {
            i++ // skip '('
            val bos = ByteArrayOutputStream()
            var depth = 1
            while (i < n && depth > 0) {
                val c = stream[i++]
                when (c) {
                    '\\' -> {
                        if (i >= n) break
                        val esc = stream[i++]
                        when (esc) {
                            'n' -> bos.write('\n'.code)
                            'r' -> bos.write('\r'.code)
                            't' -> bos.write('\t'.code)
                            'b' -> bos.write('\b'.code)
                            'f' -> bos.write(0x0C)
                            '(', ')', '\\' -> bos.write(esc.code)
                            '\r' -> if (i < n && stream[i] == '\n') i++
                            '\n' -> Unit
                            in '0'..'7' -> {
                                var oct = esc - '0'
                                for (k in 0..1) {
                                    if (i < n && stream[i] in '0'..'7') {
                                        oct = (oct shl 3) or (stream[i++] - '0')
                                    } else {
                                        break
                                    }
                                }
                                bos.write(oct and 0xFF)
                            }
                            else -> bos.write(esc.code and 0xFF)
                        }
                    }
                    '(' -> {
                        depth++
                        bos.write('('.code)
                    }
                    ')' -> {
                        depth--
                        if (depth > 0) bos.write(')'.code)
                    }
                    else -> bos.write(c.code and 0xFF)
                }
            }
            return Token.Str(bos.toByteArray(), isHex = false)
        }

        fun readHexStr(): Token.Str {
            i++ // skip '<'
            val hex = StringBuilder()
            while (i < n && stream[i] != '>') {
                val c = stream[i++]
                if (c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') {
                    hex.append(c)
                }
            }
            if (i < n && stream[i] == '>') i++
            if (hex.length % 2 == 1) hex.append('0')
            val bytes = ByteArray(hex.length / 2) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
            return Token.Str(bytes, isHex = true)
        }

        fun readArray(): Token.Arr {
            i++ // skip '['
            val items = ArrayList<Token>()
            while (i < n) {
                skipWsAndComments()
                if (i >= n) break
                val c = stream[i]
                if (c == ']') {
                    i++
                    break
                }
                when {
                    c == '(' -> items.add(readLiteralStr())
                    c == '<' && i + 1 < n && stream[i + 1] != '<' -> items.add(readHexStr())
                    else -> {
                        val start = i
                        while (i < n && !stream[i].isWhitespace() && stream[i] !in "[]()<>/{}%") i++
                        if (i == start) {
                            i++
                        } else {
                            stream.substring(start, i).toFloatOrNull()?.let { items.add(Token.Num(it)) }
                        }
                    }
                }
            }
            return Token.Arr(items)
        }

        while (i < n) {
            skipWsAndComments()
            if (i >= n) break
            val c = stream[i]
            when {
                c == '(' -> stack.add(readLiteralStr())
                c == '<' -> {
                    if (i + 1 < n && stream[i + 1] == '<') {
                        i += 2
                        var depth = 1
                        while (i + 1 < n && depth > 0) {
                            if (stream[i] == '<' && stream[i + 1] == '<') { depth++; i += 2 }
                            else if (stream[i] == '>' && stream[i + 1] == '>') { depth--; i += 2 }
                            else i++
                        }
                    } else {
                        stack.add(readHexStr())
                    }
                }
                c == '[' -> stack.add(readArray())
                c == '/' -> {
                    i++
                    val start = i
                    while (i < n && !stream[i].isWhitespace() && stream[i] !in "[]()<>/{}%") i++
                    stack.add(Token.Name(stream.substring(start, i)))
                }
                c == '\'' || c == '"' -> {
                    i++
                    val op = c.toString()
                    if (inText) {
                        val strTok = stack.lastOrNull() as? Token.Str
                        if (strTok != null) {
                            if (blockHasText) ensureNewline()
                            val decoded = decodeTokenStr(strTok)
                            if (decoded.isNotEmpty()) {
                                out.append(decoded)
                                blockHasText = true
                            }
                        }
                    }
                    stack.clear()
                    if (op == "\"") hasTm = false
                }
                else -> {
                    val start = i
                    while (i < n && !stream[i].isWhitespace() && stream[i] !in "[]()<>/{}%'\"") i++
                    if (i == start) {
                        i++
                        continue
                    }
                    val word = stream.substring(start, i)
                    val num = word.toFloatOrNull()
                    if (num != null) {
                        stack.add(Token.Num(num))
                        continue
                    }
                    when (word) {
                        "BT" -> {
                            inText = true
                            blockHasText = false
                            hasTm = false
                        }
                        "ET" -> {
                            if (blockHasText) ensureNewline()
                            inText = false
                            blockHasText = false
                            hasTm = false
                        }
                        "Tf" -> {
                            if (stack.size >= 2) {
                                val nameTok = stack[stack.size - 2] as? Token.Name
                                if (nameTok != null) currentFont = nameTok.value
                            }
                        }
                        "Td", "TD" -> if (inText && stack.size >= 2) {
                            val tx = (stack[stack.size - 2] as? Token.Num)?.value ?: 0f
                            val ty = (stack[stack.size - 1] as? Token.Num)?.value ?: 0f
                            if (kotlin.math.abs(ty) > 0.5f && blockHasText) {
                                ensureNewline()
                            } else if (kotlin.math.abs(tx) > 0.5f && blockHasText) {
                                ensureSpace()
                            }
                        }
                        "Tm" -> if (inText && stack.size >= 6) {
                            val e = (stack[stack.size - 2] as? Token.Num)?.value ?: 0f
                            val f = (stack[stack.size - 1] as? Token.Num)?.value ?: 0f
                            if (hasTm) {
                                if (kotlin.math.abs(f - lastTmY) > 1.0f && blockHasText) {
                                    ensureNewline()
                                } else if (e - lastTmX > 2.0f && blockHasText) {
                                    ensureSpace()
                                }
                            }
                            lastTmX = e
                            lastTmY = f
                            hasTm = true
                        }
                        "T*" -> if (inText && blockHasText) {
                            ensureNewline()
                        }
                        "Tj" -> if (inText) {
                            val strTok = stack.lastOrNull() as? Token.Str
                            if (strTok != null) {
                                val decoded = decodeTokenStr(strTok)
                                if (decoded.isNotEmpty()) {
                                    out.append(decoded)
                                    blockHasText = true
                                }
                            }
                        }
                        "TJ" -> if (inText) {
                            val arrTok = stack.lastOrNull() as? Token.Arr
                            if (arrTok != null) {
                                for (item in arrTok.items) {
                                    when (item) {
                                        is Token.Num -> if (item.value < -120f) ensureSpace()
                                        is Token.Str -> {
                                            val decoded = decodeTokenStr(item)
                                            if (decoded.isNotEmpty()) {
                                                out.append(decoded)
                                                blockHasText = true
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                    stack.clear()
                }
            }
        }
        return out.toString()
    }

    private fun normalizeWhitespace(text: String): String {
        val lines = text.lines().map { it.trimEnd() }
        val sb = StringBuilder(text.length)
        var blankRun = 0
        for (line in lines) {
            if (line.isEmpty()) {
                blankRun++
                if (blankRun <= 1 && sb.isNotEmpty()) sb.append('\n')
            } else {
                blankRun = 0
                if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                sb.append(line)
            }
        }
        return sb.toString().trim()
    }

    private fun winAnsiChar(code: Int): Char = when (code) {
        0x80 -> '\u20AC'
        0x82 -> '\u201A'
        0x83 -> '\u0192'
        0x84 -> '\u201E'
        0x85 -> '\u2026'
        0x86 -> '\u2020'
        0x87 -> '\u2021'
        0x88 -> '\u02C6'
        0x89 -> '\u2030'
        0x8A -> '\u0160'
        0x8B -> '\u2039'
        0x8C -> '\u0152'
        0x8E -> '\u017D'
        0x91 -> '\u2018'
        0x92 -> '\u2019'
        0x93 -> '\u201C'
        0x94 -> '\u201D'
        0x95 -> '\u2022'
        0x96 -> '\u2013'
        0x97 -> '\u2014'
        0x98 -> '\u02DC'
        0x99 -> '\u2122'
        0x9A -> '\u0161'
        0x9B -> '\u203A'
        0x9C -> '\u0153'
        0x9E -> '\u017E'
        0x9F -> '\u0178'
        else -> code.toChar()
    }
}
