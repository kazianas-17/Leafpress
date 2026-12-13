package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.domain.model.CombinePageSize
import com.example.domain.model.CombineSourceItem
import com.example.domain.model.CropScope
import com.example.domain.model.DocumentAnnotations
import com.example.domain.model.NormalizedCropRect
import com.example.domain.model.OrganizerPageItem
import com.example.domain.model.SplitMode
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

data class SavedPdfResult(
    val uriString: String,
    val localFilePath: String?,
    val displayName: String,
    val pageCount: Int,
    val sizeBytes: Long
)

/**
 * Pure JVM offline PDF manipulation engine powered by PdfBox-Android.
 * Handles annotation burning (with Multiply highlighter + rotation/cropBox coordinate mapping),
 * page organization (reorder/rotate/duplicate/delete/extract), cropping, merge, split, and combine.
 */
class PdfManipulationEngine(private val context: Context) {

    private fun exportsDir(): File = File(context.filesDir, "folio_exports").apply { mkdirs() }
    private fun workingDir(): File = File(context.filesDir, "folio_working").apply { mkdirs() }

    private fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            return FileInputStream(File(uri.path ?: uriString))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to read document: $uriString")
    }

    private fun writeTempFileToTarget(
        tempFile: File,
        targetUriString: String,
        fallbackDisplayName: String
    ): SavedPdfResult {
        val uri = Uri.parse(targetUriString)
        val pageCount = PDDocument.load(tempFile).use { it.numberOfPages }

        // Direct File target
        if (uri.scheme == "file" || uri.scheme == null) {
            val destFile = File(uri.path ?: targetUriString)
            destFile.parentFile?.mkdirs()
            tempFile.copyTo(destFile, overwrite = true)
            return SavedPdfResult(
                uriString = Uri.fromFile(destFile).toString(),
                localFilePath = destFile.absolutePath,
                displayName = destFile.name,
                pageCount = pageCount,
                sizeBytes = destFile.length()
            )
        }

        // Try writing back directly to SAF content:// URI
        val wroteToSaf = runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
                out.flush()
                true
            } ?: false
        }.getOrDefault(false)

        if (wroteToSaf) {
            return SavedPdfResult(
                uriString = targetUriString,
                localFilePath = null,
                displayName = fallbackDisplayName,
                pageCount = pageCount,
                sizeBytes = tempFile.length()
            )
        }

        // Fallback if external provider is read-only: persist editable local copy
        val safeName = ensurePdfExtension(fallbackDisplayName)
        val localCopy = File(workingDir(), safeName)
        tempFile.copyTo(localCopy, overwrite = true)
        return SavedPdfResult(
            uriString = Uri.fromFile(localCopy).toString(),
            localFilePath = localCopy.absolutePath,
            displayName = localCopy.name,
            pageCount = pageCount,
            sizeBytes = localCopy.length()
        )
    }

    /**
     * Burns ink strokes, Multiply-blended continuous highlight paths, and text notes directly
     * into the PDF content streams with exact coordinate mapping for cropBox & page rotation.
     */
    suspend fun burnAnnotations(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        annotations: DocumentAnnotations
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("folio_annotated_", ".pdf", context.cacheDir)
        try {
            openInputStream(sourceUriString).use { input ->
                PDDocument.load(input).use { document ->
                    val strokesByPage = annotations.strokes.groupBy { it.pageIndex }
                    val notesByPage = annotations.textNotes.groupBy { it.pageIndex }
                    val affectedPages = (strokesByPage.keys + notesByPage.keys).sorted()

                    for (pageIndex in affectedPages) {
                        if (pageIndex < 0 || pageIndex >= document.numberOfPages) continue
                        val page = document.getPage(pageIndex)
                        val box = page.cropBox ?: page.mediaBox
                        val rotation = ((page.rotation % 360) + 360) % 360
                        val visualWidth = if (rotation == 90 || rotation == 270) box.height else box.width

                        val pageStrokes = strokesByPage[pageIndex].orEmpty()
                        val pageNotes = notesByPage[pageIndex].orEmpty()

                        PDPageContentStream(
                            document,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        ).use { cs ->
                            // 1. Draw highlight strokes FIRST so ink & text stay crisp on top
                            val highlights = pageStrokes.filter { it.isHighlighter }
                            val inks = pageStrokes.filter { !it.isHighlighter }

                            if (highlights.isNotEmpty()) {
                                val hlState = PDExtendedGraphicsState().apply {
                                    strokingAlphaConstant = 0.32f
                                    nonStrokingAlphaConstant = 0.32f
                                    blendMode = BlendMode.MULTIPLY
                                }
                                cs.saveGraphicsState()
                                cs.setGraphicsStateParameters(hlState)
                                cs.setLineCapStyle(1) // Round cap
                                cs.setLineJoinStyle(1) // Round join

                                for (stroke in highlights) {
                                    if (stroke.points.isEmpty()) continue
                                    val (r, g, b) = argbToRgbInts(stroke.colorArgb)
                                    cs.setStrokingColor(r, g, b)
                                    cs.setLineWidth((stroke.strokeWidthFraction * visualWidth).coerceAtLeast(4f))

                                    val first = mapNormalizedToPdf(stroke.points.first().x, stroke.points.first().y, box, rotation)
                                    cs.moveTo(first.first, first.second)
                                    if (stroke.points.size == 1) {
                                        cs.lineTo(first.first + 0.5f, first.second + 0.5f)
                                    } else {
                                        for (i in 1 until stroke.points.size) {
                                            val pt = mapNormalizedToPdf(stroke.points[i].x, stroke.points[i].y, box, rotation)
                                            cs.lineTo(pt.first, pt.second)
                                        }
                                    }
                                    cs.stroke()
                                }
                                cs.restoreGraphicsState()
                            }

                            // 2. Draw opaque freehand ink strokes
                            if (inks.isNotEmpty()) {
                                val inkState = PDExtendedGraphicsState().apply {
                                    strokingAlphaConstant = 1.0f
                                    nonStrokingAlphaConstant = 1.0f
                                    blendMode = BlendMode.NORMAL
                                }
                                cs.saveGraphicsState()
                                cs.setGraphicsStateParameters(inkState)
                                cs.setLineCapStyle(1)
                                cs.setLineJoinStyle(1)

                                for (stroke in inks) {
                                    if (stroke.points.isEmpty()) continue
                                    val (r, g, b) = argbToRgbInts(stroke.colorArgb)
                                    cs.setStrokingColor(r, g, b)
                                    cs.setLineWidth((stroke.strokeWidthFraction * visualWidth).coerceAtLeast(1.2f))

                                    val first = mapNormalizedToPdf(stroke.points.first().x, stroke.points.first().y, box, rotation)
                                    cs.moveTo(first.first, first.second)
                                    if (stroke.points.size == 1) {
                                        cs.lineTo(first.first + 0.5f, first.second + 0.5f)
                                    } else {
                                        for (i in 1 until stroke.points.size) {
                                            val pt = mapNormalizedToPdf(stroke.points[i].x, stroke.points[i].y, box, rotation)
                                            cs.lineTo(pt.first, pt.second)
                                        }
                                    }
                                    cs.stroke()
                                }
                                cs.restoreGraphicsState()
                            }

                            // 3. Draw text notes
                            for (note in pageNotes) {
                                val cleanText = sanitizeWinAnsi(note.text)
                                if (cleanText.isBlank()) continue
                                val fontSize = (note.fontSizeFraction * visualWidth).coerceIn(10f, 36f)
                                val anchor = mapNormalizedToPdf(note.x, note.y, box, rotation)
                                val (r, g, b) = argbToRgbInts(note.colorArgb)

                                cs.saveGraphicsState()
                                val textState = PDExtendedGraphicsState().apply {
                                    nonStrokingAlphaConstant = 1.0f
                                    blendMode = BlendMode.NORMAL
                                }
                                cs.setGraphicsStateParameters(textState)
                                cs.setNonStrokingColor(r, g, b)
                                cs.beginText()
                                cs.setFont(PDType1Font.HELVETICA_BOLD, fontSize)
                                val rad = Math.toRadians(rotation.toDouble())
                                val textMatrix = Matrix.getRotateInstance(rad, anchor.first, anchor.second - fontSize * 0.85f)
                                cs.setTextMatrix(textMatrix)
                                cs.showText(cleanText)
                                cs.endText()
                                cs.restoreGraphicsState()
                            }
                        }
                    }

                    document.save(tempFile)
                }
            }

            writeTempFileToTarget(tempFile, targetUriString, displayName)
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Copies an existing PDF (optionally with pending annotations burned in) to a new local copy.
     */
    suspend fun saveAsCopy(
        sourceUriString: String,
        baseDisplayName: String,
        annotations: DocumentAnnotations = DocumentAnnotations()
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val stem = baseDisplayName.removeSuffix(".pdf").removeSuffix(".PDF")
        val copyFile = File(exportsDir(), "${stem}_copy_${System.currentTimeMillis() % 10000}.pdf")
        if (annotations.isEmpty) {
            openInputStream(sourceUriString).use { input ->
                FileOutputStream(copyFile).use { out -> input.copyTo(out) }
            }
            val pageCount = PDDocument.load(copyFile).use { it.numberOfPages }
            SavedPdfResult(
                uriString = Uri.fromFile(copyFile).toString(),
                localFilePath = copyFile.absolutePath,
                displayName = copyFile.name,
                pageCount = pageCount,
                sizeBytes = copyFile.length()
            )
        } else {
            burnAnnotations(
                sourceUriString = sourceUriString,
                targetUriString = Uri.fromFile(copyFile).toString(),
                displayName = copyFile.name,
                annotations = annotations
            )
        }
    }

    /**
     * Exports a PDF directly to a user-selected SAF destination URI (from CreateDocument).
     */
    suspend fun exportToSafUri(
        sourceUriString: String,
        destinationUri: Uri,
        annotations: DocumentAnnotations = DocumentAnnotations()
    ): Boolean = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("folio_export_", ".pdf", context.cacheDir)
        try {
            if (annotations.isEmpty) {
                openInputStream(sourceUriString).use { input ->
                    FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                }
            } else {
                burnAnnotations(
                    sourceUriString = sourceUriString,
                    targetUriString = Uri.fromFile(tempFile).toString(),
                    displayName = "export.pdf",
                    annotations = annotations
                )
            }
            context.contentResolver.openOutputStream(destinationUri, "wt")?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
                out.flush()
                true
            } ?: false
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Applies Page Organizer state (reorder, rotate, duplicate, delete) to produce the updated PDF.
     */
    suspend fun applyPageOrganization(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        pages: List<OrganizerPageItem>
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "Document must contain at least one page." }
        val tempFile = File.createTempFile("folio_org_", ".pdf", context.cacheDir)
        try {
            openInputStream(sourceUriString).use { input ->
                PDDocument.load(input).use { sourceDoc ->
                    PDDocument().use { targetDoc ->
                        for (item in pages) {
                            if (item.originalPageIndex !in 0 until sourceDoc.numberOfPages) continue
                            val srcPage = sourceDoc.getPage(item.originalPageIndex)
                            val imported = targetDoc.importPage(srcPage)
                            val newRotation = ((srcPage.rotation + item.rotationDegrees) % 360 + 360) % 360
                            imported.rotation = newRotation
                        }
                        targetDoc.save(tempFile)
                    }
                }
            }
            writeTempFileToTarget(tempFile, targetUriString, displayName)
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Extracts selected pages from Page Organizer into a new standalone PDF.
     */
    suspend fun extractPages(
        sourceUriString: String,
        baseDisplayName: String,
        selectedPages: List<OrganizerPageItem>,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val stem = baseDisplayName.removeSuffix(".pdf").removeSuffix(".PDF")
        val targetUriStr = destinationSafUri?.toString()
            ?: Uri.fromFile(File(exportsDir(), "${stem}_extracted_${System.currentTimeMillis() % 10000}.pdf")).toString()
        applyPageOrganization(
            sourceUriString = sourceUriString,
            targetUriString = targetUriStr,
            displayName = "${stem}_extracted.pdf",
            pages = selectedPages
        )
    }

    /**
     * Updates PDPage.cropBox cleanly on the targeted page scope (accounting for existing cropBox & rotation).
     */
    suspend fun applyCrop(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        currentPageIndex: Int,
        cropRect: NormalizedCropRect,
        scope: CropScope
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("folio_crop_", ".pdf", context.cacheDir)
        try {
            openInputStream(sourceUriString).use { input ->
                PDDocument.load(input).use { document ->
                    for (i in 0 until document.numberOfPages) {
                        val shouldApply = when (scope) {
                            CropScope.CURRENT_PAGE -> i == currentPageIndex
                            CropScope.ALL_PAGES -> true
                            CropScope.ODD_PAGES -> (i + 1) % 2 == 1
                            CropScope.EVEN_PAGES -> (i + 1) % 2 == 0
                        }
                        if (!shouldApply) continue

                        val page = document.getPage(i)
                        val baseBox = page.cropBox ?: page.mediaBox
                        val rotation = ((page.rotation % 360) + 360) % 360

                        val p1 = mapNormalizedToPdf(cropRect.left, cropRect.top, baseBox, rotation)
                        val p2 = mapNormalizedToPdf(cropRect.right, cropRect.bottom, baseBox, rotation)

                        val llx = min(p1.first, p2.first).coerceIn(baseBox.lowerLeftX, baseBox.upperRightX - 10f)
                        val lly = min(p1.second, p2.second).coerceIn(baseBox.lowerLeftY, baseBox.upperRightY - 10f)
                        val urx = max(p1.first, p2.first).coerceIn(llx + 10f, baseBox.upperRightX)
                        val ury = max(p1.second, p2.second).coerceIn(lly + 10f, baseBox.upperRightY)

                        page.cropBox = PDRectangle(llx, lly, urx - llx, ury - lly)
                    }
                    document.save(tempFile)
                }
            }
            writeTempFileToTarget(tempFile, targetUriString, displayName)
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Merges 2 or more PDFs in exact queue order via PDFMergerUtility.
     */
    suspend fun mergePdfs(
        sourceUriStrings: List<String>,
        outputName: String,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(sourceUriStrings.size >= 2) { "Select at least 2 PDFs to merge." }
        val tempFile = File.createTempFile("folio_merge_", ".pdf", context.cacheDir)
        val openStreams = mutableListOf<InputStream>()
        try {
            val merger = PDFMergerUtility()
            for (uriStr in sourceUriStrings) {
                val stream = openInputStream(uriStr)
                openStreams.add(stream)
                merger.addSource(stream)
            }
            FileOutputStream(tempFile).use { out ->
                merger.destinationStream = out
                merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            }

            val safeName = ensurePdfExtension(outputName.ifBlank { "Merged_Leafpress" })
            val targetUriStr = destinationSafUri?.toString()
                ?: Uri.fromFile(File(exportsDir(), safeName)).toString()
            writeTempFileToTarget(tempFile, targetUriStr, safeName)
        } finally {
            openStreams.forEach { runCatching { it.close() } }
            tempFile.delete()
        }
    }

    /**
     * Splits a PDF by custom page ranges ("1-3, 5, 7-10"), every N pages, or individual pages.
     */
    suspend fun splitPdf(
        sourceUriString: String,
        baseDisplayName: String,
        mode: SplitMode,
        customRanges: String,
        everyNPages: Int
    ): List<SavedPdfResult> = withContext(Dispatchers.IO) {
        val stem = baseDisplayName.removeSuffix(".pdf").removeSuffix(".PDF")
        val results = mutableListOf<SavedPdfResult>()

        openInputStream(sourceUriString).use { input ->
            PDDocument.load(input).use { sourceDoc ->
                val totalPages = sourceDoc.numberOfPages
                val groups: List<Pair<String, List<Int>>> = when (mode) {
                    SplitMode.CUSTOM_RANGES -> {
                        val parsed = parsePageRanges(customRanges, totalPages)
                        require(parsed.isNotEmpty()) { "Enter valid page ranges (e.g., 1-2, 4)." }
                        parsed
                    }
                    SplitMode.EVERY_N_PAGES -> {
                        val step = everyNPages.coerceIn(1, totalPages.coerceAtLeast(1))
                        (0 until totalPages).chunked(step).mapIndexed { idx, chunk ->
                            val start = chunk.first() + 1
                            val end = chunk.last() + 1
                            "part${idx + 1}_p${start}-${end}" to chunk
                        }
                    }
                    SplitMode.INDIVIDUAL_PAGES -> {
                        (0 until totalPages).map { idx ->
                            "page_${idx + 1}" to listOf(idx)
                        }
                    }
                }

                val timestamp = System.currentTimeMillis() % 10000
                for ((label, indices) in groups) {
                    val outFile = File(exportsDir(), "${stem}_${label}_${timestamp}.pdf")
                    PDDocument().use { chunkDoc ->
                        for (pageIdx in indices) {
                            chunkDoc.importPage(sourceDoc.getPage(pageIdx))
                        }
                        chunkDoc.save(outFile)
                    }
                    results.add(
                        SavedPdfResult(
                            uriString = Uri.fromFile(outFile).toString(),
                            localFilePath = outFile.absolutePath,
                            displayName = outFile.name,
                            pageCount = indices.size,
                            sizeBytes = outFile.length()
                        )
                    )
                }
            }
        }
        results
    }

    /**
     * Combines mixed images (JPG/PNG/WebP) and PDFs into one unified PDF with selected page sizing.
     */
    suspend fun combineToPdf(
        items: List<CombineSourceItem>,
        pageSize: CombinePageSize,
        outputName: String,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Add at least one image or PDF to combine." }
        val tempFile = File.createTempFile("folio_combine_", ".pdf", context.cacheDir)
        val importedDocs = mutableListOf<PDDocument>()
        try {
            PDDocument().use { targetDoc ->
                for (item in items) {
                    if (item.isPdf) {
                        val srcDoc = openInputStream(item.uriString).use { PDDocument.load(it) }
                        importedDocs.add(srcDoc)
                        for (p in 0 until srcDoc.numberOfPages) {
                            targetDoc.importPage(srcDoc.getPage(p))
                        }
                    } else {
                        val bitmap = decodeScaledBitmap(item.uriString, maxDimension = 2000) ?: continue
                        try {
                            val pageRect = when (pageSize) {
                                CombinePageSize.FIT_TO_IMAGE -> PDRectangle(bitmap.width.toFloat(), bitmap.height.toFloat())
                                CombinePageSize.A4 -> PDRectangle.A4
                                CombinePageSize.LETTER -> PDRectangle.LETTER
                            }
                            val page = PDPage(pageRect)
                            targetDoc.addPage(page)

                            val pdImage = if (bitmap.hasAlpha()) {
                                LosslessFactory.createFromImage(targetDoc, bitmap)
                            } else {
                                JPEGFactory.createFromImage(targetDoc, bitmap, 0.88f)
                            }

                            PDPageContentStream(targetDoc, page).use { cs ->
                                if (pageSize == CombinePageSize.FIT_TO_IMAGE) {
                                    cs.drawImage(pdImage, 0f, 0f, pageRect.width, pageRect.height)
                                } else {
                                    val margin = 24f
                                    val availW = pageRect.width - margin * 2f
                                    val availH = pageRect.height - margin * 2f
                                    val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                                    val drawW = bitmap.width * scale
                                    val drawH = bitmap.height * scale
                                    val x = (pageRect.width - drawW) / 2f
                                    val y = (pageRect.height - drawH) / 2f
                                    cs.drawImage(pdImage, x, y, drawW, drawH)
                                }
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                targetDoc.save(tempFile)
            }

            val safeName = ensurePdfExtension(outputName.ifBlank { "Combined_Leafpress" })
            val targetUriStr = destinationSafUri?.toString()
                ?: Uri.fromFile(File(exportsDir(), safeName)).toString()
            writeTempFileToTarget(tempFile, targetUriStr, safeName)
        } finally {
            importedDocs.forEach { runCatching { it.close() } }
            tempFile.delete()
        }
    }

    private fun decodeScaledBitmap(uriString: String, maxDimension: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openInputStream(uriString).use { BitmapFactory.decodeStream(it, null, opts) }
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null

        var sample = 1
        while (max(w / sample, h / sample) > maxDimension) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return openInputStream(uriString).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    /**
     * Parses expressions like "1-3, 5, 7-10" into 0-based page index groups.
     */
    fun parsePageRanges(input: String, totalPages: Int): List<Pair<String, List<Int>>> {
        if (totalPages <= 0) return emptyList()
        val tokens = input.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val groups = mutableListOf<Pair<String, List<Int>>>()
        for (token in tokens) {
            if (token.contains("-")) {
                val parts = token.split("-").map { it.trim().toIntOrNull() }
                if (parts.size == 2 && parts[0] != null && parts[1] != null) {
                    val start = parts[0]!!.coerceIn(1, totalPages)
                    val end = parts[1]!!.coerceIn(1, totalPages)
                    val range = if (start <= end) (start..end) else (start downTo end)
                    groups.add("p${start}-${end}" to range.map { it - 1 })
                }
            } else {
                val single = token.toIntOrNull()
                if (single != null && single in 1..totalPages) {
                    groups.add("p${single}" to listOf(single - 1))
                }
            }
        }
        return groups
    }

    private fun mapNormalizedToPdf(
        nx: Float,
        ny: Float,
        box: PDRectangle,
        rotation: Int
    ): Pair<Float, Float> {
        val cx = nx.coerceIn(0f, 1f)
        val cy = ny.coerceIn(0f, 1f)
        return when (rotation) {
            90 -> {
                val x = box.lowerLeftX + cy * box.width
                val y = box.lowerLeftY + cx * box.height
                x to y
            }
            180 -> {
                val x = box.lowerLeftX + (1f - cx) * box.width
                val y = box.lowerLeftY + cy * box.height
                x to y
            }
            270 -> {
                val x = box.lowerLeftX + (1f - cy) * box.width
                val y = box.lowerLeftY + (1f - cx) * box.height
                x to y
            }
            else -> {
                val x = box.lowerLeftX + cx * box.width
                val y = box.lowerLeftY + (1f - cy) * box.height
                x to y
            }
        }
    }

    private fun argbToRgbInts(argb: Long): Triple<Int, Int, Int> {
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        return Triple(r, g, b)
    }

    private fun sanitizeWinAnsi(text: String): String {
        return text
            .replace("\u2018", "'")
            .replace("\u2019", "'")
            .replace("\u201C", "\"")
            .replace("\u201D", "\"")
            .replace("\u2013", "-")
            .replace("\u2014", "-")
            .replace("\u2022", "*")
            .replace("\n", " ")
            .filter { it.code in 32..126 }
    }

    private fun ensurePdfExtension(name: String): String {
        val cleaned = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return if (cleaned.lowercase().endsWith(".pdf")) cleaned else "$cleaned.pdf"
    }
}
