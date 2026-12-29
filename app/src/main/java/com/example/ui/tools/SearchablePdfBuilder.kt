package com.example.ui.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import com.leafpress.app.engine.OcrNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Normalized (`0f..1f`) rectangular crop region for image OCR pre-flight.
 */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val isFullImage: Boolean
        get() = left <= 0.005f && top <= 0.005f && right >= 0.995f && bottom >= 0.995f
}

/**
 * Loads the bundled Bangla typeface for HarfBuzz Unicode shaping inside Skia PDF and Compose UI.
 */
internal fun loadBundledBanglaTypeface(context: Context): Typeface {
    val candidateAssets = listOf(
        "fonts/NotoSansBengali-Regular.ttf",
        "word-fonts/NotoSansBengali-Regular.ttf"
    )
    for (assetPath in candidateAssets) {
        val loaded = runCatching {
            Typeface.createFromAsset(context.assets, assetPath)
        }.getOrNull()
        if (loaded != null) return loaded
    }
    return Typeface.DEFAULT
}

private fun containsBanglaChars(text: String): Boolean =
    text.any { it in '\u0980'..'\u09FF' }

/**
 * Streaming builder for Searchable PDFs using Android's native Skia [PdfDocument].
 *
 * Each page is appended immediately so only a single full-resolution page [Bitmap] is kept
 * in memory at any moment:
 * 1. Step A draws every recognized [OcrNativeBridge.OcrWord] using exact word bounding boxes
 *    and bundled Bangla/Latin fonts so PDF viewers preserve selectable & searchable Unicode text.
 * 2. Step B draws the opaque scanned page bitmap directly on top so appearance stays identical.
 */
class SearchablePdfSession(
    context: Context
) : Closeable {

    private val pdfDoc = PdfDocument()
    private val banglaTypeface: Typeface = loadBundledBanglaTypeface(context)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.BLACK
    }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var nextPageNumber = 1
    private var closed = false

    fun addPage(
        pageBitmap: Bitmap,
        pageWidthPt: Int,
        pageHeightPt: Int,
        words: List<OcrNativeBridge.OcrWord>
    ) {
        check(!closed) { "SearchablePdfSession is already closed." }
        val safeW = pageWidthPt.coerceAtLeast(1)
        val safeH = pageHeightPt.coerceAtLeast(1)
        val pageInfo = PdfDocument.PageInfo.Builder(safeW, safeH, nextPageNumber++).create()
        val page = pdfDoc.startPage(pageInfo)
        try {
            val canvas = page.canvas

            // Step A: Hidden Unicode searchable text layer underneath the scan image
            val wf = safeW.toFloat()
            val hf = safeH.toFloat()
            for (word in words) {
                if (word.text.isEmpty()) continue
                val bx = (word.x * wf).coerceIn(0f, wf)
                val by = (word.y * hf).coerceIn(0f, hf)
                val bw = (word.w * wf).coerceAtLeast(1f)
                val bh = (word.h * hf).coerceAtLeast(1f)

                textPaint.typeface = if (containsBanglaChars(word.text)) {
                    banglaTypeface
                } else {
                    Typeface.SANS_SERIF
                }
                textPaint.textScaleX = 1f
                textPaint.textSize = (bh * 0.85f).coerceIn(4f, 96f)
                val measuredW = textPaint.measureText(word.text)
                if (measuredW > 0f && bw > 0f) {
                    textPaint.textScaleX = (bw / measuredW).coerceIn(0.4f, 2.5f)
                }
                val baselineY = (by + bh * 0.82f).coerceIn(0f, hf)
                canvas.drawText(word.text, bx, baselineY, textPaint)
            }

            // Step B: Opaque visual scan layer drawn directly over the text layer
            val destRect = RectF(0f, 0f, wf, hf)
            canvas.drawBitmap(pageBitmap, null, destRect, imagePaint)
        } finally {
            pdfDoc.finishPage(page)
        }
    }

    fun writeToFile(outFile: File) {
        check(!closed) { "SearchablePdfSession is already closed." }
        outFile.parentFile?.mkdirs()
        try {
            FileOutputStream(outFile).use { out ->
                pdfDoc.writeTo(out)
                out.flush()
            }
        } catch (e: Exception) {
            outFile.delete()
            throw e
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            runCatching { pdfDoc.close() }
        }
    }
}

/**
 * Safely decodes an image URI with `inSampleSize` downsampling (`maxSide <= maxSidePx`)
 * and applies EXIF orientation automatically so camera scans are upright for OCR.
 */
suspend fun decodeImageRespectingExif(
    context: Context,
    imageUri: Uri,
    maxSidePx: Int = 2800
): Bitmap = withContext(Dispatchers.IO) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(imageUri)?.use { input ->
        BitmapFactory.decodeStream(input, null, bounds)
    } ?: throw IllegalStateException("Could not read selected image.")

    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) {
        throw IllegalStateException("Invalid image dimensions.")
    }

    var sampleSize = 1
    while (max(srcW / sampleSize, srcH / sampleSize) > maxSidePx) {
        sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = context.contentResolver.openInputStream(imageUri)?.use { input ->
        BitmapFactory.decodeStream(input, null, decodeOpts)
    } ?: throw IllegalStateException("Could not decode selected image.")

    val exifOrientation = runCatching {
        context.contentResolver.openInputStream(imageUri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
    }

    val oriented = if (!matrix.isIdentity) {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }

    val maxSide = max(oriented.width, oriented.height)
    if (maxSide > maxSidePx) {
        val scale = maxSidePx.toFloat() / maxSide.toFloat()
        val targetW = (oriented.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (oriented.height * scale).roundToInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(oriented, targetW, targetH, true).also {
            if (it !== oriented) oriented.recycle()
        }
    } else {
        oriented
    }
}

/**
 * Produces a fresh `ARGB_8888` bitmap with user rotation and normalized crop applied.
 * Does NOT recycle [source].
 */
fun applyRotationAndCrop(
    source: Bitmap,
    rotationDegrees: Int,
    cropRect: NormalizedCropRect
): Bitmap {
    val normRot = ((rotationDegrees % 360) + 360) % 360
    val rotated = if (normRot != 0) {
        val m = Matrix().apply { postRotate(normRot.toFloat()) }
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    } else {
        source
    }
    return try {
        if (cropRect.isFullImage) {
            if (rotated === source) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                rotated
            }
        } else {
            val l = (cropRect.left.coerceIn(0f, 0.95f) * rotated.width).roundToInt()
            val t = (cropRect.top.coerceIn(0f, 0.95f) * rotated.height).roundToInt()
            val r = (cropRect.right.coerceIn(cropRect.left + 0.05f, 1f) * rotated.width).roundToInt()
            val b = (cropRect.bottom.coerceIn(cropRect.top + 0.05f, 1f) * rotated.height).roundToInt()
            val cw = (r - l).coerceIn(1, rotated.width - l)
            val ch = (b - t).coerceIn(1, rotated.height - t)
            Bitmap.createBitmap(rotated, l, t, cw, ch).also {
                if (rotated !== source && it !== rotated) rotated.recycle()
            }
        }
    } catch (e: Exception) {
        if (rotated !== source) rotated.recycle()
        throw e
    }
}

/**
 * Parses a human-friendly 1-based page range string such as `"1-5, 8"` into sorted, deduplicated
 * 0-based page indices within `0 until pageCount`. Returns `null` if invalid.
 */
fun parseOcrPageRange(spec: String, pageCount: Int): List<Int>? {
    if (pageCount <= 0) return emptyList()
    val trimmed = spec.trim()
    if (trimmed.isEmpty()) return null
    val indices = sortedSetOf<Int>()
    val tokens = trimmed.split(',')
    for (rawToken in tokens) {
        val token = rawToken.trim()
        if (token.isEmpty()) return null
        if (token.contains('-')) {
            val parts = token.split('-')
            if (parts.size != 2) return null
            val start = parts[0].trim().toIntOrNull() ?: return null
            val end = parts[1].trim().toIntOrNull() ?: return null
            if (start < 1 || end < 1 || start > end || end > pageCount) return null
            for (p in start..end) {
                indices.add(p - 1)
            }
        } else {
            val pageNum = token.toIntOrNull() ?: return null
            if (pageNum < 1 || pageNum > pageCount) return null
            indices.add(pageNum - 1)
        }
    }
    return indices.toList().takeIf { it.isNotEmpty() }
}
