package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.domain.model.CombinePageSize
import com.example.domain.model.CombineSourceItem
import com.example.domain.model.CropScope
import com.example.domain.model.DocumentAnnotations
import com.example.domain.model.NormalizedCropRect
import com.example.domain.model.OrganizerPageItem
import com.example.domain.model.SplitMode
import com.leafpress.app.engine.PdfNativeBridge
import com.leafpress.app.engine.PdfPageOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SavedPdfResult(
    val uriString: String,
    val localFilePath: String?,
    val displayName: String,
    val pageCount: Int,
    val sizeBytes: Long
)

data class CompressedPdfResult(
    val saved: SavedPdfResult,
    val originalSizeBytes: Long,
    val compressedSizeBytes: Long
) {
    val savedBytes: Long get() = (originalSizeBytes - compressedSizeBytes).coerceAtLeast(0L)
    val savedPercent: Int
        get() = if (originalSizeBytes > 0L) {
            (((originalSizeBytes - compressedSizeBytes).coerceAtLeast(0L) * 100f) / originalSizeBytes.toFloat()).roundToInt()
        } else 0
}

/**
 * Offline PDF manipulation engine backed by Leafpress's native Rust PDF bridge ([PdfNativeBridge])
 * for lossless Merge / Split / Extract / Delete / Reorder / Rotate / Compress, and Android's
 * built-in [PdfRenderer] + [PdfDocument] for Combine, Crop, and Annotation baking.
 *
 * Uses zero PdfBox-Android classes.
 */
class PdfManipulationEngine(private val context: Context) {

    companion object {
        private const val TOOLS_TMP_DIR = "pdf_tools_tmp"
        private const val MAX_RENDER_SIDE_PX = 1800
        private const val A4_WIDTH_PT = 595
        private const val A4_HEIGHT_PT = 842
        private const val LETTER_WIDTH_PT = 612
        private const val LETTER_HEIGHT_PT = 792
    }

    private fun exportsDir(): File = File(context.filesDir, "folio_exports").apply { mkdirs() }
    private fun workingDir(): File = File(context.filesDir, "folio_working").apply { mkdirs() }
    private fun toolsTmpDir(): File = File(context.cacheDir, TOOLS_TMP_DIR).apply { mkdirs() }

    private fun openInputStream(uriString: String): InputStream {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" || uri.scheme == null) {
            return FileInputStream(File(uri.path ?: uriString))
        }
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to read document: $uriString")
    }

    private fun copyUriToTempPdf(uriString: String, prefix: String = "src_"): File {
        val temp = File.createTempFile(prefix, ".pdf", toolsTmpDir())
        try {
            openInputStream(uriString).use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            if (temp.length() == 0L) {
                throw IllegalArgumentException("Source PDF is empty.")
            }
            return temp
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    private fun getPdfPageCount(pdfFile: File): Int {
        return ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.pageCount
            }
        }
    }

    private fun writeTempFileToTarget(
        tempFile: File,
        targetUriString: String,
        fallbackDisplayName: String
    ): SavedPdfResult {
        val uri = Uri.parse(targetUriString)
        val pageCount = runCatching { getPdfPageCount(tempFile) }.getOrDefault(1).coerceAtLeast(1)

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
     * Burns ink strokes, Multiply-blended continuous highlight paths, and text notes into
     * a flattened PDF using Android's native [PdfRenderer] + [PdfDocument].
     */
    suspend fun burnAnnotations(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        annotations: DocumentAnnotations
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val tempInput = copyUriToTempPdf(sourceUriString, "ann_src_")
        val tempOut = File.createTempFile("leafpress_annotated_", ".pdf", toolsTmpDir())
        try {
            val strokesByPage = annotations.strokes.groupBy { it.pageIndex }
            val notesByPage = annotations.textNotes.groupBy { it.pageIndex }

            ParcelFileDescriptor.open(tempInput, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val outDoc = PdfDocument()
                    try {
                        for (pageIndex in 0 until renderer.pageCount) {
                            renderer.openPage(pageIndex).use { srcPage ->
                                val pageW = srcPage.width.coerceAtLeast(1)
                                val pageH = srcPage.height.coerceAtLeast(1)
                                val pageStrokes = strokesByPage[pageIndex].orEmpty()
                                val pageNotes = notesByPage[pageIndex].orEmpty()

                                val scale = min(2.0f, MAX_RENDER_SIDE_PX.toFloat() / max(pageW, pageH).toFloat())
                                    .coerceAtLeast(1.0f)
                                val bmpW = (pageW * scale).roundToInt().coerceAtLeast(1)
                                val bmpH = (pageH * scale).roundToInt().coerceAtLeast(1)
                                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                try {
                                    bitmap.eraseColor(Color.WHITE)
                                    srcPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                    val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageIndex + 1).create()
                                    val outPage = outDoc.startPage(pageInfo)
                                    val canvas = outPage.canvas
                                    canvas.drawBitmap(bitmap, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), null)

                                    if (pageStrokes.isNotEmpty() || pageNotes.isNotEmpty()) {
                                        drawAnnotationsOnCanvas(canvas, pageW.toFloat(), pageH.toFloat(), pageStrokes, pageNotes)
                                    }

                                    outDoc.finishPage(outPage)
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                        }
                        FileOutputStream(tempOut).use { out ->
                            outDoc.writeTo(out)
                            out.flush()
                        }
                    } finally {
                        outDoc.close()
                    }
                }
            }

            writeTempFileToTarget(tempOut, targetUriString, displayName)
        } finally {
            tempInput.delete()
            tempOut.delete()
        }
    }

    private fun drawAnnotationsOnCanvas(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        strokes: List<com.example.domain.model.StrokeAnnotation>,
        notes: List<com.example.domain.model.TextNoteAnnotation>
    ) {
        val highlights = strokes.filter { it.isHighlighter }
        val inks = strokes.filter { !it.isHighlighter }

        if (highlights.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            }
            for (stroke in highlights) {
                if (stroke.points.isEmpty()) continue
                val rgb = stroke.colorArgb.toInt()
                paint.color = Color.argb(92, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                paint.strokeWidth = (stroke.strokeWidthFraction * pageW).coerceAtLeast(4f)
                val path = Path()
                val first = stroke.points.first()
                path.moveTo(first.x.coerceIn(0f, 1f) * pageW, first.y.coerceIn(0f, 1f) * pageH)
                if (stroke.points.size == 1) {
                    path.lineTo(first.x.coerceIn(0f, 1f) * pageW + 0.5f, first.y.coerceIn(0f, 1f) * pageH + 0.5f)
                } else {
                    for (i in 1 until stroke.points.size) {
                        val pt = stroke.points[i]
                        path.lineTo(pt.x.coerceIn(0f, 1f) * pageW, pt.y.coerceIn(0f, 1f) * pageH)
                    }
                }
                canvas.drawPath(path, paint)
            }
        }

        if (inks.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (stroke in inks) {
                if (stroke.points.isEmpty()) continue
                paint.color = stroke.colorArgb.toInt() or (0xFF shl 24)
                paint.strokeWidth = (stroke.strokeWidthFraction * pageW).coerceAtLeast(1.2f)
                val path = Path()
                val first = stroke.points.first()
                path.moveTo(first.x.coerceIn(0f, 1f) * pageW, first.y.coerceIn(0f, 1f) * pageH)
                if (stroke.points.size == 1) {
                    path.lineTo(first.x.coerceIn(0f, 1f) * pageW + 0.5f, first.y.coerceIn(0f, 1f) * pageH + 0.5f)
                } else {
                    for (i in 1 until stroke.points.size) {
                        val pt = stroke.points[i]
                        path.lineTo(pt.x.coerceIn(0f, 1f) * pageW, pt.y.coerceIn(0f, 1f) * pageH)
                    }
                }
                canvas.drawPath(path, paint)
            }
        }

        if (notes.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            for (note in notes) {
                val text = note.text.trim()
                if (text.isEmpty()) continue
                paint.color = note.colorArgb.toInt() or (0xFF shl 24)
                paint.textSize = (note.fontSizeFraction * pageW).coerceIn(10f, 36f)
                val x = note.x.coerceIn(0f, 1f) * pageW
                val y = (note.y.coerceIn(0f, 1f) * pageH) + paint.textSize * 0.85f
                canvas.drawText(text, x, y, paint)
            }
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
            val pageCount = runCatching { getPdfPageCount(copyFile) }.getOrDefault(1).coerceAtLeast(1)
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
        val tempFile = File.createTempFile("leafpress_export_", ".pdf", toolsTmpDir())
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
     * Applies Page Organizer state (reorder, rotate, duplicate, delete) via the Rust native bridge.
     */
    suspend fun applyPageOrganization(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        pages: List<OrganizerPageItem>
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(pages.isNotEmpty()) { "Document must contain at least one page." }
        val tempInput = copyUriToTempPdf(sourceUriString, "org_src_")
        val tempOut = File.createTempFile("leafpress_org_", ".pdf", toolsTmpDir())
        try {
            val operations = pages.map { item ->
                PdfPageOperation(
                    pageOneBased = item.originalPageIndex + 1,
                    rotateDeltaDegrees = ((item.rotationDegrees % 360) + 360) % 360
                )
            }
            val result = PdfNativeBridge.transformPages(tempInput, tempOut, operations)
            if (result.isFailure) {
                throw result.exceptionOrNull() ?: RuntimeException("PDF page transform failed.")
            }
            writeTempFileToTarget(tempOut, targetUriString, displayName)
        } finally {
            tempInput.delete()
            tempOut.delete()
        }
    }

    /**
     * Extracts selected pages from Page Organizer into a new standalone PDF via the Rust bridge.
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
     * Crops the targeted page scope using Android's built-in [PdfRenderer] + [PdfDocument].
     */
    suspend fun applyCrop(
        sourceUriString: String,
        targetUriString: String,
        displayName: String,
        currentPageIndex: Int,
        cropRect: NormalizedCropRect,
        scope: CropScope
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        val tempInput = copyUriToTempPdf(sourceUriString, "crop_src_")
        val tempOut = File.createTempFile("leafpress_crop_", ".pdf", toolsTmpDir())
        try {
            ParcelFileDescriptor.open(tempInput, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val outDoc = PdfDocument()
                    try {
                        for (i in 0 until renderer.pageCount) {
                            val shouldCrop = when (scope) {
                                CropScope.CURRENT_PAGE -> i == currentPageIndex
                                CropScope.ALL_PAGES -> true
                                CropScope.ODD_PAGES -> (i + 1) % 2 == 1
                                CropScope.EVEN_PAGES -> (i + 1) % 2 == 0
                            }
                            renderer.openPage(i).use { srcPage ->
                                val pageW = srcPage.width.coerceAtLeast(1)
                                val pageH = srcPage.height.coerceAtLeast(1)
                                val activeCrop = if (shouldCrop) cropRect else NormalizedCropRect()

                                val cropW = (pageW * activeCrop.width).roundToInt().coerceAtLeast(16)
                                val cropH = (pageH * activeCrop.height).roundToInt().coerceAtLeast(16)

                                val scale = min(2.0f, MAX_RENDER_SIDE_PX.toFloat() / max(pageW, pageH).toFloat())
                                    .coerceAtLeast(1.0f)
                                val bmpW = (pageW * scale).roundToInt().coerceAtLeast(1)
                                val bmpH = (pageH * scale).roundToInt().coerceAtLeast(1)
                                val fullBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                try {
                                    fullBmp.eraseColor(Color.WHITE)
                                    srcPage.render(fullBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                    val srcLeft = (activeCrop.left.coerceIn(0f, 1f) * bmpW).roundToInt()
                                    val srcTop = (activeCrop.top.coerceIn(0f, 1f) * bmpH).roundToInt()
                                    val srcRight = (activeCrop.right.coerceIn(0f, 1f) * bmpW).roundToInt().coerceAtLeast(srcLeft + 1)
                                    val srcBottom = (activeCrop.bottom.coerceIn(0f, 1f) * bmpH).roundToInt().coerceAtLeast(srcTop + 1)

                                    val pageInfo = PdfDocument.PageInfo.Builder(cropW, cropH, i + 1).create()
                                    val outPage = outDoc.startPage(pageInfo)
                                    outPage.canvas.drawBitmap(
                                        fullBmp,
                                        Rect(srcLeft, srcTop, srcRight, srcBottom),
                                        RectF(0f, 0f, cropW.toFloat(), cropH.toFloat()),
                                        null
                                    )
                                    outDoc.finishPage(outPage)
                                } finally {
                                    fullBmp.recycle()
                                }
                            }
                        }
                        FileOutputStream(tempOut).use { out ->
                            outDoc.writeTo(out)
                            out.flush()
                        }
                    } finally {
                        outDoc.close()
                    }
                }
            }
            writeTempFileToTarget(tempOut, targetUriString, displayName)
        } finally {
            tempInput.delete()
            tempOut.delete()
        }
    }

    /**
     * Merges 2 or more PDFs in exact queue order via the native Rust bridge ([PdfNativeBridge.mergePdfs]).
     */
    suspend fun mergePdfs(
        sourceUriStrings: List<String>,
        outputName: String,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(sourceUriStrings.size >= 2) { "Select at least 2 PDFs to merge." }
        val tempInputs = mutableListOf<File>()
        val tempOut = File.createTempFile("leafpress_merge_", ".pdf", toolsTmpDir())
        try {
            sourceUriStrings.forEachIndexed { idx, uriStr ->
                tempInputs.add(copyUriToTempPdf(uriStr, "merge_${idx}_"))
            }
            val result = PdfNativeBridge.mergePdfs(tempInputs, tempOut)
            if (result.isFailure) {
                throw result.exceptionOrNull() ?: RuntimeException("PDF merge failed.")
            }
            val safeName = ensurePdfExtension(outputName.ifBlank { "Merged_Leafpress" })
            val targetUriStr = destinationSafUri?.toString()
                ?: Uri.fromFile(File(exportsDir(), safeName)).toString()
            writeTempFileToTarget(tempOut, targetUriStr, safeName)
        } finally {
            tempInputs.forEach { it.delete() }
            tempOut.delete()
        }
    }

    /**
     * Splits a PDF by custom page ranges ("1-3, 5, 7-10"), every N pages, or individual pages
     * via [PdfNativeBridge.transformPages].
     */
    suspend fun splitPdf(
        sourceUriString: String,
        baseDisplayName: String,
        mode: SplitMode,
        customRanges: String,
        everyNPages: Int
    ): List<SavedPdfResult> = withContext(Dispatchers.IO) {
        val stem = baseDisplayName.removeSuffix(".pdf").removeSuffix(".PDF")
        val tempInput = copyUriToTempPdf(sourceUriString, "split_src_")
        try {
            val totalPages = getPdfPageCount(tempInput)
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
            val results = mutableListOf<SavedPdfResult>()
            for ((label, indices) in groups) {
                val outFile = File(exportsDir(), "${stem}_${label}_${timestamp}.pdf")
                val ops = indices.map { idx -> PdfPageOperation(pageOneBased = idx + 1, rotateDeltaDegrees = 0) }
                val res = PdfNativeBridge.transformPages(tempInput, outFile, ops)
                if (res.isFailure) {
                    throw res.exceptionOrNull() ?: RuntimeException("PDF split failed for $label.")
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
            results
        } finally {
            tempInput.delete()
        }
    }

    /**
     * Compresses a PDF via the native Rust bridge ([PdfNativeBridge.compressPdf]) and reports
     * before/after byte sizes.
     */
    suspend fun compressPdf(
        sourceUriString: String,
        baseDisplayName: String,
        destinationSafUri: Uri? = null
    ): CompressedPdfResult = withContext(Dispatchers.IO) {
        val tempInput = copyUriToTempPdf(sourceUriString, "compress_src_")
        val tempOut = File.createTempFile("leafpress_compressed_", ".pdf", toolsTmpDir())
        try {
            val originalSize = tempInput.length()
            val result = PdfNativeBridge.compressPdf(tempInput, tempOut)
            if (result.isFailure) {
                throw result.exceptionOrNull() ?: RuntimeException("PDF compression failed.")
            }
            val stem = baseDisplayName.removeSuffix(".pdf").removeSuffix(".PDF")
            val outName = ensurePdfExtension("${stem}_compressed_${System.currentTimeMillis() % 10000}")
            val targetUriStr = destinationSafUri?.toString()
                ?: Uri.fromFile(File(exportsDir(), outName)).toString()
            val saved = writeTempFileToTarget(tempOut, targetUriStr, outName)
            CompressedPdfResult(
                saved = saved,
                originalSizeBytes = originalSize,
                compressedSizeBytes = saved.sizeBytes
            )
        } finally {
            tempInput.delete()
            tempOut.delete()
        }
    }

    /**
     * Combines mixed images (JPG/PNG/WebP) and PDFs into one unified PDF using Android's built-in
     * [PdfDocument] and [PdfRenderer] (or [PdfNativeBridge.mergePdfs] when all items are PDFs).
     */
    suspend fun combineToPdf(
        items: List<CombineSourceItem>,
        pageSize: CombinePageSize,
        outputName: String,
        destinationSafUri: Uri? = null
    ): SavedPdfResult = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Add at least one image or PDF to combine." }

        // Fast lossless path when all items are PDFs and native engine is present
        if (items.size >= 2 && items.all { it.isPdf } && PdfNativeBridge.isAvailable) {
            return@withContext mergePdfs(
                sourceUriStrings = items.map { it.uriString },
                outputName = outputName,
                destinationSafUri = destinationSafUri
            )
        }

        val tempFiles = mutableListOf<File>()
        val tempOut = File.createTempFile("leafpress_combine_", ".pdf", toolsTmpDir())
        try {
            val outDoc = PdfDocument()
            var outPageNumber = 0
            try {
                for (item in items) {
                    if (item.isPdf) {
                        val srcTemp = copyUriToTempPdf(item.uriString, "comb_src_")
                        tempFiles.add(srcTemp)
                        ParcelFileDescriptor.open(srcTemp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                for (p in 0 until renderer.pageCount) {
                                    renderer.openPage(p).use { srcPage ->
                                        val w = srcPage.width.coerceAtLeast(1)
                                        val h = srcPage.height.coerceAtLeast(1)
                                        val scale = min(2.0f, MAX_RENDER_SIDE_PX.toFloat() / max(w, h).toFloat())
                                            .coerceAtLeast(1.0f)
                                        val bmp = Bitmap.createBitmap(
                                            (w * scale).roundToInt().coerceAtLeast(1),
                                            (h * scale).roundToInt().coerceAtLeast(1),
                                            Bitmap.Config.ARGB_8888
                                        )
                                        try {
                                            bmp.eraseColor(Color.WHITE)
                                            srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            outPageNumber++
                                            val pageInfo = PdfDocument.PageInfo.Builder(w, h, outPageNumber).create()
                                            val page = outDoc.startPage(pageInfo)
                                            page.canvas.drawBitmap(bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), null)
                                            outDoc.finishPage(page)
                                        } finally {
                                            bmp.recycle()
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val bitmap = decodeScaledBitmap(item.uriString, maxDimension = 1800) ?: continue
                        try {
                            val (pageW, pageH) = when (pageSize) {
                                CombinePageSize.FIT_TO_IMAGE -> bitmap.width.coerceAtLeast(1) to bitmap.height.coerceAtLeast(1)
                                CombinePageSize.A4 -> A4_WIDTH_PT to A4_HEIGHT_PT
                                CombinePageSize.LETTER -> LETTER_WIDTH_PT to LETTER_HEIGHT_PT
                            }
                            outPageNumber++
                            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, outPageNumber).create()
                            val page = outDoc.startPage(pageInfo)
                            page.canvas.drawColor(Color.WHITE)

                            if (pageSize == CombinePageSize.FIT_TO_IMAGE) {
                                page.canvas.drawBitmap(
                                    bitmap,
                                    null,
                                    RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                                    null
                                )
                            } else {
                                val margin = 24f
                                val availW = (pageW - margin * 2f).coerceAtLeast(1f)
                                val availH = (pageH - margin * 2f).coerceAtLeast(1f)
                                val scale = min(availW / bitmap.width.toFloat(), availH / bitmap.height.toFloat())
                                val drawW = bitmap.width * scale
                                val drawH = bitmap.height * scale
                                val x = (pageW - drawW) / 2f
                                val y = (pageH - drawH) / 2f
                                page.canvas.drawBitmap(bitmap, null, RectF(x, y, x + drawW, y + drawH), null)
                            }
                            outDoc.finishPage(page)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                if (outPageNumber == 0) {
                    throw IllegalStateException("No readable images or PDF pages to combine.")
                }
                FileOutputStream(tempOut).use { out ->
                    outDoc.writeTo(out)
                    out.flush()
                }
            } finally {
                outDoc.close()
            }

            val safeName = ensurePdfExtension(outputName.ifBlank { "Combined_Leafpress" })
            val targetUriStr = destinationSafUri?.toString()
                ?: Uri.fromFile(File(exportsDir(), safeName)).toString()
            writeTempFileToTarget(tempOut, targetUriStr, safeName)
        } finally {
            tempFiles.forEach { it.delete() }
            tempOut.delete()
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

    private fun ensurePdfExtension(name: String): String {
        val cleaned = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return if (cleaned.lowercase().endsWith(".pdf")) cleaned else "$cleaned.pdf"
    }
}
