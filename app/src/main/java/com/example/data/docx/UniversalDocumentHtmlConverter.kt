package com.example.data.docx

import android.content.Context
import android.net.Uri
import com.example.data.epub.EpubParser
import com.example.data.reader.MarkdownToHtmlConverter
import com.example.domain.model.DocumentType
import com.example.domain.model.ReaderComfortSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Pure-Kotlin offline converter for DOCX, EPUB, HTML, Markdown, and Plain Text into
 * sanitized, Material 3 theme-styled HTML for Leafpress's sandboxed WebView readers and QuickPreviewActivity.
 */
class UniversalDocumentHtmlConverter(
    private val context: Context,
    private val docxEngine: DocxEngine,
    private val epubParser: EpubParser
) {
    companion object {
        private const val MAX_TEXT_BYTES = 10L * 1024L * 1024L
    }

    private fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            return FileInputStream(File(uri.path ?: uriString))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to read document: $uriString")
    }

    suspend fun readRawText(uriString: String): String = withContext(Dispatchers.IO) {
        openInputStream(uriString).use { readBoundedUtf8(it) }
    }

    suspend fun convertToHtml(
        uriString: String,
        displayName: String,
        type: DocumentType,
        tokens: DocxThemeTokens,
        applyAdaptiveThemeForHtml: Boolean = true
    ): DocxConvertedContent = withContext(Dispatchers.IO) {
        when (type) {
            DocumentType.DOCX -> docxEngine.convertDocxToHtml(uriString, tokens)
            DocumentType.EPUB -> {
                val book = epubParser.parseBook(uriString, displayName.substringBeforeLast('.'))
                val chaptersHtml = book.chapters.take(12).mapIndexedNotNull { idx, ch ->
                    if (ch.isCover && !ch.coverFilePath.isNullOrBlank()) {
                        val coverFile = File(ch.coverFilePath)
                        if (coverFile.exists() && coverFile.length() in 1..(3 * 1024 * 1024)) {
                            val b64 = android.util.Base64.encodeToString(coverFile.readBytes(), android.util.Base64.NO_WRAP)
                            val mime = if (coverFile.name.endsWith(".png", true)) "image/png" else "image/jpeg"
                            "<section data-ch=\"$idx\" style=\"text-align:center;\"><img src=\"data:$mime;base64,$b64\" style=\"max-width:92%;border-radius:10px;\" alt=\"Book Cover\"/></section>"
                        } else null
                    } else {
                        val raw = File(ch.localFilePath).takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty()
                        val body = sanitizeExternalHtml(raw)
                        "<section data-ch=\"$idx\">$body</section>"
                    }
                }.joinToString("\n<hr/>\n")
                val safeBody = chaptersHtml.ifBlank { "<p><em>No readable chapters found inside this EPUB archive.</em></p>" }
                DocxConvertedContent(
                    bodyHtml = safeBody,
                    styledDocumentHtml = docxEngine.buildStyledHtml(safeBody, tokens)
                )
            }
            DocumentType.MARKDOWN -> {
                val raw = openInputStream(uriString).use { readBoundedUtf8(it) }
                val body = MarkdownToHtmlConverter.convertToBodyHtml(raw)
                DocxConvertedContent(
                    bodyHtml = body,
                    styledDocumentHtml = MarkdownToHtmlConverter.buildStyledHtmlWrapper(body, tokens)
                )
            }
            DocumentType.HTML -> {
                val raw = openInputStream(uriString).use { readBoundedUtf8(it) }
                val sanitizedBody = sanitizeExternalHtml(raw)
                val styled = if (applyAdaptiveThemeForHtml) {
                    docxEngine.buildStyledHtml(sanitizedBody, tokens)
                } else {
                    stripActiveContentKeepStyles(raw)
                }
                DocxConvertedContent(
                    bodyHtml = sanitizedBody,
                    styledDocumentHtml = styled
                )
            }
            DocumentType.TEXT -> {
                val raw = openInputStream(uriString).use { readBoundedUtf8(it) }
                val body = plainTextToHtml(raw)
                DocxConvertedContent(
                    bodyHtml = body,
                    styledDocumentHtml = docxEngine.buildStyledHtml(body, tokens)
                )
            }
            DocumentType.DOC, DocumentType.RTF, DocumentType.ODT ->
                throw UnsupportedOperationException("${type.name} files require the native WordCraft engine.")
            DocumentType.XLSX, DocumentType.XLS, DocumentType.XLSB, DocumentType.ODS,
            DocumentType.CSV, DocumentType.TSV ->
                throw UnsupportedOperationException("${type.name} spreadsheets use SpreadsheetReaderScreen.")
            DocumentType.PPTX, DocumentType.PPT, DocumentType.POTX, DocumentType.PPSX ->
                throw UnsupportedOperationException("${type.name} presentations use PresentationReaderScreen.")
            DocumentType.PDF -> throw IllegalArgumentException("PDF files should use PdfRenderEngine.")
        }
    }

    suspend fun renderEpubChapterPreview(
        uriString: String,
        displayName: String,
        chapterIndex: Int,
        comfort: ReaderComfortSettings
    ): String = withContext(Dispatchers.IO) {
        val book = epubParser.parseBook(uriString, displayName.substringBeforeLast('.'))
        val ch = book.chapters.getOrNull(chapterIndex) ?: book.chapters.firstOrNull()
            ?: return@withContext "<p>Empty EPUB</p>"
        epubParser.renderChapterHtml(ch, comfort)
    }

    private fun readBoundedUtf8(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_TEXT_BYTES) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sanitizeExternalHtml(raw: String): String {
        val bodyMatch = Regex("<body[^>]*>([\\s\\S]*?)</body>", RegexOption.IGNORE_CASE).find(raw)
        val content = bodyMatch?.groupValues?.getOrNull(1) ?: raw
        return content
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<iframe[\\s\\S]*?</iframe>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<object[\\s\\S]*?</object>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*\"[^\"]*\"", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*'[^']*'", RegexOption.IGNORE_CASE), "")
    }

    /**
     * Strips scripts/iframes/event handlers while preserving the document's own CSS <style>
     * when the user toggles Leafpress Adaptive Reading Theme OFF for an offline HTML file.
     */
    private fun stripActiveContentKeepStyles(raw: String): String {
        return raw
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<iframe[\\s\\S]*?</iframe>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<object[\\s\\S]*?</object>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*\"[^\"]*\"", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\son[a-z]+\\s*=\\s*'[^']*'", RegexOption.IGNORE_CASE), "")
    }

    private fun plainTextToHtml(raw: String): String {
        val escaped = escapeHtml(raw)
        return "<pre style=\"white-space: pre-wrap; word-wrap: break-word; font-family: inherit; margin: 0;\">$escaped</pre>"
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
