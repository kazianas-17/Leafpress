package com.example.data.demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class DemoFiles(
    val samplePdf: File,
    val sampleDocx: File
)

class DemoDocumentGenerator(private val context: Context) {

    suspend fun ensureDemoDocuments(): DemoFiles = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "folio_demos").apply { mkdirs() }
        val pdfFile = File(dir, "Folio_Studio_Guide.pdf")
        val docxFile = File(dir, "Project_Brief_Sample.docx")

        if (!pdfFile.exists() || pdfFile.length() == 0L) {
            generateSamplePdf(pdfFile)
        }
        if (!docxFile.exists() || docxFile.length() == 0L) {
            generateSampleDocx(docxFile)
        }
        DemoFiles(samplePdf = pdfFile, sampleDocx = docxFile)
    }

    private fun generateSamplePdf(outputFile: File) {
        val document = PdfDocument()
        val pageWidth = 595 // A4 width in PostScript points (72 dpi)
        val pageHeight = 842 // A4 height in PostScript points

        try {
            // Page 1: Editorial Cover & Feature Overview
            val page1 = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create())
            drawCoverPage(page1.canvas, pageWidth, pageHeight)
            document.finishPage(page1)

            // Page 2: Typography & Highlighter/Ink Playground
            val page2 = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 2).create())
            drawAnnotationPlaygroundPage(page2.canvas, pageWidth, pageHeight)
            document.finishPage(page2)

            // Page 3: Generous Margins Specimen (Ideal for testing Crop & Auto-trim)
            val page3 = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 3).create())
            drawCropSpecimenPage(page3.canvas, pageWidth, pageHeight)
            document.finishPage(page3)

            // Page 4: Page Organizer & Export Workflow Reference
            val page4 = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 4).create())
            drawWorkflowPage(page4.canvas, pageWidth, pageHeight)
            document.finishPage(page4)

            FileOutputStream(outputFile).use { fos ->
                document.writeTo(fos)
            }
        } finally {
            document.close()
        }
    }

    private fun drawCoverPage(canvas: Canvas, w: Int, h: Int) {
        canvas.drawColor(Color.WHITE)

        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#145369") }
        val coralPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BF462B") }
        val tintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4F0E9") }

        canvas.drawRect(0f, 0f, w.toFloat(), 230f, accentPaint)
        canvas.drawRect(48f, 224f, 180f, 236f, coralPaint)

        val kicker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#BFE9FA")
            textSize = 13f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        canvas.drawText("FOLIO OFFLINE DOCUMENT STUDIO", 48f, 82f, kicker)

        val heroTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Field Guide &", 48f, 134f, heroTitle)
        canvas.drawText("Test Specimen", 48f, 178f, heroTitle)

        val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#171C1E")
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#374147")
            textSize = 13.5f
            typeface = Typeface.SANS_SERIF
        }

        canvas.drawText("Built for 100% Local Processing", 48f, 290f, heading)
        val introLines = listOf(
            "Every tool inside Folio runs directly on your device with zero cloud",
            "uploads, zero accounts, and instant response. Use this 4-page sample",
            "document to test annotations, cropping, page reordering, and splitting."
        )
        introLines.forEachIndexed { idx, line ->
            canvas.drawText(line, 48f, 322f + idx * 22f, body)
        }

        // Feature summary cards
        val cards = listOf(
            "01  Annotate & Highlight" to "Draw freehand ink, crisp multiply highlights, and draggable text notes.",
            "02  Organize Pages" to "Drag-and-drop to reorder, rotate 90 degrees, duplicate, or extract pages.",
            "03  Precision Crop" to "Auto-trim excess margins or apply custom aspect ratios across pages.",
            "04  Merge, Split & Combine" to "Assemble multi-file PDFs or export DOCX manuscripts in one tap."
        )
        cards.forEachIndexed { index, (title, desc) ->
            val top = 420f + index * 84f
            canvas.drawRoundRect(RectF(48f, top, w - 48f, top + 68f), 12f, 12f, tintBg)
            canvas.drawRoundRect(RectF(48f, top, 56f, top + 68f), 4f, 4f, coralPaint)
            val cardTitle = Paint(heading).apply { textSize = 14.5f }
            val cardBody = Paint(body).apply { textSize = 12f }
            canvas.drawText(title, 72f, top + 28f, cardTitle)
            canvas.drawText(desc, 72f, top + 49f, cardBody)
        }

        drawPageFooter(canvas, w, h, 1, 4)
    }

    private fun drawAnnotationPlaygroundPage(canvas: Canvas, w: Int, h: Int) {
        canvas.drawColor(Color.WHITE)
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#145369")
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#BF462B")
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#171C1E")
            textSize = 14f
            typeface = Typeface.SERIF
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D8DCE0")
            strokeWidth = 1f
        }

        canvas.drawText("PAGE 02 — ANNOTATION SANDBOX", 48f, 70f, subtitle)
        canvas.drawText("Try Highlighting These Lines", 48f, 102f, title)
        canvas.drawLine(48f, 118f, w - 48f, 118f, linePaint)

        val paragraphs = listOf(
            "1. Multiply-blended highlighters preserve full ink contrast underneath",
            "   every character, preventing washed-out or muddy overlays on white paper.",
            "",
            "2. Switch to Ink mode to circle key figures, sign drafts, or sketch",
            "   quick margin diagrams directly on top of the rendered page.",
            "",
            "3. Tap anywhere with the Text tool to drop a note, then drag the note",
            "   precisely into position before pressing Save.",
            "",
            "Review Checklist:",
            "   [ ] Verify single-tap Save immediately burns annotations into the PDF",
            "   [ ] Pinch to zoom from 1x up to 5x and double-tap to reset",
            "   [ ] Toggle dark reading mode in the top toolbar for late-night review"
        )
        paragraphs.forEachIndexed { idx, line ->
            canvas.drawText(line, 48f, 160f + idx * 28f, body)
        }

        // Open sketch box
        val boxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#145369")
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val boxFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FAF7F2")
            style = Paint.Style.FILL
        }
        val sketchRect = RectF(48f, 560f, w - 48f, 748f)
        canvas.drawRoundRect(sketchRect, 12f, 12f, boxFill)
        canvas.drawRoundRect(sketchRect, 12f, 12f, boxStroke)
        canvas.drawText("Freehand Ink & Signature Box", 68f, 590f, subtitle)

        drawPageFooter(canvas, w, h, 2, 4)
    }

    private fun drawCropSpecimenPage(canvas: Canvas, w: Int, h: Int) {
        canvas.drawColor(Color.WHITE)

        // Intentionally generous outer whitespace (105pt margins) so Auto-trim Margins shines
        val frame = RectF(105f, 130f, w - 105f, h - 150f)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#145369")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5F9FB")
            style = Paint.Style.FILL
        }
        canvas.drawRect(frame, fill)
        canvas.drawRect(frame, border)

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#145369")
            textSize = 22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2B3438")
            textSize = 13f
            typeface = Typeface.SANS_SERIF
        }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#BF462B")
            textSize = 11.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        canvas.drawText("PAGE 03 — CROP SPECIMEN", 130f, 178f, mono)
        canvas.drawText("Auto-Trim Margin Test", 130f, 212f, title)

        val lines = listOf(
            "This page intentionally includes wide empty",
            "outer margins around the framed content.",
            "",
            "Open Crop Pages and tap Auto-trim Margins",
            "to snap the crop box tightly around this",
            "bordered frame, or drag any of the 8 crop",
            "handles manually.",
            "",
            "Apply scope options:",
            "• Current Page only",
            "• All Pages in the document",
            "• Odd Pages / Even Pages for scanned books"
        )
        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, 130f, 254f + idx * 25f, body)
        }

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2B6A58") }
        canvas.drawRoundRect(RectF(130f, 590f, w - 130f, 646f), 8f, 8f, barPaint)
        val whiteText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Target Content Boundary: 385 x 562 pt", 152f, 623f, whiteText)
    }

    private fun drawWorkflowPage(canvas: Canvas, w: Int, h: Int) {
        canvas.drawColor(Color.WHITE)

        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#145369")
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val mono = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2B6A58")
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F262A")
            textSize = 13.5f
            typeface = Typeface.SANS_SERIF
        }
        val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#145369") }
        val rowBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4F0E9") }
        val headerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        canvas.drawText("PAGE 04 — ORGANIZE & SPLIT", 48f, 70f, mono)
        canvas.drawText("Multi-Page Reference Table", 48f, 102f, title)

        val rows = listOf(
            Triple("Page 1", "Editorial Cover", "Overview & tool index"),
            Triple("Page 2", "Annotation Sandbox", "Highlighter & ink test"),
            Triple("Page 3", "Crop Specimen", "Wide margin auto-trim target"),
            Triple("Page 4", "Reference Table", "Drag reorder & split target")
        )

        val tableTop = 148f
        canvas.drawRect(48f, tableTop, w - 48f, tableTop + 36f, headerBg)
        canvas.drawText("PAGE", 64f, tableTop + 23f, headerText)
        canvas.drawText("SECTION", 160f, tableTop + 23f, headerText)
        canvas.drawText("SUGGESTED TEST", 330f, tableTop + 23f, headerText)

        rows.forEachIndexed { idx, (col1, col2, col3) ->
            val y = tableTop + 36f + idx * 44f
            if (idx % 2 == 1) {
                canvas.drawRect(48f, y, w - 48f, y + 44f, rowBg)
            }
            canvas.drawText(col1, 64f, y + 27f, body)
            canvas.drawText(col2, 160f, y + 27f, body)
            canvas.drawText(col3, 330f, y + 27f, body)
        }

        canvas.drawText(
            "Try splitting with custom range \"1-2, 4\" or reordering pages in Organize mode.",
            48f,
            405f,
            body
        )

        drawPageFooter(canvas, w, h, 4, 4)
    }

    private fun drawPageFooter(canvas: Canvas, w: Int, h: Int, pageNum: Int, total: Int) {
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6E777C")
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E0DDD6")
            strokeWidth = 1f
        }
        canvas.drawLine(48f, h - 54f, w - 48f, h - 54f, linePaint)
        canvas.drawText("FOLIO OFFLINE STUDIO", 48f, h - 32f, footerPaint)
        canvas.drawText("PAGE $pageNum / $total", w - 128f, h - 32f, footerPaint)
    }

    /**
     * Generates a valid OOXML (.docx) archive with headings, styled paragraphs, bullets,
     * and a summary table that Mammoth 1.7.0 converts cleanly to semantic HTML.
     */
    internal fun generateSampleDocx(outputFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val docRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="Heading1">
                <w:name w:val="heading 1"/>
              </w:style>
              <w:style w:type="paragraph" w:styleId="Heading2">
                <w:name w:val="heading 2"/>
              </w:style>
            </w:styles>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>Q4 Architecture &amp; Field Brief</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:rPr><w:i/></w:rPr><w:t>Prepared for offline review inside Folio DOCX Reader. Tap Export PDF in the top bar at any time to convert this document into a portable PDF.</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
                  <w:r><w:t>1. Executive Summary</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>Modern mobile teams handle proposals, field reports, and Word drafts while traveling without reliable connectivity. Rendering </w:t></w:r>
                  <w:r><w:rPr><w:b/></w:rPr><w:t>100% locally on-device</w:t></w:r>
                  <w:r><w:t> guarantees instant load times and complete privacy for confidential manuscripts.</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
                  <w:r><w:t>2. Key Milestones</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Phase</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Deliverable</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Status</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Phase 1</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Offline PDF Render &amp; Annotation Engine</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Complete</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Phase 2</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Page Organizer, Auto-Trim Crop &amp; Split</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Complete</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Phase 3</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>DOCX Reader &amp; One-Tap PDF Export</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Ready for Review</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
                  <w:r><w:t>3. Action Items</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
                  <w:r><w:t>Pinch-to-zoom smoothly inside the sandboxed offline reader.</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
                  <w:r><w:t>Switch between Light, Dark, and </w:t></w:r>
                  <w:r><w:rPr><w:u w:val="single"/></w:rPr><w:t>Pure Black (AMOLED)</w:t></w:r>
                  <w:r><w:t> modes to see live Material 3 adaptive CSS colors.</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
                  <w:r><w:t>Tap </w:t></w:r>
                  <w:r><w:rPr><w:b/></w:rPr><w:t>Export PDF</w:t></w:r>
                  <w:r><w:t> to generate a standalone PDF and open it immediately in Folio.</w:t></w:r>
                </w:p>
              </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
            fun addEntry(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addEntry("[Content_Types].xml", contentTypes)
            addEntry("_rels/.rels", rootRels)
            addEntry("word/_rels/document.xml.rels", docRels)
            addEntry("word/styles.xml", stylesXml)
            addEntry("word/document.xml", documentXml)
        }
    }
}
