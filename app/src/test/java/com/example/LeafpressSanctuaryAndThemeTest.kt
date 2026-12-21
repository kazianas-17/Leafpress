package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.epub.EpubParser
import com.example.data.local.LeafpressDatabase
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ThemePreferencesRepository
import com.example.domain.model.AppColorPalette
import com.example.domain.model.DocumentType
import com.example.ui.books.toShareMimeType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LeafpressSanctuaryAndThemeTest {

    @Test
    fun freshThemeDefaultsToLeafpressSignatureWithDynamicColorOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("folio_theme_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val repo = ThemePreferencesRepository(context)
        val settings = repo.settings.value

        assertEquals(AppColorPalette.LEAFPRESS_SIGNATURE, settings.palette)
        assertEquals("Leafpress Signature", settings.palette.displayName)
        assertFalse(settings.useDynamicColor)
    }

    @Test
    fun legacyEmeraldGrovePreferenceMigratesToLeafpressSignature() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("folio_theme_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("color_palette", "EMERALD_GROVE")
            .putBoolean("use_dynamic_color", false)
            .commit()

        val repo = ThemePreferencesRepository(context)
        assertEquals(AppColorPalette.LEAFPRESS_SIGNATURE, repo.settings.value.palette)
        assertEquals("Leafpress Signature", repo.settings.value.palette.displayName)
    }

    @Test
    fun deletedDefaultSamplesStayPermanentlyDeletedAcrossColdRestarts() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(DocumentRepository.SAMPLE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()

        val db = Room.inMemoryDatabaseBuilder(context, LeafpressDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val renderEngine = PdfRenderEngine(context)
        val epubParser = EpubParser(context)
        val demoGenerator = DemoDocumentGenerator(context)
        val repo = DocumentRepository(
            context = context,
            dao = db.recentDocumentDao(),
            annotationsDao = db.bookAnnotationsDao(),
            demoGenerator = demoGenerator,
            renderEngine = renderEngine,
            epubParser = epubParser
        )

        try {
            // Robolectric JVM has no native PdfDocument JNI; pre-seed a minimal PDF file so
            // DemoDocumentGenerator skips native PdfDocument while DocumentRepository runs fully.
            val demoDir = File(context.filesDir, "folio_demos").apply { mkdirs() }
            File(demoDir, "Leafpress_Studio_Guide.pdf").writeBytes("%PDF-1.4\n%%EOF\n".toByteArray())

            // First launch seeds all 4 bundled samples once
            repo.initializeDemoDocumentsIfNeeded()
            val initialDocs = repo.recentDocuments.first()
            assertEquals(4, initialDocs.size)

            val sampleEpub = initialDocs.first { it.id == DocumentRepository.SAMPLE_ID_EPUB }
            val epubFile = File(sampleEpub.localFilePath!!)
            assertTrue(epubFile.exists())

            // Delete ALL bundled samples (leaving database completely empty)
            initialDocs.forEach { repo.removeRecent(it.id) }

            assertEquals(0, repo.recentDocuments.first().size)
            assertFalse("Deleted sample file must be removed from internal storage", epubFile.exists())

            val prefs = context.getSharedPreferences(DocumentRepository.SAMPLE_PREFS_NAME, Context.MODE_PRIVATE)
            assertTrue(prefs.getBoolean(DocumentRepository.KEY_HAS_SEEDED_DEFAULT_SAMPLES, false))
            assertTrue(
                prefs.getStringSet(DocumentRepository.KEY_DELETED_SAMPLE_IDS, emptySet())
                    .orEmpty()
                    .containsAll(DocumentRepository.DEFAULT_SAMPLE_IDS)
            )

            // Simulate cold restart / app relaunch with an empty library: samples MUST NOT reappear!
            val coldRestartRepo = DocumentRepository(
                context = context,
                dao = db.recentDocumentDao(),
                annotationsDao = db.bookAnnotationsDao(),
                demoGenerator = demoGenerator,
                renderEngine = renderEngine,
                epubParser = epubParser
            )
            coldRestartRepo.initializeDemoDocumentsIfNeeded()
            assertEquals(0, coldRestartRepo.recentDocuments.first().size)
            assertFalse(epubFile.exists())
        } finally {
            renderEngine.close()
            db.close()
        }
    }

    @Test
    fun bookShareMimeTypesMatchFormats() {
        assertEquals("application/pdf", DocumentType.PDF.toShareMimeType())
        assertEquals("application/epub+zip", DocumentType.EPUB.toShareMimeType())
        assertEquals("text/markdown", DocumentType.MARKDOWN.toShareMimeType())
        assertEquals("text/html", DocumentType.HTML.toShareMimeType())
        assertEquals("text/plain", DocumentType.TEXT.toShareMimeType())
    }

    @Test
    fun compactProgressSummaryPreventsGridCardTruncation() {
        val pdfDoc = com.example.domain.model.RecentDocument(
            id = "pdf1",
            uriString = "file:///sample.pdf",
            localFilePath = null,
            displayName = "Sample.pdf",
            type = DocumentType.PDF,
            pageCount = 3,
            sizeBytes = 1024L,
            lastPageIndex = 0,
            lastOpenedMillis = 1000L
        )
        assertEquals("P. 1/3 · 33%", pdfDoc.compactProgressSummary)

        val epubCover = com.example.domain.model.RecentDocument(
            id = "epub1",
            uriString = "file:///book.epub",
            localFilePath = null,
            displayName = "Book.epub",
            type = DocumentType.EPUB,
            pageCount = 3,
            sizeBytes = 2048L,
            lastPageIndex = 0,
            lastOpenedMillis = 1000L,
            coverImagePath = "/tmp/cover.png"
        )
        assertEquals("Cover", epubCover.compactProgressSummary)

        val epubChapter = epubCover.copy(lastPageIndex = 1)
        assertEquals("Ch. 1/3 · 33%", epubChapter.compactProgressSummary)
    }
}
