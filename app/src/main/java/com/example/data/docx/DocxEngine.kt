package com.example.data.docx

import android.content.Context
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.text.HtmlCompat
import com.example.data.pdf.SavedPdfResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream

data class DocxThemeTokens(
    val surfaceHex: String,
    val onSurfaceHex: String,
    val primaryHex: String,
    val surfaceContainerHex: String,
    val outlineVariantHex: String
)

data class DocxConvertedContent(
    val bodyHtml: String,
    val styledDocumentHtml: String
)

/**
 * 100% Pure-Kotlin offline DOCX reader & PDF exporter backed by Android's XmlPullParser.
 */
class DocxEngine(private val context: Context) {

    private val converter = DocxToHtmlConverter()

    private fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            return FileInputStream(File(uri.path ?: uriString))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to read DOCX file: $uriString")
    }

    suspend fun convertDocxToHtml(
        uriString: String,
        tokens: DocxThemeTokens
    ): DocxConvertedContent = withContext(Dispatchers.IO) {
        val bodyHtml = openInputStream(uriString).use { stream ->
            converter.convertToBodyHtml(stream)
        }
        val styled = buildStyledHtml(bodyHtml, tokens)
        DocxConvertedContent(
            bodyHtml = bodyHtml,
            styledDocumentHtml = styled
        )
    }

    fun buildStyledHtml(bodyHtml: String, tokens: DocxThemeTokens): String {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes" />
              <style>
                :root {
                  --surface: ${tokens.surfaceHex};
                  --on-surface: ${tokens.onSurfaceHex};
                  --primary: ${tokens.primaryHex};
                  --surface-container: ${tokens.surfaceContainerHex};
                  --outline: ${tokens.outlineVariantHex};
                }
                * { box-sizing: border-box; }
                html, body {
                  margin: 0;
                  padding: 0;
                  background-color: var(--surface);
                  color: var(--on-surface);
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  font-size: 16px;
                  line-height: 1.65;
                  word-wrap: break-word;
                }
                main {
                  max-width: 720px;
                  margin: 0 auto;
                  padding: 24px 20px 104px 20px;
                }
                h1, h2, h3, h4 {
                  color: var(--primary);
                  line-height: 1.25;
                  margin-top: 1.4em;
                  margin-bottom: 0.5em;
                  font-weight: 700;
                }
                h1 { font-size: 1.75em; margin-top: 0.2em; }
                h2 { font-size: 1.35em; border-bottom: 1px solid var(--outline); padding-bottom: 6px; }
                h3 { font-size: 1.15em; }
                h4 { font-size: 1.02em; }
                p { margin: 0 0 1em 0; }
                ul, ol { padding-left: 1.5em; margin: 0 0 1em 0; }
                li { margin-bottom: 0.4em; }
                a, .doc-link { color: var(--primary); text-decoration: underline; }
                img {
                  display: block;
                  max-width: 100%;
                  height: auto;
                  border-radius: 10px;
                  margin: 14px 0;
                }
                .table-wrap {
                  width: 100%;
                  overflow-x: auto;
                  -webkit-overflow-scrolling: touch;
                  margin: 16px 0;
                  border-radius: 12px;
                  border: 1px solid var(--outline);
                  background: var(--surface-container);
                }
                table {
                  width: 100%;
                  border-collapse: collapse;
                  font-size: 0.92em;
                  min-width: 320px;
                }
                th, td {
                  border-bottom: 1px solid var(--outline);
                  border-right: 1px solid var(--outline);
                  padding: 10px 12px;
                  text-align: left;
                  vertical-align: top;
                }
                th:last-child, td:last-child { border-right: none; }
                tr:last-child td { border-bottom: none; }
                th {
                  font-weight: 700;
                  color: var(--primary);
                  background: var(--surface-container);
                }
                blockquote {
                  border-left: 3px solid var(--primary);
                  margin: 14px 0;
                  padding: 8px 14px;
                  background: var(--surface-container);
                  border-radius: 0 8px 8px 0;
                }
              </style>
            </head>
            <body>
              <main>$bodyHtml</main>
            </body>
            </html>
        """.trimIndent()
    }

    /**
     * Exports converted DOCX HTML directly to a clean, multi-page A4 PDF using Android's PdfDocument.
     */
    suspend fun exportHtmlToPdf(
        bodyHtml: String,
        documentTitle: String,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val pageWidth = 595
        val pageHeight = 842
        val marginX = 48f
        val marginY = 54f
        val contentWidth = (pageWidth - marginX * 2).toInt()
        val usableHeight = (pageHeight - marginY * 2).toInt()

        val spanned = HtmlCompat.fromHtml(bodyHtml, HtmlCompat.FROM_HTML_MODE_LEGACY)
        val textPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#171C1E")
            textSize = 12.5f
        }

        val fullLayout = StaticLayout.Builder
            .obtain(spanned, 0, spanned.length, textPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.15f)
            .setIncludePad(true)
            .build()

        val pdfDocument = PdfDocument()
        var pageCount = 0
        try {
            var currentLine = 0
            val totalLines = fullLayout.lineCount.coerceAtLeast(1)

            while (currentLine < totalLines) {
                pageCount++
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageCount).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val startY = fullLayout.getLineTop(currentLine)
                var endLine = currentLine
                while (endLine < totalLines) {
                    val lineBottom = fullLayout.getLineBottom(endLine)
                    if (lineBottom - startY > usableHeight && endLine > currentLine) {
                        break
                    }
                    endLine++
                }

                val clipBottom = if (endLine < totalLines) {
                    (fullLayout.getLineTop(endLine) - startY).toFloat()
                } else {
                    usableHeight.toFloat()
                }

                canvas.save()
                canvas.translate(marginX, marginY)
                canvas.clipRect(0f, 0f, contentWidth.toFloat(), clipBottom.coerceAtLeast(24f))
                canvas.translate(0f, -startY.toFloat())
                fullLayout.draw(canvas)
                canvas.restore()

                pdfDocument.finishPage(page)
                currentLine = endLine
            }

            val stem = documentTitle.removeSuffix(".docx").removeSuffix(".DOCX")
            val pdfFileName = "$stem.pdf"

            if (destinationSafUri != null) {
                val tempFile = File.createTempFile("leafpress_docx_pdf_", ".pdf", context.cacheDir)
                try {
                    FileOutputStream(tempFile).use { pdfDocument.writeTo(it) }
                    context.contentResolver.openOutputStream(destinationSafUri, "wt")?.use { out ->
                        FileInputStream(tempFile).use { input -> input.copyTo(out) }
                        out.flush()
                    }
                    SavedPdfResult(
                        uriString = destinationSafUri.toString(),
                        localFilePath = null,
                        displayName = pdfFileName,
                        pageCount = pageCount,
                        sizeBytes = tempFile.length()
                    )
                } finally {
                    tempFile.delete()
                }
            } else {
                val exportsDir = File(context.filesDir, "folio_exports").apply { mkdirs() }
                val outFile = File(exportsDir, "${stem}_${System.currentTimeMillis() % 10000}.pdf")
                FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
                SavedPdfResult(
                    uriString = Uri.fromFile(outFile).toString(),
                    localFilePath = outFile.absolutePath,
                    displayName = outFile.name,
                    pageCount = pageCount,
                    sizeBytes = outFile.length()
                )
            }
        } finally {
            pdfDocument.close()
        }
    }
}
