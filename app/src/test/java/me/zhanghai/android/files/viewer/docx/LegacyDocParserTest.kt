/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import me.zhanghai.android.files.filelist.SmartFileOpenEngine
import me.zhanghai.android.files.filelist.SmartOpenKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Verifies native support for legacy Word `.doc` / `.rtf` documents (OLE2 CFB + Piece Table
 * with Unicode/Cyrillic + stripped TOC/HYPERLINK fields, plus byte-level CP1251/UTF RTF decoding)
 * and ensures FileListFragment routes them to DocxViewerActivity instead of TextEditorActivity.
 */
class LegacyDocParserTest {

    private fun mainDir(): File =
        File("src/main").takeIf { it.isDirectory }
            ?: File("app/src/main").takeIf { it.isDirectory }
            ?: error("Could not locate app/src/main from ${File(".").absolutePath}")

    private fun putLe16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putLe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeDirEntry(
        dir: ByteArray,
        slot: Int,
        name: String,
        objectType: Int,
        startSector: Int,
        streamSize: Int
    ) {
        val off = slot * 128
        val nameBytes = (name + "\u0000").toByteArray(StandardCharsets.UTF_16LE)
        System.arraycopy(nameBytes, 0, dir, off, minOf(nameBytes.size, 64))
        putLe16(dir, off + 64, minOf(nameBytes.size, 64))
        dir[off + 66] = objectType.toByte()
        putLe32(dir, off + 68, -1)
        putLe32(dir, off + 72, -1)
        putLe32(dir, off + 76, if (objectType == 5) 1 else -1)
        putLe32(dir, off + 116, startSector)
        putLe32(dir, off + 120, streamSize)
    }

    /**
     * Synthesizes a valid OLE2 Compound File `.doc` where `WordDocument` uses FAT sectors and
     * `1Table` lives inside MiniStream / MiniFAT (exercising both regular and mini streams).
     */
    private fun buildMinimalOleWordDoc(utf16Part: String, asciiPart: String): ByteArray {
        val textOffset = 0x0600
        val utf16Bytes = utf16Part.toByteArray(StandardCharsets.UTF_16LE)
        val cp1252Bytes = asciiPart.toByteArray(StandardCharsets.ISO_8859_1)
        val wordDocSize = maxOf(4096, textOffset + utf16Bytes.size + cp1252Bytes.size)
        val wordDoc = ByteArray(wordDocSize)

        // FIB header (Word 97: wIdent=0xA5EC, nFib=0x00C1, lid=1049 Russian, fWhichTblStm=0x0200 -> 1Table)
        putLe16(wordDoc, 0, 0xA5EC)
        putLe16(wordDoc, 2, 0x00C1)
        putLe16(wordDoc, 6, 1049)
        putLe16(wordDoc, 10, 0x0200)
        putLe16(wordDoc, 32, 14)
        val cslwPos = 34 + 14 * 2 // 62
        putLe16(wordDoc, cslwPos, 22)
        val fibRgLwStart = cslwPos + 2 // 64
        val totalChars = utf16Part.length + asciiPart.length
        putLe32(wordDoc, fibRgLwStart + 12, totalChars) // ccpText
        val cbRgFcLcbPos = fibRgLwStart + 22 * 4 // 152
        putLe16(wordDoc, cbRgFcLcbPos, 93)
        val fibRgFcLcbStart = cbRgFcLcbPos + 2 // 154 -> +33*8 = 418 = 0x01A2

        System.arraycopy(utf16Bytes, 0, wordDoc, textOffset, utf16Bytes.size)
        val cp1252Offset = textOffset + utf16Bytes.size
        System.arraycopy(cp1252Bytes, 0, wordDoc, cp1252Offset, cp1252Bytes.size)

        // Build Clx (Pcdt with 2 pieces: piece 0 UTF-16LE, piece 1 compressed CP1252)
        val clx = ByteArrayOutputStream().apply {
            val lcb = 4 + 3 * 4 + 2 * 8 // 32 bytes in PlcPcd
            write(0x02) // Pcdt marker
            val hdr = ByteArray(4).also { putLe32(it, 0, lcb) }
            write(hdr)
            val cpAndPcd = ByteArray(lcb)
            putLe32(cpAndPcd, 0, 0)
            putLe32(cpAndPcd, 4, utf16Part.length)
            putLe32(cpAndPcd, 8, totalChars)
            // PCD 0 (at offset 12, +2 is fc): UTF-16LE
            putLe32(cpAndPcd, 12 + 2, textOffset)
            // PCD 1 (at offset 20, +2 is fc): compressed -> bit 30 set and fc * 2
            putLe32(cpAndPcd, 20 + 2, (cp1252Offset shl 1) or 0x40000000)
            write(cpAndPcd)
        }.toByteArray()

        putLe32(wordDoc, fibRgFcLcbStart + 33 * 8, 0) // fcClx = 0 in 1Table
        putLe32(wordDoc, fibRgFcLcbStart + 33 * 8 + 4, clx.size) // lcbClx

        // Layout 512-byte sectors:
        // Sect 0: FAT
        // Sect 1: Directory (Root Entry + WordDocument + 1Table)
        // Sect 2: MiniFAT
        // Sect 3: MiniStream (holds 1Table < 4096 bytes)
        // Sect 4..4+W-1: WordDocument
        val wordSectors = (wordDoc.size + 511) / 512
        val totalSectors = 4 + wordSectors
        val image = ByteArray((1 + totalSectors) * 512)

        // Header
        val sig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte())
        System.arraycopy(sig, 0, image, 0, 8)
        putLe16(image, 24, 0x003E)
        putLe16(image, 26, 0x0003)
        putLe16(image, 28, 0xFFFE)
        putLe16(image, 30, 9) // sectorSize = 512
        putLe16(image, 32, 6) // miniSectorSize = 64
        putLe32(image, 44, 1) // numFatSectors
        putLe32(image, 48, 1) // firstDirSector
        putLe32(image, 56, 4096) // miniStreamCutoff
        putLe32(image, 60, 2) // firstMiniFatSector
        putLe32(image, 64, 1) // numMiniFatSectors
        putLe32(image, 68, -2) // firstDifatSector
        putLe32(image, 72, 0)
        for (i in 0 until 109) putLe32(image, 76 + i * 4, if (i == 0) 0 else -1)

        // Sector 0: FAT
        val fat = ByteArray(512)
        for (i in 0 until 128) putLe32(fat, i * 4, -1)
        putLe32(fat, 0 * 4, -3) // FATSECT
        putLe32(fat, 1 * 4, -2) // Dir EOF
        putLe32(fat, 2 * 4, -2) // MiniFAT EOF
        putLe32(fat, 3 * 4, -2) // MiniStream EOF
        for (k in 0 until wordSectors) {
            putLe32(fat, (4 + k) * 4, if (k == wordSectors - 1) -2 else (4 + k + 1))
        }
        System.arraycopy(fat, 0, image, (1 + 0) * 512, 512)

        // Sector 1: Directory
        val dir = ByteArray(512)
        val miniSectorsNeeded = (clx.size + 63) / 64
        writeDirEntry(dir, 0, "Root Entry", 5, 3, miniSectorsNeeded * 64)
        writeDirEntry(dir, 1, "WordDocument", 2, 4, wordDoc.size)
        writeDirEntry(dir, 2, "1Table", 2, 0, clx.size)
        System.arraycopy(dir, 0, image, (1 + 1) * 512, 512)

        // Sector 2: MiniFAT
        val miniFat = ByteArray(512)
        for (i in 0 until 128) putLe32(miniFat, i * 4, -1)
        for (k in 0 until miniSectorsNeeded) {
            putLe32(miniFat, k * 4, if (k == miniSectorsNeeded - 1) -2 else (k + 1))
        }
        System.arraycopy(miniFat, 0, image, (1 + 2) * 512, 512)

        // Sector 3: MiniStream containing 1Table
        System.arraycopy(clx, 0, image, (1 + 3) * 512, clx.size)

        // Sectors 4..: WordDocument
        System.arraycopy(wordDoc, 0, image, (1 + 4) * 512, wordDoc.size)
        return image
    }

    @Test
    fun parsesBinaryOleWordDocWithRussianCyrillicAndStripsTocFields() {
        val utf16Content = buildString {
            append("\u0013 TOC \\h \\z \\o \"1-3\" \u0014")
            append("\u0013 HYPERLINK \\l \"_Toc132381161\" \u0014Глава первая\u0015")
            append(" — ")
            append("\u0013 PAGEREF _Toc132381161 \\h \u001412\u0015")
            append("\u0015\r")
            append("Привет, OpenManager! Текст на русском языке читается чисто.\r")
            append("Колонка 1\u0007Колонка 2\u0007\u0007")
            append("Значение А\u0007Значение Б\u0007\u0007")
        }
        val asciiContent = "English fallback piece works too.\r"
        val docBytes = buildMinimalOleWordDoc(utf16Content, asciiContent)

        val temp = File.createTempFile("legacy_ole_test_", ".doc")
        try {
            temp.writeBytes(docBytes)
            val result = DocxDocumentEngine.parse(temp, DocxReadingTheme.DAY, ".Hodos-5.doc").getOrThrow()
            assertTrue(result.metadata.isLegacyDoc)
            assertEquals(".Hodos-5.doc", result.metadata.fileName)
            assertTrue(result.plainText.contains("Глава первая"))
            assertTrue(result.plainText.contains("Привет, OpenManager! Текст на русском языке читается чисто."))
            assertTrue(result.plainText.contains("English fallback piece works too."))
            assertFalse("TOC instruction leaked: ${result.plainText}", result.plainText.contains("HYPERLINK"))
            assertFalse("PAGEREF instruction leaked: ${result.plainText}", result.plainText.contains("PAGEREF"))
            assertFalse("TOC marker leaked: ${result.plainText}", result.plainText.contains("_Toc132381161"))
            assertTrue("Binary table must render as HTML table", result.htmlContent.contains("<table class=\"doc-table\">"))
            assertTrue(result.htmlContent.contains("Колонка 1"))
            assertFalse("Should not show fallback error banner on valid OLE2 doc", result.htmlContent.contains("Extracted text from binary"))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun parsesRtfSavedWithDocExtensionInWindows1251() {
        val cp1251 = Charset.forName("windows-1251")
        // Matches real user screenshot (a781): \ansicpg without digits + \deflang1049 + \fcharset204
        val rtfString = "{\\rtf1\\ansi\\ansicpg\\deff0\\deflang1049\\deftab708" +
            "{\\fonttbl{\\f0\\fswiss\\fprq2\\fcharset204{\\*\\fname Arial CYR;}Arial CYR;}}" +
            "{\\info{\\title Гниль и руины}{\\author Джонатан Мэйберри }}" +
            "{\\stylesheet{\\s0 Normal;}}" +
            "{\\pard\\qc \\b Глава 1\\b0\\par}" +
            "{\\pard Привет \\'ec\\'e8\\'f0!\\par}}"
        val temp = File.createTempFile("legacy_rtf_test_", ".doc")
        try {
            temp.writeBytes(rtfString.toByteArray(cp1251))
            val result = DocxDocumentEngine.parse(temp, DocxReadingTheme.NIGHT, "Гниль и руины.doc").getOrThrow()
            assertTrue(result.metadata.isLegacyDoc)
            assertTrue(result.plainText.contains("Гниль и руины"))
            assertTrue(result.plainText.contains("Джонатан Мэйберри"))
            assertTrue(result.plainText.contains("Глава 1"))
            assertTrue(result.plainText.contains("Привет мир!"))
            assertFalse("Raw RTF leaked: ${result.plainText}", result.plainText.contains("\\rtf1"))
            assertFalse("Font table leaked: ${result.plainText}", result.plainText.contains("Arial CYR"))
            assertTrue(result.htmlContent.contains("<b>Глава 1</b>"))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun smartOpenAndFileListRouteDocAndRtfToDocumentViewerBeforeTextProbe() {
        assertEquals(SmartOpenKind.DOCUMENT, SmartFileOpenEngine.classifySmartOpen("application/msword", "book.doc", null))
        assertEquals(SmartOpenKind.DOCUMENT, SmartFileOpenEngine.classifySmartOpen("text/rtf", "notes.rtf", null))
        assertEquals(SmartOpenKind.DOCUMENT, SmartFileOpenEngine.classifySmartOpen("text/plain", "disguised_rtf.doc", null))

        val fragmentSrc = File(mainDir(), "java/me/zhanghai/android/files/filelist/FileListFragment.kt").readText()
        val docxIdx = fragmentSrc.indexOf("DocxViewerActivity.start(requireContext(), file.path)")
        val textProbeIdx = fragmentSrc.indexOf("isTextFileOrProbableText(file.path)")
        assertTrue("DocxViewerActivity routing must come before isTextFileOrProbableText", docxIdx in 1 until textProbeIdx)
    }
}
