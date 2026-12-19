/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.docx

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil

/**
 * Native pure-Kotlin readers for EPUB (.epub) and FictionBook (.fb2 / .fb2.zip) e-books,
 * outputting themed HTML rendered via [DocxViewerActivity].
 */
object EbookParser {

    enum class ZipEbookKind {
        EPUB,
        FB2_ZIP,
        NONE
    }

    private const val MAX_IMAGES = 80
    private const val MAX_SINGLE_IMAGE_BYTES = 4 * 1024 * 1024
    private const val MAX_TOTAL_IMAGE_BYTES = 12 * 1024 * 1024
    private const val MAX_CHAPTERS = 500
    private const val MAX_FB2_BYTES = 32 * 1024 * 1024

    fun isFb2Xml(prefix: ByteArray, displayName: String): Boolean {
        if (displayName.endsWith(".fb2", ignoreCase = true)) {
            return true
        }
        val probe = String(prefix, StandardCharsets.ISO_8859_1).lowercase()
        return probe.contains("<fictionbook")
    }

    fun detectZipEbookKind(file: File, displayName: String): ZipEbookKind {
        val lowerName = displayName.lowercase()
        if (lowerName.endsWith(".epub")) return ZipEbookKind.EPUB
        if (lowerName.endsWith(".fb2.zip")) return ZipEbookKind.FB2_ZIP
        return try {
            ZipFile(file).use { zip ->
                when {
                    zip.getEntry("META-INF/container.xml") != null -> ZipEbookKind.EPUB
                    isEpubMimetypeEntry(zip) -> ZipEbookKind.EPUB
                    zip.getEntry("word/document.xml") == null && findFirstFb2Entry(zip) != null ->
                        ZipEbookKind.FB2_ZIP
                    else -> ZipEbookKind.NONE
                }
            }
        } catch (_: Exception) {
            ZipEbookKind.NONE
        }
    }

    private fun isEpubMimetypeEntry(zip: ZipFile): Boolean {
        val entry = zip.getEntry("mimetype") ?: return false
        return try {
            val text = zip.getInputStream(entry).use { it.readBytesBounded(128) }
                .toString(StandardCharsets.US_ASCII)
            text.contains("application/epub+zip", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun findFirstFb2Entry(zip: ZipFile): ZipEntry? {
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (!entry.isDirectory && entry.name.endsWith(".fb2", ignoreCase = true)) {
                return entry
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // EPUB Parser
    // ---------------------------------------------------------------------------------------------

    fun parseEpub(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument {
        ZipFile(file).use { zip ->
            val opfPath = resolveOpfPath(zip)
            val opfDoc = opfPath?.let { path ->
                getZipEntryCaseInsensitive(zip, path)?.let { entry ->
                    runCatching { zip.getInputStream(entry).use { parseXmlSafe(it) } }.getOrNull()
                }
            }
            val opfDir = opfPath?.substringBeforeLast('/', "")?.let {
                if (it == opfPath) "" else it
            } ?: ""

            var bookTitle = displayName.substringBeforeLast('.')
            val authors = mutableListOf<String>()
            var coverIdFromMeta: String? = null
            var coverHref: String? = null
            val manifest = LinkedHashMap<String, ManifestItem>()
            val spineIds = mutableListOf<String>()

            if (opfDoc != null) {
                val root = opfDoc.documentElement
                findDescendants(root, "title").firstOrNull()
                    ?.textContent?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { bookTitle = it }

                for (creator in findDescendants(root, "creator")) {
                    creator.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { authors += it }
                }

                for (meta in findDescendants(root, "meta")) {
                    if (meta.getAttribute("name").equals("cover", ignoreCase = true)) {
                        coverIdFromMeta = meta.getAttribute("content").trim().takeIf { it.isNotEmpty() }
                    }
                }

                for (item in findDescendants(root, "item")) {
                    val id = item.getAttribute("id").trim()
                    val href = item.getAttribute("href").trim()
                    if (href.isEmpty()) continue
                    val resolved = resolveRelativePath(opfDir, href)
                    val mediaType = item.getAttribute("media-type").trim()
                    val props = item.getAttribute("properties").trim()
                    val key = id.ifEmpty { resolved }
                    manifest[key] = ManifestItem(resolved, mediaType)
                    if (props.split(' ').any { it.equals("cover-image", ignoreCase = true) }) {
                        coverHref = resolved
                    }
                }

                if (coverHref == null && coverIdFromMeta != null) {
                    manifest[coverIdFromMeta]?.let { coverHref = it.path }
                }

                for (itemref in findDescendants(root, "itemref")) {
                    val idref = itemref.getAttribute("idref").trim()
                    if (idref.isNotEmpty()) spineIds += idref
                }
            }

            val chapterPaths = resolveEpubChapters(zip, manifest, spineIds)
            if (chapterPaths.isEmpty()) {
                throw IllegalArgumentException("Not a valid EPUB file (no readable chapters)")
            }

            val imageCache = HashMap<String, String>()
            var embeddedImageCount = 0
            var totalImageBytes = 0

            fun embedImage(zipPath: String): String? {
                imageCache[zipPath]?.let { return it }
                if (embeddedImageCount >= MAX_IMAGES) return null
                val entry = getZipEntryCaseInsensitive(zip, zipPath) ?: return null
                if (entry.size > MAX_SINGLE_IMAGE_BYTES) return null
                val bytes = runCatching {
                    zip.getInputStream(entry).use { it.readBytesBounded(MAX_SINGLE_IMAGE_BYTES + 1) }
                }.getOrNull() ?: return null
                if (bytes.size > MAX_SINGLE_IMAGE_BYTES ||
                    totalImageBytes + bytes.size > MAX_TOTAL_IMAGE_BYTES
                ) {
                    return null
                }
                val mime = imageMimeFromName(zipPath, manifest.values.firstOrNull { it.path == zipPath }?.mediaType)
                val dataUri = "data:$mime;base64,${encodeBase64(bytes)}"
                imageCache[zipPath] = dataUri
                embeddedImageCount++
                totalImageBytes += bytes.size
                return dataUri
            }

            val bodyBuilder = StringBuilder()
            val plainBuilder = StringBuilder()

            bodyBuilder.append("<h1 class=\"doc-title\">")
                .append(DocxDocumentEngine.escapeHtml(bookTitle))
                .append("</h1>\n")
            plainBuilder.append(bookTitle).append("\n")

            if (authors.isNotEmpty()) {
                val authorStr = authors.distinct().joinToString(", ")
                bodyBuilder.append("<p class=\"doc-subtitle\">")
                    .append(DocxDocumentEngine.escapeHtml(authorStr))
                    .append("</p>\n")
                plainBuilder.append(authorStr).append("\n\n")
            }

            val renderedChapters = ArrayList<Pair<String, String>>(chapterPaths.size)
            for (chapterPath in chapterPaths.take(MAX_CHAPTERS)) {
                val entry = getZipEntryCaseInsensitive(zip, chapterPath) ?: continue
                val rawBytes = runCatching {
                    zip.getInputStream(entry).use { it.readBytesBounded(4 * 1024 * 1024) }
                }.getOrNull() ?: continue
                val rawHtml = decodeXmlOrHtmlBytes(rawBytes)
                val chapterDir = chapterPath.substringBeforeLast('/', "").let {
                    if (it == chapterPath) "" else it
                }
                val sanitized = sanitizeChapterHtml(rawHtml) { ref ->
                    val cleaned = ref.substringBefore('#').substringBefore('?').trim()
                    if (cleaned.isEmpty() || cleaned.contains(':')) {
                        ref
                    } else {
                        val targetZipPath = resolveRelativePath(chapterDir, cleaned)
                        embedImage(targetZipPath) ?: ref
                    }
                }
                if (sanitized.isBlank()) continue
                val plain = extractPlainTextFromHtml(sanitized)
                renderedChapters += sanitized to plain
            }

            val hasInlineCover = renderedChapters.firstOrNull()?.first?.contains("<img", ignoreCase = true) == true
            if (!hasInlineCover && coverHref != null) {
                embedImage(coverHref)?.let { dataUri ->
                    bodyBuilder.append("<div class=\"doc-image-box\"><img src=\"")
                        .append(dataUri)
                        .append("\" alt=\"Cover\"/></div>\n")
                }
            }

            for ((index, pair) in renderedChapters.withIndex()) {
                if (index > 0) {
                    bodyBuilder.append("<hr style=\"border:none;border-top:1px solid var(--border-subtle);margin:28px 0;\"/>\n")
                }
                bodyBuilder.append("<div class=\"ebook-chapter\">\n")
                    .append(pair.first)
                    .append("\n</div>\n")
                if (pair.second.isNotEmpty()) {
                    plainBuilder.append(pair.second).append("\n\n")
                }
            }

            val plainText = plainBuilder.toString().trim()
            val words = countWords(plainText)
            val paragraphs = maxOf(1, renderedChapters.sumOf { countHtmlParagraphs(it.first) })
            val metadata = DocxMetadata(
                fileName = displayName,
                fileSize = file.length(),
                filePath = file.absolutePath,
                isLegacyDoc = false,
                wordCount = words,
                charCount = plainText.length,
                paragraphCount = paragraphs,
                tableCount = 0,
                imageCount = embeddedImageCount,
                readingTimeMinutes = maxOf(1, ceil(words / 200.0).toInt()),
                formatLabel = "EPUB"
            )
            return DocxDocument(
                metadata = metadata,
                htmlContent = DocxDocumentEngine.buildFullHtml(bookTitle, bodyBuilder.toString(), defaultTheme),
                plainText = plainText
            )
        }
    }

    private data class ManifestItem(val path: String, val mediaType: String)

    private fun resolveOpfPath(zip: ZipFile): String? {
        val containerEntry = getZipEntryCaseInsensitive(zip, "META-INF/container.xml")
        if (containerEntry != null) {
            runCatching {
                zip.getInputStream(containerEntry).use { input ->
                    val doc = parseXmlSafe(input)
                    val rootfile = findDescendants(doc.documentElement, "rootfile").firstOrNull()
                    val fullPath = rootfile?.getAttribute("full-path")?.trim()
                    if (!fullPath.isNullOrEmpty()) return fullPath.trimStart('/')
                }
            }
        }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (!e.isDirectory && e.name.endsWith(".opf", ignoreCase = true)) {
                return e.name
            }
        }
        return null
    }

    private fun resolveEpubChapters(
        zip: ZipFile,
        manifest: Map<String, ManifestItem>,
        spineIds: List<String>
    ): List<String> {
        val chapters = ArrayList<String>()
        for (id in spineIds) {
            val item = manifest[id] ?: continue
            if (isHtmlPathOrMime(item.path, item.mediaType)) {
                chapters += item.path
            }
        }
        if (chapters.isNotEmpty()) return chapters

        for (item in manifest.values) {
            if (isHtmlPathOrMime(item.path, item.mediaType)) {
                chapters += item.path
            }
        }
        if (chapters.isNotEmpty()) return chapters

        val entries = zip.entries()
        val fallback = ArrayList<String>()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (!e.isDirectory && isHtmlPathOrMime(e.name, "")) {
                fallback += e.name
            }
        }
        fallback.sort()
        return fallback
    }

    private fun isHtmlPathOrMime(path: String, mime: String): Boolean {
        val lowerMime = mime.lowercase()
        if (lowerMime.contains("html") || lowerMime.contains("xhtml")) return true
        val lowerPath = path.lowercase()
        return lowerPath.endsWith(".xhtml") || lowerPath.endsWith(".html") || lowerPath.endsWith(".htm")
    }

    private fun getZipEntryCaseInsensitive(zip: ZipFile, path: String): ZipEntry? {
        val normalized = path.trimStart('/')
        zip.getEntry(normalized)?.let { return it }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.name.equals(normalized, ignoreCase = true)) return entry
        }
        return null
    }

    private fun resolveRelativePath(baseDir: String, href: String): String {
        val decoded = decodeUrlPath(href.substringBefore('#').substringBefore('?').trim())
        if (decoded.startsWith("/")) return normalizeSegments(decoded.trimStart('/'))
        val combined = if (baseDir.isEmpty()) decoded else "$baseDir/$decoded"
        return normalizeSegments(combined)
    }

    private fun normalizeSegments(path: String): String {
        val parts = ArrayList<String>()
        for (seg in path.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }

    private fun decodeUrlPath(path: String): String =
        runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)

    private fun sanitizeChapterHtml(rawHtml: String, resolveSrc: (String) -> String): String {
        var html = rawHtml
        val bodyMatch = BODY_CONTENT_REGEX.find(html)
        if (bodyMatch != null) {
            html = bodyMatch.groupValues[1]
        } else {
            html = html
                .replace(XML_DECL_REGEX, "")
                .replace(DOCTYPE_REGEX, "")
                .replace(HEAD_BLOCK_REGEX, "")
        }
        html = html
            .replace(SCRIPT_BLOCK_REGEX, "")
            .replace(STYLE_BLOCK_REGEX, "")
            .replace(LINK_TAG_REGEX, "")
            .replace(ON_EVENT_ATTR_REGEX, "")
            .replace(JAVASCRIPT_URI_REGEX, "$1=\"#\"")

        html = IMG_SRC_REGEX.replace(html) { match ->
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            val url = match.groupValues[3]
            val suffix = match.groupValues[4]
            "$prefix$quote${resolveSrc(url)}$quote$suffix"
        }
        html = SVG_IMAGE_HREF_REGEX.replace(html) { match ->
            val prefix = match.groupValues[1]
            val quote = match.groupValues[2]
            val url = match.groupValues[3]
            val suffix = match.groupValues[4]
            "$prefix$quote${resolveSrc(url)}$quote$suffix"
        }
        return html.trim()
    }

    // ---------------------------------------------------------------------------------------------
    // FB2 & FB2.ZIP Parser
    // ---------------------------------------------------------------------------------------------

    fun parseFb2(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument =
        parseFb2Stream({ FileInputStream(file) }, defaultTheme, displayName, file.length(), file.absolutePath)

    fun parseFb2Zip(
        file: File,
        defaultTheme: DocxReadingTheme,
        displayName: String = file.name
    ): DocxDocument {
        ZipFile(file).use { zip ->
            val fb2Entry = findFirstFb2Entry(zip)
                ?: throw IllegalArgumentException("Not a valid .fb2.zip archive (no .fb2 entry)")
            return parseFb2Stream(
                { zip.getInputStream(fb2Entry) }, defaultTheme, displayName, file.length(), file.absolutePath
            )
        }
    }

    /**
     * Reads the book in one pass over the file ([Fb2Prepass]), so its size is not bound by the
     * heap: a book of tens of megabytes is almost all pictures, and only those the text shows are
     * kept. Out of memory, it tries again keeping less; a file the pass cannot read (UTF-16, say)
     * goes the old way, whole in memory.
     */
    internal fun parseFb2Stream(
        open: () -> InputStream,
        defaultTheme: DocxReadingTheme,
        displayName: String,
        fileSize: Long,
        filePath: String,
        limits: Fb2Limits = Fb2Limits.forHeap(Runtime.getRuntime().maxMemory())
    ): DocxDocument {
        var attempt = limits
        while (true) {
            try {
                val pre = open().use { Fb2Prepass(attempt).run(it) } ?: break
                val doc = try {
                    pre.xml.inputStream().use { parseXmlSafe(it) }
                } catch (_: Exception) {
                    break
                } finally {
                    pre.xml.clear()
                }
                return renderFb2(
                    doc, pre.binaries, defaultTheme, displayName, fileSize, filePath, pre.truncated
                )
            } catch (e: OutOfMemoryError) {
                attempt = attempt.smaller() ?: throw e
            }
        }
        val raw = open().use { it.readBytesBounded(MAX_FB2_BYTES) }
        return parseFb2Bytes(raw, defaultTheme, displayName, fileSize, filePath)
    }

    /** The old way: the whole file in memory, parsed as it is, then with HTML entities replaced. */
    internal fun parseFb2Bytes(
        rawBytes: ByteArray,
        defaultTheme: DocxReadingTheme,
        displayName: String,
        fileSize: Long,
        filePath: String
    ): DocxDocument {
        val doc = try {
            parseXmlSafe(ByteArrayInputStream(rawBytes))
        } catch (_: Exception) {
            // Many real-world FB2 files contain stray HTML entities without a DOCTYPE. The text is
            // decoded already, so the parser reads characters and not the declared encoding's bytes.
            val sanitized = replaceHtmlEntitiesForXml(decodeXmlOrHtmlBytes(rawBytes))
            parseXmlSafe(InputSource(StringReader(sanitized)))
        }

        val root = doc.documentElement
        val binaries = HashMap<String, String>()
        var totalImageBytes = 0
        for (bin in findDescendants(root, "binary")) {
            if (binaries.size >= MAX_IMAGES) break
            val id = bin.getAttribute("id").trim()
            if (id.isEmpty() || binaries.containsKey(id)) continue
            val contentType = sanitizeDataUriType(bin.getAttribute("content-type"))
            // Only base64: anything else could end the page's src attribute.
            val b64 = (bin.textContent ?: "").replace(NON_BASE64_REGEX, "")
            if (b64.isEmpty()) continue
            val estimatedBytes = (b64.length * 3) / 4
            if (estimatedBytes > MAX_SINGLE_IMAGE_BYTES ||
                totalImageBytes + estimatedBytes > MAX_TOTAL_IMAGE_BYTES
            ) {
                continue
            }
            binaries[id] = "data:$contentType;base64,$b64"
            totalImageBytes += estimatedBytes
        }
        return renderFb2(doc, binaries, defaultTheme, displayName, fileSize, filePath, truncated = false)
    }

    private fun renderFb2(
        doc: Document,
        binaries: Map<String, String>,
        defaultTheme: DocxReadingTheme,
        displayName: String,
        fileSize: Long,
        filePath: String,
        truncated: Boolean
    ): DocxDocument {
        val root = doc.documentElement
        val htmlBuilder = StringBuilder()
        val textBuilder = StringBuilder()
        val stats = Fb2Stats()

        val description = findDirectChild(root, "description")
        val titleInfo = description?.let { findDirectChild(it, "title-info") }
        val bookTitle = titleInfo?.let { findDirectChild(it, "book-title") }
            ?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName.removeSuffix(".zip").removeSuffix(".ZIP").substringBeforeLast('.')

        val authorNames = ArrayList<String>()
        if (titleInfo != null) {
            for (author in findDirectChildren(titleInfo, "author")) {
                val parts = listOfNotNull(
                    findDirectChild(author, "first-name")?.textContent?.trim(),
                    findDirectChild(author, "middle-name")?.textContent?.trim(),
                    findDirectChild(author, "last-name")?.textContent?.trim()
                ).filter { it.isNotEmpty() }
                val full = if (parts.isNotEmpty()) {
                    parts.joinToString(" ")
                } else {
                    findDirectChild(author, "nickname")?.textContent?.trim().orEmpty()
                }
                if (full.isNotEmpty()) authorNames += full
            }
        }

        htmlBuilder.append("<h1 class=\"doc-title\">")
            .append(DocxDocumentEngine.escapeHtml(bookTitle))
            .append("</h1>\n")
        textBuilder.append(bookTitle).append("\n")

        if (authorNames.isNotEmpty()) {
            val authorLine = authorNames.joinToString(", ")
            htmlBuilder.append("<p class=\"doc-subtitle\">")
                .append(DocxDocumentEngine.escapeHtml(authorLine))
                .append("</p>\n")
            textBuilder.append(authorLine).append("\n\n")
        }

        val coverImg = titleInfo?.let { findDirectChild(it, "coverpage") }
            ?.let { findDescendants(it, "image").firstOrNull() }
        if (coverImg != null) {
            renderFb2Image(coverImg, binaries)?.let { imgHtml ->
                htmlBuilder.append(imgHtml)
            }
        }

        val annotation = titleInfo?.let { findDirectChild(it, "annotation") }
        if (annotation != null) {
            htmlBuilder.append("<blockquote>\n")
            renderFb2Children(annotation, binaries, htmlBuilder, textBuilder, stats, 2)
            htmlBuilder.append("</blockquote>\n")
        }

        val bodies = findDirectChildren(root, "body")
        for ((index, body) in bodies.withIndex()) {
            if (index > 0) {
                htmlBuilder.append("<hr style=\"border:none;border-top:1px solid var(--border-subtle);margin:24px 0;\"/>\n")
            }
            renderFb2Children(body, binaries, htmlBuilder, textBuilder, stats, 2)
        }

        val plainText = textBuilder.toString().trim()
        val words = countWords(plainText)
        val metadata = DocxMetadata(
            fileName = displayName,
            fileSize = fileSize,
            filePath = filePath,
            isLegacyDoc = false,
            wordCount = words,
            charCount = plainText.length,
            paragraphCount = maxOf(1, stats.paragraphs),
            tableCount = stats.tables,
            imageCount = binaries.size,
            readingTimeMinutes = maxOf(1, ceil(words / 200.0).toInt()),
            formatLabel = "FictionBook (FB2)"
        )
        return DocxDocument(
            metadata = metadata,
            htmlContent = DocxDocumentEngine.buildFullHtml(bookTitle, htmlBuilder.toString(), defaultTheme),
            plainText = plainText,
            truncated = truncated
        )
    }

    private class Fb2Stats(var paragraphs: Int = 0, var tables: Int = 0)

    private fun renderFb2Children(
        parent: Element,
        binaries: Map<String, String>,
        html: StringBuilder,
        plain: StringBuilder,
        stats: Fb2Stats,
        headingLevel: Int
    ) {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node !is Element) continue
            val name = node.localOrNodeName.lowercase()
            when (name) {
                "title" -> {
                    val tag = "h${headingLevel.coerceIn(1, 6)}"
                    val tHtml = StringBuilder()
                    val tPlain = StringBuilder()
                    renderFb2TitleContent(node, tHtml, tPlain)
                    val trimmedPlain = tPlain.toString().trim()
                    if (trimmedPlain.isNotEmpty()) {
                        stats.paragraphs++
                        html.append("<$tag>$tHtml</$tag>\n")
                        plain.append(trimmedPlain).append("\n\n")
                    }
                }
                "subtitle" -> {
                    val tag = "h${(headingLevel + 1).coerceIn(2, 6)}"
                    val iHtml = StringBuilder()
                    val iPlain = StringBuilder()
                    renderFb2Inline(node, iHtml, iPlain)
                    val trimmedPlain = iPlain.toString().trim()
                    if (trimmedPlain.isNotEmpty()) {
                        stats.paragraphs++
                        html.append("<$tag>$iHtml</$tag>\n")
                        plain.append(trimmedPlain).append("\n\n")
                    }
                }
                "section" -> {
                    html.append("<section class=\"fb2-section\">\n")
                    renderFb2Children(node, binaries, html, plain, stats, (headingLevel + 1).coerceAtMost(5))
                    html.append("</section>\n")
                }
                "epigraph", "cite" -> {
                    html.append("<blockquote>\n")
                    renderFb2Children(node, binaries, html, plain, stats, headingLevel)
                    html.append("</blockquote>\n")
                }
                "poem" -> {
                    html.append("<div class=\"fb2-poem\" style=\"margin:14px 0;padding-left:16px;\">\n")
                    renderFb2Children(node, binaries, html, plain, stats, headingLevel)
                    html.append("</div>\n")
                }
                "stanza" -> {
                    html.append("<p>\n")
                    val stanzaChildren = node.childNodes
                    var firstLine = true
                    for (j in 0 until stanzaChildren.length) {
                        val lineNode = stanzaChildren.item(j)
                        if (lineNode is Element && lineNode.localOrNodeName.equals("v", true)) {
                            if (!firstLine) {
                                html.append("<br/>\n")
                                plain.append("\n")
                            }
                            renderFb2Inline(lineNode, html, plain)
                            firstLine = false
                        }
                    }
                    html.append("</p>\n")
                    if (!firstLine) {
                        stats.paragraphs++
                        plain.append("\n\n")
                    }
                }
                "p", "v", "text-author" -> {
                    val pHtml = StringBuilder()
                    val pPlain = StringBuilder()
                    renderFb2Inline(node, pHtml, pPlain)
                    val trimmed = pPlain.toString().trim()
                    if (trimmed.isNotEmpty()) {
                        stats.paragraphs++
                        if (name == "text-author") {
                            html.append("<p style=\"text-align:right;font-style:italic;\">$pHtml</p>\n")
                        } else {
                            html.append("<p>$pHtml</p>\n")
                        }
                        plain.append(trimmed).append("\n\n")
                    }
                }
                "empty-line" -> {
                    html.append("<br/>\n")
                }
                "image" -> {
                    renderFb2Image(node, binaries)?.let { html.append(it) }
                }
                "table" -> {
                    stats.tables++
                    renderFb2Table(node, html, plain, stats)
                }
                else -> renderFb2Children(node, binaries, html, plain, stats, headingLevel)
            }
        }
    }

    private fun renderFb2TitleContent(titleElem: Element, html: StringBuilder, plain: StringBuilder) {
        val children = titleElem.childNodes
        var hadLine = false
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val text = child.nodeValue.orEmpty()
                    if (text.isNotBlank()) {
                        if (hadLine) {
                            html.append("<br/>")
                            plain.append(' ')
                        }
                        html.append(DocxDocumentEngine.escapeHtml(text.trim()))
                        plain.append(text.trim())
                        hadLine = true
                    }
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    if (hadLine) {
                        html.append("<br/>")
                        plain.append(' ')
                    }
                    renderFb2Inline(el, html, plain)
                    hadLine = true
                }
            }
        }
    }

    private fun renderFb2Inline(elem: Element, html: StringBuilder, plain: StringBuilder) {
        val children = elem.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val text = child.nodeValue.orEmpty()
                    html.append(DocxDocumentEngine.escapeHtml(text))
                    plain.append(text)
                }
                // An entity the book's DOCTYPE defines, left unexpanded by the parser.
                Node.ENTITY_REFERENCE_NODE -> {
                    val text = child.textContent.orEmpty()
                    html.append(DocxDocumentEngine.escapeHtml(text))
                    plain.append(text)
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when (el.localOrNodeName.lowercase()) {
                        "emphasis" -> {
                            html.append("<em>")
                            renderFb2Inline(el, html, plain)
                            html.append("</em>")
                        }
                        "strong" -> {
                            html.append("<strong>")
                            renderFb2Inline(el, html, plain)
                            html.append("</strong>")
                        }
                        "strikethrough" -> {
                            html.append("<s>")
                            renderFb2Inline(el, html, plain)
                            html.append("</s>")
                        }
                        "sub", "sup", "code" -> {
                            val tag = el.localOrNodeName.lowercase()
                            html.append("<$tag>")
                            renderFb2Inline(el, html, plain)
                            html.append("</$tag>")
                        }
                        "a" -> {
                            val href = getHrefAttr(el)
                            if (href.startsWith("http://", true) ||
                                href.startsWith("https://", true) ||
                                href.startsWith("#")
                            ) {
                                html.append("<a href=\"")
                                    .append(DocxDocumentEngine.escapeHtml(href))
                                    .append("\">")
                                renderFb2Inline(el, html, plain)
                                html.append("</a>")
                            } else {
                                renderFb2Inline(el, html, plain)
                            }
                        }
                        else -> renderFb2Inline(el, html, plain)
                    }
                }
            }
        }
    }

    private fun renderFb2Image(imgElem: Element, binaries: Map<String, String>): String? {
        val href = getHrefAttr(imgElem).removePrefix("#").trim()
        if (href.isEmpty()) return null
        val dataUri = binaries[href] ?: return null
        return "<div class=\"doc-image-box\"><img src=\"$dataUri\" alt=\"${DocxDocumentEngine.escapeHtml(href)}\"/></div>\n"
    }

    private fun renderFb2Table(
        tableElem: Element,
        html: StringBuilder,
        plain: StringBuilder,
        stats: Fb2Stats
    ) {
        html.append("<div class=\"table-container\"><table class=\"doc-table\">\n")
        for (tr in findDirectChildren(tableElem, "tr")) {
            html.append("<tr>")
            val rowChildren = tr.childNodes
            for (i in 0 until rowChildren.length) {
                val cell = rowChildren.item(i)
                if (cell !is Element) continue
                val cellTag = if (cell.localOrNodeName.equals("th", true)) "th" else "td"
                val cHtml = StringBuilder()
                val cPlain = StringBuilder()
                renderFb2Inline(cell, cHtml, cPlain)
                stats.paragraphs++
                html.append("<$cellTag>$cHtml</$cellTag>")
                if (cPlain.isNotEmpty()) plain.append(cPlain).append('\t')
            }
            html.append("</tr>\n")
            plain.append('\n')
        }
        html.append("</table></div>\n")
        plain.append('\n')
    }

    private fun getHrefAttr(elem: Element): String {
        val attrs = elem.attributes ?: return ""
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val local = attr.localName ?: attr.nodeName.substringAfter(':')
            if (local.equals("href", ignoreCase = true)) {
                return attr.nodeValue.orEmpty()
            }
        }
        return ""
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers (XML, Text, Base64)
    // ---------------------------------------------------------------------------------------------

    internal fun configureXmlFactory(factory: DocumentBuilderFactory): DocumentBuilderFactory =
        factory.apply {
            isNamespaceAware = true
            runCatching { isXIncludeAware = false }
            runCatching { isExpandEntityReferences = false }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }

    private fun parseXmlSafe(input: InputStream): Document =
        configureXmlFactory(DocumentBuilderFactory.newInstance()).newDocumentBuilder().parse(input)

    private fun parseXmlSafe(input: InputSource): Document =
        configureXmlFactory(DocumentBuilderFactory.newInstance()).newDocumentBuilder().parse(input)

    private fun findDirectChild(parent: Element, localName: String): Element? {
        val children = parent.childNodes ?: return null
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is Element && n.localOrNodeName.equals(localName, ignoreCase = true)) return n
        }
        return null
    }

    private fun findDirectChildren(parent: Element, localName: String): List<Element> {
        val list = ArrayList<Element>()
        val children = parent.childNodes ?: return list
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n is Element && n.localOrNodeName.equals(localName, ignoreCase = true)) list += n
        }
        return list
    }

    private fun findDescendants(root: Element, localName: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(el: Element) {
            val children = el.childNodes ?: return
            for (i in 0 until children.length) {
                val n = children.item(i)
                if (n is Element) {
                    if (n.localOrNodeName.equals(localName, ignoreCase = true)) out += n
                    walk(n)
                }
            }
        }
        walk(root)
        return out
    }

    private val Element.localOrNodeName: String
        get() = localName ?: nodeName.substringAfter(':')

    private fun decodeXmlOrHtmlBytes(bytes: ByteArray): String {
        val asciiHeader = String(bytes, 0, minOf(bytes.size, 512), StandardCharsets.ISO_8859_1)
        val encMatch = XML_ENCODING_REGEX.find(asciiHeader)
        val charset = encMatch?.groupValues?.get(1)?.trim()?.let {
            runCatching { java.nio.charset.Charset.forName(it) }.getOrNull()
        } ?: StandardCharsets.UTF_8
        return String(bytes, charset)
    }

    /** HTML's named characters as numbers; XML's own five, and any other name, stay. */
    private fun replaceHtmlEntitiesForXml(text: String): String =
        NAMED_ENTITY_REGEX.replace(text) { match ->
            val name = match.groupValues[1]
            if (name in XML_PREDEFINED_ENTITIES) {
                match.value
            } else {
                Fb2Entities.codeOf(name)?.let { "&#$it;" } ?: match.value
            }
        }

    private fun extractPlainTextFromHtml(html: String): String {
        val withBreaks = html
            .replace(BLOCK_END_REGEX, "\n")
            .replace(TAG_REGEX, "")
        return unescapeBasicHtmlEntities(withBreaks)
            .replace(MULTI_BLANK_LINE_REGEX, "\n\n")
            .trim()
    }

    private fun unescapeBasicHtmlEntities(text: String): String =
        text.replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(NUMERIC_ENTITY_REGEX) { match ->
                val raw = match.groupValues[1]
                val code = if (raw.startsWith("x", ignoreCase = true)) {
                    raw.substring(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull()
                }
                if (code != null && code in 1..0x10FFFF) {
                    String(Character.toChars(code))
                } else {
                    match.value
                }
            }

    private fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        var count = 0
        var inWord = false
        for (c in text) {
            if (c.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }

    private fun countHtmlParagraphs(html: String): Int =
        PARAGRAPH_TAG_REGEX.findAll(html).count()

    private fun imageMimeFromName(path: String, declaredMime: String?): String {
        if (!declaredMime.isNullOrBlank() && declaredMime.startsWith("image/", ignoreCase = true)) {
            return declaredMime
        }
        val lower = path.lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".svg") -> "image/svg+xml"
            lower.endsWith(".bmp") -> "image/bmp"
            else -> "image/jpeg"
        }
    }

    private fun InputStream.readBytesBounded(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    internal fun encodeBase64(data: ByteArray): String {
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

    private val BASE64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()

    private val BODY_CONTENT_REGEX = Regex("<body\\b[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE)
    private val XML_DECL_REGEX = Regex("<\\?xml[^>]*\\?>", RegexOption.IGNORE_CASE)
    private val DOCTYPE_REGEX = Regex("<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE)
    private val HEAD_BLOCK_REGEX = Regex("<head\\b[^>]*>[\\s\\S]*?</head>", RegexOption.IGNORE_CASE)
    private val SCRIPT_BLOCK_REGEX = Regex("<script\\b[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
    private val STYLE_BLOCK_REGEX = Regex("<style\\b[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
    private val LINK_TAG_REGEX = Regex("<link\\b[^>]*(?:/>|>)", RegexOption.IGNORE_CASE)
    private val ON_EVENT_ATTR_REGEX =
        Regex("\\s+on[a-z]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
    private val JAVASCRIPT_URI_REGEX =
        Regex("((?:href|src)\\s*=\\s*)([\"'])\\s*javascript:[^\"']*\\2", RegexOption.IGNORE_CASE)
    private val IMG_SRC_REGEX =
        Regex("(<img\\b[^>]*?\\bsrc\\s*=\\s*)([\"'])([^\"']+)\\2([^>]*>)", RegexOption.IGNORE_CASE)
    private val SVG_IMAGE_HREF_REGEX =
        Regex("(<image\\b[^>]*?\\b(?:xlink:)?href\\s*=\\s*)([\"'])([^\"']+)\\2([^>]*>)", RegexOption.IGNORE_CASE)
    private val NON_BASE64_REGEX = Regex("[^A-Za-z0-9+/=]+")
    private val NAMED_ENTITY_REGEX = Regex("&([A-Za-z][A-Za-z0-9]{0,31});")
    private val XML_PREDEFINED_ENTITIES = setOf("lt", "gt", "amp", "quot", "apos")
    private val XML_ENCODING_REGEX = Regex("encoding\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val BLOCK_END_REGEX = Regex("</(?:p|div|h[1-6]|li|blockquote|section|tr)>|<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("<[^>]+>")
    private val MULTI_BLANK_LINE_REGEX = Regex("\\n{3,}")
    private val NUMERIC_ENTITY_REGEX = Regex("&#(x[0-9a-fA-F]+|\\d+);")
    private val PARAGRAPH_TAG_REGEX = Regex("<(?:p|h[1-6]|li|blockquote)\\b", RegexOption.IGNORE_CASE)
}
