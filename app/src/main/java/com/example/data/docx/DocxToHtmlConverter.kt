package com.example.data.docx

import android.util.Base64
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin OOXML (.docx) to semantic HTML converter using ZipInputStream and Android's
 * built-in XmlPullParser (zero Xerces/desktop SAX dependencies, 100% safe on all Android versions).
 */
class DocxToHtmlConverter {

    companion object {
        private const val MAX_TOTAL_EXTRACTED_BYTES = 32L * 1024L * 1024L // 32 MB total cap
        private const val MAX_XML_ENTRY_BYTES = 10L * 1024L * 1024L       // 10 MB XML cap
        private const val MAX_MEDIA_ENTRY_BYTES = 8L * 1024L * 1024L      // 8 MB per image cap
        private const val MAX_ZIP_ENTRIES = 512
    }

    suspend fun convertToBodyHtml(inputStream: InputStream): String = withContext(Dispatchers.IO) {
        var documentXmlBytes: ByteArray? = null
        var relsXmlBytes: ByteArray? = null
        val mediaByNormalizedPath = mutableMapOf<String, ByteArray>()

        var totalExtracted = 0L
        var entryCount = 0

        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw IllegalArgumentException("DOCX archive contains too many entries.")
                }

                val normalizedName = sanitizeZipEntryPath(entry.name)
                if (normalizedName == null || entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }

                val lower = normalizedName.lowercase(Locale.US)
                val limit: Long? = when {
                    lower == "word/document.xml" -> MAX_XML_ENTRY_BYTES
                    lower == "word/_rels/document.xml.rels" -> MAX_XML_ENTRY_BYTES
                    lower.startsWith("word/media/") -> MAX_MEDIA_ENTRY_BYTES
                    else -> null
                }

                if (limit != null) {
                    val bytes = readBoundedBytes(zis, limit) { added ->
                        totalExtracted += added
                        totalExtracted <= MAX_TOTAL_EXTRACTED_BYTES
                    }
                    when {
                        lower == "word/document.xml" -> documentXmlBytes = bytes
                        lower == "word/_rels/document.xml.rels" -> relsXmlBytes = bytes
                        lower.startsWith("word/media/") -> mediaByNormalizedPath[lower] = bytes
                    }
                }
                zis.closeEntry()
            }
        }

        val docBytes = documentXmlBytes
            ?: throw IllegalArgumentException("Invalid DOCX file: word/document.xml not found.")

        val relsMap = relsXmlBytes?.let { parseRelationships(it) }.orEmpty()
        val html = parseDocumentXml(docBytes, relsMap, mediaByNormalizedPath)
        html.ifBlank { "<p><em>This document has no readable text content.</em></p>" }
    }

    /**
     * Guards against zip-slip path traversal (rejects absolute paths and '..' segments).
     */
    private fun sanitizeZipEntryPath(rawName: String?): String? {
        if (rawName.isNullOrBlank()) return null
        val replaced = rawName.replace('\\', '/')
        if (replaced.startsWith("/")) return null
        val segments = replaced.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty() || segments.any { it == ".." }) return null
        return segments.joinToString("/")
    }

    private fun readBoundedBytes(
        input: InputStream,
        entryMaxBytes: Long,
        checkTotal: (Int) -> Boolean
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var entryRead = 0L
        while (true) {
            val count = input.read(buffer)
            if (count <= 0) break
            entryRead += count
            if (entryRead > entryMaxBytes || !checkTotal(count)) {
                throw IllegalArgumentException("DOCX content exceeds safe size limits.")
            }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private fun parseRelationships(relsBytes: ByteArray): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(relsBytes), "UTF-8")

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    val cleanTarget = target.replace('\\', '/').trimStart('/')
                    val resolved = if (cleanTarget.lowercase(Locale.US).startsWith("word/")) {
                        cleanTarget
                    } else {
                        "word/$cleanTarget"
                    }
                    sanitizeZipEntryPath(resolved)?.let { safe ->
                        map[id] = safe.lowercase(Locale.US)
                    }
                }
            }
            event = parser.next()
        }
        return map
    }

    private fun parseDocumentXml(
        docBytes: ByteArray,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(docBytes), "UTF-8")

        val html = StringBuilder()
        var inList = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "body") {
                parseBody(parser, relsMap, mediaMap, html) { listOpen -> inList = listOpen }
                break
            }
            event = parser.next()
        }
        if (inList) {
            html.append("</ul>\n")
        }
        return html.toString()
    }

    private fun parseBody(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>,
        html: StringBuilder,
        onListStateChanged: (Boolean) -> Unit
    ) {
        var inList = false
        val bodyDepth = parser.depth

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == bodyDepth && parser.name == "body") break

            if (event == XmlPullParser.START_TAG && parser.depth == bodyDepth + 1) {
                when (parser.name) {
                    "p" -> {
                        val para = parseParagraph(parser, relsMap, mediaMap)
                        if (para.isListItem) {
                            if (!inList) {
                                html.append("<ul>\n")
                                inList = true
                                onListStateChanged(true)
                            }
                            if (para.innerHtml.isNotBlank()) {
                                html.append("<li>").append(para.innerHtml).append("</li>\n")
                            }
                        } else {
                            if (inList) {
                                html.append("</ul>\n")
                                inList = false
                                onListStateChanged(false)
                            }
                            if (para.innerHtml.isNotBlank()) {
                                val tag = resolveBlockTag(para.styleId)
                                html.append("<").append(tag).append(">")
                                    .append(para.innerHtml)
                                    .append("</").append(tag).append(">\n")
                            }
                        }
                    }
                    "tbl" -> {
                        if (inList) {
                            html.append("</ul>\n")
                            inList = false
                            onListStateChanged(false)
                        }
                        html.append(parseTable(parser, relsMap, mediaMap))
                    }
                    else -> skipElement(parser)
                }
            }
        }

        if (inList) {
            html.append("</ul>\n")
            onListStateChanged(false)
        }
    }

    private data class ParsedParagraph(
        val styleId: String?,
        val isListItem: Boolean,
        val innerHtml: String
    )

    private fun parseParagraph(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): ParsedParagraph {
        val pDepth = parser.depth
        var styleId: String? = null
        var isListItem = false
        val content = StringBuilder()

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == pDepth && parser.name == "p") break

            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "pPr" -> {
                        val (style, hasNum) = parseParagraphProperties(parser)
                        styleId = style
                        isListItem = hasNum
                    }
                    "r" -> {
                        content.append(parseRun(parser, relsMap, mediaMap))
                    }
                    "hyperlink" -> {
                        // Parse nested runs inside hyperlink
                        content.append(parseHyperlinkRuns(parser, relsMap, mediaMap))
                    }
                    "sdt", "ins", "smartTag" -> {
                        // Let parser descend naturally into container runs
                    }
                    "del", "proofErr", "bookmarkStart", "bookmarkEnd" -> {
                        skipElement(parser)
                    }
                }
            }
        }
        return ParsedParagraph(styleId = styleId, isListItem = isListItem, innerHtml = content.toString())
    }

    private fun parseParagraphProperties(parser: XmlPullParser): Pair<String?, Boolean> {
        val depth = parser.depth
        var styleId: String? = null
        var hasNumPr = false

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == depth && parser.name == "pPr") break

            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "pStyle" -> {
                        styleId = getAttrByLocalName(parser, "val")
                    }
                    "numPr" -> {
                        hasNumPr = true
                    }
                }
            }
        }
        return styleId to hasNumPr
    }

    private fun parseHyperlinkRuns(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val depth = parser.depth
        val sb = StringBuilder()
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == depth && parser.name == "hyperlink") break
            if (event == XmlPullParser.START_TAG && parser.name == "r") {
                sb.append(parseRun(parser, relsMap, mediaMap))
            }
        }
        return if (sb.isNotEmpty()) "<span class=\"doc-link\">$sb</span>" else ""
    }

    private fun parseRun(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val rDepth = parser.depth
        var bold = false
        var italic = false
        var underline = false
        var strike = false
        val runContent = StringBuilder()

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == rDepth && parser.name == "r") break

            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "rPr" -> {
                        val fmt = parseRunProperties(parser)
                        bold = fmt.bold
                        italic = fmt.italic
                        underline = fmt.underline
                        strike = fmt.strike
                    }
                    "t" -> {
                        val text = readElementText(parser)
                        if (text.isNotEmpty()) {
                            runContent.append(escapeHtml(text))
                        }
                    }
                    "tab" -> {
                        runContent.append("&emsp;")
                        skipElement(parser)
                    }
                    "br", "cr" -> {
                        runContent.append("<br/>")
                        skipElement(parser)
                    }
                    "drawing", "pict" -> {
                        runContent.append(parseEmbeddedImages(parser, relsMap, mediaMap))
                    }
                    "instrText", "fldChar", "delText" -> {
                        skipElement(parser)
                    }
                }
            }
        }

        if (runContent.isEmpty()) return ""
        var wrapped = runContent.toString()
        if (strike) wrapped = "<s>$wrapped</s>"
        if (underline) wrapped = "<u>$wrapped</u>"
        if (italic) wrapped = "<em>$wrapped</em>"
        if (bold) wrapped = "<strong>$wrapped</strong>"
        return wrapped
    }

    private data class RunFormat(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false
    )

    private fun parseRunProperties(parser: XmlPullParser): RunFormat {
        val depth = parser.depth
        var bold = false
        var italic = false
        var underline = false
        var strike = false

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == depth && parser.name == "rPr") break

            if (event == XmlPullParser.START_TAG) {
                val valAttr = getAttrByLocalName(parser, "val")?.lowercase(Locale.US)
                val isEnabled = valAttr == null || (valAttr != "0" && valAttr != "false" && valAttr != "none")
                when (parser.name) {
                    "b" -> bold = isEnabled
                    "i" -> italic = isEnabled
                    "u" -> underline = isEnabled
                    "strike", "dstrike" -> strike = isEnabled
                }
            }
        }
        return RunFormat(bold = bold, italic = italic, underline = underline, strike = strike)
    }

    private fun parseEmbeddedImages(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val depth = parser.depth
        val endTag = parser.name
        val imagesHtml = StringBuilder()

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == depth && parser.name == endTag) break

            if (event == XmlPullParser.START_TAG && (parser.name == "blip" || parser.name == "imagedata")) {
                val embedId = getAttrByLocalName(parser, "embed")
                    ?: getAttrByLocalName(parser, "id")
                if (!embedId.isNullOrBlank()) {
                    val mediaPath = relsMap[embedId]
                    val bytes = mediaPath?.let { mediaMap[it] }
                    if (mediaPath != null && bytes != null && bytes.isNotEmpty()) {
                        val mime = mimeTypeForMediaPath(mediaPath)
                        if (mime != null) {
                            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                            imagesHtml.append("<img src=\"data:")
                                .append(mime)
                                .append(";base64,")
                                .append(b64)
                                .append("\" alt=\"Embedded image\" />")
                        }
                    }
                }
            }
        }
        return imagesHtml.toString()
    }

    private fun parseTable(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val tblDepth = parser.depth
        val sb = StringBuilder()
        sb.append("<div class=\"table-wrap\"><table>\n")

        var rowIndex = 0
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == tblDepth && parser.name == "tbl") break

            if (event == XmlPullParser.START_TAG && parser.depth == tblDepth + 1 && parser.name == "tr") {
                sb.append(parseTableRow(parser, relsMap, mediaMap, isFirstRow = rowIndex == 0))
                rowIndex++
            }
        }

        sb.append("</table></div>\n")
        return sb.toString()
    }

    private fun parseTableRow(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>,
        isFirstRow: Boolean
    ): String {
        val trDepth = parser.depth
        var isHeaderRow = isFirstRow
        val cells = mutableListOf<String>()

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == trDepth && parser.name == "tr") break

            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "tblHeader" -> isHeaderRow = true
                    "tc" -> {
                        if (parser.depth == trDepth + 1) {
                            cells.add(parseTableCell(parser, relsMap, mediaMap))
                        }
                    }
                }
            }
        }

        val cellTag = if (isHeaderRow) "th" else "td"
        val rowHtml = StringBuilder("<tr>")
        for (cell in cells) {
            rowHtml.append("<").append(cellTag).append(">")
                .append(cell)
                .append("</").append(cellTag).append(">")
        }
        rowHtml.append("</tr>\n")
        return rowHtml.toString()
    }

    private fun parseTableCell(
        parser: XmlPullParser,
        relsMap: Map<String, String>,
        mediaMap: Map<String, ByteArray>
    ): String {
        val tcDepth = parser.depth
        val paragraphs = mutableListOf<String>()

        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == tcDepth && parser.name == "tc") break

            if (event == XmlPullParser.START_TAG && parser.depth == tcDepth + 1) {
                when (parser.name) {
                    "p" -> {
                        val para = parseParagraph(parser, relsMap, mediaMap)
                        if (para.innerHtml.isNotBlank()) {
                            paragraphs.add(para.innerHtml)
                        }
                    }
                    "tbl" -> {
                        paragraphs.add(parseTable(parser, relsMap, mediaMap))
                    }
                    else -> skipElement(parser)
                }
            }
        }
        return paragraphs.joinToString("<br/>")
    }

    private fun resolveBlockTag(styleId: String?): String {
        val normalized = styleId?.trim()?.lowercase(Locale.US) ?: return "p"
        return when {
            normalized == "title" || normalized == "heading1" || normalized == "heading 1" || normalized == "1" -> "h1"
            normalized == "subtitle" || normalized == "heading2" || normalized == "heading 2" || normalized == "2" -> "h2"
            normalized == "heading3" || normalized == "heading 3" || normalized == "3" -> "h3"
            normalized == "heading4" || normalized == "heading 4" || normalized == "4" -> "h4"
            else -> "p"
        }
    }

    private fun mimeTypeForMediaPath(path: String): String? {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            else -> null
        }
    }

    private fun getAttrByLocalName(parser: XmlPullParser, localName: String): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i) == localName) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }

    private fun readElementText(parser: XmlPullParser): String {
        val depth = parser.depth
        val sb = StringBuilder()
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == depth) break
            if (event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT) {
                sb.append(parser.text.orEmpty())
            }
        }
        return sb.toString()
    }

    private fun skipElement(parser: XmlPullParser) {
        val targetDepth = parser.depth
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_DOCUMENT) break
            if (event == XmlPullParser.END_TAG && parser.depth == targetDepth) break
        }
    }

    private fun escapeHtml(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
