package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.demo.DemoDocumentGenerator
import com.example.data.docx.DocxEngine
import com.example.data.docx.DocxThemeTokens
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DocxConverterTest {

    @Test
    fun sampleDocxConvertsCleanlyToSemanticHtml() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val generator = DemoDocumentGenerator(context)
        val sampleDocx = java.io.File(context.cacheDir, "Project_Brief_Sample.docx")
        generator.generateSampleDocx(sampleDocx)
        assertTrue("Sample DOCX file should exist", sampleDocx.exists() && sampleDocx.length() > 0L)

        val engine = DocxEngine(context)
        val tokens = DocxThemeTokens(
            surfaceHex = "#000000",
            onSurfaceHex = "#FFFFFF",
            primaryHex = "#83D2EE",
            surfaceContainerHex = "#0E0E11",
            outlineVariantHex = "#3E474B"
        )
        val result = engine.convertDocxToHtml(sampleDocx.absolutePath, tokens)

        assertTrue("Should contain H1 title", result.bodyHtml.contains("<h1>Q4 Architecture &amp; Field Brief</h1>"))
        assertTrue("Should contain bold text", result.bodyHtml.contains("<strong>100% locally on-device</strong>"))
        assertTrue("Should contain underlined text", result.bodyHtml.contains("<u>Pure Black (AMOLED)</u>"))
        assertTrue("Should contain bullet list", result.bodyHtml.contains("<ul>") && result.bodyHtml.contains("<li>"))
        assertTrue("Should contain scrollable table", result.bodyHtml.contains("<div class=\"table-wrap\"><table>"))
        assertTrue("Should inject Pure Black CSS token", result.styledDocumentHtml.contains("--surface: #000000;"))
    }
}
