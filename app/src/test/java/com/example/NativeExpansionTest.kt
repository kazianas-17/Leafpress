package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.epub.EpubParser
import com.example.data.local.LeafpressDatabase
import com.example.data.pdf.PdfRenderEngine
import com.example.data.pptx.PptxLinkTarget
import com.example.data.pptx.PptxSlideElement
import com.example.data.pptx.PptxSlideParser
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentType
import com.example.domain.model.isPresentationFamily
import com.example.domain.model.isSpreadsheetFamily
import com.example.ui.components.LinkLauncher
import com.example.ui.reader.MdBlock
import com.example.ui.reader.parseMarkdownBlocks
import com.example.ui.reader.slugifyAnchor
import com.example.ui.spreadsheet.excelColumnLabel
import com.leafpress.app.engine.BijoyToUnicodePreProcessor
import com.leafpress.app.engine.PdfLinkTarget
import com.leafpress.app.engine.PdfNativeBridge
import com.leafpress.app.engine.PdfPageLink
import com.leafpress.app.engine.PdfPageOperation
import com.leafpress.app.engine.SpreadsheetNativeBridge
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NativeExpansionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var db: LeafpressDatabase
    private lateinit var renderEngine: PdfRenderEngine
    private lateinit var repository: DocumentRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = androidx.room.Room.inMemoryDatabaseBuilder(context, LeafpressDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        renderEngine = PdfRenderEngine(context)
        repository = DocumentRepository(
            context = context,
            dao = db.recentDocumentDao(),
            annotationsDao = db.bookAnnotationsDao(),
            demoGenerator = DemoDocumentGenerator(context),
            renderEngine = renderEngine,
            epubParser = EpubParser(context)
        )
    }

    @After
    fun tearDown() {
        renderEngine.close()
        db.close()
    }

    @Test
    fun pdfAndSpreadsheetBridges_failGracefullyWhenNativeLibraryAbsent() = runBlocking {
        assertFalse(PdfNativeBridge.isAvailable)
        assertFalse(SpreadsheetNativeBridge.isAvailable)

        val input = tempFolder.newFile("sample.pdf").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val output = File(tempFolder.root, "out.pdf")

        assertTrue(PdfNativeBridge.getPageLinks(input, 0).isEmpty())

        val mergeRes = PdfNativeBridge.mergePdfs(listOf(input), output)
        assertTrue(mergeRes.isFailure)
        assertTrue(mergeRes.exceptionOrNull()?.message?.contains("not bundled", ignoreCase = true) == true)

        val transformRes = PdfNativeBridge.transformPages(
            inputFile = input,
            outputFile = output,
            operations = listOf(PdfPageOperation(pageOneBased = 1, rotateDeltaDegrees = 90))
        )
        assertTrue(transformRes.isFailure)
        assertTrue(transformRes.exceptionOrNull()?.message?.contains("not bundled", ignoreCase = true) == true)

        val compressRes = PdfNativeBridge.compressPdf(input, output)
        assertTrue(compressRes.isFailure)
        assertTrue(compressRes.exceptionOrNull()?.message?.contains("not bundled", ignoreCase = true) == true)

        val sheetFile = tempFolder.newFile("book.xlsx").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val sheetRes = SpreadsheetNativeBridge.readSpreadsheet(sheetFile)
        assertTrue(sheetRes.isFailure)
        assertTrue(sheetRes.exceptionOrNull()?.message?.contains("not bundled", ignoreCase = true) == true)
    }

    @Test
    fun linkLauncher_validatesSchemesExtractsUrlsAndMapsRotations() {
        assertTrue(LinkLauncher.isSafeExternalUrl("https://leafpress.app/docs"))
        assertTrue(LinkLauncher.isSafeExternalUrl("http://example.com"))
        assertTrue(LinkLauncher.isSafeExternalUrl("mailto:hello@example.com"))
        assertTrue(LinkLauncher.isSafeExternalUrl("tel:+8801700000000"))

        assertFalse(LinkLauncher.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(LinkLauncher.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(LinkLauncher.isSafeExternalUrl("intent://something"))
        assertFalse(LinkLauncher.isSafeExternalUrl(""))

        assertEquals(
            "https://example.org/guide",
            LinkLauncher.extractFirstUrl("See https://example.org/guide.")
        )
        assertEquals(
            "mailto:team@example.org",
            LinkLauncher.extractFirstUrl("Contact mailto:team@example.org, thanks!")
        )
        assertNull(LinkLauncher.extractFirstUrl("No link here at all"))

        val link = PdfPageLink(
            x1 = 0.2f,
            y1 = 0.3f,
            x2 = 0.5f,
            y2 = 0.4f,
            target = PdfLinkTarget.Uri("https://example.com")
        )
        // 0° hit (with slight touch margin forgiveness)
        assertNotNull(LinkLauncher.findPdfLinkAt(listOf(link), 0.192f, 0.35f, rotationDegrees = 0))
        // 0° miss
        assertNull(LinkLauncher.findPdfLinkAt(listOf(link), 0.8f, 0.8f, rotationDegrees = 0))
        // 90° rotation: (nx=0.65, ny=0.35) -> (0.35, 0.35)
        assertNotNull(LinkLauncher.findPdfLinkAt(listOf(link), 0.65f, 0.35f, rotationDegrees = 90))
        // 180° rotation: (nx=0.65, ny=0.65) -> (0.35, 0.35)
        assertNotNull(LinkLauncher.findPdfLinkAt(listOf(link), 0.65f, 0.65f, rotationDegrees = 180))
        // 270° rotation: (nx=0.35, ny=0.65) -> (0.35, 0.35)
        assertNotNull(LinkLauncher.findPdfLinkAt(listOf(link), 0.35f, 0.65f, rotationDegrees = 270))
    }

    @Test
    fun markdownParser_extractsHeadingsAnchorsAndCodeBlocks() {
        val md = """
            # Getting Started!
            Welcome to [Leafpress](https://example.com) and jump to [Details](#more-details).

            ```kotlin
            val x = 42
            ```

            ## More Details
            - Bullet item
        """.trimIndent()

        val (blocks, anchors) = parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is MdBlock.Heading && it.level == 1 && it.text == "Getting Started!" })
        assertTrue(blocks.any { it is MdBlock.CodeBlock && it.code.contains("val x = 42") })
        assertEquals(slugifyAnchor("More Details"), "more-details")
        assertTrue(anchors.containsKey("getting-started"))
        assertTrue(anchors.containsKey("more-details"))
    }

    @Test
    fun excelColumnLabel_generatesStandardSpreadsheetHeaders() {
        assertEquals("A", excelColumnLabel(0))
        assertEquals("Z", excelColumnLabel(25))
        assertEquals("AA", excelColumnLabel(26))
        assertEquals("AZ", excelColumnLabel(51))
        assertEquals("BA", excelColumnLabel(52))
    }

    @Test
    fun pptxSlideParser_parsesShapesBijoyLinksTablesAndMedia() {
        val pptxFile = tempFolder.newFile("synthetic.pptx")
        createSyntheticPptx(pptxFile)

        var decodedMediaBytes = 0
        val result = PptxSlideParser.parsePptx(pptxFile) { bytes ->
            decodedMediaBytes = bytes.size
            null
        }
        assertTrue(result.isSuccess)
        val deck = result.getOrThrow()

        assertEquals(16f / 9f, deck.aspectRatio, 0.01f)
        assertEquals(2, deck.slides.size)

        val slide1 = deck.slides[0]
        assertEquals(0xFF123456L, slide1.backgroundColorArgb)

        val textShapes = slide1.elements.filterIsInstance<PptxSlideElement.TextShape>()
        assertTrue(textShapes.isNotEmpty())
        val allRuns = textShapes.flatMap { it.paragraphs }.flatMap { it.runs }

        // Bijoy run converted to Unicode Bangla
        val expectedBangla = BijoyToUnicodePreProcessor.convertBijoyToUnicode("evsjv")
        assertTrue(allRuns.any { it.text == expectedBangla })

        // External and internal slide hyperlinks extracted
        assertTrue(allRuns.any { (it.link as? PptxLinkTarget.External)?.url == "https://leafpress.app" })
        assertTrue(allRuns.any { (it.link as? PptxLinkTarget.Slide)?.slideIndex == 1 })

        // Table extracted
        val tables = slide1.elements.filterIsInstance<PptxSlideElement.TableElement>()
        assertEquals(1, tables.size)
        assertEquals("Name", tables[0].rows[0][0].text)
        assertEquals("Leafpress", tables[0].rows[1][0].text)

        // Embedded image entry encountered & passed to decoder
        val images = slide1.elements.filterIsInstance<PptxSlideElement.ImageElement>()
        assertEquals(1, images.size)
        assertTrue(decodedMediaBytes > 0)
    }

    @Test
    fun documentRepository_detectsSpreadsheetAndPresentationTypes() {
        assertEquals(DocumentType.XLSX, repository.detectDocumentType(Uri.parse("file:///a.xlsx"), "a.xlsx", null))
        assertEquals(DocumentType.XLS, repository.detectDocumentType(Uri.parse("file:///a.xls"), "a.xls", null))
        assertEquals(DocumentType.XLSB, repository.detectDocumentType(Uri.parse("file:///a.xlsb"), "a.xlsb", null))
        assertEquals(DocumentType.ODS, repository.detectDocumentType(Uri.parse("file:///a.ods"), "a.ods", null))
        assertEquals(DocumentType.PPTX, repository.detectDocumentType(Uri.parse("file:///a.pptx"), "a.pptx", null))
        assertEquals(DocumentType.PPT, repository.detectDocumentType(Uri.parse("file:///a.ppt"), "a.ppt", null))

        assertTrue(DocumentType.XLSX.isSpreadsheetFamily)
        assertTrue(DocumentType.ODS.isSpreadsheetFamily)
        assertFalse(DocumentType.PDF.isSpreadsheetFamily)
        assertTrue(DocumentType.PPTX.isPresentationFamily)
        assertTrue(DocumentType.PPT.isPresentationFamily)
        assertFalse(DocumentType.DOCX.isPresentationFamily)
    }

    private fun createSyntheticPptx(dest: File) {
        ZipOutputStream(FileOutputStream(dest)).use { zip ->
            fun put(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            put(
                "ppt/presentation.xml",
                """
                <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <p:sldIdLst>
                    <p:sldId id="256" r:id="rId1"/>
                    <p:sldId id="257" r:id="rId2"/>
                  </p:sldIdLst>
                  <p:sldSz cx="12192000" cy="6858000"/>
                </p:presentation>
                """.trimIndent()
            )

            put(
                "ppt/_rels/presentation.xml.rels",
                """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide2.xml"/>
                </Relationships>
                """.trimIndent()
            )

            put(
                "ppt/slides/_rels/slide1.xml.rels",
                """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rIdExt" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://leafpress.app" TargetMode="External"/>
                  <Relationship Id="rIdSlide2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slide2.xml"/>
                  <Relationship Id="rIdImg" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/img1.png"/>
                </Relationships>
                """.trimIndent()
            )

            put(
                "ppt/slides/slide1.xml",
                """
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <p:cSld>
                    <p:bg>
                      <p:bgPr>
                        <a:solidFill><a:srgbClr val="123456"/></a:solidFill>
                      </p:bgPr>
                    </p:bg>
                    <p:spTree>
                      <p:sp>
                        <p:nvSpPr><p:cNvPr id="2" name="Title"/></p:nvSpPr>
                        <p:spPr>
                          <a:xfrm><a:off x="609600" y="685800"/><a:ext cx="6096000" cy="1371600"/></a:xfrm>
                        </p:spPr>
                        <p:txBody>
                          <a:p>
                            <a:r>
                              <a:rPr sz="2400" b="1"><a:latin typeface="SutonnyMJ"/></a:rPr>
                              <a:t>evsjv</a:t>
                            </a:r>
                            <a:r>
                              <a:rPr sz="1800"><a:hlinkClick r:id="rIdExt"/></a:rPr>
                              <a:t>Visit Site</a:t>
                            </a:r>
                            <a:r>
                              <a:rPr sz="1800"><a:hlinkClick r:id="rIdSlide2"/></a:rPr>
                              <a:t>Next Slide</a:t>
                            </a:r>
                          </a:p>
                        </p:txBody>
                      </p:sp>
                      <p:pic>
                        <p:nvPicPr><p:cNvPr id="3" name="Logo" descr="Leafpress logo"/></p:nvPicPr>
                        <p:blipFill><a:blip r:embed="rIdImg"/></p:blipFill>
                        <p:spPr>
                          <a:xfrm><a:off x="7000000" y="685800"/><a:ext cx="2000000" cy="2000000"/></a:xfrm>
                        </p:spPr>
                      </p:pic>
                      <p:graphicFrame>
                        <p:xfrm><a:off x="609600" y="3000000"/><a:ext cx="5000000" cy="2000000"/></p:xfrm>
                        <a:graphic>
                          <a:graphicData>
                            <a:tbl>
                              <a:tr>
                                <a:tc><a:txBody><a:p><a:r><a:t>Name</a:t></a:r></a:p></a:txBody></a:tc>
                                <a:tc><a:txBody><a:p><a:r><a:t>Type</a:t></a:r></a:p></a:txBody></a:tc>
                              </a:tr>
                              <a:tr>
                                <a:tc><a:txBody><a:p><a:r><a:t>Leafpress</a:t></a:r></a:p></a:txBody></a:tc>
                                <a:tc><a:txBody><a:p><a:r><a:t>Reader</a:t></a:r></a:p></a:txBody></a:tc>
                              </a:tr>
                            </a:tbl>
                          </a:graphicData>
                        </a:graphic>
                      </p:graphicFrame>
                    </p:spTree>
                  </p:cSld>
                </p:sld>
                """.trimIndent()
            )

            put(
                "ppt/slides/slide2.xml",
                """
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld>
                    <p:spTree>
                      <p:sp>
                        <p:nvSpPr><p:cNvPr id="4" name="Slide2Text"/></p:nvSpPr>
                        <p:spPr>
                          <a:xfrm><a:off x="609600" y="685800"/><a:ext cx="6096000" cy="1371600"/></a:xfrm>
                        </p:spPr>
                        <p:txBody>
                          <a:p><a:r><a:t>Second Slide</a:t></a:r></a:p>
                        </p:txBody>
                      </p:sp>
                    </p:spTree>
                  </p:cSld>
                </p:sld>
                """.trimIndent()
            )

            zip.putNextEntry(ZipEntry("ppt/media/img1.png"))
            zip.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            zip.closeEntry()
        }
    }
}
