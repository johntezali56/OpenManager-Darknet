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
        assertEquals(setOf(5), parsed.fonts.keys)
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
    fun aPagesContentsReferenceCanBeToAnArrayOfStreams() {
        // As an editor rewrites a Chromium PDF (a999): the page's own stream between a `q` and a
        // `Q`, and `/Contents` a reference to the array of the three. Every page read as empty.
        val content = "BT /F1 12 Tf 40 700 Td (Primera) Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<</Pages 2 0 R /Type/Catalog>>".toByteArray(),
                2 to "<</Count 2/Kids 10 0 R /Type/Pages>>".toByteArray(),
                3 to "<</Contents 8 0 R /MediaBox[ 0 0 595 841]/Parent 2 0 R /Type/Page>>".toByteArray(),
                4 to "<</Length ${content.length}>>\nstream\n$content\nendstream".toByteArray(),
                5 to "<</Length 2>>\nstream\nq \nendstream".toByteArray(),
                6 to "<</Length 2>>\nstream\n Q\nendstream".toByteArray(),
                // Its filter is an array: still one stream, not an array of streams.
                7 to deflate("BT /F1 12 Tf 40 700 Td (Segunda) Tj ET".toByteArray()).let {
                    "<</Filter[/FlateDecode]/Length ${it.size}>>\nstream\n".toByteArray() + it + "\nendstream".toByteArray()
                },
                8 to "[ 5 0 R  4 0 R  6 0 R ]".toByteArray(),
                9 to "<</Contents 7 0 R /Parent 2 0 R /Type/Page>>".toByteArray(),
                10 to "[ 3 0 R  9 0 R ]".toByteArray()
            )
        )
        val parsed = requireNotNull(PdfTextExtractor.parse(pdf))
        assertEquals(2, parsed.pageCount)
        assertEquals("Primera", PdfTextExtractor.extractPageText(parsed, 0))
        assertEquals("Segunda", PdfTextExtractor.extractPageText(parsed, 1))
    }

    @Test
    fun aStreamWithoutAUsableLengthEndsAtItsEndstream() {
        val content = "BT /F1 12 Tf 40 700 Td (Hola) Tj ET"
        for (length in listOf("6 0 R", "3", "99999999", "2147483647")) {
            val pdf = buildPdf(
                listOf(
                    1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                    2 to "<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>".toByteArray(),
                    3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                    4 to "<< /Length $length >>\nstream\n$content\nendstream".toByteArray(),
                    5 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                    6 to "${content.length}".toByteArray()
                )
            )
            val parsed = requireNotNull(PdfTextExtractor.parse(pdf))
            assertEquals("/Length $length", 2, parsed.pageCount)
            assertEquals("/Length $length", "Hola", PdfTextExtractor.extractPageText(parsed, 1))
        }
    }

    @Test
    fun numbersReadAsKotlinReadsThem() {
        val words = listOf(
            "0", "-0", "1", "+7", "-12.5", ".75", "-.23999999", "841.91998", "3.1249292", "-27993.111", "5.",
            "0.000000", "00012", "123456789012345678", "1234567890123456789012", "0.00000000000000000000012",
            "1e3", "-", ".", "+.", "--5", "1.2.3", "5-3", "Tj", "re", "f*", ""
        )
        for (word in words) {
            val expected = word.toFloatOrNull()
            val raw = PdfTextExtractor.Latin1Text("[$word]".toByteArray())
            val actual = PdfTextExtractor.parseNumber(raw, 1, 1 + word.length)
            assertEquals(word, expected ?: Float.NaN, actual, 0f)
        }
    }

    @Test
    fun hexStringsAllowSpacesAndAnOddLastDigit() {
        val content = "BT /F1 12 Tf 40 700 Td <48 6F\n6c 61 2> Tj <7a> Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${content.length} >>\nstream\n$content\nendstream".toByteArray()
            )
        )
        // The last "2" is 0x20, a space.
        assertEquals("Hola z", PdfTextExtractor.extractPageText(pdf, 0))
    }

    /** A Chromium (Skia) page: ToUnicode with ranges in arrays, `/W` widths, glyphs moved to one by one. */
    private fun chromiumCyrillicPdf(content: String, extraObjects: List<Pair<Int, ByteArray>> = emptyList(),
                                    pageResources: String = "/Font <</F4 4 0 R>>"): ByteArray {
        // Glyphs 3 = space, 0x10-0x13 = "Прив" (an array range), 0x20-0x22 = "ет!", 0x420 = "?".
        // The array's characters read as a range of codes would turn glyph 0x420 into "й".
        val cmap = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            /CMapName /Adobe-Identity-UCS def
            1 begincodespacerange
            <0000> <FFFF>
            endcodespacerange
            2 beginbfchar
            <0003> <0020>
            <0420> <003F>
            endbfchar
            3 beginbfrange
            <0010> <0013> [<041F> <0440> <0438> <0432>]
            <0020> <0021> [<0435> <0442>]
            <0022> <0022> <0021>
            endbfrange
            endcmap
            CMapName currentdict /CMap defineresource pop
            end
            end
        """.trimIndent()
        val cmapStream = deflate(cmap.toByteArray(Charsets.ISO_8859_1))
        val cmapObj = "<</Filter /FlateDecode /Length ${cmapStream.size}>> stream\n".toByteArray(Charsets.ISO_8859_1) +
            cmapStream + "\nendstream".toByteArray(Charsets.ISO_8859_1)
        val contentStream = deflate(content.toByteArray(Charsets.ISO_8859_1))
        val contentObj = "<</Filter /FlateDecode /Length ${contentStream.size}>> stream\n".toByteArray(Charsets.ISO_8859_1) +
            contentStream + "\nendstream".toByteArray(Charsets.ISO_8859_1)
        return buildPdf(
            listOf(
                1 to "<</Type /Catalog /Pages 2 0 R>>".toByteArray(),
                2 to "<</Type /Pages /Kids [3 0 R] /Count 1>>".toByteArray(),
                3 to ("<</Type /Page /Resources <</ProcSet [/PDF /Text] $pageResources>> " +
                    "/MediaBox [0 0 612 792] /Contents 8 0 R /Parent 2 0 R>>").toByteArray(),
                4 to ("<</Type /Font /Subtype /Type0 /BaseFont /AAAAAA+Roboto /Encoding /Identity-H " +
                    "/DescendantFonts [5 0 R] /ToUnicode 6 0 R>>").toByteArray(),
                5 to ("<</Type /Font /Subtype /CIDFontType2 /BaseFont /AAAAAA+Roboto /CIDToGIDMap /Identity " +
                    "/W [3 [250.5] 16 19 600 32 [500 520.25] 34 34 300]>>").toByteArray(),
                6 to cmapObj,
                8 to contentObj
            ) + extraObjects
        )
    }

    @Test
    fun chromiumCyrillicWordsGlyphByGlyphReadAsWordsAndLines() {
        // As Skia prints a page: the CTM flips y, each word in its own BT with the same Tm,
        // glyphs one by one with Td, a space glyph of its own between words.
        val content = """
            1 0 0 -1 0 792 cm
            q
            .75 0 0 .75 72 72 cm
            /P <</MCID 0 >>BDC
            BT
            /F4 16 Tf
            1 0 0 -1 0 0 Tm
            0 -20 Td <0010> Tj
            9.6 0 Td <0011> Tj
            9.6 0 Td <0012> Tj
            9.6 0 Td <0013> Tj
            ET
            BT
            /F4 16 Tf
            1 0 0 -1 0 0 Tm
            38.4 -20 Td <0003> Tj
            ET
            BT
            /F4 16 Tf
            1 0 0 -1 0 0 Tm
            42.408 -20 Td <0010001100120013002000210022> Tj
            ET
            EMC
            BT
            /F4 16 Tf
            1 0 0 -1 0 0 Tm
            0 -44 Td <001200130420> Tj
            ET
            Q
        """.trimIndent()
        val text = PdfTextExtractor.extractPageText(chromiumCyrillicPdf(content), 0)
        assertEquals("Прив Привет!\nив?", text)
    }

    @Test
    fun cidWidthsReadBothForms() {
        val widths = PdfTextExtractor.parseCidWidths("3 [250.5] 16 19 600 32 [500 520.25] 34 34 300")
        assertEquals(0.2505f, widths.getValue(3), 1e-6f)
        assertEquals(0.6f, widths.getValue(16), 1e-6f)
        assertEquals(0.6f, widths.getValue(19), 1e-6f)
        assertEquals(0.52025f, widths.getValue(33), 1e-6f)
        assertEquals(0.3f, widths.getValue(34), 1e-6f)
        assertEquals(8, widths.size)
    }

    @Test
    fun aFormXObjectsTextIsReadWithItsOwnFonts() {
        val form = "BT /F9 12 Tf 0 0 Td <0010001100120013> Tj ET"
        val formObj = ("<</Type /XObject /Subtype /Form /BBox [0 0 200 50] /Matrix [1 0 0 1 0 -100] " +
            "/Resources <</Font <</F9 4 0 R>>>> /Length ${form.length}>> stream\n$form\nendstream").toByteArray()
        // The form draws itself again: that loop is cut.
        val selfForm = "/X1 Do BT /F9 12 Tf 0 0 Td <0022> Tj ET"
        val selfObj = ("<</Type /XObject /Subtype /Form /Resources <</Font <</F9 4 0 R>> /XObject <</X1 10 0 R>>>> " +
            "/Length ${selfForm.length}>> stream\n$selfForm\nendstream").toByteArray()
        val content = "BT /F4 12 Tf 40 700 Td <002000210022> Tj ET q 1 0 0 1 40 700 cm /Fm1 Do Q /X1 Do"
        val pdf = chromiumCyrillicPdf(
            content,
            listOf(9 to formObj, 10 to selfObj),
            "/Font <</F4 4 0 R>> /XObject <</Fm1 9 0 R /X1 10 0 R>>"
        )
        assertEquals("ет!\nПрив\n!", PdfTextExtractor.extractPageText(pdf, 0))
    }

    @Test
    fun type3FontsOfOneByteCodesUseTheirFontMatrix() {
        // Skia turns variable fonts and shadowed text into Type3 fonts: one byte a glyph.
        val cmap = """
            begincmap
            1 begincodespacerange <00> <FF> endcodespacerange
            2 beginbfchar
            <01> <0414>
            <02> <0020>
            endbfchar
            1 beginbfrange
            <03> <05> <0430>
            endbfrange
            endcmap
        """.trimIndent()
        // Glyph space of 2048 units an em; the words are positioned one by one.
        val content = "BT /T3 10 Tf 1 0 0 1 50 500 Tm <0103> Tj 1 0 0 1 61.5 500 Tm <0405> Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Resources << /Font << /T3 5 0 R >> >> /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${content.length} >>\nstream\n$content\nendstream".toByteArray(),
                5 to ("<< /Type /Font /Subtype /Type3 /FontMatrix [0.00048828 0 0 -0.00048828 0 0] " +
                    "/FirstChar 0 /LastChar 5 /Widths [0 1229 512 1024 1024 1024] /ToUnicode 6 0 R >>").toByteArray(),
                6 to "<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream".toByteArray()
            )
        )
        // "Да" ends at 50 + 6 + 5 = 61: the 0.5 gap is too small for a space.
        assertEquals("Дабв", PdfTextExtractor.extractPageText(pdf, 0))
        val spaced = String(pdf, Charsets.ISO_8859_1).replace("61.5 500 Tm", "64.0 500 Tm")
        assertEquals("Да бв", PdfTextExtractor.extractPageText(spaced.toByteArray(Charsets.ISO_8859_1), 0))
    }

    @Test
    fun fontsInAnObjectStreamAreRead() {
        val cmap = "begincmap 1 beginbfrange <0010> <0012> <0410> endbfrange endcmap"
        val packed = "<</Type /Font /Subtype /Type0 /Encoding /Identity-H /ToUnicode 6 0 R>>"
        val objStm = "5 0 $packed"
        val first = "5 0 ".length
        val stm = deflate(objStm.toByteArray(Charsets.ISO_8859_1))
        val stmObj = "<< /Type /ObjStm /N 1 /First $first /Filter /FlateDecode /Length ${stm.size} >>\nstream\n"
            .toByteArray(Charsets.ISO_8859_1) + stm + "\nendstream".toByteArray(Charsets.ISO_8859_1)
        val content = "BT /F1 12 Tf 40 700 Td <001000110012> Tj ET"
        val pdf = buildPdf(
            listOf(
                1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
                2 to "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
                3 to "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>".toByteArray(),
                4 to "<< /Length ${content.length} >>\nstream\n$content\nendstream".toByteArray(),
                6 to "<< /Length ${cmap.length} >>\nstream\n$cmap\nendstream".toByteArray(),
                7 to stmObj
            )
        )
        assertEquals("АБВ", PdfTextExtractor.extractPageText(pdf, 0))
    }

    @Test
    fun nothingToParseGivesNoDocument() {
        assertNull(PdfTextExtractor.parse(ByteArray(0)))
        assertNull(PdfTextExtractor.parse("%PDF-1.4\n%%EOF\n".toByteArray()))
        assertNull(PdfTextExtractor.parse(buildPdf(listOf(1 to "<< /Type /Catalog >>".toByteArray()))))
        assertEquals("", PdfTextExtractor.extractPageText(ByteArray(3), 0))
    }
}
