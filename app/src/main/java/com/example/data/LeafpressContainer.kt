package com.example.data

import android.content.Context
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.docx.DocxEngine
import com.example.data.docx.UniversalDocumentHtmlConverter
import com.example.data.epub.EpubParser
import com.example.data.local.LeafpressDatabase
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ReaderPreferencesRepository
import com.example.data.repository.ThemePreferencesRepository

/**
 * Simple manual constructor-injection container scoped to the application lifecycle.
 */
class LeafpressContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: LeafpressDatabase = LeafpressDatabase.getInstance(appContext)
    val renderEngine: PdfRenderEngine = PdfRenderEngine(appContext)
    val manipulationEngine: PdfManipulationEngine = PdfManipulationEngine(appContext)
    val docxEngine: DocxEngine = DocxEngine(appContext)
    val epubParser: EpubParser = EpubParser(appContext)
    val universalHtmlConverter: UniversalDocumentHtmlConverter =
        UniversalDocumentHtmlConverter(appContext, docxEngine, epubParser)
    val demoGenerator: DemoDocumentGenerator = DemoDocumentGenerator(appContext)
    val themePreferencesRepository: ThemePreferencesRepository = ThemePreferencesRepository(appContext)
    val readerPreferencesRepository: ReaderPreferencesRepository = ReaderPreferencesRepository(appContext)
    val documentRepository: DocumentRepository = DocumentRepository(
        context = appContext,
        dao = database.recentDocumentDao(),
        annotationsDao = database.bookAnnotationsDao(),
        demoGenerator = demoGenerator,
        renderEngine = renderEngine,
        epubParser = epubParser
    )
}
