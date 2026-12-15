/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Native parsers for legacy Word documents (`.doc` / `.dot` / `.rtf` / HTML-exported `.doc`):
 * 1. OLE2 Compound File Binary (CFB) + MS-DOC Word 97–2003 FIB & Piece Table (`WordDocument` +
 *    `0Table`/`1Table`), preserving UTF-16LE (Cyrillic, CJK, Arabic, Unicode) and CP1252/CP1251
 *    runs, stripping `0x13..0x14..0x15` field codes (`TOC`, `HYPERLINK`, `PAGEREF`), and
 *    rendering `\u0007` binary tables.
 * 2. Byte-level Rich Text Format (`{\rtf1...}`) decoder supporting `\ansicpgN`, `\fcharsetN`,
 *    `\deflangN`, hex runs `\'hh`, raw multi-byte/single-byte codepage text, and `\uN` escapes.
 * 3. HTML / WordML `.doc` fallback + Unicode-aware scanner for damaged OLE2 files.
 */
object LegacyDocParser {

    private const val MAX_STREAM_BYTES = 64 * 1024 * 1024
    private const val FREESECT = -1
    private const val ENDOFCHAIN = -2

    fun isRtfBytes(bytes: ByteArray): Boolean {
        val start = skipBomAndWhitespace(bytes)
        if (start + 5 > bytes.size) return false
        return bytes[start].toInt() == '{'.code &&
            bytes[start + 1].toInt() == '\\'.code &&
            (bytes[start + 2].toInt().toChar().lowercaseChar() == 'r') &&
            (bytes[start + 3].toInt().toChar().lowercaseChar() == 't') &&
            (bytes[start + 4].toInt().toChar().lowercaseChar() == 'f')
    }

    fun isHtmlOrWordXml(bytes: ByteArray): Boolean {
        val start = skipBomAndWhitespace(bytes)
        if (start + 5 > bytes.size) return false
        val len = minOf(bytes.size - start, 512)
        val probe = String(bytes, start, len, StandardCharsets.US_ASCII).lowercase()
        return probe.startsWith("<!doctype html") ||
            probe.startsWith("<html") ||
            probe.startsWith("<?xml") ||
            probe.contains("<w:worddocument") ||
            probe.contains("<html")
    }

    private fun skipBomAndWhitespace(bytes: ByteArray): Int {
        var idx = 0
        if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF
        ) {
            idx = 3
        }
        while (idx < bytes.size) {
            val b = bytes[idx].toInt() and 0xFF
            if (b == 0x20 || b == 0x09 || b == 0x0A || b == 0x0D) idx++ else break
        }
        return idx
    }

    // ---------------------------------------------------------------------------------------------
    // 1. OLE2 Compound File Binary + MS-DOC Word 97-2003 Parser
    // ---------------------------------------------------------------------------------------------

    fun parseOleDoc(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument {
        val rawFileBytes = file.readBytes()
        val ole = Ole2Container.open(rawFileBytes)
        if (ole != null) {
            val wordDoc = ole.readStream("WordDocument")
            if (wordDoc != null && wordDoc.size >= 68) {
                val flags = u16le(wordDoc, 10)
                if ((flags and 0x0100) != 0) {
                    val notice = "This Word document (.doc) is encrypted or password-protected and cannot be displayed."
                    val html = DocxDocumentEngine.buildFullHtml(
                        title = displayName,
                        bodyContent = "<div class=\"legacy-doc-banner\">${DocxDocumentEngine.escapeHtml(notice)}</div>",
                        theme = defaultTheme
                    )
                    return DocxDocument(
                        metadata = metadataOf(file, displayName, notice, paragraphs = 1, tables = 0),
                        htmlContent = html,
                        plainText = notice
                    )
                }
                val rawText = extractWordText(ole, wordDoc)
                if (!rawText.isNullOrBlank()) {
                    val cleaned = cleanWordBinaryText(rawText)
                    if (cleaned.plainText.isNotBlank()) {
                        val fullHtml = DocxDocumentEngine.buildFullHtml(displayName, cleaned.htmlBody, defaultTheme)
                        return DocxDocument(
                            metadata = metadataOf(
                                file = file,
                                displayName = displayName,
                                plainText = cleaned.plainText,
                                paragraphs = cleaned.paragraphCount,
                                tables = cleaned.tableCount
                            ),
                            htmlContent = fullHtml,
                            plainText = cleaned.plainText
                        )
                    }
                }
            }
        }
        return parseFallbackScanner(rawFileBytes, file, displayName, defaultTheme)
    }

    private fun extractWordText(ole: Ole2Container, wordDoc: ByteArray): String? {
        val nFib = u16le(wordDoc, 2)
        val lid = u16le(wordDoc, 6)
        val flags = u16le(wordDoc, 10)

        // Word 97-2003 (FIB2 / Word 97+) uses Piece Table (Clx) in 0Table / 1Table.
        if (nFib >= 0x00C1) {
            val tableName = if ((flags and 0x0200) != 0) "1Table" else "0Table"
            val tableStream = ole.readStream(tableName)
            if (tableStream != null) {
                extractFromPieceTable(wordDoc, tableStream)?.let { return it }
            }
        }

        // Word 6 / Word 95 fallback: text lies directly between fcMin (0x18) and fcMac (0x1C).
        val fcMin = i32le(wordDoc, 0x18)
        val fcMac = i32le(wordDoc, 0x1C)
        if (fcMin in 0x100 until fcMac && fcMac <= wordDoc.size) {
            val cs = charsetForLid(lid)
            return String(wordDoc, fcMin, fcMac - fcMin, cs)
        }
        return null
    }

    private fun extractFromPieceTable(wordDoc: ByteArray, tableStream: ByteArray): String? {
        if (wordDoc.size < 36) return null
        val csw = u16le(wordDoc, 32)
        val cslwPos = 34 + csw * 2
        if (cslwPos + 2 > wordDoc.size) return null
        val cslw = u16le(wordDoc, cslwPos)
        val fibRgLwStart = cslwPos + 2
        val ccpText = if (fibRgLwStart + 16 <= wordDoc.size) i32le(wordDoc, fibRgLwStart + 12) else 0
        val cbRgFcLcbPos = fibRgLwStart + cslw * 4
        if (cbRgFcLcbPos + 2 > wordDoc.size) return null
        val cbRgFcLcb = u16le(wordDoc, cbRgFcLcbPos)
        val fibRgFcLcbStart = cbRgFcLcbPos + 2
        // Index 33 in FibRgFcLcb97 holds fcClx / lcbClx (offset 0x01A2 / 0x01A6 in standard Word 97 FIB).
        if (cbRgFcLcb < 34) return null
        val fcClxOff = fibRgFcLcbStart + 33 * 8
        if (fcClxOff + 8 > wordDoc.size) return null
        val fcClx = i32le(wordDoc, fcClxOff)
        val lcbClx = i32le(wordDoc, fcClxOff + 4)
        if (fcClx < 0 || lcbClx <= 5 || fcClx + lcbClx > tableStream.size) return null

        var pos = fcClx
        val clxEnd = fcClx + lcbClx
        while (pos + 3 <= clxEnd && (tableStream[pos].toInt() and 0xFF) == 0x01) {
            val cbGrpprl = u16le(tableStream, pos + 1)
            pos += 3 + cbGrpprl
        }
        if (pos + 5 > clxEnd || (tableStream[pos].toInt() and 0xFF) != 0x02) return null
        val pcdtLcb = i32le(tableStream, pos + 1)
        val pcdtStart = pos + 5
        val pcdtEnd = minOf(clxEnd, pcdtStart + pcdtLcb)
        if (pcdtEnd - pcdtStart < 16) return null
        val pieceCount = (pcdtEnd - pcdtStart - 4) / 12
        if (pieceCount <= 0) return null

        val pcdBase = pcdtStart + (pieceCount + 1) * 4
        val cp1252 = charsetOrDefault("windows-1252", StandardCharsets.ISO_8859_1)
        val sb = StringBuilder()

        for (i in 0 until pieceCount) {
            val cpStart = i32le(tableStream, pcdtStart + i * 4)
            val cpEnd = i32le(tableStream, pcdtStart + (i + 1) * 4)
            val charCount = cpEnd - cpStart
            if (charCount <= 0) continue

            val pcdOffset = pcdBase + i * 8
            if (pcdOffset + 8 > pcdtEnd) break
            val fcVal = i32le(tableStream, pcdOffset + 2)
            val isCompressed = (fcVal and 0x40000000) != 0
            val rawFc = fcVal and 0x3FFFFFFF

            if (isCompressed) {
                val byteStart = rawFc ushr 1
                if (byteStart >= wordDoc.size) continue
                val avail = minOf(charCount, wordDoc.size - byteStart)
                if (avail > 0) sb.append(String(wordDoc, byteStart, avail, cp1252))
            } else {
                val byteStart = rawFc
                if (byteStart >= wordDoc.size) continue
                val evenBytes = minOf(charCount * 2, (wordDoc.size - byteStart) and -2)
                if (evenBytes > 0) sb.append(String(wordDoc, byteStart, evenBytes, StandardCharsets.UTF_16LE))
            }
        }

        if (sb.isEmpty()) return null
        val raw = sb.toString()
        return if (ccpText > 0 && raw.length > ccpText) raw.substring(0, ccpText) else raw
    }

    internal data class CleanedDocContent(
        val plainText: String,
        val htmlBody: String,
        val paragraphCount: Int,
        val tableCount: Int
    )

    internal fun cleanWordBinaryText(raw: String): CleanedDocContent {
        // Strip nested Word fields: 0x13 enters instruction (hidden), 0x14 switches top frame
        // to visible result, 0x15 pops top field frame.
        val stripped = StringBuilder(raw.length)
        val fieldInResult = ArrayList<Boolean>(8)
        for (ch in raw) {
            when (ch.code) {
                0x13 -> fieldInResult.add(false)
                0x14 -> if (fieldInResult.isNotEmpty()) fieldInResult[fieldInResult.lastIndex] = true
                0x15 -> if (fieldInResult.isNotEmpty()) fieldInResult.removeAt(fieldInResult.lastIndex)
                else -> {
                    var hidden = false
                    for (flag in fieldInResult) {
                        if (!flag) {
                            hidden = true
                            break
                        }
                    }
                    if (!hidden) stripped.append(ch)
                }
            }
        }

        val plainOut = StringBuilder()
        val htmlOut = StringBuilder()
        val currentSegment = StringBuilder()
        val currentRowCells = ArrayList<String>()
        val pendingTableRows = ArrayList<List<String>>()
        var paragraphCount = 0
        var tableCount = 0

        fun flushTable() {
            if (pendingTableRows.isEmpty()) return
            tableCount++
            htmlOut.append("<div class=\"table-container\"><table class=\"doc-table\">\n")
            for ((rowIdx, row) in pendingTableRows.withIndex()) {
                val tag = if (rowIdx == 0) "th" else "td"
                htmlOut.append("<tr>\n")
                for (cell in row) {
                    val escaped = DocxDocumentEngine.escapeHtml(cell).replace("\n", "<br/>")
                    htmlOut.append("<$tag>$escaped</$tag>\n")
                }
                htmlOut.append("</tr>\n")
                plainOut.append(row.joinToString(" | ")).append("\n")
            }
            htmlOut.append("</table></div>\n")
            plainOut.append("\n")
            pendingTableRows.clear()
        }

        var consecutiveCellMarks = 0
        for (idx in 0 until stripped.length) {
            val ch = stripped[idx]
            when (ch.code) {
                0x07 -> {
                    consecutiveCellMarks++
                    val cellText = currentSegment.toString().trim()
                    currentSegment.clear()
                    if (consecutiveCellMarks == 1) {
                        currentRowCells.add(cellText)
                    } else {
                        // Second consecutive 0x07 marks the end of a Word binary table row.
                        if (cellText.isNotEmpty()) currentRowCells.add(cellText)
                        if (currentRowCells.isNotEmpty()) {
                            pendingTableRows.add(ArrayList(currentRowCells))
                            currentRowCells.clear()
                        }
                        consecutiveCellMarks = 0
                    }
                }
                0x0D, 0x0A -> {
                    consecutiveCellMarks = 0
                    if (currentRowCells.isNotEmpty()) {
                        val tail = currentSegment.toString().trim()
                        currentSegment.clear()
                        if (tail.isNotEmpty()) currentRowCells.add(tail)
                        pendingTableRows.add(ArrayList(currentRowCells))
                        currentRowCells.clear()
                    } else {
                        val line = currentSegment.toString().trim()
                        currentSegment.clear()
                        if (line.isNotEmpty()) {
                            flushTable()
                            paragraphCount++
                            plainOut.append(line).append("\n\n")
                            val escaped = DocxDocumentEngine.escapeHtml(line).replace("\n", "<br/>")
                            htmlOut.append("<p>$escaped</p>\n")
                        }
                    }
                }
                0x0B -> {
                    consecutiveCellMarks = 0
                    currentSegment.append('\n')
                }
                0x0C -> {
                    consecutiveCellMarks = 0
                    val before = currentSegment.toString().trim()
                    currentSegment.clear()
                    if (before.isNotEmpty()) {
                        flushTable()
                        paragraphCount++
                        plainOut.append(before).append("\n\n")
                        htmlOut.append("<p>${DocxDocumentEngine.escapeHtml(before).replace("\n", "<br/>")}</p>\n")
                    }
                    flushTable()
                    htmlOut.append("<div class=\"doc-page-break\"><hr/><span class=\"page-break-tag\">Page break</span></div>\n")
                }
                0x09 -> {
                    consecutiveCellMarks = 0
                    currentSegment.append('\t')
                }
                0x1E -> {
                    consecutiveCellMarks = 0
                    currentSegment.append('-')
                }
                else -> {
                    consecutiveCellMarks = 0
                    if (ch.code >= 0x20 && ch.code != 0xFFFD && ch.code != 0xFFFF && ch.code != 0xFEFF) {
                        currentSegment.append(ch)
                    }
                }
            }
        }
        if (currentRowCells.isNotEmpty()) {
            val tail = currentSegment.toString().trim()
            currentSegment.clear()
            if (tail.isNotEmpty()) currentRowCells.add(tail)
            pendingTableRows.add(ArrayList(currentRowCells))
            currentRowCells.clear()
        }
        flushTable()
        val tailPara = currentSegment.toString().trim()
        if (tailPara.isNotEmpty()) {
            paragraphCount++
            plainOut.append(tailPara)
            htmlOut.append("<p>${DocxDocumentEngine.escapeHtml(tailPara).replace("\n", "<br/>")}</p>\n")
        }

        return CleanedDocContent(
            plainText = plainOut.toString().trim(),
            htmlBody = htmlOut.toString(),
            paragraphCount = paragraphCount,
            tableCount = tableCount
        )
    }

    private fun parseFallbackScanner(
        data: ByteArray,
        file: File,
        displayName: String,
        defaultTheme: DocxReadingTheme
    ): DocxDocument {
        val rawRuns = StringBuilder()
        val current = StringBuilder()
        var i = 0
        while (i < data.size - 1) {
            val code = (data[i].toInt() and 0xFF) or ((data[i + 1].toInt() and 0xFF) shl 8)
            val ch = code.toChar()
            if (code == 0x13 || code == 0x14 || code == 0x15 || code == 0x0D || code == 0x0A || code == 0x07) {
                if (current.isNotEmpty()) {
                    rawRuns.append(current)
                    current.clear()
                }
                rawRuns.append(ch)
                i += 2
            } else if (isUsefulDocChar(ch)) {
                current.append(ch)
                i += 2
            } else {
                if (current.length >= 4) {
                    rawRuns.append(current).append('\r')
                }
                current.clear()
                i += 2
            }
        }
        if (current.length >= 4) rawRuns.append(current)

        val cleaned = cleanWordBinaryText(rawRuns.toString())
        val paragraphs = cleaned.plainText.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { line ->
                line.length > 2 &&
                    line.any { it.isLetter() } &&
                    !FIELD_NOISE_REGEX.matches(line)
            }
        val plainText = paragraphs.joinToString("\n\n")
        val body = buildString {
            append("<div class=\"legacy-doc-banner\">")
            append("<strong>Legacy Word Document (.doc)</strong><br/>")
            append("Extracted text from binary document.")
            append("</div>\n")
            for (p in paragraphs) {
                append("<p>").append(DocxDocumentEngine.escapeHtml(p)).append("</p>\n")
            }
        }
        return DocxDocument(
            metadata = metadataOf(file, displayName, plainText, paragraphs = paragraphs.size, tables = 0),
            htmlContent = DocxDocumentEngine.buildFullHtml(displayName, body, defaultTheme),
            plainText = plainText
        )
    }

    private fun isUsefulDocChar(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x20..0x7E) ||
            (code in 0x00A0..0x024F) ||
            (code in 0x0370..0x052F) ||
            (code in 0x0590..0x06FF) ||
            (code in 0x2000..0x206F) ||
            (code in 0x3040..0x30FF) ||
            (code in 0x4E00..0x9FFF) ||
            (code in 0xAC00..0xD7AF)
    }

    private val FIELD_NOISE_REGEX = Regex("^(?:TOC\\s+\\\\[a-z].*|HYPERLINK\\s+\\\\[lo]\\s+.*|PAGEREF\\s+_Toc\\d+.*)$")

    // ---------------------------------------------------------------------------------------------
    // 2. Byte-Level RTF Parser
    // ---------------------------------------------------------------------------------------------

    private data class RtfState(
        var uc: Int = 1,
        var bold: Boolean = false,
        var italic: Boolean = false,
        var underline: Boolean = false,
        var strike: Boolean = false,
        var fontSizeHalfPt: Int = 24,
        var align: String = "",
        var skip: Boolean = false,
        var inInfo: Boolean = false,
        var infoField: String? = null,
        var fontIdx: Int = -1
    ) {
        fun copyState() = RtfState(uc, bold, italic, underline, strike, fontSizeHalfPt, align, skip, inInfo, infoField, fontIdx)
    }

    private val SKIP_DESTINATIONS = setOf(
        "fonttbl", "colortbl", "stylesheet", "pict", "object",
        "header", "headerl", "headerr", "headerf",
        "footer", "footerl", "footerr", "footerf",
        "footnote", "listtable", "listoverridetable", "revtbl", "rsidtbl",
        "mmathPr", "themedata", "colorschememapping", "datastore",
        "latentstyles", "pgdsctbl", "fldinst", "xe", "tc", "rxe",
        "bkmkstart", "bkmkend", "generator", "operator", "creatim",
        "revtim", "printim", "buptim", "xmlnstbl", "pnseclvl", "nonshppict",
        "datafield", "docvar", "filetbl", "aftnsep", "ftnsep", "xmlopen", "xmlclose"
    )

    fun parseRtf(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument {
        val bytes = file.readBytes()
        val defaultCharset = detectRtfCharset(bytes)
        val fontCharsets = HashMap<Int, Charset>()
        val stack = ArrayList<RtfState>()
        var state = RtfState()

        val pendingBytes = ByteArrayOutputStream()
        val plainOut = StringBuilder()
        val bodyHtml = StringBuilder()
        val paraText = StringBuilder()
        val paraHtml = StringBuilder()
        var paraMaxFontHalfPt = 24
        var paraAllBold = true
        var paraHasChars = false
        var paraAlign = ""
        var paragraphCount = 0

        val titleSb = StringBuilder()
        val authorSb = StringBuilder()

        var inFontTbl = false
        var fontTblDepth = -1
        var curFontDefIdx = -1
        var skipFallback = 0

        var activeSpanOpen = false
        var spanBold = false
        var spanItalic = false
        var spanUnderline = false
        var spanStrike = false

        fun closeSpan() {
            if (!activeSpanOpen) return
            if (spanStrike) paraHtml.append("</s>")
            if (spanUnderline) paraHtml.append("</u>")
            if (spanItalic) paraHtml.append("</i>")
            if (spanBold) paraHtml.append("</b>")
            activeSpanOpen = false
        }

        fun ensureSpan() {
            val needAny = state.bold || state.italic || state.underline || state.strike
            if (activeSpanOpen && (spanBold != state.bold || spanItalic != state.italic ||
                    spanUnderline != state.underline || spanStrike != state.strike)
            ) {
                closeSpan()
            }
            if (needAny && !activeSpanOpen) {
                if (state.bold) paraHtml.append("<b>")
                if (state.italic) paraHtml.append("<i>")
                if (state.underline) paraHtml.append("<u>")
                if (state.strike) paraHtml.append("<s>")
                spanBold = state.bold
                spanItalic = state.italic
                spanUnderline = state.underline
                spanStrike = state.strike
                activeSpanOpen = true
            }
        }

        fun emitString(s: String) {
            if (s.isEmpty() || state.skip) return
            if (state.inInfo) {
                when (state.infoField) {
                    "title" -> titleSb.append(s)
                    "author" -> authorSb.append(s)
                }
                return
            }
            if (paraAlign.isEmpty() && state.align.isNotEmpty()) paraAlign = state.align
            for (c in s) {
                if (!c.isWhitespace()) {
                    paraHasChars = true
                    if (!state.bold) paraAllBold = false
                    if (state.fontSizeHalfPt > paraMaxFontHalfPt) paraMaxFontHalfPt = state.fontSizeHalfPt
                }
            }
            ensureSpan()
            paraText.append(s)
            for (c in s) {
                when (c) {
                    '\t' -> paraHtml.append("&emsp;")
                    '\n' -> paraHtml.append("<br/>")
                    else -> paraHtml.append(DocxDocumentEngine.escapeHtmlChar(c))
                }
            }
        }

        fun activeCharset(): Charset = fontCharsets[state.fontIdx] ?: defaultCharset

        fun flushBytes() {
            if (pendingBytes.size() == 0) return
            val raw = pendingBytes.toByteArray()
            pendingBytes.reset()
            emitString(String(raw, activeCharset()))
        }

        fun flushParagraph() {
            flushBytes()
            closeSpan()
            val text = paraText.toString().trim()
            val htmlInner = paraHtml.toString().trim()
            val isHeading = paraHasChars && text.length <= 120 &&
                (paraMaxFontHalfPt >= 30 || (paraAllBold && paraAlign == "center"))
            val styleAttr = if (paraAlign.isNotEmpty()) " style=\"text-align: $paraAlign;\"" else ""
            if (text.isNotEmpty() || htmlInner.isNotEmpty()) {
                paragraphCount++
                plainOut.append(text).append("\n\n")
                val tag = if (isHeading) "h2" else "p"
                bodyHtml.append("<$tag$styleAttr>$htmlInner</$tag>\n")
            }
            paraText.clear()
            paraHtml.clear()
            paraMaxFontHalfPt = 24
            paraAllBold = true
            paraHasChars = false
            paraAlign = ""
        }

        var i = 0
        val n = bytes.size
        while (i < n) {
            val b = bytes[i].toInt() and 0xFF
            when (b) {
                '{'.code -> {
                    flushBytes()
                    closeSpan()
                    skipFallback = 0
                    stack.add(state)
                    state = state.copyState()
                    i++
                }
                '}'.code -> {
                    flushBytes()
                    closeSpan()
                    skipFallback = 0
                    if (inFontTbl && stack.size < fontTblDepth) {
                        inFontTbl = false
                        fontTblDepth = -1
                    }
                    if (inFontTbl && stack.size == fontTblDepth) {
                        curFontDefIdx = -1
                    }
                    if (stack.isNotEmpty()) {
                        state = stack.removeAt(stack.size - 1)
                    }
                    i++
                }
                '\\'.code -> {
                    i++
                    if (i >= n) break
                    val next = bytes[i].toInt() and 0xFF
                    when {
                        next == '\''.code -> {
                            // Hex escape \'hh
                            if (i + 2 < n) {
                                val h1 = hexDigit(bytes[i + 1].toInt() and 0xFF)
                                val h2 = hexDigit(bytes[i + 2].toInt() and 0xFF)
                                i += 3
                                if (h1 >= 0 && h2 >= 0) {
                                    if (skipFallback > 0) {
                                        skipFallback--
                                    } else if (!state.skip) {
                                        pendingBytes.write((h1 shl 4) or h2)
                                    }
                                }
                            } else {
                                i++
                            }
                        }
                        next == '*'.code -> {
                            flushBytes()
                            state.skip = true
                            i++
                        }
                        next == '~'.code -> {
                            flushBytes()
                            if (skipFallback > 0) skipFallback-- else emitString("\u00A0")
                            i++
                        }
                        next == '_'.code -> {
                            flushBytes()
                            if (skipFallback > 0) skipFallback-- else emitString("-")
                            i++
                        }
                        next == '-'.code -> {
                            i++
                        }
                        next == '\\'.code || next == '{'.code || next == '}'.code -> {
                            flushBytes()
                            if (skipFallback > 0) skipFallback-- else emitString(next.toChar().toString())
                            i++
                        }
                        next == '\r'.code || next == '\n'.code -> {
                            flushBytes()
                            flushParagraph()
                            i++
                        }
                        next in 'a'.code..'z'.code || next in 'A'.code..'Z'.code -> {
                            val wordStart = i
                            while (i < n) {
                                val ch = bytes[i].toInt() and 0xFF
                                if (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code) i++ else break
                            }
                            val word = String(bytes, wordStart, i - wordStart, StandardCharsets.US_ASCII)
                            var hasParam = false
                            var param = 0
                            var neg = false
                            if (i < n && bytes[i].toInt() == '-'.code) {
                                neg = true
                                i++
                            }
                            val numStart = i
                            while (i < n) {
                                val ch = bytes[i].toInt() and 0xFF
                                if (ch in '0'.code..'9'.code) {
                                    param = param * 10 + (ch - '0'.code)
                                    hasParam = true
                                    i++
                                } else {
                                    break
                                }
                            }
                            if (neg && hasParam) param = -param else if (neg && !hasParam) i = numStart - 1
                            // Single space delimiter after an RTF control word is part of the tag.
                            if (i < n && bytes[i].toInt() == ' '.code) i++

                            if (word == "u" && hasParam) {
                                flushBytes()
                                val cp = if (param < 0) param + 65536 else param
                                if (!state.skip && cp > 0) {
                                    emitString(cp.toChar().toString())
                                }
                                skipFallback = state.uc
                            } else {
                                flushBytes()
                                when {
                                    word == "fonttbl" -> {
                                        inFontTbl = true
                                        fontTblDepth = stack.size
                                        state.skip = true
                                    }
                                    inFontTbl && word == "f" && hasParam -> curFontDefIdx = param
                                    inFontTbl && word == "fcharset" && hasParam && curFontDefIdx >= 0 -> {
                                        charsetForFcharset(param)?.let { fontCharsets[curFontDefIdx] = it }
                                    }
                                    word == "info" -> {
                                        state.inInfo = true
                                        state.skip = false
                                    }
                                    state.inInfo && word == "title" -> {
                                        state.infoField = "title"
                                        state.skip = false
                                    }
                                    state.inInfo && word == "author" -> {
                                        state.infoField = "author"
                                        state.skip = false
                                    }
                                    state.inInfo && word in SKIP_DESTINATIONS -> state.skip = true
                                    word in SKIP_DESTINATIONS -> state.skip = true
                                    word == "uc" && hasParam -> state.uc = param.coerceAtLeast(0)
                                    word == "f" && hasParam -> state.fontIdx = param
                                    !state.skip -> when (word) {
                                        "par", "sect" -> flushParagraph()
                                        "line" -> emitString("\n")
                                        "tab" -> emitString("\t")
                                        "page" -> {
                                            flushParagraph()
                                            bodyHtml.append("<div class=\"doc-page-break\"><hr/><span class=\"page-break-tag\">Page break</span></div>\n")
                                        }
                                        "pard" -> {
                                            state.align = ""
                                        }
                                        "plain" -> {
                                            closeSpan()
                                            state.bold = false
                                            state.italic = false
                                            state.underline = false
                                            state.strike = false
                                            state.fontSizeHalfPt = 24
                                        }
                                        "b" -> state.bold = !hasParam || param != 0
                                        "i" -> state.italic = !hasParam || param != 0
                                        "ul" -> state.underline = !hasParam || param != 0
                                        "ulnone" -> state.underline = false
                                        "strike" -> state.strike = !hasParam || param != 0
                                        "fs" -> if (hasParam) state.fontSizeHalfPt = param
                                        "qc" -> state.align = "center"
                                        "qr" -> state.align = "right"
                                        "qj" -> state.align = "justify"
                                        "ql" -> state.align = "left"
                                        "emdash" -> emitString("\u2014")
                                        "endash" -> emitString("\u2013")
                                        "lquote" -> emitString("\u2018")
                                        "rquote" -> emitString("\u2019")
                                        "ldblquote" -> emitString("\u201C")
                                        "rdblquote" -> emitString("\u201D")
                                        "bullet" -> emitString("\u2022")
                                        "row" -> flushParagraph()
                                        "cell" -> emitString("  |  ")
                                    }
                                }
                            }
                        }
                        else -> i++
                    }
                }
                '\r'.code, '\n'.code -> i++
                else -> {
                    if (b >= 0x80) {
                        if (skipFallback > 0) {
                            skipFallback--
                        } else if (!state.skip) {
                            pendingBytes.write(b)
                        }
                    } else if (b >= 0x20) {
                        if (skipFallback > 0) {
                            skipFallback--
                        } else if (!state.skip) {
                            flushBytes()
                            emitString(b.toChar().toString())
                        }
                    }
                    i++
                }
            }
        }
        flushParagraph()

        val title = titleSb.toString().trim()
        val author = authorSb.toString().trim()
        val headerHtml = StringBuilder()
        val headerPlain = StringBuilder()
        if (title.isNotEmpty()) {
            headerHtml.append("<h1 class=\"doc-title\">${DocxDocumentEngine.escapeHtml(title)}</h1>\n")
            headerPlain.append(title).append("\n")
        }
        if (author.isNotEmpty()) {
            headerHtml.append("<p class=\"doc-subtitle\">${DocxDocumentEngine.escapeHtml(author)}</p>\n")
            headerPlain.append(author).append("\n\n")
        } else if (title.isNotEmpty()) {
            headerPlain.append("\n")
        }

        val fullPlainText = (headerPlain.toString() + plainOut.toString()).trim()
        val finalHtml = DocxDocumentEngine.buildFullHtml(
            title = displayName,
            bodyContent = headerHtml.toString() + bodyHtml.toString(),
            theme = defaultTheme
        )
        return DocxDocument(
            metadata = metadataOf(file, displayName, fullPlainText, paragraphs = paragraphCount, tables = 0),
            htmlContent = finalHtml,
            plainText = fullPlainText
        )
    }

    private fun detectRtfCharset(bytes: ByteArray): Charset {
        val headerLen = minOf(bytes.size, 24 * 1024)
        val header = String(bytes, 0, headerLen, StandardCharsets.US_ASCII)

        Regex("\\\\ansicpg(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull()?.let { cp ->
            charsetForCodepage(cp)?.let { return it }
        }
        Regex("\\\\fcharset(\\d+)").findAll(header).forEach { m ->
            val fc = m.groupValues[1].toIntOrNull() ?: return@forEach
            if (fc != 0 && fc != 1) charsetForFcharset(fc)?.let { return it }
        }
        Regex("\\\\deflang(\\d+)").find(header)?.groupValues?.get(1)?.toIntOrNull()?.let { lid ->
            if (lid != 1033) return charsetForLid(lid)
        }
        return charsetOrDefault("windows-1252", StandardCharsets.ISO_8859_1)
    }

    // ---------------------------------------------------------------------------------------------
    // 3. HTML / WordML .doc Fallback
    // ---------------------------------------------------------------------------------------------

    fun parseHtmlOrXmlDoc(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument {
        val raw = file.readText(StandardCharsets.UTF_8)
        val noHead = raw
            .replace(Regex("(?is)<head\\b[^>]*>.*?</head>"), "")
            .replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), "")
            .replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), "")
            .replace(Regex("(?i)<(?:br|/p|/div|/li|/tr|/h[1-6]|w:p|/w:p)\\b[^>]*>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
        val paragraphs = noHead.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val plainText = paragraphs.joinToString("\n\n")
        val htmlBody = paragraphs.joinToString("\n") { "<p>${DocxDocumentEngine.escapeHtml(it)}</p>" }
        return DocxDocument(
            metadata = metadataOf(file, displayName, plainText, paragraphs = paragraphs.size, tables = 0),
            htmlContent = DocxDocumentEngine.buildFullHtml(displayName, htmlBody, defaultTheme),
            plainText = plainText
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers & Codepage Maps
    // ---------------------------------------------------------------------------------------------

    private fun metadataOf(
        file: File,
        displayName: String,
        plainText: String,
        paragraphs: Int,
        tables: Int
    ): DocxMetadata {
        val words = if (plainText.isEmpty()) 0 else plainText.split(Regex("\\s+")).count { it.isNotEmpty() }
        val readingTime = maxOf(1, kotlin.math.ceil(words / 200.0).toInt())
        return DocxMetadata(
            fileName = displayName,
            fileSize = file.length(),
            filePath = file.absolutePath,
            isLegacyDoc = true,
            wordCount = words,
            charCount = plainText.length,
            paragraphCount = paragraphs,
            tableCount = tables,
            imageCount = 0,
            readingTimeMinutes = readingTime
        )
    }

    private fun charsetForCodepage(cp: Int): Charset? = when (cp) {
        1250 -> charsetOrNull("windows-1250")
        1251 -> charsetOrNull("windows-1251")
        1252 -> charsetOrNull("windows-1252")
        1253 -> charsetOrNull("windows-1253")
        1254 -> charsetOrNull("windows-1254")
        1255 -> charsetOrNull("windows-1255")
        1256 -> charsetOrNull("windows-1256")
        1257 -> charsetOrNull("windows-1257")
        1258 -> charsetOrNull("windows-1258")
        936 -> charsetOrNull("GBK")
        950 -> charsetOrNull("Big5")
        932 -> charsetOrNull("Shift_JIS")
        949 -> charsetOrNull("EUC-KR")
        874 -> charsetOrNull("windows-874")
        65001 -> StandardCharsets.UTF_8
        else -> null
    }

    private fun charsetForFcharset(fc: Int): Charset? = when (fc) {
        0 -> charsetOrNull("windows-1252")
        204 -> charsetOrNull("windows-1251")
        238 -> charsetOrNull("windows-1250")
        161 -> charsetOrNull("windows-1253")
        162 -> charsetOrNull("windows-1254")
        177 -> charsetOrNull("windows-1255")
        178 -> charsetOrNull("windows-1256")
        186 -> charsetOrNull("windows-1257")
        163 -> charsetOrNull("windows-1258")
        134 -> charsetOrNull("GBK")
        136 -> charsetOrNull("Big5")
        128 -> charsetOrNull("Shift_JIS")
        129 -> charsetOrNull("EUC-KR")
        222 -> charsetOrNull("windows-874")
        else -> null
    }

    private fun charsetForLid(lid: Int): Charset = when (lid) {
        1049, 1058, 1059, 1026, 2074, 3098, 1071, 1087 ->
            charsetOrDefault("windows-1251", StandardCharsets.ISO_8859_1)
        2052, 4100 -> charsetOrDefault("GBK", StandardCharsets.UTF_8)
        1028, 3076 -> charsetOrDefault("Big5", StandardCharsets.UTF_8)
        1041 -> charsetOrDefault("Shift_JIS", StandardCharsets.UTF_8)
        1042 -> charsetOrDefault("EUC-KR", StandardCharsets.UTF_8)
        1025 -> charsetOrDefault("windows-1256", StandardCharsets.ISO_8859_1)
        1037 -> charsetOrDefault("windows-1255", StandardCharsets.ISO_8859_1)
        1032 -> charsetOrDefault("windows-1253", StandardCharsets.ISO_8859_1)
        1055 -> charsetOrDefault("windows-1254", StandardCharsets.ISO_8859_1)
        1066 -> charsetOrDefault("windows-1258", StandardCharsets.ISO_8859_1)
        else -> charsetOrDefault("windows-1252", StandardCharsets.ISO_8859_1)
    }

    private fun charsetOrNull(name: String): Charset? =
        runCatching { Charset.forName(name) }.getOrNull()

    private fun charsetOrDefault(name: String, fallback: Charset): Charset =
        charsetOrNull(name) ?: fallback

    private fun hexDigit(b: Int): Int = when (b) {
        in '0'.code..'9'.code -> b - '0'.code
        in 'a'.code..'f'.code -> b - 'a'.code + 10
        in 'A'.code..'F'.code -> b - 'A'.code + 10
        else -> -1
    }

    private fun u16le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun i32le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    // ---------------------------------------------------------------------------------------------
    // Minimal OLE2 / Compound File Binary (CFB) Container Reader
    // ---------------------------------------------------------------------------------------------

    private data class DirEntry(
        val name: String,
        val objectType: Int,
        val startSector: Int,
        val streamSize: Int
    )

    private class Ole2Container private constructor(
        private val data: ByteArray,
        private val sectorSize: Int,
        private val miniSectorSize: Int,
        private val miniStreamCutoff: Int,
        private val fat: IntArray,
        private val miniFat: IntArray,
        private val miniStream: ByteArray,
        private val entries: List<DirEntry>
    ) {
        fun readStream(name: String): ByteArray? {
            val entry = entries.firstOrNull { it.objectType == 2 && it.name == name }
                ?: entries.firstOrNull { it.objectType == 2 && it.name.equals(name, ignoreCase = true) }
                ?: return null
            if (entry.streamSize <= 0) return ByteArray(0)
            val raw = if (entry.streamSize < miniStreamCutoff && miniFat.isNotEmpty() && miniStream.isNotEmpty()) {
                readMiniStream(entry.startSector, entry.streamSize)
            } else {
                readRegularStream(data, sectorSize, fat, entry.startSector, entry.streamSize)
            }
            return if (raw.size > entry.streamSize) raw.copyOf(entry.streamSize) else raw
        }

        private fun readMiniStream(startSector: Int, expectedSize: Int): ByteArray {
            val out = ByteArrayOutputStream(expectedSize.coerceAtLeast(64))
            var sect = startSector
            val visited = HashSet<Int>()
            var steps = 0
            while (sect >= 0 && sect < miniFat.size && steps <= miniFat.size && visited.add(sect)) {
                val offset = sect * miniSectorSize
                if (offset + miniSectorSize > miniStream.size) {
                    val avail = miniStream.size - offset
                    if (avail > 0) out.write(miniStream, offset, avail)
                    break
                }
                val need = minOf(miniSectorSize, expectedSize - out.size())
                if (need <= 0) break
                out.write(miniStream, offset, need)
                if (out.size() >= expectedSize) break
                sect = miniFat[sect]
                steps++
            }
            return out.toByteArray()
        }

        companion object {
            private val SIGNATURE = byteArrayOf(
                0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
                0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
            )

            fun open(data: ByteArray): Ole2Container? {
                if (data.size < 512) return null
                for (k in 0..7) if (data[k] != SIGNATURE[k]) return null

                val sectorShift = u16le(data, 30)
                if (sectorShift !in 7..12) return null
                val sectorSize = 1 shl sectorShift

                val miniShift = u16le(data, 32)
                if (miniShift !in 4..sectorShift) return null
                val miniSectorSize = 1 shl miniShift

                val firstDirSector = i32le(data, 48)
                val miniCutoff = i32le(data, 56).let { if (it in 512..65536) it else 4096 }
                val firstMiniFatSector = i32le(data, 60)
                val numMiniFatSectors = i32le(data, 64).coerceAtLeast(0)
                val firstDifatSector = i32le(data, 68)
                val numDifatSectors = i32le(data, 72).coerceAtLeast(0)

                val fatSectors = ArrayList<Int>(109)
                for (i in 0 until 109) {
                    val s = i32le(data, 76 + i * 4)
                    if (s >= 0) fatSectors.add(s)
                }
                if (numDifatSectors > 0 && firstDifatSector >= 0) {
                    var difat = firstDifatSector
                    val seen = HashSet<Int>()
                    var steps = 0
                    val perDifat = sectorSize / 4 - 1
                    while (difat >= 0 && steps < numDifatSectors + 2 && seen.add(difat)) {
                        val base = (difat + 1) * sectorSize
                        if (base + sectorSize > data.size) break
                        for (j in 0 until perDifat) {
                            val s = i32le(data, base + j * 4)
                            if (s >= 0) fatSectors.add(s)
                        }
                        difat = i32le(data, base + perDifat * 4)
                        steps++
                    }
                }
                if (fatSectors.isEmpty()) return null

                val entriesPerSector = sectorSize / 4
                val fat = IntArray(fatSectors.size * entriesPerSector)
                for ((idx, sect) in fatSectors.withIndex()) {
                    val base = (sect + 1) * sectorSize
                    for (j in 0 until entriesPerSector) {
                        val pos = base + j * 4
                        fat[idx * entriesPerSector + j] =
                            if (pos >= 0 && pos + 4 <= data.size) i32le(data, pos) else ENDOFCHAIN
                    }
                }

                val dirBytes = readRegularStream(data, sectorSize, fat, firstDirSector, 8 * 1024 * 1024)
                val entries = ArrayList<DirEntry>()
                var off = 0
                while (off + 128 <= dirBytes.size) {
                    val type = dirBytes[off + 66].toInt() and 0xFF
                    if (type == 1 || type == 2 || type == 5) {
                        val nameLen = u16le(dirBytes, off + 64).coerceIn(0, 64)
                        val byteLen = (nameLen - 2).coerceAtLeast(0)
                        val name = String(dirBytes, off, byteLen, StandardCharsets.UTF_16LE)
                        val startSect = i32le(dirBytes, off + 116)
                        val sizeLong = i32le(dirBytes, off + 120).toLong() and 0xFFFFFFFFL
                        val cappedSize = sizeLong.coerceAtMost(MAX_STREAM_BYTES.toLong()).toInt()
                        entries.add(DirEntry(name, type, startSect, cappedSize))
                    }
                    off += 128
                }
                if (entries.isEmpty()) return null

                val miniFatBytes = if (firstMiniFatSector >= 0 && numMiniFatSectors > 0) {
                    readRegularStream(data, sectorSize, fat, firstMiniFatSector, numMiniFatSectors * sectorSize)
                } else {
                    ByteArray(0)
                }
                val miniFat = IntArray(miniFatBytes.size / 4) { k -> i32le(miniFatBytes, k * 4) }

                val root = entries.firstOrNull { it.objectType == 5 }
                val miniStream = if (root != null && root.startSector >= 0 && root.streamSize > 0) {
                    readRegularStream(data, sectorSize, fat, root.startSector, root.streamSize)
                } else {
                    ByteArray(0)
                }

                return Ole2Container(
                    data = data,
                    sectorSize = sectorSize,
                    miniSectorSize = miniSectorSize,
                    miniStreamCutoff = miniCutoff,
                    fat = fat,
                    miniFat = miniFat,
                    miniStream = miniStream,
                    entries = entries
                )
            }

            private fun readRegularStream(
                data: ByteArray,
                sectorSize: Int,
                fat: IntArray,
                startSector: Int,
                maxBytes: Int
            ): ByteArray {
                if (startSector < 0 || maxBytes <= 0) return ByteArray(0)
                val capped = maxBytes.coerceAtMost(MAX_STREAM_BYTES)
                val out = ByteArrayOutputStream(capped.coerceAtLeast(64).coerceAtMost(1024 * 1024))
                var sect = startSector
                val visited = HashSet<Int>()
                var steps = 0
                while (sect >= 0 && sect < fat.size && steps <= fat.size && visited.add(sect)) {
                    val base = (sect + 1) * sectorSize
                    if (base < 0 || base >= data.size) break
                    val avail = minOf(sectorSize, data.size - base)
                    val need = minOf(avail, capped - out.size())
                    if (need <= 0) break
                    out.write(data, base, need)
                    if (out.size() >= capped) break
                    val next = fat[sect]
                    if (next == FREESECT || next == ENDOFCHAIN) break
                    sect = next
                    steps++
                }
                return out.toByteArray()
            }
        }
    }
}
