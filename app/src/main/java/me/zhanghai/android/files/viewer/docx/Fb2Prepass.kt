/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale

/**
 * How much of a FictionBook the reader keeps. The text becomes a DOM, which costs several times its
 * size, so it follows the heap; the pictures stay base64 for the page.
 */
internal data class Fb2Limits(
    val maxTextBytes: Long,
    val maxImages: Int,
    val maxSingleImageBytes: Int,
    val maxTotalImageBytes: Int
) {
    /** A quarter of the room, to try again after running out of memory; null at the floor. */
    fun smaller(): Fb2Limits? {
        if (maxTextBytes <= MIN_TEXT_BYTES && maxTotalImageBytes <= MIN_IMAGE_BYTES) return null
        val images = (maxTotalImageBytes / 4).coerceAtLeast(MIN_IMAGE_BYTES)
        return copy(
            maxTextBytes = (maxTextBytes / 4).coerceAtLeast(MIN_TEXT_BYTES),
            maxSingleImageBytes = minOf(maxSingleImageBytes, images),
            maxTotalImageBytes = images
        )
    }

    companion object {
        private const val MB = 1024 * 1024
        const val MIN_TEXT_BYTES = 1L * MB
        const val MIN_IMAGE_BYTES = MB / 2

        fun forHeap(maxMemory: Long): Fb2Limits {
            val heap = if (maxMemory <= 0 || maxMemory == Long.MAX_VALUE) 512L * MB else maxMemory
            val images = (heap / 16).coerceIn(MIN_IMAGE_BYTES.toLong(), 12L * MB).toInt()
            return Fb2Limits(
                maxTextBytes = (heap / 16).coerceIn(MIN_TEXT_BYTES, 16L * MB),
                maxImages = 80,
                maxSingleImageBytes = minOf(4 * MB, images),
                maxTotalImageBytes = images
            )
        }
    }
}

/** Where repaired bytes go: the text for the DOM, or a scratch copy of one value. */
internal abstract class Fb2Out {
    abstract fun write(b: Int)
    abstract fun write(src: ByteArray, off: Int, len: Int)

    fun writeAscii(s: String) {
        for (c in s) write(c.code)
    }
}

/** Bytes kept in chunks, so a big text never needs one big array, nor a copy to grow it. */
internal class Fb2ByteSink : Fb2Out() {
    private val full = ArrayList<ByteArray>()
    private var last = EMPTY
    private var lastLen = 0
    var size = 0L
        private set

    override fun write(b: Int) {
        if (lastLen == last.size) grow()
        last[lastLen++] = b.toByte()
        size++
    }

    override fun write(src: ByteArray, off: Int, len: Int) {
        var o = off
        var remaining = len
        while (remaining > 0) {
            if (lastLen == last.size) grow()
            val n = minOf(remaining, last.size - lastLen)
            System.arraycopy(src, o, last, lastLen, n)
            lastLen += n
            o += n
            remaining -= n
        }
        size += len
    }

    private fun grow() {
        if (last.isNotEmpty()) full += last
        last = ByteArray(if (last.isEmpty()) FIRST_CHUNK else minOf(last.size * 2, MAX_CHUNK))
        lastLen = 0
    }

    fun inputStream(): InputStream {
        val parts = ArrayList<InputStream>(full.size + 1)
        for (chunk in full) parts += ByteArrayInputStream(chunk)
        parts += ByteArrayInputStream(last, 0, lastLen)
        return SequenceInputStream(Collections.enumeration(parts))
    }

    fun toByteArray(): ByteArray {
        val bytes = ByteArray(size.toInt())
        var at = 0
        for (chunk in full) {
            System.arraycopy(chunk, 0, bytes, at, chunk.size)
            at += chunk.size
        }
        System.arraycopy(last, 0, bytes, at, lastLen)
        return bytes
    }

    fun clear() {
        full.clear()
        last = EMPTY
        lastLen = 0
        size = 0
    }

    private companion object {
        val EMPTY = ByteArray(0)
        const val FIRST_CHUNK = 64 * 1024
        const val MAX_CHUNK = 1024 * 1024
    }
}

/** A growable array that is reused: one attribute value, or one picture's base64. */
internal class Fb2Scratch : Fb2Out() {
    var bytes = ByteArray(256)
        private set
    var len = 0
        private set

    fun reset() {
        len = 0
    }

    private fun ensure(capacity: Int) {
        if (capacity > bytes.size) bytes = bytes.copyOf(maxOf(capacity, bytes.size * 2))
    }

    override fun write(b: Int) {
        ensure(len + 1)
        bytes[len++] = b.toByte()
    }

    override fun write(src: ByteArray, off: Int, len: Int) {
        ensure(this.len + len)
        System.arraycopy(src, off, bytes, this.len, len)
        this.len += len
    }
}

/** A window over the file that grows only for the markup being read (a tag, a DOCTYPE). */
private class Fb2Input(private val stream: InputStream) {
    var buf = ByteArray(64 * 1024)
    var pos = 0
    var lim = 0
    private var eof = false

    /** Brings at least [n] bytes from [pos] into [buf], unless the file ends first; returns how many are there. */
    fun fill(n: Int): Int {
        val have = lim - pos
        if (have >= n || eof) return have
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, have)
            pos = 0
            lim = have
        }
        if (n > buf.size) buf = buf.copyOf(maxOf(n, buf.size * 2))
        while (lim < n) {
            val read = stream.read(buf, lim, buf.size - lim)
            if (read < 0) {
                eof = true
                break
            }
            lim += read
        }
        return lim - pos
    }

    /** The byte [i] places after [pos], or -1 past the end of the file. */
    fun peek(i: Int): Int =
        if (lim - pos > i || fill(i + 1) > i) buf[pos + i].toInt() and 0xFF else -1

    fun ascii(from: Int, to: Int): String =
        String(buf, pos + from, to - from, StandardCharsets.ISO_8859_1)

    fun startsWith(prefix: ByteArray, ignoreCase: Boolean = false): Boolean {
        if (fill(prefix.size) < prefix.size) return false
        for (i in prefix.indices) {
            var b = buf[pos + i].toInt() and 0xFF
            if (ignoreCase && b in 'a'.code..'z'.code) b -= 32
            if (b != prefix[i].toInt()) return false
        }
        return true
    }

    /** Where [target] is, counting from [pos] and starting at [from]; -1 if not within [max] bytes. */
    fun indexOf(target: Int, from: Int, max: Int): Int {
        var i = from
        while (i < max) {
            val avail = fill(i + 1)
            if (avail <= i) return -1
            val end = pos + minOf(avail, max)
            var k = pos + i
            while (k < end) {
                if (buf[k].toInt() and 0xFF == target) return k - pos
                k++
            }
            i = k - pos
        }
        return -1
    }
}

/**
 * Reads a FictionBook once, as a stream, and writes out its text as XML that a strict parser takes,
 * keeping the pictures (`<binary>`) apart. Real books are large (tens of megabytes, almost all of
 * it base64) and often not well-formed: HTML entities, a stray `&` or `<`, unquoted or repeated
 * attributes, a prefix nobody declared, tags closed out of order. Those are mended here the way
 * a browser would. Returns null when the file is not one this can read byte by byte (UTF-16,
 * EBCDIC, no root element): the caller then uses the old way.
 */
internal class Fb2Prepass(private val limits: Fb2Limits) {

    class Result(
        val xml: Fb2ByteSink,
        /** Picture id → `data:` URI, only pictures the kept text shows. */
        val binaries: Map<String, String>,
        /** The text was cut at [Fb2Limits.maxTextBytes]: only the start of the book is there. */
        val truncated: Boolean
    )

    private class Attr {
        var nameStart = 0
        var nameEnd = 0
        var valueStart = 0
        var valueEnd = 0
        var fixedStart = 0
        var fixedEnd = 0
        var qname: String? = null
        var keep = false
    }

    /** A namespace declaration to write: from the tag ([attr] >= 0) or added here. */
    private class Decl(val prefix: String?, val attr: Int, val uri: String)

    private class Open(val name: String, val localLower: String, val prefixes: List<String>)

    private lateinit var input: Fb2Input
    private val out = Fb2ByteSink()
    private var charset: Charset = StandardCharsets.UTF_8
    private var charsetChosen = false
    private var isUtf8 = true
    private var utf8Bom = false
    private var declaredEncoding: String? = null
    /** What the written declaration names: the charset's canonical name, known to every parser. */
    private var outputEncoding: String? = null

    private val stack = ArrayList<Open>()
    private val bindings = HashMap<String, ArrayList<String>>()
    private val attrs = ArrayList<Attr>()
    private var attrCount = 0
    private var tagNameEnd = 0
    private var tagSelfClosing = false
    private val decls = ArrayList<Decl>()
    private val seenAttrs = HashSet<String>()
    private val values = Fb2Scratch()

    private val referenced = HashSet<String>()
    private val coverIds = HashSet<String>()
    private val binaries = LinkedHashMap<String, String>()
    private val binarySizes = HashMap<String, Int>()
    private var imageBytes = 0L
    private val base64 = Fb2Scratch()

    private var skipping = false
    private var truncated = false
    private val hardTextCap = limits.maxTextBytes + HARD_CAP_SLACK

    fun run(stream: InputStream): Result? {
        input = Fb2Input(stream)
        if (!readEncodingMark()) return null
        if (!prolog()) return null
        content()
        if (!skipping) closeTo(0)
        binaries.keys.retainAll(referenced)
        return Result(out, binaries, truncated)
    }

    // ---------------------------------------------------------------------------------------------
    // Encoding and prolog
    // ---------------------------------------------------------------------------------------------

    private fun readEncodingMark(): Boolean {
        val n = input.fill(4)
        fun at(i: Int) = if (i < n) input.buf[input.pos + i].toInt() and 0xFF else -1
        if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) {
            utf8Bom = true
            input.pos += 3
            return true
        }
        if ((at(0) == 0xFE && at(1) == 0xFF) || (at(0) == 0xFF && at(1) == 0xFE)) return false
        for (i in 0 until minOf(n, 4)) if (at(i) == 0) return false
        // "<?xm" in EBCDIC
        if (at(0) == 0x4C && at(1) == 0x6F && at(2) == 0xA7 && at(3) == 0x94) return false
        return true
    }

    /** Only ASCII-compatible encodings: the markup is read as single bytes. */
    private fun chooseCharset(): Boolean {
        if (charsetChosen) return true
        charsetChosen = true
        if (utf8Bom) {
            outputEncoding = "UTF-8"
            return true
        }
        val name = declaredEncoding ?: return true
        val upper = name.uppercase(Locale.ROOT)
        if (REJECTED_ENCODINGS.any { upper.contains(it) }) return false
        val cs = runCatching { Charset.forName(name) }.getOrNull()
        if (cs == null) {
            // Unknown here: the DOM parser gets the same name and decides (or the old way does).
            charset = StandardCharsets.ISO_8859_1
            isUtf8 = false
            outputEncoding = name
            return true
        }
        if (String(ASCII_PROBE, cs) != ASCII_PROBE_TEXT) return false
        charset = cs
        isUtf8 = cs == StandardCharsets.UTF_8
        outputEncoding = cs.name()
        return true
    }

    /** Skips what comes before the root element and writes the root's start tag. */
    private fun prolog(): Boolean {
        var sawDeclaration = false
        while (true) {
            if (!skipToLt()) return false
            val c1 = input.peek(1)
            when {
                c1 == Q_MARK -> {
                    val end = input.indexOf(GT, 2, MAX_TAG_BYTES)
                    if (end < 0) return false
                    if (!sawDeclaration) {
                        sawDeclaration = true
                        val text = input.ascii(2, end)
                        if (text.startsWith("xml", ignoreCase = true) &&
                            (text.length == 3 || !isNameChar(text[3].code))
                        ) {
                            declaredEncoding = ENCODING_REGEX.find(text)?.groupValues?.get(1)
                        }
                    }
                    input.pos += end + 1
                }
                c1 == BANG -> {
                    when {
                        input.startsWith(COMMENT_OPEN) -> if (!skipPast(COMMENT_CLOSE, 4)) return false
                        input.startsWith(DOCTYPE_OPEN, ignoreCase = true) -> if (!skipDoctype()) return false
                        else -> {
                            val end = input.indexOf(GT, 2, MAX_TAG_BYTES)
                            if (end < 0) return false
                            input.pos += end + 1
                        }
                    }
                }
                c1 == SLASH -> {
                    val end = input.indexOf(GT, 2, MAX_TAG_BYTES)
                    if (end < 0) return false
                    input.pos += end + 1
                }
                isNameStart(c1) -> {
                    val end = scanStartTag()
                    if (end == CUT_OFF) return false
                    if (end == NOT_A_TAG) {
                        input.pos++
                        continue
                    }
                    if (!chooseCharset()) return false
                    if (isBinaryTag()) {
                        binary(end)
                        continue
                    }
                    outputEncoding?.let { out.writeAscii("<?xml version=\"1.0\" encoding=\"$it\"?>\n") }
                    startElement(end, root = true)
                    return true
                }
                else -> input.pos++
            }
        }
    }

    /** Past a DOCTYPE, its internal subset included (quotes, brackets and comments respected). */
    private fun skipDoctype(): Boolean {
        var i = DOCTYPE_OPEN.size
        var quote = -1
        var depth = 0
        while (i <= MAX_DOCTYPE_BYTES) {
            val c = input.peek(i)
            if (c < 0) return false
            when {
                quote >= 0 -> if (c == quote) quote = -1
                c == DQUOTE || c == SQUOTE -> quote = c
                c == LBRACKET -> depth++
                c == RBRACKET -> if (depth > 0) depth--
                c == LT && depth > 0 && input.peek(i + 1) == BANG && input.peek(i + 2) == DASH &&
                    input.peek(i + 3) == DASH -> {
                    var k = i + 4
                    while (true) {
                        if (k > MAX_DOCTYPE_BYTES) return false
                        val d = input.peek(k)
                        if (d < 0) return false
                        if (d == DASH && input.peek(k + 1) == DASH && input.peek(k + 2) == GT) break
                        k++
                    }
                    i = k + 3
                    continue
                }
                c == GT && depth == 0 -> {
                    input.pos += i + 1
                    return true
                }
            }
            i++
        }
        return false
    }

    // ---------------------------------------------------------------------------------------------
    // Content
    // ---------------------------------------------------------------------------------------------

    private fun content() {
        while (true) {
            if (skipping) {
                skipForBinaries()
                return
            }
            if (!copyText()) return
            if (skipping) continue
            val inp = input
            when (inp.buf[inp.pos].toInt() and 0xFF) {
                LT -> markup()
                AMP -> {
                    inp.fill(MAX_REFERENCE_BYTES)
                    inp.pos += repairReference(inp.buf, inp.pos, inp.lim, inAttribute = false, out)
                }
                GT -> {
                    out.writeAscii("&gt;")
                    inp.pos++
                }
                // A control character that XML 1.0 does not allow.
                else -> inp.pos++
            }
        }
    }

    /** Copies text up to the next byte that needs care; false at the end of the file. */
    private fun copyText(): Boolean {
        val inp = input
        while (true) {
            if (inp.pos >= inp.lim && inp.fill(1) <= 0) return false
            val b = inp.buf
            val start = inp.pos
            val lim = inp.lim
            var p = start
            while (p < lim && !TEXT_SPECIAL[b[p].toInt() and 0xFF]) p++
            if (p > start) {
                out.write(b, start, p - start)
                inp.pos = p
                if (out.size >= hardTextCap) {
                    cutText()
                    return true
                }
            }
            if (p < lim) return true
        }
    }

    private fun markup() {
        val inp = input
        val c1 = inp.peek(1)
        when {
            c1 == SLASH -> endTag()
            c1 == BANG -> when {
                inp.startsWith(COMMENT_OPEN) -> skipPast(COMMENT_CLOSE, 4)
                inp.startsWith(CDATA_OPEN) -> cdata()
                else -> skipBogusMarkup()
            }
            c1 == Q_MARK -> skipBogusMarkup()
            isNameStart(c1) -> {
                val end = scanStartTag()
                when {
                    end == NOT_A_TAG -> lessThanAsText()
                    // The file ends inside the tag: the rest is dropped.
                    end == CUT_OFF -> inp.pos = inp.lim
                    isBinaryTag() -> binary(end)
                    else -> startElement(end, root = false)
                }
            }
            else -> lessThanAsText()
        }
    }

    private fun lessThanAsText() {
        out.writeAscii("&lt;")
        input.pos++
    }

    /** `<!…>` that is not a comment nor CDATA, and processing instructions: dropped up to '>'. */
    private fun skipBogusMarkup() {
        val end = input.indexOf(GT, 2, MAX_TAG_BYTES)
        if (end < 0) lessThanAsText() else input.pos += end + 1
    }

    private fun cdata() {
        val inp = input
        inp.pos += CDATA_OPEN.size
        while (true) {
            if (inp.pos >= inp.lim && inp.fill(1) <= 0) return
            val c = inp.buf[inp.pos].toInt() and 0xFF
            if (c == RBRACKET && inp.peek(1) == RBRACKET && inp.peek(2) == GT) {
                inp.pos += 3
                return
            }
            when {
                c == LT -> out.writeAscii("&lt;")
                c == AMP -> out.writeAscii("&amp;")
                c == GT -> out.writeAscii("&gt;")
                c < 0x20 && !WHITESPACE[c] -> {}
                else -> out.write(c)
            }
            inp.pos++
            if (out.size >= hardTextCap) {
                cutText()
                return
            }
        }
    }

    /** Past [seq], looking from [from] bytes after [Fb2Input.pos]; false (all consumed) at the end. */
    private fun skipPast(seq: ByteArray, from: Int): Boolean {
        val inp = input
        var start = from
        while (true) {
            val avail = inp.fill(start + seq.size)
            if (avail < start + seq.size) {
                inp.pos = inp.lim
                return false
            }
            val b = inp.buf
            val last = inp.lim - seq.size
            var k = inp.pos + start
            while (k <= last) {
                var match = true
                for (j in seq.indices) {
                    if (b[k + j] != seq[j]) {
                        match = false
                        break
                    }
                }
                if (match) {
                    inp.pos = k + seq.size
                    return true
                }
                k++
            }
            // Keep the tail that could start a match.
            inp.pos = inp.lim - (seq.size - 1)
            start = 0
        }
    }

    private fun skipToLt(): Boolean {
        val inp = input
        while (true) {
            if (inp.pos >= inp.lim && inp.fill(1) <= 0) return false
            val b = inp.buf
            var p = inp.pos
            val lim = inp.lim
            while (p < lim && b[p].toInt() != LT) p++
            inp.pos = p
            if (p < lim) return true
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tags
    // ---------------------------------------------------------------------------------------------

    /**
     * Reads the start tag at [Fb2Input.pos] into [tagNameEnd], [attrs] and [tagSelfClosing] without
     * consuming it. Returns its length, [NOT_A_TAG] (the '<' is text) or [CUT_OFF].
     */
    private fun scanStartTag(): Int {
        val inp = input
        var i = 1
        while (isNameChar(inp.peek(i))) {
            i++
            if (i > MAX_NAME_BYTES + 1) return NOT_A_TAG
        }
        tagNameEnd = i
        attrCount = 0
        tagSelfClosing = false
        while (true) {
            if (i > MAX_TAG_BYTES) return NOT_A_TAG
            val c = inp.peek(i)
            when {
                c < 0 -> return CUT_OFF
                c == GT -> return i + 1
                // An unclosed tag: it ends where the next one starts.
                c == LT -> return i
                c == SLASH -> {
                    if (inp.peek(i + 1) == GT) {
                        tagSelfClosing = true
                        return i + 2
                    }
                    i++
                }
                WHITESPACE[c] -> i++
                NAME_START[c] -> {
                    val nameStart = i
                    while (i <= MAX_TAG_BYTES && isNameChar(inp.peek(i))) i++
                    val nameEnd = i
                    var j = i
                    while (j <= MAX_TAG_BYTES && isWhitespace(inp.peek(j))) j++
                    // An attribute with no value is dropped.
                    if (inp.peek(j) != EQUALS) continue
                    j++
                    while (j <= MAX_TAG_BYTES && isWhitespace(inp.peek(j))) j++
                    val quote = inp.peek(j)
                    if (quote == DQUOTE || quote == SQUOTE) {
                        var k = j + 1
                        while (true) {
                            if (k > MAX_TAG_BYTES) return NOT_A_TAG
                            val d = inp.peek(k)
                            if (d < 0) return CUT_OFF
                            if (d == quote) break
                            k++
                        }
                        addAttr(nameStart, nameEnd, j + 1, k)
                        i = k + 1
                    } else {
                        var k = j
                        while (true) {
                            if (k > MAX_TAG_BYTES) return NOT_A_TAG
                            val d = inp.peek(k)
                            if (d < 0 || WHITESPACE[d] || d == GT || d == LT) break
                            k++
                        }
                        var valueEnd = k
                        // <image l:href=#a.jpg/>: the slash closes the tag.
                        if (valueEnd > j && inp.peek(valueEnd - 1) == SLASH && inp.peek(k) == GT) valueEnd--
                        addAttr(nameStart, nameEnd, j, valueEnd)
                        i = valueEnd
                    }
                }
                // A stray character between attributes.
                else -> i++
            }
        }
    }

    private fun addAttr(nameStart: Int, nameEnd: Int, valueStart: Int, valueEnd: Int) {
        if (attrCount == attrs.size) attrs += Attr()
        val a = attrs[attrCount++]
        a.nameStart = nameStart
        a.nameEnd = nameEnd
        a.valueStart = valueStart
        a.valueEnd = valueEnd
        a.qname = null
        a.keep = false
    }

    private fun isBinaryTag(): Boolean =
        localPart(fixQName(input.ascii(1, tagNameEnd))).equals("binary", ignoreCase = true)

    private fun startElement(end: Int, root: Boolean) {
        val inp = input
        var qname = fixQName(inp.ascii(1, tagNameEnd))
        var prefix = prefixOf(qname)
        if (prefix == "xmlns") {
            qname = qname.substring(6)
            prefix = null
        }
        val localLower = localPart(qname).lowercase(Locale.ROOT)
        if (!root) {
            if (out.size >= limits.maxTextBytes) {
                inp.pos += end
                truncate()
                return
            }
            if (localLower in BLOCKS) endOpenParagraph()
            // Deeper than any real book: dropped, so the DOM and the renderer do not recurse that far.
            // A paragraph gets one more level, so its text is still shown.
            if (stack.size >= (if (localLower in PARAGRAPHS) MAX_DEPTH + 1 else MAX_DEPTH)) {
                inp.pos += end
                return
            }
        }

        values.reset()
        for (n in 0 until attrCount) {
            val a = attrs[n]
            a.fixedStart = values.len
            repairValue(a.valueStart, a.valueEnd, values)
            a.fixedEnd = values.len
        }
        decls.clear()
        var hasDefault = false
        for (n in 0 until attrCount) {
            val a = attrs[n]
            val name = inp.ascii(a.nameStart, a.nameEnd).trimStart(':')
            if (name.isEmpty()) continue
            if (name == "xmlns") {
                if (hasDefault) continue
                val uri = valueString(a)
                if (uri == XML_NS || uri == XMLNS_NS) continue
                hasDefault = true
                decls += Decl(null, n, uri)
            } else if (name.startsWith("xmlns:")) {
                val p = fixPrefix(name.substring(6)) ?: continue
                if (p == "xml" || p == "xmlns" || decls.any { it.prefix == p }) continue
                val uri = valueString(a)
                if (uri.isEmpty() || uri == XML_NS || uri == XMLNS_NS) continue
                decls += Decl(p, n, uri)
            } else {
                a.qname = fixQName(name)
            }
        }
        // They apply to this element's own names.
        for (d in decls) d.prefix?.let { bind(it, d.uri) }
        if (prefix != null && prefix != "xml" && resolve(prefix) == null) declare(prefix)
        seenAttrs.clear()
        for (n in 0 until attrCount) {
            val a = attrs[n]
            val q = a.qname ?: continue
            val p = prefixOf(q)
            val key = if (p == null) {
                q
            } else {
                if (p != "xml" && resolve(p) == null) declare(p)
                val uri = if (p == "xml") XML_NS else resolve(p)
                "{$uri}" + localPart(q)
            }
            a.keep = seenAttrs.add(key)
        }

        out.write(LT)
        out.writeAscii(qname)
        for (d in decls) {
            out.writeAscii(if (d.prefix == null) " xmlns=\"" else " xmlns:${d.prefix}=\"")
            if (d.attr >= 0) writeValue(attrs[d.attr]) else out.writeAscii(d.uri)
            out.write(DQUOTE)
        }
        for (n in 0 until attrCount) {
            val a = attrs[n]
            if (!a.keep) continue
            out.write(SPACE)
            out.writeAscii(a.qname!!)
            out.write(EQUALS)
            out.write(DQUOTE)
            writeValue(a)
            out.write(DQUOTE)
        }
        val empty = !root && (tagSelfClosing || localLower in VOID)
        out.writeAscii(if (empty) "/>" else ">")

        if (localLower == "image") noteImage()
        inp.pos += end
        val bound = if (decls.isEmpty()) emptyList() else decls.mapNotNull { it.prefix }
        if (empty) unbind(bound) else stack += Open(qname, localLower, bound)
    }

    private fun declare(prefix: String) {
        val uri = if (prefix == "l" || prefix == "xlink") XLINK_NS else "urn:x-openmanager:$prefix"
        decls += Decl(prefix, -1, uri)
        bind(prefix, uri)
    }

    private fun bind(prefix: String, uri: String) {
        bindings.getOrPut(prefix) { ArrayList(2) }.add(uri)
    }

    private fun unbind(prefixes: List<String>) {
        for (p in prefixes) {
            val list = bindings[p] ?: continue
            if (list.isNotEmpty()) list.removeAt(list.size - 1)
        }
    }

    private fun resolve(prefix: String): String? = bindings[prefix]?.lastOrNull()

    /** Every picture an `<image>` of the kept text shows, the cover's apart. */
    private fun noteImage() {
        val inCover = stack.any { it.localLower == "coverpage" }
        for (n in 0 until attrCount) {
            val a = attrs[n]
            val q = a.qname ?: continue
            if (!a.keep || !localPart(q).equals("href", ignoreCase = true)) continue
            val id = valueString(a).removePrefix("#").trim()
            if (id.isEmpty()) continue
            referenced += id
            if (inCover) coverIds += id
        }
    }

    private fun endTag() {
        val inp = input
        if (!isNameStart(inp.peek(2))) {
            lessThanAsText()
            return
        }
        var i = 2
        while (isNameChar(inp.peek(i))) {
            i++
            if (i > MAX_NAME_BYTES + 2) {
                lessThanAsText()
                return
            }
        }
        val raw = inp.ascii(2, i)
        while (true) {
            val c = inp.peek(i)
            if (c < 0 || c == LT) break
            i++
            if (c == GT || i > MAX_TAG_BYTES) break
        }
        inp.pos += i
        closeElement(raw)
    }

    /** The open element [raw] names, or the nearest one with that name in another case; strays are dropped. */
    private fun closeElement(raw: String) {
        var name = fixQName(raw)
        if (name.startsWith("xmlns:")) name = name.substring(6)
        var k = stack.indexOfLast { it.name == name }
        if (k < 0) k = stack.indexOfLast { it.name.equals(name, ignoreCase = true) }
        if (k < 0) {
            val local = localPart(name).lowercase(Locale.ROOT)
            k = stack.indexOfLast { it.localLower == local }
        }
        if (k < 0) return
        // The root stays open to the end of the file: a book can go on after a stray </FictionBook>.
        closeTo(maxOf(k, 1))
    }

    /** Ends the elements above [depth]: they are closed in the output. */
    private fun closeTo(depth: Int) {
        while (stack.size > depth) {
            val open = stack.removeAt(stack.size - 1)
            out.write(LT)
            out.write(SLASH)
            out.writeAscii(open.name)
            out.write(GT)
            unbind(open.prefixes)
        }
    }

    /** A block inside an open `<p>` (FB2 paragraphs hold only inline markup) ends that paragraph. */
    private fun endOpenParagraph() {
        var k = stack.size - 1
        while (k > 0 && stack[k].localLower in INLINE) k--
        if (k > 0 && stack[k].localLower in PARAGRAPHS) closeTo(k)
    }

    private fun truncate() {
        closeTo(0)
        skipping = true
        truncated = true
    }

    /** One text run is past the hard cap: the cut ends a whole character. */
    private fun cutText() {
        if (isUtf8) {
            while (true) {
                val c = input.peek(0)
                if (c < 0 || c and 0xC0 != 0x80) break
                out.write(c)
                input.pos++
            }
        }
        truncate()
    }

    // ---------------------------------------------------------------------------------------------
    // Values and references
    // ---------------------------------------------------------------------------------------------

    private fun repairValue(start: Int, end: Int, dst: Fb2Out) {
        val b = input.buf
        val limit = input.pos + end
        var p = input.pos + start
        while (p < limit) {
            val c = b[p].toInt() and 0xFF
            when {
                c == AMP -> {
                    p += repairReference(b, p, limit, inAttribute = true, dst)
                    continue
                }
                c == LT -> dst.writeAscii("&lt;")
                c == DQUOTE -> dst.writeAscii("&quot;")
                c < 0x20 && !WHITESPACE[c] -> {}
                else -> dst.write(c)
            }
            p++
        }
    }

    private fun writeValue(a: Attr) {
        out.write(values.bytes, a.fixedStart, a.fixedEnd - a.fixedStart)
    }

    /** A repaired value as the DOM will read it. */
    private fun valueString(a: Attr): String {
        val raw = String(values.bytes, a.fixedStart, a.fixedEnd - a.fixedStart, charset)
        return unescapeXml(raw.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '))
    }

    // ---------------------------------------------------------------------------------------------
    // Pictures
    // ---------------------------------------------------------------------------------------------

    /** The `<binary>` whose start tag is [end] bytes long: its base64 is kept, never written. */
    private fun binary(end: Int) {
        val inp = input
        values.reset()
        var id = ""
        var type = ""
        for (n in 0 until attrCount) {
            val a = attrs[n]
            val local = localPart(fixQName(inp.ascii(a.nameStart, a.nameEnd))).lowercase(Locale.ROOT)
            if (local != "id" && local != "content-type") continue
            a.fixedStart = values.len
            repairValue(a.valueStart, a.valueEnd, values)
            a.fixedEnd = values.len
            if (local == "id" && id.isEmpty()) id = valueString(a).trim()
            if (local == "content-type" && type.isEmpty()) type = valueString(a)
        }
        val selfClosing = tagSelfClosing
        inp.pos += end
        if (selfClosing) return
        val priority = priority(id)
        var keep = id.isNotEmpty() && !binaries.containsKey(id) && (!skipping || priority > 0) &&
            mayFit(priority)
        base64.reset()
        if (keep) base64.writeAscii("data:" + sanitizeDataUriType(type) + ";base64,")
        val prefixLen = base64.len
        while (true) {
            // Cut off inside the picture: it is dropped.
            if (inp.pos >= inp.lim && inp.fill(1) <= 0) return
            val b = inp.buf
            var p = inp.pos
            val lim = inp.lim
            while (p < lim) {
                val c = b[p].toInt() and 0xFF
                if (c == LT) break
                if (keep && BASE64[c]) {
                    val run = p
                    p++
                    while (p < lim && BASE64[b[p].toInt() and 0xFF]) p++
                    base64.write(b, run, p - run)
                } else {
                    p++
                }
            }
            inp.pos = p
            if (keep && (base64.len - prefixLen).toLong() * 3 / 4 > limits.maxSingleImageBytes) {
                keep = false
                base64.reset()
            }
            if (p < lim) break
        }
        skipBinaryEndTag()
        if (keep) store(id, priority, prefixLen)
    }

    private fun skipBinaryEndTag() {
        val inp = input
        if (inp.peek(1) != SLASH) return
        var i = 2
        while (isNameChar(inp.peek(i))) {
            i++
            if (i > MAX_NAME_BYTES + 2) return
        }
        if (!localPart(inp.ascii(2, i)).equals("binary", ignoreCase = true)) return
        while (i <= MAX_TAG_BYTES && isWhitespace(inp.peek(i))) i++
        if (inp.peek(i) == GT) inp.pos += i + 1
    }

    /** 2 for the cover, 1 for a picture the text shows, 0 for one not shown (yet). */
    private fun priority(id: String): Int = when (id) {
        in coverIds -> 2
        in referenced -> 1
        else -> 0
    }

    private fun mayFit(priority: Int): Boolean =
        (binaries.size < limits.maxImages && imageBytes < limits.maxTotalImageBytes) ||
            lowestBelow(priority) != null

    /** The picture to give up first for one of [priority]: the least wanted, the latest of those. */
    private fun lowestBelow(priority: Int): String? {
        var best: String? = null
        var bestPriority = priority
        for (key in binaries.keys) {
            val p = priority(key)
            if (p >= priority) continue
            if (best == null || p <= bestPriority) {
                best = key
                bestPriority = p
            }
        }
        return best
    }

    private fun store(id: String, priority: Int, prefixLen: Int) {
        val bytes = ((base64.len - prefixLen).toLong() * 3 / 4).toInt()
        if (bytes <= 0) return
        while (binaries.size >= limits.maxImages || imageBytes + bytes > limits.maxTotalImageBytes) {
            val victim = lowestBelow(priority) ?: return
            binaries.remove(victim)
            imageBytes -= binarySizes.remove(victim) ?: 0
        }
        binaries[id] = String(base64.bytes, 0, base64.len, StandardCharsets.ISO_8859_1)
        binarySizes[id] = bytes
        imageBytes += bytes
    }

    /** After the text was cut: only the pictures of the kept part are still wanted. */
    private fun skipForBinaries() {
        val inp = input
        while (skipToLt()) {
            val c1 = inp.peek(1)
            if (c1 == BANG && inp.startsWith(COMMENT_OPEN)) {
                if (!skipPast(COMMENT_CLOSE, 4)) return
                continue
            }
            if (isNameStart(c1)) {
                var i = 1
                while (isNameChar(inp.peek(i)) && i <= MAX_NAME_BYTES) i++
                if (localPart(inp.ascii(1, i)).equals("binary", ignoreCase = true)) {
                    val end = scanStartTag()
                    if (end == CUT_OFF) return
                    if (end > 0) {
                        binary(end)
                        continue
                    }
                }
            }
            inp.pos++
        }
    }

    internal companion object {
        const val NOT_A_TAG = -1
        const val CUT_OFF = -2
        private const val MAX_NAME_BYTES = 256
        private const val MAX_TAG_BYTES = 1024 * 1024
        private const val MAX_DOCTYPE_BYTES = 1024 * 1024
        private const val MAX_REFERENCE_BYTES = 48
        private const val MAX_ENTITY_NAME = 32
        private const val MAX_DEPTH = 200
        private const val HARD_CAP_SLACK = 1024L * 1024

        private const val LT = '<'.code
        private const val GT = '>'.code
        private const val AMP = '&'.code
        private const val SLASH = '/'.code
        private const val BANG = '!'.code
        private const val Q_MARK = '?'.code
        private const val DQUOTE = '"'.code
        private const val SQUOTE = '\''.code
        private const val EQUALS = '='.code
        private const val SPACE = ' '.code
        private const val DASH = '-'.code
        private const val LBRACKET = '['.code
        private const val RBRACKET = ']'.code
        private const val SEMICOLON = ';'.code
        private const val HASH = '#'.code

        const val XML_NS = "http://www.w3.org/XML/1998/namespace"
        const val XMLNS_NS = "http://www.w3.org/2000/xmlns/"
        const val XLINK_NS = "http://www.w3.org/1999/xlink"

        private val COMMENT_OPEN = "<!--".toByteArray(StandardCharsets.US_ASCII)
        private val COMMENT_CLOSE = "-->".toByteArray(StandardCharsets.US_ASCII)
        private val CDATA_OPEN = "<![CDATA[".toByteArray(StandardCharsets.US_ASCII)
        private val DOCTYPE_OPEN = "<!DOCTYPE".toByteArray(StandardCharsets.US_ASCII)

        private val ENCODING_REGEX = Regex("""encoding\s*=\s*["']([A-Za-z][A-Za-z0-9._-]*)["']""")
        private val REJECTED_ENCODINGS =
            listOf("UTF-16", "UTF16", "UTF-32", "UTF32", "UCS", "UTF-7", "UTF7", "2022", "HZ", "UNICODE")
        private const val ASCII_PROBE_TEXT =
            "\t\n\r <>&\"'=/?!;#:_-.[]ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val ASCII_PROBE = ASCII_PROBE_TEXT.toByteArray(StandardCharsets.US_ASCII)

        private val BLOCKS = setOf(
            "p", "v", "subtitle", "text-author", "section", "title", "epigraph", "poem", "stanza",
            "cite", "table", "tr", "annotation", "body"
        )
        private val PARAGRAPHS = setOf("p", "v", "subtitle", "text-author")
        private val INLINE = setOf(
            "emphasis", "strong", "style", "a", "strikethrough", "sub", "sup", "code", "em", "b", "i",
            "u", "s", "span", "font", "small", "big"
        )
        /** Never hold anything, even when the book forgets the slash. */
        private val VOID = setOf("image", "empty-line", "br", "hr", "img")

        private val WHITESPACE = BooleanArray(256).apply {
            for (c in " \t\n\r") this[c.code] = true
        }
        private val NAME_START = BooleanArray(256).apply {
            for (c in 'A'..'Z') this[c.code] = true
            for (c in 'a'..'z') this[c.code] = true
            this['_'.code] = true
            this[':'.code] = true
        }
        private val NAME_CHAR = NAME_START.copyOf().apply {
            for (c in '0'..'9') this[c.code] = true
            this['.'.code] = true
            this['-'.code] = true
        }
        private val BASE64 = BooleanArray(256).apply {
            for (c in 'A'..'Z') this[c.code] = true
            for (c in 'a'..'z') this[c.code] = true
            for (c in '0'..'9') this[c.code] = true
            this['+'.code] = true
            this['/'.code] = true
            this['='.code] = true
        }
        /** Text bytes the copy loop stops at: markup, references, and controls XML forbids. */
        private val TEXT_SPECIAL = BooleanArray(256).apply {
            for (c in 0 until 0x20) this[c] = !WHITESPACE[c]
            this[LT] = true
            this[AMP] = true
            this[GT] = true
        }

        private fun isNameStart(c: Int) = c >= 0 && NAME_START[c]
        private fun isNameChar(c: Int) = c >= 0 && NAME_CHAR[c]
        private fun isWhitespace(c: Int) = c >= 0 && WHITESPACE[c]

        private fun prefixOf(qname: String): String? {
            val i = qname.indexOf(':')
            return if (i < 0) null else qname.substring(0, i)
        }

        private fun localPart(qname: String): String = qname.substring(qname.indexOf(':') + 1)

        /** A name a namespace-aware parser takes: at most one ':', each side an NCName. */
        fun fixQName(raw: String): String {
            val s = raw.trimStart(':')
            if (s.isEmpty()) return "_"
            val colon = s.indexOf(':')
            if (colon < 0) return ncName(s)
            val prefix = s.substring(0, colon)
            val local = s.substring(colon + 1).replace(':', '_')
            if (local.isEmpty()) return ncName(prefix)
            return ncName(prefix) + ":" + ncName(local)
        }

        private fun fixPrefix(raw: String): String? =
            if (raw.isEmpty()) null else ncName(raw.replace(':', '_'))

        private fun ncName(s: String): String {
            val c = s[0]
            return if (c in 'a'..'z' || c in 'A'..'Z' || c == '_') s else "_$s"
        }

        /**
         * The reference at [at] (an '&') as XML 1.0 takes it: HTML names become numbers, a bare
         * '&' becomes `&amp;`, an impossible character goes. Returns how many bytes it used.
         */
        fun repairReference(src: ByteArray, at: Int, limit: Int, inAttribute: Boolean, dst: Fb2Out): Int {
            var i = at + 1
            if (i < limit && src[i].toInt() == HASH) {
                i++
                val hex = i < limit && (src[i].toInt() == 'x'.code || src[i].toInt() == 'X'.code)
                if (hex) i++
                val digits = i
                var code = 0L
                while (i < limit) {
                    val d = digitValue(src[i].toInt(), hex)
                    if (d < 0) break
                    if (code <= 0x10FFFF) code = code * (if (hex) 16 else 10) + d
                    i++
                }
                if (i == digits) {
                    dst.writeAscii("&amp;")
                    return 1
                }
                if (i < limit && src[i].toInt() == SEMICOLON) i++
                val c = if (code in 0x80L..0x9FL) WINDOWS_1252_C1[(code - 0x80).toInt()].toLong() else code
                if (isXmlChar(c)) dst.writeAscii("&#$c;")
                return i - at
            }
            val nameStart = i
            while (i < limit && i - nameStart <= MAX_ENTITY_NAME && isAsciiLetterOrDigit(src[i].toInt())) i++
            val nameLen = i - nameStart
            if (nameLen == 0 || nameLen > MAX_ENTITY_NAME || !isAsciiLetter(src[nameStart].toInt())) {
                dst.writeAscii("&amp;")
                return 1
            }
            val name = String(src, nameStart, nameLen, StandardCharsets.ISO_8859_1)
            val semicolon = i < limit && src[i].toInt() == SEMICOLON
            if (semicolon && name in PREDEFINED) {
                dst.writeAscii("&$name;")
                return i + 1 - at
            }
            val code = Fb2Entities.codeOf(name)
            // In a value, "&copy=1" is part of a URL, not ©.
            if (code == null || (!semicolon && inAttribute && i < limit && src[i].toInt() == EQUALS)) {
                dst.writeAscii("&amp;")
                return 1
            }
            dst.writeAscii("&#$code;")
            return (if (semicolon) i + 1 else i) - at
        }

        private val PREDEFINED = setOf("lt", "gt", "amp", "quot", "apos")

        /** What HTML shows for `&#128;`…`&#159;`: the windows-1252 characters. */
        private val WINDOWS_1252_C1 = intArrayOf(
            0x20AC, 0x81, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021,
            0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x8D, 0x017D, 0x8F,
            0x90, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014,
            0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x9D, 0x017E, 0x0178
        )

        private fun digitValue(c: Int, hex: Boolean): Int = when (c) {
            in '0'.code..'9'.code -> c - '0'.code
            in 'a'.code..'f'.code -> if (hex) c - 'a'.code + 10 else -1
            in 'A'.code..'F'.code -> if (hex) c - 'A'.code + 10 else -1
            else -> -1
        }

        private fun isAsciiLetter(c: Int) = c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code
        private fun isAsciiLetterOrDigit(c: Int) = isAsciiLetter(c) || c in '0'.code..'9'.code

        private fun isXmlChar(c: Long): Boolean =
            c == 0x9L || c == 0xAL || c == 0xDL || c in 0x20L..0xD7FFL || c in 0xE000L..0xFFFDL ||
                c in 0x10000L..0x10FFFFL

        /** The five XML entities and decimal references: all a repaired value can hold. */
        fun unescapeXml(s: String): String {
            if (s.indexOf('&') < 0) return s
            val sb = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '&') {
                    val semi = s.indexOf(';', i + 1)
                    if (semi > i) {
                        val body = s.substring(i + 1, semi)
                        val decoded: String? = when {
                            body == "lt" -> "<"
                            body == "gt" -> ">"
                            body == "amp" -> "&"
                            body == "quot" -> "\""
                            body == "apos" -> "'"
                            body.startsWith("#") -> body.substring(1).toIntOrNull()
                                ?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) }
                            else -> null
                        }
                        if (decoded != null) {
                            sb.append(decoded)
                            i = semi + 1
                            continue
                        }
                    }
                }
                sb.append(c)
                i++
            }
            return sb.toString()
        }
    }
}

/** A `data:` URI's type as the page may hold it: no quote or space can end the attribute. */
internal fun sanitizeDataUriType(raw: String): String {
    val t = raw.trim().lowercase(Locale.ROOT).filter {
        it in 'a'..'z' || it in '0'..'9' || it == '/' || it == '+' || it == '-' || it == '.'
    }
    val slash = t.indexOf('/')
    return if (slash > 0 && slash < t.length - 1 && t.indexOf('/', slash + 1) < 0) t else "image/jpeg"
}

/** HTML's named characters that books use, for parsers that only know XML's five. */
internal object Fb2Entities {
    private val table: Map<String, Int> by lazy {
        val map = HashMap<String, Int>(512)
        // Latin-1, in order from 160.
        var code = 160
        for (name in (
            "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg " +
                "plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 " +
                "iquest Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml " +
                "Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash " +
                "Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml aring " +
                "aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve " +
                "oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
            ).split(' ')
        ) {
            map[name] = code++
        }
        val pairs = (
            "quot 34 amp 38 apos 39 lt 60 gt 62 QUOT 34 AMP 38 LT 60 GT 62 COPY 169 REG 174 " +
                "OElig 338 oelig 339 Scaron 352 scaron 353 Yuml 376 fnof 402 circ 710 tilde 732 " +
                "Alpha 913 Beta 914 Gamma 915 Delta 916 Epsilon 917 Zeta 918 Eta 919 Theta 920 " +
                "Iota 921 Kappa 922 Lambda 923 Mu 924 Nu 925 Xi 926 Omicron 927 Pi 928 Rho 929 " +
                "Sigma 931 Tau 932 Upsilon 933 Phi 934 Chi 935 Psi 936 Omega 937 alpha 945 beta 946 " +
                "gamma 947 delta 948 epsilon 949 zeta 950 eta 951 theta 952 iota 953 kappa 954 " +
                "lambda 955 mu 956 nu 957 xi 958 omicron 959 pi 960 rho 961 sigmaf 962 sigma 963 " +
                "tau 964 upsilon 965 phi 966 chi 967 psi 968 omega 969 thetasym 977 upsih 978 piv 982 " +
                "ensp 8194 emsp 8195 thinsp 8201 zwnj 8204 zwj 8205 lrm 8206 rlm 8207 hyphen 8208 " +
                "ndash 8211 mdash 8212 horbar 8213 lsquo 8216 rsquo 8217 sbquo 8218 ldquo 8220 " +
                "rdquo 8221 bdquo 8222 dagger 8224 Dagger 8225 bull 8226 hellip 8230 permil 8240 " +
                "prime 8242 Prime 8243 lsaquo 8249 rsaquo 8250 oline 8254 frasl 8260 euro 8364 " +
                "image 8465 weierp 8472 real 8476 trade 8482 numero 8470 alefsym 8501 larr 8592 " +
                "uarr 8593 rarr 8594 darr 8595 harr 8596 crarr 8629 lArr 8656 uArr 8657 rArr 8658 " +
                "dArr 8659 hArr 8660 forall 8704 part 8706 exist 8707 empty 8709 nabla 8711 isin 8712 " +
                "notin 8713 ni 8715 prod 8719 sum 8721 minus 8722 lowast 8727 radic 8730 prop 8733 " +
                "infin 8734 ang 8736 and 8743 or 8744 cap 8745 cup 8746 int 8747 there4 8756 sim 8764 " +
                "cong 8773 asymp 8776 ne 8800 equiv 8801 le 8804 ge 8805 sub 8834 sup 8835 nsub 8836 " +
                "sube 8838 supe 8839 oplus 8853 otimes 8855 perp 8869 sdot 8901 lceil 8968 " +
                "rceil 8969 lfloor 8970 rfloor 8971 lang 10216 rang 10217 loz 9674 spades 9824 " +
                "clubs 9827 hearts 9829 diams 9830 starf 9733 star 9734 female 9792 male 9794 " +
                "flat 9837 natural 9838 sharp 9839 check 10003 cross 10007"
            ).split(' ')
        var i = 0
        while (i + 1 < pairs.size) {
            map[pairs[i]] = pairs[i + 1].toInt()
            i += 2
        }
        map
    }

    fun codeOf(name: String): Int? = table[name]
}
