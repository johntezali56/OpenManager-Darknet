/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

class PdfTextExtractorTest {

    private fun buildPdf(objects: List<Pair<Int, ByteArray>>, rootId: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(Charsets.ISO_8859_1))
        for ((id, body) in objects) {
            out.write("$id 0 obj\n".toByteArray(Charsets.ISO_8859_1))
            out.write(body)
            out.write("\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }
        out.write("trailer << /Size ${objects.size + 1} /Root $rootId 0 R >>\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    private fun deflate(data: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    @Test
    fun extractsPlainTjKerningTJAndMultiPageKids() {
        val page1Content = "BT /F1 12 Tf 40 780 Td (Hello) Tj 0 -20 Td [(World) -200 (PDF)] TJ ET"
        val page2Content = "BT /F1 12 Tf 40 780 Td (Second page) Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${page1Content.length} >>\nstream\n$page1Content\nendstream".toByteArray(),
                5 to "<< /Type /Page /Parent 2 0 R /Contents 6 0 R >>".toByteArray(),
                6 to "<< /Length ${page2Content.length} >>\nstream\n$page2Content\nendstream".toByteArray()
            )
        )

        assertEquals("Hello\nWorld PDF", PdfTextExtractor.extractPageText(pdf, 0))
        assertEquals("Second page", PdfTextExtractor.extractPageText(pdf, 1))
        assertEquals("", PdfTextExtractor.extractPageText(pdf, 2))
    }

    @Test
    fun extractsFlateCompressedContentAndEscapedLiterals() {
        val raw = "BT /F1 12 Tf 40 700 Td (Line \\(1\\) \\\\ \\101 (nested)) Tj ET"
        val compressed = deflate(raw.toByteArray(Charsets.ISO_8859_1))
        val header = "<< /Length ${compressed.size} /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1)
        val footer = "\nendstream".toByteArray(Charsets.ISO_8859_1)
        val obj4 = header + compressed + footer

        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                4 to obj4
            )
        )

        val text = PdfTextExtractor.extractPageText(pdf, 0)
        assertEquals("Line (1) \\ A (nested)", text)
    }

    @Test
    fun decodesToUnicodeCMapBfCharAndBfRange() {
        val cmap = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            1 begincodespacerange
            <0000> <FFFF>
            endcodespacerange
            2 beginbfchar
            <0001> <0048>
            <0002> <0069>
            endbfchar
            1 beginbfrange
            <0010> <0012> <0041>
            endbfrange
            endcmap
        """.trimIndent()
        val content = "BT /F1 12 Tf 40 700 Td <00010002001000110012> Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${content.length} >>\nstream\n$content\nendstream".toByteArray(),
                5 to "<< /Type /Font /Subtype /Type0 /ToUnicode 6 0 R >>".toByteArray(),
                6 to "<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream".toByteArray()
            )
        )

        val text = PdfTextExtractor.extractPageText(pdf, 0)
        assertTrue("Expected CMap decoded 'HiABC', got '$text'", text == "HiABC")
    }

    @Test
    fun parsedDocumentServesEveryPageAndReadsASharedFontOnce() {
        val cmap = """
            begincmap
            1 beginbfrange
            <0010> <0012> <0041>
            endbfrange
            endcmap
        """.trimIndent()
        val page1 = "BT /F1 12 Tf 40 700 Td <001000110012> Tj ET"
        val page2 = "BT /F1 12 Tf 40 700 Td <00120011> Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R 7 0 R] /Resources << /Font << /F1 5 0 R >> >> /Count 2 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${page1.length} >>\nstream\n$page1\nendstream".toByteArray(),
                5 to "<< /Type /Font /Subtype /Type0 /ToUnicode 6 0 R >>".toByteArray(),
                6 to "<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream".toByteArray(),
                7 to "<< /Type /Page /Parent 2 0 R /Contents 8 0 R >>".toByteArray(),
                8 to "<< /Length ${page2.length} >>\nstream\n$page2\nendstream".toByteArray()
            )
        )

        val parsed = requireNotNull(PdfTextExtractor.parse(pdf))
        assertEquals(2, parsed.pageCount)
        assertEquals("ABC", PdfTextExtractor.extractPageText(parsed, 0))
        assertEquals("CB", PdfTextExtractor.extractPageText(parsed, 1))
        // The inherited font was read once, for both pages.
        assertEquals(setOf(5), parsed.cmaps.keys)
        // A page asked again comes from what was kept, the same as reading the file again.
        assertEquals("ABC", parsed.texts[0])
        assertEquals("ABC", PdfTextExtractor.extractPageText(parsed, 0))
        assertEquals("CB", PdfTextExtractor.extractPageText(pdf, 1))
        assertEquals("", PdfTextExtractor.extractPageText(parsed, 2))
        assertEquals("", PdfTextExtractor.extractPageText(parsed, -1))
    }

    @Test
    fun aScannedPagesPictureDataIsSkippedWhenLookingForObjects() {
        // Picture bytes as a scanner writes them, with an "N 0 obj" header in them by chance.
        val picture = ByteArrayOutputStream()
        for (i in 0 until 600) picture.write(0x80 + i % 128)
        picture.write("\n3 0 obj\n<< /Type /Page /Contents 6 0 R >>\nendobj\n/Root 9 0 R\n".toByteArray())
        for (i in 0 until 600) picture.write(0xFF - i % 100)
        val data = picture.toByteArray()
        val content = "q 100 0 0 100 0 0 cm /Im1 Do Q BT 40 700 Td (Hola) Tj ET"
        val image = ByteArrayOutputStream()
        image.write("<< /Type /XObject /Subtype /Image /Length ${data.size} >>\nstream\n".toByteArray())
        image.write(data)
        image.write("\nendstream".toByteArray())
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R /Resources << /XObject << /Im1 5 0 R >> >> >>"
                    .toByteArray(),
                4 to "<< /Length ${content.length} >>\nstream\n$content\nendstream".toByteArray(),
                5 to image.toByteArray()
            )
        )

        val parsed = requireNotNull(PdfTextExtractor.parse(pdf))
        assertEquals(1, parsed.pageCount)
        assertTrue(parsed.objects.getValue(3).header.contains("/XObject"))
        assertEquals("Hola", PdfTextExtractor.extractPageText(parsed, 0))
        val raw = PdfTextExtractor.Latin1Text(pdf)
        // The trailer's /Root is the one read, not the one in the picture.
        assertEquals(1, PdfTextExtractor.findLastRootId(raw))
    }

    @Test
    fun objectHeadersAreFoundAsTheRegexFoundThem() {
        val raw = PdfTextExtractor.Latin1Text("12 0 obj x\n7  3\tobj\nobjx 4 0 objects a5 0 obj\r9 0 obj".toByteArray())
        val first = requireNotNull(PdfTextExtractor.findObjHeader(raw, 0))
        assertEquals(12, first.id)
        assertEquals(0, first.start)
        val second = requireNotNull(PdfTextExtractor.findObjHeader(raw, first.end))
        assertEquals(7, second.id)
        val third = requireNotNull(PdfTextExtractor.findObjHeader(raw, second.end))
        assertEquals(9, third.id)
        assertNull(PdfTextExtractor.findObjHeader(raw, third.end))
        assertEquals("A\u00e9\u00ff", PdfTextExtractor.Latin1Text(byteArrayOf(0x41, 0xE9.toByte(), 0xFF.toByte())).toString())
    }

    @Test
    fun nothingToParseGivesNoDocument() {
        assertNull(PdfTextExtractor.parse(ByteArray(0)))
        assertNull(PdfTextExtractor.parse("%PDF-1.4\n%%EOF\n".toByteArray()))
        assertNull(PdfTextExtractor.parse(buildPdf(listOf(1 to "<< /Type /Catalog >>".toByteArray()))))
        assertEquals("", PdfTextExtractor.extractPageText(ByteArray(3), 0))
    }
}
