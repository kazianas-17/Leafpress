package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.epub.EpubParser
import com.example.data.reader.MarkdownToHtmlConverter
import com.example.domain.model.ReaderComfortSettings
import com.example.domain.model.ReaderFontFamily
import com.example.domain.model.ReaderPaperTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MultiFormatReadersTest {

    @Test
    fun epubParserExtractsMetadataChaptersCoverAndComfortCss() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val generator = DemoDocumentGenerator(context)
        val sampleEpub = File(context.cacheDir, "Test_Book.epub")
        generator.generateSampleEpub(sampleEpub)
        assertTrue("Sample EPUB should exist", sampleEpub.exists() && sampleEpub.length() > 0L)

        val parser = EpubParser(context)
        val parsed = parser.parseBook(sampleEpub.absolutePath)

        assertEquals("The Craft of Offline Reading", parsed.title)
        assertEquals("Folio Editorial Press", parsed.author)
        assertTrue("Book with cover should have Cover section at index 0", parsed.hasCoverSection)
        assertEquals(3, parsed.contentChapterCount)
        assertEquals(4, parsed.chapters.size)
        assertTrue("Index 0 should be Cover", parsed.chapters[0].isCover)
        assertEquals("Cover", parsed.chapters[0].title)
        assertEquals("Chapter 1: Quiet Typography", parsed.chapters[1].title)
        assertEquals("Chapter 2: Paper, Light, and Focus", parsed.chapters[2].title)
        assertEquals("Chapter 3: Notes in the Margin", parsed.chapters[3].title)
        assertNotNull("Embedded cover PNG should be persisted", parsed.coverImagePath)
        assertEquals(parsed.coverImagePath, parsed.chapters[0].coverFilePath)
        val coverFile = File(parsed.coverImagePath!!)
        assertTrue(coverFile.exists() && coverFile.length() > 0L)
        val decodedCover = android.graphics.BitmapFactory.decodeFile(coverFile.absolutePath)
        assertNotNull("Sample EPUB cover PNG must decode natively with BitmapFactory", decodedCover)
        assertTrue(decodedCover.width > 0 && decodedCover.height > 0)

        val sepiaHtml = parser.renderChapterHtml(
            chapter = parsed.chapters[1],
            comfort = ReaderComfortSettings(
                paperTheme = ReaderPaperTheme.SEPIA,
                fontSizeSp = 20f,
                lineHeightMultiplier = 1.8f,
                epubFontFamily = ReaderFontFamily.SERIF
            )
        )
        assertTrue("Should inject Warm Sepia background", sepiaHtml.contains("#F5ECD9"))
        assertTrue("Should inject 20px font size", sepiaHtml.contains("20.0px"))
        assertTrue("Should include chapter heading", sepiaHtml.contains("Chapter 1: Quiet Typography"))
    }

    @Test
    fun epubParserExtractsCoverFromSpineZeroXhtmlAndReversedMetaAttributes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epubFile = File(context.cacheDir, "Spine_Cover_Fallback.epub")

        val bmp = android.graphics.Bitmap.createBitmap(120, 180, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.BLUE)
        val pngOut = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, pngOut)
        bmp.recycle()
        val pngBytes = pngOut.toByteArray()

        java.util.zip.ZipOutputStream(java.io.FileOutputStream(epubFile)).use { zos ->
            fun add(path: String, text: String) {
                zos.putNextEntry(java.util.zip.ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add(
                "META-INF/container.xml",
                """
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
                """.trimIndent()
            )
            add(
                "OPS/book.opf",
                """
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Archive Monograph</dc:title>
                    <dc:creator>Editorial Lab</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="front-cover" href="Text/cover_page.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="img01" href="Images/front_art.png" media-type="image/png"/>
                  </manifest>
                  <spine>
                    <itemref idref="front-cover"/>
                    <itemref idref="ch1"/>
                  </spine>
                </package>
                """.trimIndent()
            )
            add(
                "OPS/Text/cover_page.xhtml",
                """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:xlink="http://www.w3.org/1999/xlink">
                  <body><svg><image xlink:href="../Images/front_art.png"/></svg></body>
                </html>
                """.trimIndent()
            )
            add(
                "OPS/Text/ch1.xhtml",
                """
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <body><h1>Opening Chapter</h1><p>Hello world</p></body>
                </html>
                """.trimIndent()
            )
            zos.putNextEntry(java.util.zip.ZipEntry("OPS/Images/front_art.png"))
            zos.write(pngBytes)
            zos.closeEntry()
        }

        val parser = EpubParser(context)
        val parsed = parser.parseBook(epubFile.absolutePath)

        assertTrue(parsed.hasCoverSection)
        assertEquals(1, parsed.contentChapterCount)
        assertEquals(2, parsed.chapters.size)
        assertEquals("Cover", parsed.chapters[0].title)
        assertTrue(parsed.chapters[0].isCover)
        assertNotNull("Cover image referenced by spine 0 SVG must be resolved", parsed.chapters[0].coverFilePath)
        val decoded = android.graphics.BitmapFactory.decodeFile(parsed.chapters[0].coverFilePath!!)
        assertNotNull(decoded)
        assertEquals(120, decoded.width)
        assertEquals(180, decoded.height)
    }

    @Test
    fun markdownConverterRendersAllRequiredElements() {
        val md = """
            # Heading 1
            ###### Heading 6

            Paragraph with **bold**, *italic*, ~~strike~~, and `inline()`.

            > A thoughtful quote

            ---

            - Bullet one
            - Bullet two

            1. First step
            2. Second step

            | Col A | Col B |
            | --- | --- |
            | One | Two |

            ```kotlin
            val ok = true
            ```
        """.trimIndent()

        val html = MarkdownToHtmlConverter.convertToBodyHtml(md)
        assertTrue(html.contains("<h1>Heading 1</h1>"))
        assertTrue(html.contains("<h6>Heading 6</h6>"))
        assertTrue(html.contains("<strong>bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertTrue(html.contains("<del>strike</del>"))
        assertTrue(html.contains("<code>inline()</code>"))
        assertTrue(html.contains("<blockquote>"))
        assertTrue(html.contains("<hr/>"))
        assertTrue(html.contains("<ul>") && html.contains("<li>Bullet one</li>"))
        assertTrue(html.contains("<ol>") && html.contains("<li>First step</li>"))
        assertTrue(html.contains("<table><thead><tr><th>Col A</th><th>Col B</th></tr></thead>"))
        assertTrue(html.contains("<pre><code class=\"language-kotlin\">val ok = true</code></pre>"))
    }
}
