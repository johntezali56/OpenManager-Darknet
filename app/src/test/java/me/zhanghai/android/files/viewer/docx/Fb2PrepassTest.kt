/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import javax.xml.parsers.DocumentBuilderFactory

/** The streaming FictionBook reader: big books, broken markup, encodings and the picture budget. */
class Fb2PrepassTest {

    private val roomy = Fb2Limits(
        maxTextBytes = 16L * 1024 * 1024,
        maxImages = 80,
        maxSingleImageBytes = 4 * 1024 * 1024,
        maxTotalImageBytes = 12 * 1024 * 1024
    )

    private fun picture(seed: Int, size: Int = 600): String =
        EbookParser.encodeBase64(ByteArray(size) { (it * 31 + seed * 7).toByte() })

    private fun open(bytes: ByteArray, limits: Fb2Limits = roomy, name: String = "book.fb2"): DocxDocument =
        EbookParser.parseFb2Stream(
            { ByteArrayInputStream(bytes) }, DocxReadingTheme.DAY, name, bytes.size.toLong(), "/sdcard/$name",
            limits
        )

    /** What the pass writes must be XML that a strict parser takes as it is. */
    private fun assertStrictXml(bytes: ByteArray, limits: Fb2Limits = roomy): Fb2Prepass.Result {
        val result = Fb2Prepass(limits).run(ByteArrayInputStream(bytes))
        assertNotNull("the pass should read it", result)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        factory.newDocumentBuilder().parse(ByteArrayInputStream(result!!.xml.toByteArray()))
        return result
    }

    @Test
    fun aBookLargerThanTheOldLimitOpensWithItsCover() {
        val file = File.createTempFile("om_big_", ".fb2")
        try {
            val cover = picture(1)
            val inText = picture(2)
            BufferedOutputStream(FileOutputStream(file), 1 shl 16).use { out ->
                out.write(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
                    <description><title-info><book-title>Большая книга</book-title>
                    <coverpage><image l:href="#cover.jpg"/></coverpage></title-info></description>
                    <body><section><title><p>Глава первая</p></title>
                    """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                )
                repeat(2000) { out.write("<p>Строка номер $it из большой книги.</p>\n".toByteArray(StandardCharsets.UTF_8)) }
                out.write("<image l:href=\"#pic.png\"/><p>Последняя строка.</p></section></body>\n".toByteArray())
                // 36 MB of pictures nobody shows, ahead of the two that are shown.
                val line = ("QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9wcXJzdHV2d3h5ejAx\n")
                    .toByteArray(StandardCharsets.US_ASCII)
                for (n in 0 until 150) {
                    out.write("<binary id=\"noise$n.png\" content-type=\"image/png\">\n".toByteArray())
                    repeat(240 * 1024 / line.size) { out.write(line) }
                    out.write("</binary>\n".toByteArray())
                }
                out.write("<binary id=\"pic.png\" content-type=\"image/png\">$inText</binary>\n".toByteArray())
                out.write("<binary id=\"cover.jpg\" content-type=\"image/jpeg\">$cover</binary>\n".toByteArray())
                out.write("</FictionBook>\n".toByteArray())
            }
            assertTrue("the file should be over the old 32 MB limit", file.length() > 34L * 1024 * 1024)

            val doc = DocxDocumentEngine.parse(file).getOrThrow()
            assertEquals("FictionBook (FB2)", doc.metadata.formatLabel)
            assertFalse(doc.truncated)
            assertTrue(doc.htmlContent.contains("Большая книга"))
            assertTrue(doc.plainText.contains("Последняя строка."))
            assertTrue(doc.htmlContent.contains("data:image/jpeg;base64,$cover"))
            assertTrue(doc.htmlContent.contains("data:image/png;base64,$inText"))
            assertFalse("pictures nobody shows stay out", doc.htmlContent.contains("noise"))
            assertEquals(2, doc.metadata.imageCount)
        } finally {
            file.delete()
        }
    }

    @Test
    fun brokenMarkupIsMendedLikeABrowserWould() {
        val cover = picture(3)
        val xml = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                // No xmlns:l, yet l:href is used; a DOCTYPE with an internal subset.
                "<!DOCTYPE FictionBook [ <!ENTITY x \"y\"> ]>\n" +
                "<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\">\n" +
                "<description><title-info><book-title>Rotten &amp; mended</book-title>\n" +
                "<coverpage><image l:href=#cover.png></coverpage></title-info></description>\n" +
                "<body><section>\n" +
                "<p>Space&nbsp;here, stray & here, &copy 2026, &unknown; and &#x1F600;&#0;.</p>\n" +
                "<p>a < b > c ]]> d</p>\n" +
                "<p id=\"one\" id=\"two\" class=plain>Twice</p>\n" +
                "<p><emphasis><strong>crossed</emphasis></strong> tags</p>\n" +
                "<p>never closed\n" +
                "<p>control\u0001char</p>\n" +
                "<empty-line>\n" +
                "<p>after <a l:href=\"http://example.com/?a=1&b=2&copy=3\">link</a></p>\n" +
                "<p>Undeclared <foo:bar>prefix</foo:bar> and <x:y:z>colons</x:y:z></p>\n" +
                "</section></body></FictionBook>\n" +
                "<body><p>After a stray root end.</p></body>\n" +
                "<binary id=\"cover.png\" content-type=\"image/png\">$cover</binary>\n"
            ).toByteArray(StandardCharsets.UTF_8)

        assertStrictXml(xml)
        val doc = open(xml)
        val text = doc.plainText
        assertTrue(text, text.contains("Space here"))
        assertTrue(text, text.contains("stray & here"))
        assertTrue(text, text.contains("© 2026"))
        assertTrue(text, text.contains("&unknown;"))
        assertTrue(text, text.contains("😀."))
        assertTrue(text, text.contains("a < b > c ]]> d"))
        assertTrue(text, text.contains("Twice"))
        assertTrue(text, text.contains("crossed tags"))
        assertTrue(text, text.contains("never closed"))
        assertTrue(text, text.contains("controlchar"))
        assertTrue(text, text.contains("Undeclared prefix and colons"))
        assertTrue(text, text.contains("After a stray root end."))
        assertTrue(doc.htmlContent.contains("<strong>crossed</strong>"))
        assertTrue(doc.htmlContent.contains("href=\"http://example.com/?a=1&amp;b=2&amp;copy=3\""))
        assertTrue(doc.htmlContent.contains("data:image/png;base64,$cover"))
        assertTrue(doc.htmlContent.contains("Rotten &amp; mended"))
    }

    @Test
    fun windows1251BooksKeepTheirLettersOnBothPaths() {
        val xml = (
            "<?xml version=\"1.0\" encoding=\"windows-1251\"?>\n" +
                "<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\">\n" +
                "<description><title-info><book-title>Война и мир</book-title></title-info></description>\n" +
                "<body><p>Привет,&nbsp;мир — «ёлка».</p></body></FictionBook>\n"
            ).toByteArray(Charset.forName("windows-1251"))

        assertStrictXml(xml)
        val streamed = open(xml)
        assertTrue(streamed.plainText, streamed.plainText.contains("Привет, мир — «ёлка»."))
        assertTrue(streamed.htmlContent.contains("Война и мир"))

        // The old way: &nbsp; makes the first parse fail, and the retry used to read UTF-8 bytes
        // as windows-1251.
        val old = EbookParser.parseFb2Bytes(xml, DocxReadingTheme.DAY, "war.fb2", xml.size.toLong(), "/war.fb2")
        assertTrue(old.plainText, old.plainText.contains("Привет, мир — «ёлка»."))
    }

    @Test
    fun aBookPastTheTextLimitShowsItsStartWithThePicturesOfThatPart() {
        val cover = picture(4)
        val early = picture(5)
        val late = picture(6)
        val unused = picture(7)
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\" xmlns:l=\"http://www.w3.org/1999/xlink\">\n")
        sb.append("<description><title-info><book-title>Long</book-title>")
        sb.append("<coverpage><image l:href=\"#cover.png\"/></coverpage></title-info></description>\n<body><section>\n")
        sb.append("<p>First paragraph.</p><image l:href=\"#early.png\"/>\n")
        repeat(400) { sb.append("<p>Filler paragraph number $it, long enough to count.</p>\n") }
        sb.append("<image l:href=\"#late.png\"/><p>Last paragraph.</p>\n</section></body>\n")
        for ((id, data) in listOf("unused.png" to unused, "late.png" to late, "early.png" to early, "cover.png" to cover)) {
            sb.append("<binary id=\"$id\" content-type=\"image/png\">$data</binary>\n")
        }
        sb.append("</FictionBook>\n")
        val xml = sb.toString().toByteArray(StandardCharsets.UTF_8)
        val limits = roomy.copy(maxTextBytes = 4096)

        val result = assertStrictXml(xml, limits)
        assertTrue(result.truncated)
        assertEquals(setOf("cover.png", "early.png"), result.binaries.keys)

        val doc = open(xml, limits)
        assertTrue(doc.truncated)
        assertTrue(doc.plainText.contains("First paragraph."))
        assertFalse(doc.plainText.contains("Last paragraph."))
        assertTrue(doc.htmlContent.contains(cover))
        assertTrue(doc.htmlContent.contains(early))
        assertFalse(doc.htmlContent.contains(late))
        assertFalse(doc.htmlContent.contains(unused))
    }

    @Test
    fun thePictureBudgetGivesWayToTheCover() {
        val cover = picture(8, 3000)
        val first = picture(9, 3000)
        val second = picture(10, 3000)
        val xml = (
            "<FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info>" +
                "<coverpage><image l:href=\"#cover\"/></coverpage></title-info></description>" +
                "<body><image l:href=\"#first\"/><image l:href=\"#second\"/><p>Text.</p></body>" +
                "<binary id=\"first\" content-type=\"image/png\">$first</binary>" +
                "<binary id=\"second\" content-type=\"image/png\">$second</binary>" +
                "<binary id=\"cover\" content-type=\"image/png\">$cover</binary></FictionBook>"
            ).toByteArray(StandardCharsets.UTF_8)
        // Room for two of the three.
        val limits = roomy.copy(maxTotalImageBytes = 7000)
        val result = assertStrictXml(xml, limits)
        assertEquals(setOf("first", "cover"), result.binaries.keys)
        val doc = open(xml, limits)
        assertTrue(doc.htmlContent.contains(cover))
        assertTrue(doc.htmlContent.contains(first))
        assertFalse(doc.htmlContent.contains(second))

        // A single picture over its own limit is dropped, the others stay.
        val result2 = assertStrictXml(xml, roomy.copy(maxSingleImageBytes = 2000))
        assertTrue(result2.binaries.isEmpty())
    }

    @Test
    fun aHostileBinaryCannotLeaveTheImageAttribute() {
        val payload = "AAAA\" onerror=\"alert(1)"
        val xml = (
            "<FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info>" +
                "<coverpage><image l:href=\"#c\"/></coverpage></title-info></description><body><p>x</p></body>" +
                "<binary id=\"c\" content-type='image/png\" onload=\"alert(2)'>" +
                payload + "</binary></FictionBook>"
            ).toByteArray(StandardCharsets.UTF_8)
        for (html in listOf(
            open(xml).htmlContent,
            EbookParser.parseFb2Bytes(xml, DocxReadingTheme.DAY, "x.fb2", 1, "/x.fb2").htmlContent
        )) {
            assertFalse(html, html.contains("onerror=\""))
            assertFalse(html, html.contains("onload=\""))
            // Only base64 letters are left, and '=' is one of them.
            assertTrue(html, html.contains("data:image/pngonloadalert2;base64,AAAAonerror=alert1\""))
        }
        assertEquals("image/png", sanitizeDataUriType(" Image/PNG "))
        assertEquals("image/svg+xml", sanitizeDataUriType("image/svg+xml"))
        assertEquals("image/jpeg", sanitizeDataUriType(""))
        assertEquals("image/jpeg", sanitizeDataUriType("png"))
        assertEquals("image/jpeg", sanitizeDataUriType("image/"))
    }

    @Test
    fun deepNestingStaysWithinTheStack() {
        val sb = StringBuilder("<FictionBook><body>")
        repeat(5000) { sb.append("<section>") }
        sb.append("<p>Deep down.</p>")
        repeat(5000) { sb.append("</section>") }
        sb.append("<p>Back up.</p></body></FictionBook>")
        val xml = sb.toString().toByteArray(StandardCharsets.UTF_8)
        assertStrictXml(xml)
        val doc = open(xml)
        assertTrue(doc.plainText.contains("Deep down."))
        assertTrue(doc.plainText.contains("Back up."))
    }

    @Test
    fun filesThePassCannotReadGoTheOldWay() {
        fun run(bytes: ByteArray) = Fb2Prepass(roomy).run(ByteArrayInputStream(bytes))
        val book = "<?xml version=\"1.0\"?><FictionBook><body><p>Hi</p></body></FictionBook>"
        assertNull(run(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + book.toByteArray(StandardCharsets.UTF_16BE)))
        assertNull(run(book.toByteArray(StandardCharsets.UTF_16LE)))
        assertNull(run(byteArrayOf(0x4C, 0x6F, 0xA7.toByte(), 0x94.toByte(), 0x40)))
        assertNull(run(ByteArray(0)))
        assertNull(run("just some text, no element".toByteArray()))
        assertNull(run("<?xml version=\"1.0\" encoding=\"UTF-16\"?><FictionBook/>".toByteArray()))
        if (Charset.isSupported("IBM037")) {
            assertNull(run("<?xml version=\"1.0\" encoding=\"IBM037\"?><FictionBook/>".toByteArray()))
        }
        // UTF-16 still opens, the old way.
        val utf16 = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "<?xml version=\"1.0\" encoding=\"UTF-16\"?><FictionBook><body><p>Привет</p></body></FictionBook>"
                .toByteArray(StandardCharsets.UTF_16BE)
        assertTrue(open(utf16).plainText.contains("Привет"))
        // A UTF-8 mark wins over the declaration.
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "<?xml version=\"1.0\" encoding=\"windows-1251\"?><FictionBook><body><p>Ёж</p></body></FictionBook>"
                .toByteArray(StandardCharsets.UTF_8)
        assertStrictXml(bom)
        assertTrue(open(bom).plainText.contains("Ёж"))
    }

    @Test
    fun htmlNamesMapToTheirCharacters() {
        assertEquals(160, Fb2Entities.codeOf("nbsp"))
        assertEquals(192, Fb2Entities.codeOf("Agrave"))
        assertEquals(255, Fb2Entities.codeOf("yuml"))
        assertEquals(8364, Fb2Entities.codeOf("euro"))
        assertEquals(8470, Fb2Entities.codeOf("numero"))
        assertEquals(10216, Fb2Entities.codeOf("lang"))
        assertEquals(962, Fb2Entities.codeOf("sigmaf"))
        assertNull(Fb2Entities.codeOf("unknown"))
        // &#150; in a book means what windows-1252 puts there: an en dash.
        val xml = "<FictionBook><body><p>a&#150;b &#x97; c</p></body></FictionBook>".toByteArray()
        assertTrue(open(xml).plainText.contains("a–b — c"))
    }

    @Test
    fun theLimitsFollowTheHeap() {
        val small = Fb2Limits.forHeap(16L * 1024 * 1024)
        assertEquals(Fb2Limits.MIN_TEXT_BYTES, small.maxTextBytes)
        assertEquals(1024 * 1024, small.maxTotalImageBytes)
        val large = Fb2Limits.forHeap(512L * 1024 * 1024)
        assertEquals(16L * 1024 * 1024, large.maxTextBytes)
        assertEquals(12 * 1024 * 1024, large.maxTotalImageBytes)
        assertEquals(4 * 1024 * 1024, large.maxSingleImageBytes)
        val quarter = large.smaller()!!
        assertEquals(4L * 1024 * 1024, quarter.maxTextBytes)
        assertEquals(3 * 1024 * 1024, quarter.maxTotalImageBytes)
        var floor: Fb2Limits? = large
        var steps = 0
        while (floor != null) {
            floor = floor.smaller()
            steps++
        }
        assertTrue(steps in 2..6)
    }
}
