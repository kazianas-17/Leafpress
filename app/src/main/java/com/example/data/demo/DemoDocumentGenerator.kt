package com.example.data.demo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class DemoFiles(
    val samplePdf: File,
    val sampleDocx: File,
    val sampleEpub: File,
    val sampleMarkdown: File
)

class DemoDocumentGenerator(private val context: Context) {

    suspend fun ensureDemoDocuments(): DemoFiles = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "folio_demos").apply { mkdirs() }
        val pdfFile = File(dir, "Leafpress_Studio_Guide.pdf")
        val docxFile = File(dir, "Project_Brief_Sample.docx")
        val epubFile = File(dir, "The_Craft_of_Offline_Reading.epub")
        val mdFile = File(dir, "Leafpress_Reader_Notes.md")

        if (!pdfFile.exists() || pdfFile.length() == 0L) {
            generateSamplePdf(pdfFile)
        }
        if (!docxFile.exists() || docxFile.length() == 0L) {
            generateSampleDocx(docxFile)
        }
        if (!epubFile.exists() || epubFile.length() == 0L) {
            generateSampleEpub(epubFile)
        }
        if (!mdFile.exists() || mdFile.length() == 0L) {
            generateSampleMarkdown(mdFile)
        }
        DemoFiles(
            samplePdf = pdfFile,
            sampleDocx = docxFile,
            sampleEpub = epubFile,
            sampleMarkdown = mdFile
        )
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
        canvas.drawText("LEAFPRESS OFFLINE DOCUMENT STUDIO", 48f, 82f, kicker)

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
            "Every tool inside Leafpress runs directly on your device with zero cloud",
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
        canvas.drawText("LEAFPRESS OFFLINE STUDIO", 48f, h - 32f, footerPaint)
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
                  <w:r><w:rPr><w:i/></w:rPr><w:t>Prepared for offline review inside Leafpress DOCX Reader. Tap Export PDF in the top bar at any time to convert this document into a portable PDF.</w:t></w:r>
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
                  <w:r><w:t> to generate a standalone PDF and open it immediately in Leafpress.</w:t></w:r>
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

    /**
     * Generates a valid EPUB 3 archive with embedded editorial PNG cover art, nav.xhtml, toc.ncx,
     * and 3 chapters so users can immediately experience Leafpress's Reading Sanctuary and EPUB Reader.
     */
    internal fun generateSampleEpub(outputFile: File) {
        val containerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()

        val contentOpf = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="bookid">urn:uuid:leafpress-offline-reading-001</dc:identifier>
                <dc:title>The Craft of Offline Reading</dc:title>
                <dc:creator>Leafpress Editions</dc:creator>
                <dc:language>en</dc:language>
                <meta name="cover" content="cover-image"/>
              </metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="cover-image" href="images/cover.png" media-type="image/png" properties="cover-image"/>
                <item id="ch1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch3" href="chapter3.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="ch1"/>
                <itemref idref="ch2"/>
                <itemref idref="ch3"/>
              </spine>
            </package>
        """.trimIndent()

        val navXhtml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
              <head><title>Table of Contents</title></head>
              <body>
                <nav epub:type="toc" id="toc">
                  <h1>Contents</h1>
                  <ol>
                    <li><a href="chapter1.xhtml">Chapter 1: Quiet Typography</a></li>
                    <li><a href="chapter2.xhtml">Chapter 2: Paper, Light, and Focus</a></li>
                    <li><a href="chapter3.xhtml">Chapter 3: Notes in the Margin</a></li>
                  </ol>
                </nav>
              </body>
            </html>
        """.trimIndent()

        val tocNcx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <head><meta name="dtb:uid" content="urn:uuid:leafpress-offline-reading-001"/></head>
              <docTitle><text>The Craft of Offline Reading</text></docTitle>
              <navMap>
                <navPoint id="np-1" playOrder="1">
                  <navLabel><text>Chapter 1: Quiet Typography</text></navLabel>
                  <content src="chapter1.xhtml"/>
                </navPoint>
                <navPoint id="np-2" playOrder="2">
                  <navLabel><text>Chapter 2: Paper, Light, and Focus</text></navLabel>
                  <content src="chapter2.xhtml"/>
                </navPoint>
                <navPoint id="np-3" playOrder="3">
                  <navLabel><text>Chapter 3: Notes in the Margin</text></navLabel>
                  <content src="chapter3.xhtml"/>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent()

        val chapter1 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Chapter 1: Quiet Typography</title></head>
              <body>
                <h1>Chapter 1: Quiet Typography</h1>
                <p>Good digital reading begins when the interface steps aside. When margins breathe, line spacing stays unhurried, and the page surface matches the ambient light around you, long-form reading stops feeling like staring at software.</p>
                <blockquote>“Typography is what language looks like when it is allowed to settle onto paper without interruption.”</blockquote>
                <p>Inside Leafpress’s Reading Sanctuary, every chapter is parsed directly on your device—no cloud sync, no network calls, and zero distractions from utility toolbars. Tap anywhere on the page to reveal or tuck away the top bar, or open the Contents drawer to move smoothly across chapters.</p>
                <h2>Finding Your Comfortable Measure</h2>
                <p>Open the <strong>Reading Comfort</strong> sheet from the top bar to tune font size, line height, and Serif or Sans-Serif letterforms. Whether you read on a compact handheld phone or an unfolded tablet, your settings are saved locally for your next session.</p>
              </body>
            </html>
        """.trimIndent()

        val chapter2 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Chapter 2: Paper, Light, and Focus</title></head>
              <body>
                <h1>Chapter 2: Paper, Light, and Focus</h1>
                <p>Different hours of the day call for different surfaces. Bright morning sunlight rewards crisp ivory light paper, while late afternoon reading feels gentler on <em>Warm Sepia</em>.</p>
                <p>After dusk, switching to <strong>Dark</strong> or <strong>Pure Black (AMOLED)</strong> softens luminance while keeping ink contrast crisp. Combined with the built-in brightness slider, you can dim the reading canvas without leaving the book.</p>
                <hr/>
                <h2>Four Curated Paper Surfaces</h2>
                <p>Try switching between Light, Warm Sepia, Dark, and Pure Black inside the Reading Comfort sheet—every heading, blockquote, and paragraph updates immediately.</p>
              </body>
            </html>
        """.trimIndent()

        val chapter3 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Chapter 3: Notes in the Margin</title></head>
              <body>
                <h1>Chapter 3: Notes in the Margin</h1>
                <p>Reading deeply is a conversation with the author. Bookmarking a chapter lets you return to a pivotal turning point in a single tap, while saving passage highlights and margin notes builds a personal commonplace book that stays private on your device.</p>
                <blockquote>“A book marked with thoughtful notes becomes twice as valuable the second time you open its cover.”</blockquote>
                <p>Tap the bookmark icon in the top bar to save this chapter, or open the Notes &amp; Highlights drawer to capture favorite passages with custom highlight colors.</p>
              </body>
            </html>
        """.trimIndent()

        val coverPngBytes = renderSampleEpubCoverPng()

        ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
            fun addTextEntry(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            addTextEntry("mimetype", "application/epub+zip")
            addTextEntry("META-INF/container.xml", containerXml)
            addTextEntry("OEBPS/content.opf", contentOpf)
            addTextEntry("OEBPS/nav.xhtml", navXhtml)
            addTextEntry("OEBPS/toc.ncx", tocNcx)
            addTextEntry("OEBPS/chapter1.xhtml", chapter1)
            addTextEntry("OEBPS/chapter2.xhtml", chapter2)
            addTextEntry("OEBPS/chapter3.xhtml", chapter3)
            if (coverPngBytes.isNotEmpty()) {
                zos.putNextEntry(ZipEntry("OEBPS/images/cover.png"))
                zos.write(coverPngBytes)
                zos.closeEntry()
            }
        }
    }

    private fun renderSampleEpubCoverPng(): ByteArray {
        return runCatching {
            val w = 720
            val h = 1040
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            // Deep botanical forest cloth-bound editorial cover palette
            canvas.drawColor(Color.parseColor("#123728"))
            val spinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B2219") }
            val spineGroove = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D523C") }
            val goldLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DFBC78")
                style = Paint.Style.STROKE
                strokeWidth = 4f
            }
            val leafAccentBand = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4CAF7D") }

            canvas.drawRect(0f, 0f, 48f, h.toFloat(), spinePaint)
            canvas.drawRect(48f, 0f, 52f, h.toFloat(), spineGroove)
            canvas.drawRoundRect(RectF(80f, 64f, w - 52f, h - 64f), 22f, 22f, goldLine)
            canvas.drawRect(116f, 480f, 300f, 494f, leafAccentBand)

            val kicker = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#A5E6BA")
                textSize = 28f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                letterSpacing = 0.16f
            }
            canvas.drawText("LEAFPRESS EDITIONS", 116f, 178f, kicker)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F5EFE2")
                textSize = 74f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            canvas.drawText("The Craft of", 116f, 296f, titlePaint)
            canvas.drawText("Offline", 116f, 378f, titlePaint)
            canvas.drawText("Reading", 116f, 452f, titlePaint)

            val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#C7E0D2")
                textSize = 28f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            }
            canvas.drawText("Quiet typography, calm surfaces,", 116f, 560f, subtitlePaint)
            canvas.drawText("and unhurried focus on paper.", 116f, 602f, subtitlePaint)

            val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DFBC78")
                textSize = 32f
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            }
            canvas.drawText("Leafpress Editions", 116f, h - 130f, authorPaint)

            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            bmp.recycle()
            out.toByteArray()
        }.getOrDefault(ByteArray(0))
    }

    internal fun generateSampleMarkdown(outputFile: File) {
        val md = """
            # Leafpress Multi-Format Reader Notes

            Welcome to **Leafpress's** pure-Kotlin offline Markdown reader. Every element below—from *italic emphasis* and ~~strikethrough~~ to tables and fenced code—renders with your active Material 3 palette.

            ---

            ## Supported Document Formats

            | Format | Reader Mode | Highlights |
            | --- | --- | --- |
            | **PDF** | Studio & Book Sanctuary | High-DPI crisp zoom, ink & notes |
            | **EPUB** | Distraction-Free Book Reader | TOC drawer, 4 paper themes, Serif/Sans |
            | **DOCX** | Native XML Reader | Tables, headings, one-tap PDF export |
            | **Markdown** | Styled Offline Renderer | Fenced code, quotes, pipe tables |
            | **HTML / TXT** | Adaptive & Fast Readers | Theme CSS toggle & font customization |

            > Good offline tools stay fast, calm, and completely under your control.

            ### Code Block Example

            ```kotlin
            val reader = LeafpressReader(
                offlineOnly = true,
                paperTheme = ReaderPaperTheme.SEPIA
            )
            ```

            ### Quick Checklist

            - Open the **Books** tab for a calm PDF & EPUB reading sanctuary
            - Tap any document to toggle the auto-hiding top bar
            - Customize **Light**, **Warm Sepia**, **Dark**, or **Pure Black** paper themes
        """.trimIndent()
        outputFile.writeText(md, Charsets.UTF_8)
    }
}

