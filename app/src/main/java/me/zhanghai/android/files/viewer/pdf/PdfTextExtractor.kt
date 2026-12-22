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
 * `/ObjStm` object streams (PDF 1.5+), inherited `/Resources`, `/ToUnicode` CMaps and Form
 * XObjects. Spaces and line ends come from where the glyphs are drawn (font widths, text
 * matrix, CTM), as Chromium writes every word, and often every glyph, on its own.
 */
object PdfTextExtractor {

    private const val MAX_PDF_BYTES = 64L * 1024 * 1024
    private const val MAX_STREAM_DECOMPRESSED_BYTES = 4 * 1024 * 1024
    private const val MAX_RANGE_ENTRIES = 4096
    private const val MAX_WIDTH_ENTRIES = 65536
    private const val MAX_STREAM_DICT_CHARS = 64 * 1024
    private const val MAX_FORM_DEPTH = 8
    private const val MAX_SAVED_STATES = 256
    /** A glyph's width, in ems, when the font gives none. */
    private const val GUESSED_WIDTH = 0.5f
    /** Moving off the line by this much of the font size starts a new line. */
    private const val LINE_GAP_EM = 0.6
    /** Going back on the line by this much is a new line too (another column or cell). */
    private const val BACK_GAP_EM = 2.0
    /** A gap of this much between two glyphs is a space. */
    private const val SPACE_GAP_EM = 0.15
    private const val GUESSED_SPACE_GAP_EM = 0.3

    // Compiled once: these run for every object, page or font of a document.
    private val LENGTH = Regex("""/Length\s+(\d+)\b(?!\s+\d+\s+R)""")
    private val TYPE_OBJ_STM = Regex("""/Type\s*/ObjStm\b""")
    private val TYPE_PAGES = Regex("""/Type\s*/Pages\b""")
    private val TYPE_PAGE = Regex("""/Type\s*/Page(?![a-zA-Z])""")
    private val REFERENCE = Regex("""(\d+)\s+\d+\s+R""")
    private val NAMED_REFERENCE = Regex("""/([A-Za-z0-9_+.\-]+)\s+(\d+)\s+\d+\s+R""")
    private val RESOURCES_REF = Regex("""/Resources\s+(\d+)\s+\d+\s+R""")
    private val CONTENTS_ARRAY = Regex("""/Contents\s*\[([^\]]*)\]""")
    private val CONTENTS_REF = Regex("""/Contents\s+(\d+)\s+\d+\s+R""")
    private val FLATE_FILTER = Regex("""/Filter\b[^>\]]*/FlateDecode\b""")
    private val OTHER_FILTER = Regex("""/Filter\s*/(?!FlateDecode\b)[A-Za-z0-9]+""")
    private val FONT_SECTION = SectionKey("/Font")
    private val XOBJECT_SECTION = SectionKey("/XObject")
    private val KIDS = arrayKey("/Kids")
    private val FORM_MATRIX = arrayKey("/Matrix")
    private val SUBTYPE_FORM = Regex("""/Subtype\s*/Form\b""")

    /** Where a dictionary gives a sub-dictionary: by reference or in place. */
    private class SectionKey(key: String) {
        val reference = Regex(Regex.escape(key) + """\s+(\d+)\s+\d+\s+R""")
        val inline = Regex(Regex.escape(key) + """(?![A-Za-z0-9])""")
    }

    private fun arrayKey(key: String) =
        Regex(Regex.escape(key) + """(?![A-Za-z0-9])\s*(?:(\d+)\s+\d+\s+R|\[)""")

    internal data class RawPdfObject(
        val id: Int,
        val header: String,
        val streamStart: Int,
        val streamEnd: Int
    )

    internal data class PageEntry(
        val id: Int,
        val dict: String,
        val resources: String
    )

    internal class CMap(
        val oneByte: Map<Int, String>,
        val twoByte: Map<Int, String>
    )

    /** How a font's codes turn into characters, and how far each one moves the pen. */
    internal class PdfFont(
        val cmap: CMap?,
        /** Codes of two bytes: Type0 fonts, as Chromium (Skia) writes every font of a page. */
        val twoByteCodes: Boolean,
        /** Glyph widths in text space for a font size of 1. */
        private val widths: Map<Int, Float>,
        private val defaultWidth: Float,
        /** False when the widths are a guess: then a short gap between two strings is no space. */
        val measured: Boolean,
        /** A Type0 font whose codes are the characters themselves (UCS-2 and UTF-16 CMaps). */
        private val unicodeCodes: Boolean = false
    ) {
        fun width(code: Int): Float = widths[code] ?: defaultWidth

        /** The characters of one code, empty when nothing tells which they are. */
        fun text(code: Int, twoBytes: Boolean): String {
            if (twoBytes) {
                cmap?.twoByte?.get(code)?.let { return it }
                // Without a map, an Identity-H code is a glyph number, not a character.
                return if (unicodeCodes && code in 0x20..0xFFFF && code !in 0xD800..0xDFFF) {
                    code.toChar().toString()
                } else {
                    ""
                }
            }
            cmap?.oneByte?.get(code)?.let { return it }
            // Some writers give a one-byte font's codes with four digits.
            cmap?.twoByte?.get(code)?.let { return it }
            return if (code >= 0x20 || code == 0x09) winAnsiChar(code).toString() else ""
        }

        companion object {
            val UNKNOWN = PdfFont(null, false, emptyMap(), GUESSED_WIDTH, false)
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
        /** Each font read once, by its object number: pages share them. */
        internal val fonts = HashMap<Int, PdfFont>()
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
            val objects = parseIndirectObjects(raw)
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
        val contentIds = extractContentObjectIds(page.dict, parsed.objects)
        if (contentIds.isEmpty()) return ""
        // A page's content streams are one stream cut in parts: one writer reads them all.
        val writer = PageTextWriter(parsed)
        for (cid in contentIds) {
            val obj = parsed.objects[cid] ?: continue
            val streamBytes = readStreamBytes(obj, parsed.objects, parsed.bytes) ?: continue
            writer.run(Latin1Text(streamBytes), page.resources, 0)
        }
        return normalizeWhitespace(writer.text())
    }

    private fun parseIndirectObjects(raw: Latin1Text): MutableMap<Int, RawPdfObject> {
        val map = LinkedHashMap<Int, RawPdfObject>()
        var m = findObjHeader(raw, 0)
        while (m != null) {
            val id = m.id
            val bodyStart = m.end
            val whole = if (id != null) wholeStreamObject(raw, id, bodyStart) else null
            if (whole != null) {
                map[whole.id] = whole
                m = findObjHeader(raw, whole.streamEnd)
                continue
            }
            var next = findObjHeader(raw, m.end)
            if (id == null) {
                m = next
                continue
            }
            val nextLimit = next?.start ?: raw.length
            val dictEnd = findDictionaryEnd(raw, bodyStart, nextLimit)
            val searchFrom = if (dictEnd > 0) dictEnd else bodyStart
            val endObjBeforeStream = raw.indexOf("endobj", bodyStart, nextLimit).takeIf { it >= 0 }
            val streamTokenIdx = findStreamKeyword(raw, searchFrom, endObjBeforeStream ?: nextLimit)

            if (streamTokenIdx >= 0) {
                val dataStart = streamDataStart(raw, streamTokenIdx)
                val header = raw.substring(bodyStart, streamTokenIdx)
                val declaredLen = LENGTH.find(header)?.groupValues?.get(1)?.toIntOrNull()
                val streamEnd = findStreamEnd(raw, dataStart, declaredLen, nextLimit)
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
     * The stream object whose body starts at [bodyStart] when its `/Length` leads to its
     * `endstream`: then its data, most of a file, is not read in search of where it ends. Null
     * when that does not hold, and the object has to be delimited by the header after it.
     */
    private fun wholeStreamObject(raw: Latin1Text, id: Int, bodyStart: Int): RawPdfObject? {
        val limit = minOf(raw.length, bodyStart + MAX_STREAM_DICT_CHARS)
        val dictEnd = findDictionaryEnd(raw, bodyStart, limit)
        if (dictEnd <= 0) return null
        val streamTokenIdx = findStreamKeyword(raw, dictEnd, limit)
        if (streamTokenIdx < 0) return null
        val header = raw.substring(bodyStart, streamTokenIdx)
        val declaredLen = LENGTH.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val dataStart = streamDataStart(raw, streamTokenIdx)
        if (!endsAtDeclaredLength(raw, dataStart, declaredLen)) return null
        return RawPdfObject(id, header, dataStart, dataStart + declaredLen)
    }

    private fun streamDataStart(raw: Latin1Text, streamTokenIdx: Int): Int {
        var dataStart = streamTokenIdx + "stream".length
        if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
        if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
        return dataStart
    }

    private fun endsAtDeclaredLength(raw: Latin1Text, dataStart: Int, declaredLen: Int): Boolean {
        if (declaredLen > raw.length - dataStart) return false
        val candidate = dataStart + declaredLen
        val tail = raw.substring(candidate, minOf(raw.length, candidate + 32))
        return tail.trimStart().startsWith("endstream")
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
            val first = token[0].code.toByte()
            while (i <= last) {
                if (bytes[i] == first && startsWithAt(i, token)) return i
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
        dataStart: Int,
        declaredLen: Int?,
        nextLimit: Int
    ): Int {
        if (declaredLen != null && endsAtDeclaredLength(raw, dataStart, declaredLen)) {
            return dataStart + declaredLen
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
            if (obj.streamStart < 0 || !TYPE_OBJ_STM.containsMatchIn(obj.header)) {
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
                    objects[oid] = RawPdfObject(oid, decoded.substring(start, end), -1, -1)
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
                if (TYPE_PAGE.containsMatchIn(obj.header)) {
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
        // In place or, like any other value, as a reference to an array.
        val kids = arrayValue(dict, KIDS, objects)
        if (kids != null || TYPE_PAGES.containsMatchIn(dict)) {
            for (m in REFERENCE.findAll(kids ?: return)) {
                val kidId = m.groupValues[1].toIntOrNull() ?: continue
                walkPageTree(kidId, resources, objects, visited, out)
            }
        } else if (dict.contains("/Contents") || TYPE_PAGE.containsMatchIn(dict)) {
            out.add(PageEntry(nodeId, dict, resources))
        }
    }

    private fun resolveResourcesDict(
        dict: String,
        fallback: String,
        objects: Map<Int, RawPdfObject>
    ): String {
        val refMatch = RESOURCES_REF.find(dict)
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

    private fun extractContentObjectIds(pageDict: String, objects: Map<Int, RawPdfObject>): List<Int> {
        CONTENTS_ARRAY.find(pageDict)?.let { return references(it.groupValues[1]) }
        val id = CONTENTS_REF.find(pageDict)?.groupValues?.get(1)?.toIntOrNull() ?: return emptyList()
        // The reference can be to an array of streams, not to a stream: editors that wrap a page's
        // content between a `q` and a `Q` of their own write it so (a999).
        val target = objects[id]
        if (target != null && target.streamStart < 0 && target.header.trimStart().startsWith("[")) {
            return references(target.header)
        }
        return listOf(id)
    }

    private fun references(array: String): List<Int> =
        REFERENCE.findAll(array).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()

    private fun extractFonts(resources: String, parsed: ParsedPdf): Map<String, PdfFont> {
        val objects = parsed.objects
        if (resources.isBlank()) return emptyMap()
        val fontSection = resourceSection(resources, FONT_SECTION, objects)
        if (fontSection.isBlank()) return emptyMap()

        val result = HashMap<String, PdfFont>()
        for (m in NAMED_REFERENCE.findAll(fontSection)) {
            val fontName = m.groupValues[1]
            val fontObjId = m.groupValues[2].toIntOrNull() ?: continue
            // Pages share their fonts: each one is read once per document.
            result[fontName] = parsed.fonts.getOrPut(fontObjId) {
                objects[fontObjId]?.header?.let { loadFont(it, parsed) } ?: PdfFont.UNKNOWN
            }
        }
        return result
    }

    /** A resource dictionary's sub-dictionary (`/Font`, `/XObject`), inline or by reference. */
    private fun resourceSection(resources: String, key: SectionKey, objects: Map<Int, RawPdfObject>): String {
        val refMatch = key.reference.find(resources)
        if (refMatch != null) {
            return refMatch.groupValues[1].toIntOrNull()?.let { objects[it]?.header } ?: ""
        }
        val keyMatch = key.inline.find(resources) ?: return ""
        return extractInlineDict(resources, keyMatch.range.last + 1) ?: ""
    }

    private fun extractXObjects(resources: String, objects: Map<Int, RawPdfObject>): Map<String, Int> {
        if (resources.isBlank()) return emptyMap()
        val section = resourceSection(resources, XOBJECT_SECTION, objects)
        if (section.isBlank()) return emptyMap()
        val result = HashMap<String, Int>()
        for (m in NAMED_REFERENCE.findAll(section)) {
            m.groupValues[2].toIntOrNull()?.let { result[m.groupValues[1]] = it }
        }
        return result
    }

    private fun loadFont(dict: String, parsed: ParsedPdf): PdfFont {
        val objects = parsed.objects
        val cmap = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""").find(dict)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { objects[it] }
            ?.let { readStreamBytes(it, objects, parsed.bytes) }
            ?.let { parseToUnicodeCMap(String(it, Charsets.ISO_8859_1)) }
        if (Regex("""/Subtype\s*/Type0\b""").containsMatchIn(dict)) {
            val descendant = descendantFontDict(dict, objects)
            val widths = descendant?.let { arrayValue(it, arrayKey("/W"), objects) }?.let { parseCidWidths(it) }
            val defaultWidth = descendant?.let { numberAfter(it, "/DW") } ?: 1000f
            val encoding = Regex("""/Encoding\s*/([A-Za-z0-9_.\-]+)""").find(dict)?.groupValues?.get(1) ?: ""
            return PdfFont(
                cmap,
                twoByteCodes = true,
                widths = widths ?: emptyMap(),
                defaultWidth = if (descendant != null) defaultWidth / 1000f else GUESSED_WIDTH,
                measured = descendant != null,
                unicodeCodes = "UCS2" in encoding || "UTF16" in encoding
            )
        }
        // Type3 widths are in glyph space, which the font matrix turns into text space.
        val scale = if (Regex("""/Subtype\s*/Type3\b""").containsMatchIn(dict)) {
            arrayValue(dict, arrayKey("/FontMatrix"), objects)?.let { parseNumbers(it).firstOrNull() }
                ?.let { kotlin.math.abs(it) }?.takeIf { it > 0f } ?: 0.001f
        } else {
            0.001f
        }
        val firstChar = numberAfter(dict, "/FirstChar")?.toInt()
        val widthList = arrayValue(dict, arrayKey("/Widths"), objects)?.let { parseNumbers(it) }
        if (firstChar == null || widthList == null || firstChar !in 0..0xFFFF) {
            return PdfFont(cmap, false, emptyMap(), GUESSED_WIDTH, false)
        }
        val widths = HashMap<Int, Float>(widthList.size * 2)
        for ((i, w) in widthList.withIndex().take(256)) widths[firstChar + i] = w * scale
        return PdfFont(cmap, false, widths, GUESSED_WIDTH, true)
    }

    /** A Type0 font's CIDFont dictionary, from its one-element `/DescendantFonts` array. */
    private fun descendantFontDict(dict: String, objects: Map<Int, RawPdfObject>): String? {
        val array = arrayValue(dict, arrayKey("/DescendantFonts"), objects) ?: return null
        Regex("""(\d+)\s+\d+\s+R""").find(array)?.let { ref ->
            return ref.groupValues[1].toIntOrNull()?.let { objects[it]?.header }
        }
        return array.takeIf { it.contains("<<") }
    }

    /** What is inside the array a key ([arrayKey]) gives, written in place or as a reference to another object. */
    private fun arrayValue(dict: String, key: Regex, objects: Map<Int, RawPdfObject>): String? {
        val m = key.find(dict) ?: return null
        val (text, open) = if (m.groupValues[1].isNotEmpty()) {
            val target = m.groupValues[1].toIntOrNull()?.let { objects[it]?.header } ?: return null
            val at = target.indexOf('[')
            if (at < 0) return null
            target to at
        } else {
            dict to m.range.last
        }
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '[' -> depth++
                ']' -> if (--depth == 0) return text.substring(open + 1, i)
                '(' -> {
                    i = skipLiteralString(text, i, text.length)
                    continue
                }
            }
            i++
        }
        return null
    }

    private fun numberAfter(dict: String, key: String): Float? =
        Regex(Regex.escape(key) + """\s+([-+]?(?:\d+\.?\d*|\.\d+))(?!\s+\d+\s+R)""").find(dict)
            ?.groupValues?.get(1)?.toFloatOrNull()

    private val NUMBER = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)""")

    private fun parseNumbers(text: String): List<Float> =
        NUMBER.findAll(text).mapNotNull { it.value.toFloatOrNull() }.toList()

    /**
     * A CIDFont's `/W` widths, `c [w1 w2 ...]` and `first last w` entries, in text space
     * for a font size of 1.
     */
    internal fun parseCidWidths(w: String): Map<Int, Float> {
        val tokens = Regex("""\[([^\]]*)\]|[-+]?(?:\d+\.?\d*|\.\d+)""").findAll(w).toList()
        val widths = HashMap<Int, Float>()
        var t = 0
        while (t < tokens.size && widths.size < MAX_WIDTH_ENTRIES) {
            val first = tokens[t].value.toFloatOrNull()?.toInt()
            if (first == null) {
                t++
                continue
            }
            val next = tokens.getOrNull(t + 1) ?: break
            val list = next.groups[1]?.value
            if (list != null) {
                for ((i, v) in parseNumbers(list).withIndex()) {
                    if (widths.size >= MAX_WIDTH_ENTRIES) break
                    widths[first + i] = v / 1000f
                }
                t += 2
            } else {
                val last = next.value.toFloatOrNull()?.toInt() ?: break
                val v = tokens.getOrNull(t + 2)?.value?.toFloatOrNull() ?: break
                var c = first
                while (c <= last && widths.size < MAX_WIDTH_ENTRIES) widths[c++] = v / 1000f
                t += 3
            }
        }
        return widths
    }

    private fun parseToUnicodeCMap(cmapText: String): CMap {
        val oneByte = HashMap<Int, String>()
        val twoByte = HashMap<Int, String>()

        val bfCharBlock = Regex("""beginbfchar\b(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfCharBlock.findAll(cmapText)) {
            val pairs = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]*)>""").findAll(block.groupValues[1])
            for (p in pairs) {
                val srcHex = p.groupValues[1]
                val code = srcHex.toIntOrNull(16) ?: continue
                val unicode = decodeUtf16BeHex(p.groupValues[2])
                if (srcHex.length <= 2) oneByte[code] = unicode else twoByte[code] = unicode
            }
        }

        // Read in order: `<a> <b> <dst>` and `<a> <b> [<d1> <d2> ...]`. Matching the two forms
        // apart took the codes in an array for the start of another range.
        val rangeTokens = Regex("""<([0-9A-Fa-f]*)>|\[([^\]]*)\]""")
        val bfRangeBlock = Regex("""beginbfrange\b(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL)
        for (block in bfRangeBlock.findAll(cmapText)) {
            val tokens = rangeTokens.findAll(block.groupValues[1]).toList()
            var t = 0
            while (t + 2 < tokens.size) {
                val startHex = tokens[t].groups[1]?.value
                val endHex = tokens[t + 1].groups[1]?.value
                val start = startHex?.toIntOrNull(16)
                val end = endHex?.toIntOrNull(16)
                if (start == null || end == null) {
                    t++
                    continue
                }
                val dst = tokens[t + 2]
                t += 3
                val targetMap = if (startHex.length <= 2) oneByte else twoByte
                val count = minOf(end - start + 1, MAX_RANGE_ENTRIES)
                val list = dst.groups[2]?.value
                if (list != null) {
                    val dsts = Regex("""<([0-9A-Fa-f]*)>""").findAll(list).toList()
                    for (i in 0 until minOf(count, dsts.size)) {
                        targetMap[start + i] = decodeUtf16BeHex(dsts[i].groupValues[1])
                    }
                    continue
                }
                val dstStart = decodeUtf16BeHex(dst.groups[1]?.value ?: continue)
                if (dstStart.isEmpty()) continue
                // The last character counts up; the ones before it (a ligature's) stay.
                val lastAt = dstStart.offsetByCodePoints(dstStart.length, -1)
                val prefix = dstStart.substring(0, lastAt)
                val base = dstStart.codePointAt(lastAt)
                for (i in 0 until count) {
                    val cp = base + i
                    if (!Character.isValidCodePoint(cp)) break
                    targetMap[start + i] = prefix + String(Character.toChars(cp))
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
        if (!FLATE_FILTER.containsMatchIn(obj.header)) {
            // Skip unknown binary filters such as DCTDecode / JBIG2Decode.
            if (OTHER_FILTER.containsMatchIn(obj.header)) return null
            return bytes.copyOfRange(obj.streamStart, obj.streamEnd)
        }
        return inflateWith(bytes, obj.streamStart, obj.streamEnd, nowrap = false)
            ?: inflateWith(bytes, obj.streamStart, obj.streamEnd, nowrap = true)
    }

    private fun inflateWith(bytes: ByteArray, start: Int, end: Int, nowrap: Boolean): ByteArray? {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(bytes, start, end - start)
            var out = ByteArray(((end - start).toLong() * 4).coerceIn(256L, 1L shl 20).toInt())
            var size = 0
            while (!inflater.finished() && size < MAX_STREAM_DECOMPRESSED_BYTES) {
                if (size == out.size) out = out.copyOf(minOf(out.size * 2, MAX_STREAM_DECOMPRESSED_BYTES))
                val n = inflater.inflate(out, size, out.size - size)
                if (n <= 0) break
                size += n
            }
            if (size > 0) out.copyOf(size) else null
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }

    private val POWERS_OF_TEN = DoubleArray(19).also { p ->
        p[0] = 1.0
        for (k in 1 until p.size) p[k] = p[k - 1] * 10.0
    }

    /**
     * The number written in [text] from [start] to [end], or NaN when it is not one. A page has
     * tens of thousands of them, and `toFloatOrNull` runs a regex on every word, operators too.
     */
    internal fun parseNumber(text: Latin1Text, start: Int, end: Int): Float {
        if (start >= end) return Float.NaN
        val first = text[start]
        if (first !in '0'..'9' && first != '.' && first != '-' && first != '+') return Float.NaN
        var i = if (first == '-' || first == '+') start + 1 else start
        var mantissa = 0L
        var digits = 0
        var decimals = 0
        var dot = false
        while (i < end) {
            val c = text[i++]
            if (c in '0'..'9') {
                mantissa = mantissa * 10 + (c - '0')
                digits++
                if (dot) decimals++
            } else if (c == '.' && !dot) {
                dot = true
            } else {
                digits = 0
                break
            }
            if (digits > 18) break
        }
        // An exponent, or more digits than a Long holds: rare enough for the slow way.
        if (digits == 0 || digits > 18) return text.substring(start, end).toFloatOrNull() ?: Float.NaN
        val value = mantissa / POWERS_OF_TEN[decimals]
        return (if (first == '-') -value else value).toFloat()
    }

    /** What ends a number, a name or an operator, besides white space. */
    private fun isDelimiter(c: Char): Boolean = when (c) {
        '[', ']', '(', ')', '<', '>', '/', '{', '}', '%' -> true
        else -> false
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private sealed interface Token {
        data class Str(val bytes: ByteArray, val isHex: Boolean) : Token
        data class Num(val value: Float) : Token
        data class Name(val value: String) : Token
        data class Arr(val items: List<Token>) : Token
        data class Op(val value: String) : Token
    }

    /** The parts of the graphics state that place text: `q` keeps them and `Q` brings them back. */
    private class GraphicsState(
        var ctm: DoubleArray = IDENTITY,
        var font: PdfFont = PdfFont.UNKNOWN,
        var fontSize: Double = 0.0,
        var charSpacing: Double = 0.0,
        var wordSpacing: Double = 0.0,
        var hScale: Double = 1.0,
        var leading: Double = 0.0
    ) {
        fun copy() = GraphicsState(ctm, font, fontSize, charSpacing, wordSpacing, hScale, leading)
    }

    /**
     * Writes a page's text where its glyphs are: a space where the pen jumps forward, a new line
     * where it moves off the line. Chromium (Skia) draws every word in its own text object and
     * may move to each glyph on its own, so spaces and line ends cannot be told from the
     * operators; they come from the glyph widths, the text matrix and the CTM.
     */
    private class PageTextWriter(private val parsed: ParsedPdf) {
        private val out = StringBuilder()
        private var gs = GraphicsState()
        private val saved = ArrayList<GraphicsState>()
        /** Changed in place, glyph by glyph: never an array that something else holds. */
        private val tm = IDENTITY.copyOf()
        private var tlm = IDENTITY
        /** Where the last glyph ended, in device space, and its size and direction there. */
        private var hasLast = false
        private var lastX = 0.0
        private var lastY = 0.0
        private var lastSize = 0.0
        private var lastDirX = 1.0
        private var lastDirY = 0.0
        /** Where the last string started along its line, for fonts without widths. */
        private var runStartAlong = 0.0
        private var moved = false
        private var breakPending = false
        private val openForms = HashSet<Int>()

        fun text(): String = out.toString()

        private fun ensureSpace() {
            if (out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
        }

        private fun ensureNewline() {
            if (out.isNotEmpty() && out.last() != '\n') {
                while (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
                out.append('\n')
            }
        }

        private fun moveLine(tx: Double, ty: Double) {
            tlm = multiply(doubleArrayOf(1.0, 0.0, 0.0, 1.0, tx, ty), tlm)
            tlm.copyInto(tm)
            moved = true
        }

        private fun nextLine() {
            moveLine(0.0, -gs.leading)
            // A line feed even when the leading was never set.
            breakPending = true
        }

        private fun advance(tx: Double) {
            tm[4] += tx * tm[0]
            tm[5] += tx * tm[1]
        }

        /** Decides from where this glyph starts whether a space or a line end goes before it. */
        private fun place(x: Double, y: Double, size: Double, measured: Boolean) {
            if (!hasLast || out.isEmpty()) {
                breakPending = false
                return
            }
            if (breakPending) {
                breakPending = false
                ensureNewline()
                return
            }
            val dx = x - lastX
            val dy = y - lastY
            val along = dx * lastDirX + dy * lastDirY
            val across = -dx * lastDirY + dy * lastDirX
            val larger = maxOf(lastSize, size)
            val smaller = minOf(lastSize, size)
            val em = if (larger > 1e-6) larger else 1.0
            val small = if (smaller > 1e-6) smaller else em
            when {
                kotlin.math.abs(across) > LINE_GAP_EM * em || along < -BACK_GAP_EM * em -> ensureNewline()
                along > (if (measured) SPACE_GAP_EM else GUESSED_SPACE_GAP_EM) * small -> ensureSpace()
                // Widths guessed: a string moved to on purpose past where the last one began.
                !measured && moved && along + (lastAlongEnd - runStartAlong) > 0.25 * small -> ensureSpace()
            }
        }

        /** How far the last glyph's end is from the start of its string, along the line. */
        private var lastAlongEnd = 0.0

        private fun glyph(text: String, width: Float, spaceByte: Boolean, measured: Boolean, runStart: Boolean) {
            val ctm = gs.ctm
            // The text matrix, then the CTM: where this glyph starts, and its axes there.
            val x = tm[4] * ctm[0] + tm[5] * ctm[2] + ctm[4]
            val y = tm[4] * ctm[1] + tm[5] * ctm[3] + ctm[5]
            val dirX = tm[0] * ctm[0] + tm[1] * ctm[2]
            val dirY = tm[0] * ctm[1] + tm[1] * ctm[3]
            val upX = tm[2] * ctm[0] + tm[3] * ctm[2]
            val upY = tm[2] * ctm[1] + tm[3] * ctm[3]
            val size = kotlin.math.abs(gs.fontSize) * kotlin.math.sqrt(upX * upX + upY * upY)
            if (text.isNotEmpty()) {
                place(x, y, size, measured)
                if (text.isBlank()) {
                    ensureSpace()
                } else {
                    for (c in text) {
                        when {
                            c == '\t' -> ensureSpace()
                            c >= ' ' -> out.append(c)
                        }
                    }
                }
            }
            if (runStart || text.isNotEmpty()) moved = false
            advance((width * gs.fontSize + gs.charSpacing + if (spaceByte) gs.wordSpacing else 0.0) * gs.hScale)
            val len = kotlin.math.sqrt(dirX * dirX + dirY * dirY)
            if (len > 1e-9) {
                lastDirX = dirX / len
                lastDirY = dirY / len
            }
            if (runStart) runStartAlong = x * lastDirX + y * lastDirY
            lastX = tm[4] * ctm[0] + tm[5] * ctm[2] + ctm[4]
            lastY = tm[4] * ctm[1] + tm[5] * ctm[3] + ctm[5]
            lastAlongEnd = lastX * lastDirX + lastY * lastDirY
            lastSize = size
            if (text.isNotEmpty()) hasLast = true
        }

        private fun show(tok: Token.Str) {
            val font = gs.font
            val b = tok.bytes
            if (b.isEmpty()) return
            if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() &&
                font.cmap?.twoByte?.containsKey(0xFEFF) != true
            ) {
                val s = String(b, 2, b.size - 2, Charsets.UTF_16BE)
                for ((k, c) in s.withIndex()) glyph(c.toString(), GUESSED_WIDTH, c == ' ', false, k == 0)
                return
            }
            var i = 0
            var first = true
            while (i < b.size) {
                val two = font.twoByteCodes && i + 1 < b.size
                val code = if (two) {
                    ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
                } else {
                    b[i].toInt() and 0xFF
                }
                i += if (two) 2 else 1
                glyph(font.text(code, two), font.width(code), !two && code == 0x20, font.measured, first)
                first = false
            }
        }

        private fun drawForm(id: Int, resources: String, depth: Int) {
            if (depth >= MAX_FORM_DEPTH || !openForms.add(id)) return
            try {
                val obj = parsed.objects[id] ?: return
                if (!SUBTYPE_FORM.containsMatchIn(obj.header)) return
                val data = readStreamBytes(obj, parsed.objects, parsed.bytes) ?: return
                val formResources = resolveResourcesDict(obj.header, resources, parsed.objects)
                val keepGs = gs.copy()
                val keepSaved = saved.size
                val keepTm = tm.copyOf()
                val keepTlm = tlm
                arrayValue(obj.header, FORM_MATRIX, parsed.objects)?.let { parseNumbers(it) }
                    ?.takeIf { it.size == 6 }
                    ?.let { m -> gs.ctm = multiply(DoubleArray(6) { m[it].toDouble() }, gs.ctm) }
                run(Latin1Text(data), formResources, depth + 1)
                gs = keepGs
                while (saved.size > keepSaved) saved.removeAt(saved.size - 1)
                keepTm.copyInto(tm)
                tlm = keepTlm
            } finally {
                openForms.remove(id)
            }
        }

        fun run(stream: Latin1Text, resources: String, depth: Int) {
            val fonts = extractFonts(resources, parsed)
            var xobjects: Map<String, Int>? = null
            val stack = ArrayList<Token>(16)
            var i = 0
            val n = stream.length

            fun num(fromTop: Int): Double? = (stack.getOrNull(stack.size - fromTop) as? Token.Num)?.value?.toDouble()

            fun numbers(count: Int): DoubleArray? {
                if (stack.size < count) return null
                return DoubleArray(count) { k ->
                    (stack[stack.size - count + k] as? Token.Num)?.value?.toDouble() ?: return null
                }
            }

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
                var level = 1
                while (i < n && level > 0) {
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
                            level++
                            bos.write('('.code)
                        }
                        ')' -> {
                            level--
                            if (level > 0) bos.write(')'.code)
                        }
                        else -> bos.write(c.code and 0xFF)
                    }
                }
                return Token.Str(bos.toByteArray(), isHex = false)
            }

            fun readHexStr(): Token.Str {
                i++ // skip '<'
                var end = i
                while (end < n && stream[end] != '>') end++
                val buffer = ByteArray((end - i + 1) / 2)
                var digits = 0
                while (i < end) {
                    val digit = hexDigit(stream[i++])
                    if (digit < 0) continue
                    // A last digit on its own is the high half of its byte.
                    val half = if (digits % 2 == 0) digit shl 4 else buffer[digits / 2].toInt() or digit
                    buffer[digits / 2] = half.toByte()
                    digits++
                }
                if (i < n) i++
                val size = (digits + 1) / 2
                val bytes = if (size == buffer.size) buffer else buffer.copyOf(size)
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
                            while (i < n && !stream[i].isWhitespace() && !isDelimiter(stream[i])) i++
                            if (i == start) {
                                i++
                            } else {
                                val value = parseNumber(stream, start, i)
                                if (!value.isNaN()) items.add(Token.Num(value))
                            }
                        }
                    }
                }
                return Token.Arr(items)
            }

            /** Inline image data, `ID ... EI`, is binary: nothing in it is an operator. */
            fun skipInlineImage() {
                if (i < n) i++
                while (i + 1 < n) {
                    if (stream[i] == 'E' && stream[i + 1] == 'I' && stream[i - 1].isWhitespace() &&
                        (i + 2 >= n || stream[i + 2].isWhitespace())
                    ) {
                        i += 2
                        return
                    }
                    i++
                }
                i = n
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
                            var level = 1
                            while (i + 1 < n && level > 0) {
                                if (stream[i] == '<' && stream[i + 1] == '<') {
                                    level++
                                    i += 2
                                } else if (stream[i] == '>' && stream[i + 1] == '>') {
                                    level--
                                    i += 2
                                } else {
                                    i++
                                }
                            }
                        } else {
                            stack.add(readHexStr())
                        }
                    }
                    c == '[' -> stack.add(readArray())
                    c == '/' -> {
                        i++
                        val start = i
                        while (i < n && !stream[i].isWhitespace() && !isDelimiter(stream[i])) i++
                        stack.add(Token.Name(stream.substring(start, i)))
                    }
                    c == '\'' || c == '"' -> {
                        i++
                        if (c == '"') {
                            num(3)?.let { gs.wordSpacing = it }
                            num(2)?.let { gs.charSpacing = it }
                        }
                        nextLine()
                        (stack.lastOrNull() as? Token.Str)?.let { show(it) }
                        stack.clear()
                    }
                    else -> {
                        val start = i
                        while (i < n && !stream[i].isWhitespace() && !isDelimiter(stream[i]) &&
                            stream[i] != '\'' && stream[i] != '"'
                        ) {
                            i++
                        }
                        if (i == start) {
                            i++
                            continue
                        }
                        val value = parseNumber(stream, start, i)
                        if (!value.isNaN()) {
                            stack.add(Token.Num(value))
                            continue
                        }
                        val word = stream.substring(start, i)
                        when (word) {
                            "q" -> if (saved.size < MAX_SAVED_STATES) saved.add(gs.copy())
                            "Q" -> if (saved.isNotEmpty()) gs = saved.removeAt(saved.size - 1)
                            "cm" -> numbers(6)?.let { gs.ctm = multiply(it, gs.ctm) }
                            "BT" -> {
                                IDENTITY.copyInto(tm)
                                tlm = IDENTITY
                            }
                            "Tf" -> {
                                (stack.getOrNull(stack.size - 2) as? Token.Name)?.let {
                                    gs.font = fonts[it.value] ?: PdfFont.UNKNOWN
                                }
                                num(1)?.let { gs.fontSize = it }
                            }
                            "Tc" -> num(1)?.let { gs.charSpacing = it }
                            "Tw" -> num(1)?.let { gs.wordSpacing = it }
                            "Tz" -> num(1)?.let { gs.hScale = it / 100.0 }
                            "TL" -> num(1)?.let { gs.leading = it }
                            "Td", "TD" -> numbers(2)?.let {
                                if (word == "TD") gs.leading = -it[1]
                                moveLine(it[0], it[1])
                            }
                            "Tm" -> numbers(6)?.let {
                                tlm = it
                                it.copyInto(tm)
                                moved = true
                            }
                            "T*" -> nextLine()
                            "Tj" -> (stack.lastOrNull() as? Token.Str)?.let { show(it) }
                            "TJ" -> (stack.lastOrNull() as? Token.Arr)?.let { arr ->
                                for (item in arr.items) {
                                    when (item) {
                                        is Token.Num -> {
                                            if (item.value < -120f) ensureSpace()
                                            advance(-item.value / 1000.0 * gs.fontSize * gs.hScale)
                                        }
                                        is Token.Str -> show(item)
                                        else -> Unit
                                    }
                                }
                            }
                            "Do" -> (stack.lastOrNull() as? Token.Name)?.let { name ->
                                val map = xobjects ?: extractXObjects(resources, parsed.objects).also { xobjects = it }
                                map[name.value]?.let { drawForm(it, resources, depth) }
                            }
                            "ID" -> skipInlineImage()
                        }
                        stack.clear()
                    }
                }
            }
        }
    }

    private val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)

    /** `a` then `b`, as PDF writes matrices: a point is a row vector on the left. */
    private fun multiply(a: DoubleArray, b: DoubleArray): DoubleArray = doubleArrayOf(
        a[0] * b[0] + a[1] * b[2],
        a[0] * b[1] + a[1] * b[3],
        a[2] * b[0] + a[3] * b[2],
        a[2] * b[1] + a[3] * b[3],
        a[4] * b[0] + a[5] * b[2] + b[4],
        a[4] * b[1] + a[5] * b[3] + b[5]
    )

    private fun normalizeWhitespace(text: String): String {
        // Only '\n' ends a line here: the writer drops every other control character.
        val lines = text.split('\n').map { it.trimEnd() }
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
