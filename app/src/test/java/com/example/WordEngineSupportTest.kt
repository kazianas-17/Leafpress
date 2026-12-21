package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.epub.EpubParser
import com.example.data.local.LeafpressDatabase
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.domain.model.DocumentType
import com.example.domain.model.isWordFamily
import com.leafpress.app.engine.BijoyToUnicodePreProcessor
import com.leafpress.app.engine.WordDocumentConverter
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WordEngineSupportTest {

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
        val epubParser = EpubParser(context)
        repository = DocumentRepository(
            context = context,
            dao = db.recentDocumentDao(),
            annotationsDao = db.bookAnnotationsDao(),
            demoGenerator = DemoDocumentGenerator(context),
            renderEngine = renderEngine,
            epubParser = epubParser
        )
    }

    @After
    fun tearDown() {
        renderEngine.close()
        db.close()
    }

    @Test
    fun bijoyConversion_handlesVowelsConsonantsDigitsDariAndConjuncts() {
        assertEquals("আ", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Av"))
        assertEquals("কখগঘঙ", BijoyToUnicodePreProcessor.convertBijoyToUnicode("KLMNO"))
        assertEquals("০১২৩৪৫৬৭৮৯", BijoyToUnicodePreProcessor.convertBijoyToUnicode("0123456789"))
        assertEquals("।", BijoyToUnicodePreProcessor.convertBijoyToUnicode("|"))

        // Juktakkhor conjuncts
        assertEquals("ক্ষ", BijoyToUnicodePreProcessor.convertBijoyToUnicode("ÿ"))
        assertEquals("জ্ঞ", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Á"))
        assertEquals("ত্র", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Â"))
        assertEquals("ত্র", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Î"))
        assertEquals("ন্ত", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Ì"))
        assertEquals("স্ত", BijoyToUnicodePreProcessor.convertBijoyToUnicode("ó"))
    }

    @Test
    fun bijoyConversion_reordersPreBaseKarsSplitVowelsAndRef() {
        // Pre-base kar: wK -> কি
        assertEquals("কি", BijoyToUnicodePreProcessor.convertBijoyToUnicode("wK"))
        // Split vowel combining: ‡Kv -> কো, ‡KŠ -> কৌ
        assertEquals("কো", BijoyToUnicodePreProcessor.convertBijoyToUnicode("‡Kv"))
        assertEquals("কৌ", BijoyToUnicodePreProcessor.convertBijoyToUnicode("‡KŠ"))
        // Post-base ref reordering: Kg© -> কর্ম, Kwg© -> কর্মি
        assertEquals("কর্ম", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Kg©"))
        assertEquals("কর্মি", BijoyToUnicodePreProcessor.convertBijoyToUnicode("Kwg©"))
    }

    @Test
    fun bijoyPreprocessor_convertsOnlyBijoyRunsAndPreservesOtherEntries() {
        val inputZip = tempFolder.newFile("bijoy_sample.docx")
        val mediaBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x42)

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="BijoyBody">
                <w:rPr>
                  <w:rFonts w:ascii="SutonnyMJ" w:hAnsi="SutonnyMJ" w:cs="SutonnyMJ"/>
                </w:rPr>
              </w:style>
            </w:styles>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="BijoyBody"/></w:pPr>
                  <w:r><w:t>wK Kg©</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/></w:rPr>
                    <w:t>Hello English</w:t>
                  </w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <w:rPr><w:rFonts w:ascii="SutonnyMJ" w:hAnsi="SutonnyMJ"/></w:rPr>
                    <w:t>বাংলা ইউনিকোড</w:t>
                  </w:r>
                </w:p>
              </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(inputZip)).use { zos ->
            zos.putNextEntry(ZipEntry("word/styles.xml"))
            zos.write(stylesXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(documentXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("word/media/image1.png"))
            zos.write(mediaBytes)
            zos.closeEntry()
        }

        val tempDir = tempFolder.newFolder("tmp")
        val outputFile = BijoyToUnicodePreProcessor.preprocessIfNeeded(inputZip, tempDir)
        assertNotEquals(inputZip.absolutePath, outputFile.absolutePath)

        ZipFile(outputFile).use { zip ->
            val outDocXml = zip.getInputStream(zip.getEntry("word/document.xml"))
                .bufferedReader(Charsets.UTF_8).readText()
            val outStylesXml = zip.getInputStream(zip.getEntry("word/styles.xml"))
                .bufferedReader(Charsets.UTF_8).readText()
            val outMediaBytes = zip.getInputStream(zip.getEntry("word/media/image1.png")).readBytes()

            assertTrue("Expected converted Unicode Bangla in document.xml", outDocXml.contains("কি কর্ম"))
            assertTrue("Expected English text untouched", outDocXml.contains("Hello English"))
            assertTrue("Expected existing Unicode Bangla untouched", outDocXml.contains("বাংলা ইউনিকোড"))
            assertTrue("Expected font rewritten to Noto Sans Bengali", outDocXml.contains("Noto Sans Bengali"))
            assertTrue("Expected styles.xml rewritten to Noto Sans Bengali", outStylesXml.contains("Noto Sans Bengali"))
            assertArrayEquals("Expected unrelated binary ZIP entry untouched", mediaBytes, outMediaBytes)
        }
    }

    @Test
    fun bijoyPreprocessor_returnsOriginalFileWhenNoBijoyFontsPresent() {
        val inputZip = tempFolder.newFile("plain_english.docx")
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:r>
                    <w:rPr><w:rFonts w:ascii="Arial" w:hAnsi="Arial"/></w:rPr>
                    <w:t>Plain English Only</w:t>
                  </w:r>
                </w:p>
              </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(inputZip)).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            zos.write(documentXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val tempDir = tempFolder.newFolder("tmp_plain")
        val result = BijoyToUnicodePreProcessor.preprocessIfNeeded(inputZip, tempDir)
        assertSame(inputZip, result)
    }

    @Test
    fun converter_resolvesExtensionsCachesHashesAndEvictsOldest() {
        assertEquals(".doc", WordDocumentConverter.resolveExtension(null, null, "legacy.DOC"))
        assertEquals(".docx", WordDocumentConverter.resolveExtension(null, null, "report.docx"))
        assertEquals(".rtf", WordDocumentConverter.resolveExtension(null, null, "notes.Rtf"))
        assertEquals(".odt", WordDocumentConverter.resolveExtension(null, null, "thesis.odt"))
        assertEquals(null, WordDocumentConverter.resolveExtension(null, null, "image.png"))

        val dst1 = tempFolder.newFile("copy1.docx")
        val dst2 = tempFolder.newFile("copy2.docx")
        val dst3 = tempFolder.newFile("copy3.docx")
        val hash1 = WordDocumentConverter.copyAndHashToTempFile(
            ByteArrayInputStream("alpha".toByteArray()), dst1
        )
        val hash2 = WordDocumentConverter.copyAndHashToTempFile(
            ByteArrayInputStream("alpha".toByteArray()), dst2
        )
        val hash3 = WordDocumentConverter.copyAndHashToTempFile(
            ByteArrayInputStream("beta!".toByteArray()), dst3
        )
        assertEquals(hash1, hash2)
        assertNotEquals(hash1, hash3)

        val cacheDir = tempFolder.newFolder("pdf_cache")
        val oldest = File(cacheDir, "oldest.pdf").apply {
            writeBytes(ByteArray(40))
            setLastModified(1_000L)
        }
        val middle = File(cacheDir, "middle.pdf").apply {
            writeBytes(ByteArray(40))
            setLastModified(2_000L)
        }
        val newest = File(cacheDir, "newest.pdf").apply {
            writeBytes(ByteArray(40))
            setLastModified(3_000L)
        }

        WordDocumentConverter.evictCacheIfNeeded(cacheDir, maxCacheBytes = 80L)
        assertFalse("Oldest cache file should be evicted first", oldest.exists())
        assertTrue("Middle cache file should remain", middle.exists())
        assertTrue("Newest cache file should remain", newest.exists())
    }

    @Test
    fun repository_detectsAllWordFormats() {
        val dummyUri = Uri.parse("content://example/doc")
        assertEquals(
            DocumentType.DOC,
            repository.detectDocumentType(dummyUri, "memo.doc", "application/msword")
        )
        assertEquals(
            DocumentType.DOCX,
            repository.detectDocumentType(
                dummyUri,
                "memo.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            )
        )
        assertEquals(
            DocumentType.RTF,
            repository.detectDocumentType(dummyUri, "memo.rtf", "application/rtf")
        )
        assertEquals(
            DocumentType.RTF,
            repository.detectDocumentType(dummyUri, "memo", "text/rtf")
        )
        assertEquals(
            DocumentType.ODT,
            repository.detectDocumentType(
                dummyUri,
                "memo.odt",
                "application/vnd.oasis.opendocument.text"
            )
        )

        assertTrue(DocumentType.DOC.isWordFamily)
        assertTrue(DocumentType.DOCX.isWordFamily)
        assertTrue(DocumentType.RTF.isWordFamily)
        assertTrue(DocumentType.ODT.isWordFamily)
        assertFalse(DocumentType.PDF.isWordFamily)
    }

    @Test
    fun nativeBridge_failsGracefullyWhenLibraryNotBundled() = runBlocking {
        assertFalse(WordNativeBridge.isAvailable)
        val input = tempFolder.newFile("input.docx").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val output = File(tempFolder.root, "output.pdf")

        val result = WordNativeBridge.convertToPdf(context, input, output)
        assertTrue(result.isFailure)
        assertEquals(
            "Native Word engine is not bundled in this build.",
            result.exceptionOrNull()?.message
        )
    }
}
