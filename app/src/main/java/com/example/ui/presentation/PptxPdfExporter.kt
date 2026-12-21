package com.example.ui.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import com.example.data.pptx.PptxAlign
import com.example.data.pptx.PptxLinkTarget
import com.example.data.pptx.PptxParagraph
import com.example.data.pptx.PptxSlide
import com.example.data.pptx.PptxSlideElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Display abstraction for a single slide in [PresentationReaderScreen] and Presentation Mode.
 * Supports either Kotlin-parsed OOXML slides or pre-rendered bitmaps from a native engine.
 */
sealed interface SlideDisplayItem {
    val index: Int
    val links: List<Pair<String, PptxLinkTarget>>

    data class ParsedSlide(val slide: PptxSlide) : SlideDisplayItem {
        override val index: Int get() = slide.index
        override val links: List<Pair<String, PptxLinkTarget>> get() = slide.allLinks
    }

    data class RenderedBitmap(
        override val index: Int,
        val bitmap: Bitmap,
        override val links: List<Pair<String, PptxLinkTarget>> = emptyList()
    ) : SlideDisplayItem
}

/**
 * Pure-JVM calculation for exported PDF page dimensions (in PDF points, 1/72 inch)
 * preserving the presentation's true aspect ratio (e.g. 16:9 or 4:3).
 */
internal fun computePdfSlideDimensions(aspectRatio: Float, baseWidth: Int = 960): Pair<Int, Int> {
    val safeAspect = aspectRatio.takeIf { it.isFinite() && it > 0.2f && it < 5f } ?: (16f / 9f)
    val width = baseWidth.coerceAtLeast(320)
    val height = (width / safeAspect).roundToInt().coerceIn(240, 2400)
    return width to height
}

/**
 * Builds a clean `.pdf` filename from a presentation display name.
 */
internal fun suggestedPdfExportName(displayName: String): String {
    val trimmed = displayName.trim().ifBlank { "presentation" }
    val stem = trimmed.substringBeforeLast('.', missingDelimiterValue = trimmed)
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .trim()
        .ifBlank { "presentation" }
    return "$stem.pdf"
}

/**
 * Renders [slides] to a multi-page PDF at [outputUri] using Android's built-in [PdfDocument].
 * Strictly view/export only; never modifies the source presentation.
 */
internal suspend fun exportSlidesToPdfUri(
    context: Context,
    outputUri: Uri,
    aspectRatio: Float,
    slides: List<SlideDisplayItem>
): Result<Int> = withContext(Dispatchers.IO) {
    if (slides.isEmpty()) {
        return@withContext Result.failure(IllegalStateException("No slides to export."))
    }

    val (pageWidth, pageHeight) = computePdfSlideDimensions(aspectRatio)
    val pdfDocument = PdfDocument()
    try {
        slides.forEachIndexed { pageIdx, item ->
            val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageIdx + 1).create()
            val page = pdfDocument.startPage(pageInfo)
            try {
                drawSlideItemToCanvas(
                    canvas = page.canvas,
                    pageWidth = pageWidth.toFloat(),
                    pageHeight = pageHeight.toFloat(),
                    item = item
                )
            } finally {
                pdfDocument.finishPage(page)
            }
        }

        val outStream = context.contentResolver.openOutputStream(outputUri)
            ?: return@withContext Result.failure(IllegalStateException("Could not open destination file."))
        outStream.use { stream ->
            pdfDocument.writeTo(stream)
        }
        Result.success(slides.size)
    } catch (e: Exception) {
        Result.failure(e)
    } finally {
        runCatching { pdfDocument.close() }
    }
}

private fun drawSlideItemToCanvas(
    canvas: Canvas,
    pageWidth: Float,
    pageHeight: Float,
    item: SlideDisplayItem
) {
    when (item) {
        is SlideDisplayItem.RenderedBitmap -> {
            canvas.drawColor(Color.WHITE)
            val bmp = item.bitmap
            if (!bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val dst = computeFitCenterRect(
                    srcW = bmp.width.toFloat(),
                    srcH = bmp.height.toFloat(),
                    dstW = pageWidth,
                    dstH = pageHeight
                )
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), dst, paint)
            }
        }

        is SlideDisplayItem.ParsedSlide -> {
            drawParsedSlideToCanvas(canvas, pageWidth, pageHeight, item.slide)
        }
    }
}

private fun drawParsedSlideToCanvas(
    canvas: Canvas,
    pageWidth: Float,
    pageHeight: Float,
    slide: PptxSlide
) {
    val bgColor = slide.backgroundColorArgb?.toInt() ?: Color.WHITE
    canvas.drawColor(bgColor)
    val defaultInk = if (isDarkArgb(bgColor)) Color.WHITE else Color.rgb(26, 28, 30)
    val fontScale = (pageWidth / 720f).coerceIn(0.6f, 2.2f)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(120, 120, 125, 132)
    }
    val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    for (element in slide.elements) {
        val left = element.x * pageWidth
        val top = element.y * pageHeight
        val width = max(16f, element.width * pageWidth)
        val height = max(16f, element.height * pageHeight)
        val rect = RectF(left, top, left + width, top + height)

        when (element) {
            is PptxSlideElement.ImageElement -> {
                val bmp = element.bitmap
                if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                    val fit = computeFitCenterRect(
                        srcW = bmp.width.toFloat(),
                        srcH = bmp.height.toFloat(),
                        dstW = width,
                        dstH = height
                    )
                    fit.offset(left, top)
                    canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), fit, bitmapPaint)
                }
            }

            is PptxSlideElement.TextShape -> {
                val shapeFill = element.fillColorArgb?.toInt()
                val boxInk = if (shapeFill != null) {
                    fillPaint.color = shapeFill
                    canvas.drawRect(rect, fillPaint)
                    if (isDarkArgb(shapeFill)) Color.WHITE else Color.rgb(26, 28, 30)
                } else {
                    defaultInk
                }

                val pad = 6f * fontScale
                val innerWidth = max(1f, width - pad * 2f).roundToInt()
                var cursorY = top + pad

                canvas.save()
                canvas.clipRect(rect)
                for (paragraph in element.paragraphs) {
                    if (cursorY >= rect.bottom) break
                    val layout = buildParagraphLayout(
                        paragraph = paragraph,
                        maxWidthPx = innerWidth,
                        defaultColor = boxInk,
                        fontScale = fontScale
                    )
                    canvas.withTranslation(left + pad, cursorY) {
                        layout.draw(this)
                    }
                    cursorY += layout.height + (3f * fontScale)
                }
                canvas.restore()
            }

            is PptxSlideElement.TableElement -> {
                val rowCount = element.rows.size.coerceAtLeast(1)
                val rowH = height / rowCount
                val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = (11f * fontScale).coerceIn(8f, 18f)
                }

                element.rows.forEachIndexed { rIdx, row ->
                    val colCount = row.size.coerceAtLeast(1)
                    val colW = width / colCount
                    val rowTop = top + rIdx * rowH

                    row.forEachIndexed { cIdx, cell ->
                        val cellLeft = left + cIdx * colW
                        val cellRect = RectF(cellLeft, rowTop, cellLeft + colW, rowTop + rowH)

                        val cellBg = cell.fillColorArgb?.toInt()
                            ?: if (rIdx == 0) Color.argb(40, 66, 114, 196) else Color.TRANSPARENT
                        if (Color.alpha(cellBg) > 0) {
                            fillPaint.color = cellBg
                            canvas.drawRect(cellRect, fillPaint)
                        }
                        canvas.drawRect(cellRect, strokePaint)

                        if (cell.text.isNotEmpty()) {
                            textPaint.color = if (cell.link != null) {
                                Color.rgb(26, 98, 196)
                            } else {
                                if (Color.alpha(cellBg) > 180 && isDarkArgb(cellBg)) Color.WHITE else defaultInk
                            }
                            textPaint.typeface = if (rIdx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            val cellPad = 4f * fontScale
                            val cellInnerW = max(1, (colW - cellPad * 2f).roundToInt())
                            val cellLayout = StaticLayout.Builder
                                .obtain(cell.text, 0, cell.text.length, textPaint, cellInnerW)
                                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                                .setMaxLines(3)
                                .build()
                            canvas.save()
                            canvas.clipRect(cellRect)
                            val yOffset = rowTop + max(cellPad, (rowH - cellLayout.height) / 2f)
                            canvas.withTranslation(cellLeft + cellPad, yOffset) {
                                cellLayout.draw(this)
                            }
                            canvas.restore()
                        }
                    }
                }
            }
        }
    }
}

private fun buildParagraphLayout(
    paragraph: PptxParagraph,
    maxWidthPx: Int,
    defaultColor: Int,
    fontScale: Float
): StaticLayout {
    val firstRun = paragraph.runs.firstOrNull()
    val rawSize = (firstRun?.fontSizeSp ?: 16f) * fontScale
    val textSizePx = rawSize.coerceIn(8f, 44f)
    val styleFlags = when {
        firstRun?.isBold == true && firstRun.isItalic -> Typeface.BOLD_ITALIC
        firstRun?.isBold == true -> Typeface.BOLD
        firstRun?.isItalic == true -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }

    val textColor = when {
        firstRun?.link != null -> Color.rgb(26, 98, 196)
        firstRun?.colorArgb != null -> firstRun.colorArgb.toInt()
        else -> defaultColor
    }

    val content = buildString {
        if (paragraph.bulletPrefix.isNotEmpty()) append(paragraph.bulletPrefix)
        paragraph.runs.forEach { append(it.text) }
    }

    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        textSize = textSizePx
        typeface = Typeface.create(Typeface.DEFAULT, styleFlags)
        isUnderlineText = paragraph.runs.any { it.link != null }
    }

    val alignment = when (paragraph.alignment) {
        PptxAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
        PptxAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
        PptxAlign.START, PptxAlign.JUSTIFY -> Layout.Alignment.ALIGN_NORMAL
    }

    return StaticLayout.Builder
        .obtain(content, 0, content.length, paint, maxWidthPx)
        .setAlignment(alignment)
        .setIncludePad(false)
        .build()
}

private fun computeFitCenterRect(srcW: Float, srcH: Float, dstW: Float, dstH: Float): RectF {
    val scale = min(dstW / srcW, dstH / srcH)
    val fitW = srcW * scale
    val fitH = srcH * scale
    val x = (dstW - fitW) / 2f
    val y = (dstH - fitH) / 2f
    return RectF(x, y, x + fitW, y + fitH)
}

private fun isDarkArgb(color: Int): Boolean {
    val r = Color.red(color) / 255f
    val g = Color.green(color) / 255f
    val b = Color.blue(color) / 255f
    return (0.299f * r + 0.587f * g + 0.114f * b) < 0.45f
}
