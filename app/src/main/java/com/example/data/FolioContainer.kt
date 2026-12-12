package com.example.data

import android.content.Context
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.docx.DocxEngine
import com.example.data.local.FolioDatabase
import com.example.data.pdf.PdfManipulationEngine
import com.example.data.pdf.PdfRenderEngine
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ThemePreferencesRepository

/**
 * Simple manual constructor-injection container scoped to the application lifecycle.
 */
class FolioContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: FolioDatabase = FolioDatabase.getInstance(appContext)
    val renderEngine: PdfRenderEngine = PdfRenderEngine(appContext)
    val manipulationEngine: PdfManipulationEngine = PdfManipulationEngine(appContext)
    val docxEngine: DocxEngine = DocxEngine(appContext)
    val demoGenerator: DemoDocumentGenerator = DemoDocumentGenerator(appContext)
    val themePreferencesRepository: ThemePreferencesRepository = ThemePreferencesRepository(appContext)
    val documentRepository: DocumentRepository = DocumentRepository(
        context = appContext,
        dao = database.recentDocumentDao(),
        demoGenerator = demoGenerator,
        renderEngine = renderEngine
    )
}
