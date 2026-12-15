/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.html

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin MHTML (.mht / .mhtm / .mhtml) parser that unpacks `multipart/related` web
 * archives, decodes `quoted-printable` / `base64` parts using their declared charset, and
 * inlines subresources (`cid:` and `Content-Location`) as `data:` URIs for WebView rendering.
 */
object MhtmlParser {

    data class MhtmlDocument(
        val html: String,
        val baseUrl: String?,
        val title: String?
    )

    private data class MimePart(
        val mimeType: String,
        val charset: String?,
        val transferEncoding: String,
        val contentLocation: String?,
        val contentId: String?,
        val bodyBytes: ByteArray
    )

    private const val MAX_INLINE_RESOURCE_BYTES = 4 * 1024 * 1024
    private const val MAX_TOTAL_INLINE_BYTES = 16 * 1024 * 1024

    fun parse(rawBytes: ByteArray): MhtmlDocument {
        val startOffset = skipUtf8Bom(rawBytes)
        val headerSplit = findHeaderBodySplit(rawBytes, startOffset)
        val topHeaders = if (headerSplit != null) {
            parseHeaders(String(rawBytes, startOffset, headerSplit.first - startOffset, StandardCharsets.ISO_8859_1))
        } else {
            emptyMap()
        }
        val bodyStart = headerSplit?.second ?: startOffset

        val contentTypeRaw = topHeaders["content-type"].orEmpty()
        val boundary = extractParam(contentTypeRaw, "boundary")?.trim()
        val subjectTitle = topHeaders["subject"]?.trim()?.takeIf { it.isNotEmpty() }

        val parts = if (!boundary.isNullOrEmpty()) {
            splitMultipartParts(rawBytes, bodyStart, boundary)
        } else {
            listOf(
                MimePart(
                    mimeType = extractMimeType(contentTypeRaw).ifEmpty { "text/html" },
                    charset = extractParam(contentTypeRaw, "charset"),
                    transferEncoding = topHeaders["content-transfer-encoding"].orEmpty().lowercase(),
                    contentLocation = topHeaders["content-location"]?.trim(),
                    contentId = topHeaders["content-id"]?.trim(),
                    bodyBytes = rawBytes.copyOfRange(bodyStart, rawBytes.size)
                )
            )
        }

        val mainPart = parts.firstOrNull {
            it.mimeType == "text/html" || it.mimeType == "application/xhtml+xml"
        } ?: parts.firstOrNull { it.mimeType.startsWith("text/") }
            ?: throw IllegalArgumentException("No HTML or text part found in MHTML archive")

        val decodedMainBytes = decodeTransferEncoding(mainPart.bodyBytes, mainPart.transferEncoding)
        val charset = resolveCharset(mainPart.charset ?: extractParam(contentTypeRaw, "charset"))
        var html = String(decodedMainBytes, charset)
        if (mainPart.mimeType == "text/plain") {
            html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body><pre>${escapeHtml(html)}</pre></body></html>"
        }

        val resourceMap = HashMap<String, String>()
        val basenameCounts = HashMap<String, Int>()
        val basenameTargets = HashMap<String, String>()
        var totalInlined = 0

        for (part in parts) {
            if (part === mainPart) continue
            val decoded = decodeTransferEncoding(part.bodyBytes, part.transferEncoding)
            if (decoded.isEmpty() || decoded.size > MAX_INLINE_RESOURCE_BYTES) continue
            if (totalInlined + decoded.size > MAX_TOTAL_INLINE_BYTES) continue
            totalInlined += decoded.size

            val mime = part.mimeType.ifEmpty { "application/octet-stream" }
            val dataUri = "data:$mime;base64,${encodeBase64(decoded)}"

            part.contentId?.let { rawCid ->
                val cleanCid = rawCid.trim().removePrefix("<").removeSuffix(">")
                if (cleanCid.isNotEmpty()) {
                    resourceMap["cid:$cleanCid"] = dataUri
                    resourceMap[cleanCid] = dataUri
                }
            }
            part.contentLocation?.trim()?.takeIf { it.isNotEmpty() }?.let { loc ->
                resourceMap[loc] = dataUri
                val noFrag = loc.substringBefore('#')
                resourceMap[noFrag] = dataUri
                val noQuery = noFrag.substringBefore('?')
                if (noQuery !in resourceMap) resourceMap[noQuery] = dataUri
                val baseName = noQuery.substringAfterLast('/')
                if (baseName.isNotEmpty()) {
                    basenameCounts[baseName] = (basenameCounts[baseName] ?: 0) + 1
                    basenameTargets[baseName] = dataUri
                }
            }
        }
        for ((name, count) in basenameCounts) {
            if (count == 1) {
                basenameTargets[name]?.let { if (name !in resourceMap) resourceMap[name] = it }
            }
        }

        if (resourceMap.isNotEmpty()) {
            html = rewriteResourceReferences(html, resourceMap)
        }

        return MhtmlDocument(
            html = html,
            baseUrl = mainPart.contentLocation?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) },
            title = subjectTitle
        )
    }

    private fun skipUtf8Bom(bytes: ByteArray): Int =
        if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF
        ) 3 else 0

    /** Returns Pair(headerEndOffset, bodyStartOffset) or null if no blank separator exists. */
    private fun findHeaderBodySplit(bytes: ByteArray, start: Int): Pair<Int, Int>? {
        var i = start
        while (i < bytes.size) {
            if (bytes[i] == '\r'.code.toByte()) {
                if (i + 3 < bytes.size &&
                    bytes[i + 1] == '\n'.code.toByte() &&
                    bytes[i + 2] == '\r'.code.toByte() &&
                    bytes[i + 3] == '\n'.code.toByte()
                ) {
                    return i to (i + 4)
                }
                if (i + 1 < bytes.size && bytes[i + 1] == '\r'.code.toByte()) {
                    return i to (i + 2)
                }
            } else if (bytes[i] == '\n'.code.toByte()) {
                if (i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) {
                    return i to (i + 2)
                }
            }
            i++
        }
        return null
    }

    private fun parseHeaders(rawHeaderText: String): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        var currentKey: String? = null
        val currentVal = StringBuilder()

        for (rawLine in rawHeaderText.split(Regex("\\r?\\n|\\r"))) {
            if ((rawLine.startsWith(" ") || rawLine.startsWith("\t")) && currentKey != null) {
                currentVal.append(' ').append(rawLine.trim())
            } else {
                if (currentKey != null) {
                    headers[currentKey] = currentVal.toString().trim()
                }
                val colon = rawLine.indexOf(':')
                if (colon > 0) {
                    currentKey = rawLine.substring(0, colon).trim().lowercase()
                    currentVal.clear()
                    currentVal.append(rawLine.substring(colon + 1).trim())
                } else {
                    currentKey = null
                    currentVal.clear()
                }
            }
        }
        if (currentKey != null) {
            headers[currentKey] = currentVal.toString().trim()
        }
        return headers
    }

    private fun splitMultipartParts(rawBytes: ByteArray, startOffset: Int, boundary: String): List<MimePart> {
        val latin1 = String(rawBytes, StandardCharsets.ISO_8859_1)
        val marker = "--$boundary"
        val markerPositions = ArrayList<Int>()
        var searchIdx = startOffset
        while (true) {
            val found = latin1.indexOf(marker, searchIdx)
            if (found < 0) break
            val precededByLineStart = found == startOffset ||
                latin1[found - 1] == '\n' ||
                latin1[found - 1] == '\r'
            if (precededByLineStart) {
                markerPositions += found
            }
            searchIdx = found + marker.length
        }

        val parts = ArrayList<MimePart>()
        for (i in markerPositions.indices) {
            val markerPos = markerPositions[i]
            val afterMarker = markerPos + marker.length
            if (afterMarker + 1 < latin1.length && latin1[afterMarker] == '-' && latin1[afterMarker + 1] == '-') {
                break
            }
            var partStart = afterMarker
            if (partStart < latin1.length && latin1[partStart] == '\r') partStart++
            if (partStart < latin1.length && latin1[partStart] == '\n') partStart++

            val nextMarker = if (i + 1 < markerPositions.size) markerPositions[i + 1] else rawBytes.size
            var partEnd = nextMarker
            while (partEnd > partStart && (rawBytes[partEnd - 1] == '\n'.code.toByte() || rawBytes[partEnd - 1] == '\r'.code.toByte())) {
                partEnd--
            }
            if (partEnd <= partStart) continue

            val partSplit = findHeaderBodySplit(rawBytes, partStart) ?: continue
            val headers = parseHeaders(String(rawBytes, partStart, partSplit.first - partStart, StandardCharsets.ISO_8859_1))
            val contentType = headers["content-type"].orEmpty()
            val bodyStart = partSplit.second.coerceAtMost(partEnd)
            val partBytes = rawBytes.copyOfRange(bodyStart, partEnd)

            parts += MimePart(
                mimeType = extractMimeType(contentType).ifEmpty { "application/octet-stream" },
                charset = extractParam(contentType, "charset"),
                transferEncoding = headers["content-transfer-encoding"].orEmpty().trim().lowercase(),
                contentLocation = headers["content-location"]?.trim(),
                contentId = headers["content-id"]?.trim(),
                bodyBytes = partBytes
            )
        }
        return parts
    }

    private fun extractMimeType(contentType: String): String =
        contentType.substringBefore(';').trim().lowercase()

    private fun extractParam(header: String, name: String): String? {
        val regex = Regex("(?:^|;)\\s*${Regex.escape(name)}\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^;\\s]+))", RegexOption.IGNORE_CASE)
        val match = regex.find(header) ?: return null
        return match.groupValues[1].ifEmpty {
            match.groupValues[2].ifEmpty { match.groupValues[3] }
        }.trim()
    }

    private fun resolveCharset(name: String?): Charset {
        if (!name.isNullOrBlank()) {
            val cleaned = name.trim().trim('"', '\'')
            runCatching { return Charset.forName(cleaned) }
        }
        return StandardCharsets.UTF_8
    }

    private fun decodeTransferEncoding(bytes: ByteArray, encoding: String): ByteArray =
        when (encoding.trim().lowercase()) {
            "quoted-printable" -> decodeQuotedPrintable(bytes)
            "base64" -> decodeBase64(String(bytes, StandardCharsets.ISO_8859_1))
            else -> bytes
        }

    internal fun decodeQuotedPrintable(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == '='.code) {
                if (i + 1 < bytes.size && bytes[i + 1] == '\r'.code.toByte()) {
                    i += if (i + 2 < bytes.size && bytes[i + 2] == '\n'.code.toByte()) 3 else 2
                    continue
                }
                if (i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) {
                    i += 2
                    continue
                }
                if (i + 2 < bytes.size) {
                    val hi = hexVal(bytes[i + 1].toInt() and 0xFF)
                    val lo = hexVal(bytes[i + 2].toInt() and 0xFF)
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
            }
            out.write(b)
            i++
        }
        return out.toByteArray()
    }

    private fun hexVal(c: Int): Int = when (c) {
        in '0'.code..'9'.code -> c - '0'.code
        in 'A'.code..'F'.code -> 10 + (c - 'A'.code)
        in 'a'.code..'f'.code -> 10 + (c - 'a'.code)
        else -> -1
    }

    internal fun decodeBase64(text: String): ByteArray {
        val out = ByteArrayOutputStream((text.length * 3) / 4)
        var acc = 0
        var bits = 0
        for (ch in text) {
            if (ch == '=' || ch.isWhitespace()) continue
            val v = when (ch) {
                in 'A'..'Z' -> ch.code - 'A'.code
                in 'a'..'z' -> 26 + (ch.code - 'a'.code)
                in '0'..'9' -> 52 + (ch.code - '0'.code)
                '+' -> 62
                '/' -> 63
                else -> -1
            }
            if (v < 0) continue
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private fun encodeBase64(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val table = BASE64_ALPHABET
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val hasB2 = i + 2 < data.size
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(table[(triple ushr 18) and 0x3F])
            out.append(table[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) table[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) table[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    private fun lookupResource(rawRef: String, resourceMap: Map<String, String>): String? {
        val cleaned = rawRef.trim().replace("&amp;", "&")
        if (cleaned.isEmpty() || cleaned.startsWith("data:", true) || cleaned.startsWith("#")) {
            return null
        }
        resourceMap[cleaned]?.let { return it }
        val noFrag = cleaned.substringBefore('#')
        resourceMap[noFrag]?.let { return it }
        val noQuery = noFrag.substringBefore('?')
        resourceMap[noQuery]?.let { return it }
        val base = noQuery.substringAfterLast('/')
        return if (base.isNotEmpty()) resourceMap[base] else null
    }

    private fun rewriteResourceReferences(html: String, resourceMap: Map<String, String>): String {
        var out = ATTR_SRC_POSTER_BG_REGEX.replace(html) { match ->
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            val ref = match.groupValues[3]
            val replacement = lookupResource(ref, resourceMap)
            if (replacement != null) "$prefix$quote$replacement$quote" else match.value
        }
        out = LINK_HREF_REGEX.replace(out) { match ->
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            val ref = match.groupValues[3]
            val replacement = lookupResource(ref, resourceMap)
            if (replacement != null) "$prefix$quote$replacement$quote" else match.value
        }
        out = CSS_URL_REGEX.replace(out) { match ->
            val ref = match.groupValues[1].trim().trim('"', '\'')
            val replacement = lookupResource(ref, resourceMap)
            if (replacement != null) "url(\"$replacement\")" else match.value
        }
        return out
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private val BASE64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()

    private val ATTR_SRC_POSTER_BG_REGEX =
        Regex("(\\b(?:src|poster|background)\\s*=\\s*)([\"'])([^\"']+)\\2", RegexOption.IGNORE_CASE)
    private val LINK_HREF_REGEX =
        Regex("(<link\\b[^>]*?\\bhref\\s*=\\s*)([\"'])([^\"']+)\\2", RegexOption.IGNORE_CASE)
    private val CSS_URL_REGEX =
        Regex("url\\(([^)]+)\\)", RegexOption.IGNORE_CASE)
}
