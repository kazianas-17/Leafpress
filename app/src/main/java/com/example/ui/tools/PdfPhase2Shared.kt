package com.example.ui.tools

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.core.content.FileProvider
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun parseColorHexSafe(hex: String, fallback: Int = AndroidColor.BLACK): Int =
    runCatching { AndroidColor.parseColor(hex) }.getOrDefault(fallback)

internal fun hexToComposeColor(hex: String, fallback: Color = Color(0xFF111827)): Color =
    runCatching { Color(AndroidColor.parseColor(hex)) }.getOrDefault(fallback)

internal fun sharePdfFile(context: Context, pdfFile: File, displayName: String) {
    runCatching {
        val shareUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, displayName)
            clipData = ClipData.newRawUri(displayName, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(sendIntent, context.getString(R.string.action_share))
        )
    }
}

/**
 * Builds a smooth quadratic Bezier Compose [Path] from normalized (`0f..1f`) stroke points
 * scaled to `(widthPx, heightPx)` starting at `(originX, originY)`.
 */
internal fun buildSmoothStrokePath(
    points: List<Offset>,
    originX: Float = 0f,
    originY: Float = 0f,
    widthPx: Float,
    heightPx: Float
): Path {
    val path = Path()
    if (points.isEmpty()) return path
    val firstX = originX + points[0].x * widthPx
    val firstY = originY + points[0].y * heightPx
    path.moveTo(firstX, firstY)
    if (points.size == 1) {
        path.lineTo(firstX + 0.5f, firstY + 0.5f)
        return path
    }
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val curr = points[i]
        val px = originX + prev.x * widthPx
        val py = originY + prev.y * heightPx
        val cx = originX + curr.x * widthPx
        val cy = originY + curr.y * heightPx
        val midX = (px + cx) * 0.5f
        val midY = (py + cy) * 0.5f
        path.quadraticTo(px, py, midX, midY)
    }
    val last = points.last()
    path.lineTo(originX + last.x * widthPx, originY + last.y * heightPx)
    return path
}

/**
 * Renders a typed cursive italic serif signature onto a transparent `ARGB_8888` bitmap
 * at high resolution (`4x` scale) suitable for crisp PDF embedding.
 */
internal fun renderTypedSignatureToBitmap(
    text: String,
    colorHex: String,
    scaleFactor: Float = 4f
): Bitmap {
    val clean = text.trim().ifEmpty { "Signature" }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        textSize = 40f * scaleFactor
        color = parseColorHexSafe(colorHex, AndroidColor.parseColor("#111827"))
    }
    val textWidth = paint.measureText(clean)
    val fm = paint.fontMetrics
    val padX = 16f * scaleFactor
    val padY = 10f * scaleFactor
    val bmpW = ceil(textWidth + padX * 2f).toInt().coerceIn(64, 2400)
    val bmpH = ceil((fm.descent - fm.ascent) + padY * 2f).toInt().coerceIn(48, 800)

    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(AndroidColor.TRANSPARENT)
    val baseline = padY - fm.ascent
    canvas.drawText(clean, padX, baseline, paint)
    return bitmap
}

/**
 * Computes the aspect ratio of a typed italic serif signature without allocating a full bitmap.
 */
internal fun measureTypedSignatureAspectRatio(text: String): Float {
    val clean = text.trim().ifEmpty { "Signature" }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        textSize = 48f
    }
    val fm = paint.fontMetrics
    val w = paint.measureText(clean) + 32f
    val h = (fm.descent - fm.ascent) + 20f
    return (w / max(h, 1f)).coerceIn(0.8f, 6.5f)
}

/**
 * Renders multi-line or Unicode (e.g., Bangla) text onto a transparent `ARGB_8888` bitmap at `4x`
 * scale via Android [StaticLayout] so complex script shaping is preserved inside the PDF.
 */
internal fun renderUnicodeTextToBitmap(
    text: String,
    colorHex: String,
    bold: Boolean,
    targetBoxWidthPt: Float,
    fontSizePt: Float,
    scaleFactor: Float = 4f
): Bitmap {
    val clean = text.ifEmpty { " " }
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG or TextPaint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        textSize = fontSizePt.coerceIn(6f, 120f) * scaleFactor
        color = parseColorHexSafe(colorHex, AndroidColor.parseColor("#111827"))
    }
    val lines = clean.split('\n')
    val widestLine = lines.maxOfOrNull { paint.measureText(it) } ?: (40f * scaleFactor)
    val minDesiredW = targetBoxWidthPt * scaleFactor
    val padX = (4f * scaleFactor).roundToInt()
    val padY = (3f * scaleFactor).roundToInt()
    val layoutWidth = ceil(max(widestLine, minDesiredW * 0.6f)).toInt().coerceIn(24, 2200)

    val layout = StaticLayout.Builder
        .obtain(clean, 0, clean.length, paint, layoutWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(true)
        .build()

    val bmpW = (layoutWidth + padX * 2).coerceIn(24, 2300)
    val bmpH = (layout.height + padY * 2).coerceIn(24, 2300)
    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(AndroidColor.TRANSPARENT)
    canvas.save()
    canvas.translate(padX.toFloat(), padY.toFloat())
    layout.draw(canvas)
    canvas.restore()
    return bitmap
}

/**
 * Safely renders a single PDF page via [PdfRenderer] guarded by [mutex], closing the page in `.use {}`.
 */
internal suspend fun renderPdfPageSafely(
    renderer: PdfRenderer,
    mutex: Mutex,
    pageIndex: Int,
    targetMaxSidePx: Int = 1600
): Pair<Bitmap, Pair<Int, Int>>? = withContext(Dispatchers.IO) {
    mutex.withLock {
        runCatching {
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null
            renderer.openPage(pageIndex).use { page ->
                val pageW = page.width.coerceAtLeast(1)
                val pageH = page.height.coerceAtLeast(1)
                val maxSide = max(pageW, pageH).toFloat()
                val scale = (targetMaxSidePx.toFloat() / maxSide).coerceIn(0.5f, 3.5f)
                val bmpW = (pageW * scale).roundToInt().coerceIn(64, 3200)
                val bmpH = (pageH * scale).roundToInt().coerceIn(64, 3200)
                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(AndroidColor.WHITE)
                val matrix = Matrix().apply {
                    setScale(bmpW.toFloat() / pageW.toFloat(), bmpH.toFloat() / pageH.toFloat())
                }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap to (pageW to pageH)
            }
        }.getOrNull()
    }
}

/**
 * Computes the upright fitted page rectangle inside a viewport of `(viewW, viewH)` with small margin.
 */
internal fun computeFittedPageRect(
    viewW: Float,
    viewH: Float,
    pageAspect: Float,
    marginPx: Float
): Triple<Float, Float, Pair<Float, Float>> {
    val availW = (viewW - marginPx * 2f).coerceAtLeast(1f)
    val availH = (viewH - marginPx * 2f).coerceAtLeast(1f)
    val safeAspect = pageAspect.coerceIn(0.25f, 4f)
    val fitW = min(availW, availH * safeAspect)
    val fitH = fitW / safeAspect
    val left = (viewW - fitW) * 0.5f
    val top = (viewH - fitH) * 0.5f
    return Triple(left, top, fitW to fitH)
}
