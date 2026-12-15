/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer

import me.zhanghai.android.files.compat.getCustomMimeTypeFromExtension
import me.zhanghai.android.files.file.MimeTypeIcon
import me.zhanghai.android.files.file.asMimeType
import me.zhanghai.android.files.file.icon
import me.zhanghai.android.files.file.isEbook
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isViewableImage
import me.zhanghai.android.files.viewer.docx.DocxDocumentEngine
import me.zhanghai.android.files.viewer.docx.DocxReadingTheme
import me.zhanghai.android.files.viewer.docx.EbookParser
import me.zhanghai.android.files.viewer.html.MhtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory

class EbookAndMhtmlParserTest {

    private val tinyPngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
        0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
        0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
        0x42, 0x60, 0x82.toByte()
    )

    @Test
    fun `epub parses container opf chapters strips scripts and inlines images`() {
        val epubFile = File.createTempFile("om_test_", ".epub")
        try {
            ZipOutputStream(FileOutputStream(epubFile)).use { zos ->
                zos.putNextEntry(ZipEntry("mimetype"))
                zos.write("application/epub+zip".toByteArray(StandardCharsets.US_ASCII))
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("META-INF/container.xml"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                    """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/content.opf"))
                zos.write(
                    """
                    <?xml version="1.0" encoding="utf-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="uid">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>El Libro Prueba</dc:title>
                        <dc:creator>Autor Demo</dc:creator>
                      </metadata>
                      <manifest>
                        <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="img1" href="images/cover.png" media-type="image/png" properties="cover-image"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                      </spine>
                    </package>
                    """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/text/ch1.xhtml"))
                zos.write(
                    """
                    <!DOCTYPE html>
                    <html xmlns="http://www.w3.org/1999/xhtml">
                    <head><title>Cap 1</title><script>alert(1)</script></head>
                    <body>
                      <h2 onclick="evil()">Capítulo Uno</h2>
                      <p>Hola mundo desde EPUB.</p>
                      <img src="../images/cover.png" alt="Cover"/>
                    </body>
                    </html>
                    """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                )
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("OEBPS/images/cover.png"))
                zos.write(tinyPngBytes)
                zos.closeEntry()
            }

            val parsed = DocxDocumentEngine.parse(epubFile, DocxReadingTheme.NIGHT).getOrThrow()
            assertEquals("EPUB", parsed.metadata.formatLabel)
            assertTrue(parsed.htmlContent.contains("El Libro Prueba"))
            assertTrue(parsed.htmlContent.contains("Autor Demo"))
            assertTrue(parsed.htmlContent.contains("Capítulo Uno"))
            assertTrue(parsed.htmlContent.contains("Hola mundo desde EPUB."))
            assertTrue(parsed.htmlContent.contains("data:image/png;base64,"))
            assertFalse(parsed.htmlContent.contains("alert(1)"))
            assertFalse(parsed.htmlContent.contains("onclick="))
            assertTrue(parsed.plainText.contains("Hola mundo desde EPUB."))
        } finally {
            epubFile.delete()
        }
    }

    @Test
    fun `fb2 and fb2 zip render metadata sections cyrillic and embedded binary images`() {
        val coverB64 = EbookParser.encodeBase64(tinyPngBytes)
        val fb2Xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
              <description>
                <title-info>
                  <author><first-name>Иван</first-name><last-name>Петров</last-name></author>
                  <book-title>Сказка про OpenManager</book-title>
                  <coverpage><image l:href="#cover.png"/></coverpage>
                  <annotation><p>Краткое описание&nbsp;книги.</p></annotation>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Глава 1</p></title>
                  <p>Привет мир с <emphasis>форматированием</emphasis>!</p>
                </section>
              </body>
              <binary id="cover.png" content-type="image/png">$coverB64</binary>
            </FictionBook>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val fb2File = File.createTempFile("om_test_", ".fb2")
        val fb2ZipFile = File.createTempFile("om_test_", ".fb2.zip")
        try {
            fb2File.writeBytes(fb2Xml)
            val fb2Doc = DocxDocumentEngine.parse(fb2File).getOrThrow()
            assertEquals("FictionBook (FB2)", fb2Doc.metadata.formatLabel)
            assertTrue(fb2Doc.htmlContent.contains("Сказка про OpenManager"))
            assertTrue(fb2Doc.htmlContent.contains("Иван Петров"))
            assertTrue(fb2Doc.htmlContent.contains("Глава 1"))
            assertTrue(fb2Doc.htmlContent.contains("<em>форматированием</em>"))
            assertTrue(fb2Doc.htmlContent.contains("data:image/png;base64,$coverB64"))

            ZipOutputStream(FileOutputStream(fb2ZipFile)).use { zos ->
                zos.putNextEntry(ZipEntry("story.fb2"))
                zos.write(fb2Xml)
                zos.closeEntry()
            }
            val zipDoc = DocxDocumentEngine.parse(fb2ZipFile).getOrThrow()
            assertEquals("FictionBook (FB2)", zipDoc.metadata.formatLabel)
            assertTrue(zipDoc.plainText.contains("Привет мир с форматированием!"))
        } finally {
            fb2File.delete()
            fb2ZipFile.delete()
        }
    }

    @Test
    fun `mhtml unpacks quoted printable utf8 and inlines cid and content location resources`() {
        val pngB64 = EbookParser.encodeBase64(tinyPngBytes)
        val mht = buildString {
            append("From: <Saved by Chrome>\r\n")
            append("Subject: Archivo MHTML\r\n")
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: multipart/related; boundary=\"----=_NextPart_001\"; type=\"text/html\"\r\n")
            append("\r\n")
            append("------=_NextPart_001\r\n")
            append("Content-Type: text/html; charset=\"utf-8\"\r\n")
            append("Content-Transfer-Encoding: quoted-printable\r\n")
            append("Content-Location: https://example.com/index.html\r\n")
            append("\r\n")
            append("<html><body><h1>=D0=9F=D1=80=D0=B8=D0=B2=D0=B5=D1=82</h1>\r\n")
            append("<p>Line=\r\nWrapped</p>\r\n")
            append("<img src=\"cid:img1@om\">\r\n")
            append("<img src=\"https://example.com/assets/logo.png?v=1\"></body></html>\r\n")
            append("------=_NextPart_001\r\n")
            append("Content-Type: image/png\r\n")
            append("Content-Transfer-Encoding: base64\r\n")
            append("Content-ID: <img1@om>\r\n")
            append("\r\n")
            append("$pngB64\r\n")
            append("------=_NextPart_001\r\n")
            append("Content-Type: image/png\r\n")
            append("Content-Transfer-Encoding: base64\r\n")
            append("Content-Location: https://example.com/assets/logo.png?v=1\r\n")
            append("\r\n")
            append("$pngB64\r\n")
            append("------=_NextPart_001--\r\n")
        }.toByteArray(StandardCharsets.ISO_8859_1)

        val parsed = MhtmlParser.parse(mht)
        assertEquals("Archivo MHTML", parsed.title)
        assertEquals("https://example.com/index.html", parsed.baseUrl)
        assertTrue(parsed.html.contains("Привет"))
        assertTrue(parsed.html.contains("LineWrapped"))
        val expectedDataUri = "data:image/png;base64,$pngB64"
        assertFalse(parsed.html.contains("cid:img1@om"))
        assertTrue(parsed.html.contains("<img src=\"$expectedDataUri\">"))
    }

    @Test
    fun `mime mappings and viewable image flags keep djvu chm fb2 mhtm out of image and text crashes`() {
        assertEquals("application/vnd.ms-htmlhelp", getCustomMimeTypeFromExtension("chm"))
        assertEquals("application/x-fictionbook+xml", getCustomMimeTypeFromExtension("fb2"))
        assertEquals("multipart/related", getCustomMimeTypeFromExtension("mhtm"))
        assertEquals("multipart/related", getCustomMimeTypeFromExtension("mhtml"))
        assertEquals("image/vnd.djvu", getCustomMimeTypeFromExtension("djvu"))

        val djvu = "image/vnd.djvu".asMimeType()
        assertFalse(djvu.isImage)
        assertFalse(djvu.isViewableImage)
        assertTrue(djvu.isEbook)
        assertEquals(MimeTypeIcon.EBOOK, djvu.icon)

        val chm = "application/vnd.ms-htmlhelp".asMimeType()
        assertTrue(chm.isEbook)
        assertEquals(MimeTypeIcon.EBOOK, chm.icon)

        val fb2 = "application/x-fictionbook+xml".asMimeType()
        assertTrue(fb2.isEbook)
        assertEquals(MimeTypeIcon.EBOOK, fb2.icon)

        val png = "image/png".asMimeType()
        assertTrue(png.isImage)
        assertTrue(png.isViewableImage)

        val psd = "image/vnd.adobe.photoshop".asMimeType()
        assertTrue(psd.isImage)
        assertFalse(psd.isViewableImage)
    }

    @Test
    fun `xml factory configuration tolerates android harmony UnsupportedOperationException`() {
        val harmonyLikeFactory = object : DocumentBuilderFactory() {
            override fun newDocumentBuilder(): DocumentBuilder = throw UnsupportedOperationException()
            override fun setAttribute(name: String?, value: Any?) = throw UnsupportedOperationException()
            override fun getAttribute(name: String?): Any = throw UnsupportedOperationException()
            override fun setFeature(name: String?, value: Boolean) = throw UnsupportedOperationException()
            override fun getFeature(name: String?): Boolean = throw UnsupportedOperationException()
            override fun setXIncludeAware(state: Boolean) = throw UnsupportedOperationException()
            override fun setExpandEntityReferences(expandEntityRef: Boolean) = throw UnsupportedOperationException()
        }

        val configured = EbookParser.configureXmlFactory(harmonyLikeFactory)
        assertTrue(configured.isNamespaceAware)
    }
}
