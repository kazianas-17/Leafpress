package com.example.ui.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.domain.model.DocumentType
import com.leafpress.app.engine.DeckMetadata
import com.leafpress.app.engine.DeckNativeBridge
import com.leafpress.app.engine.DeckSlideLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val DECK_CARD_RENDER_WIDTH_PX = 1440
internal const val DECK_PRESENT_RENDER_WIDTH_PX = 1920

internal data class CachedDeckSlide(
    val imageBitmap: ImageBitmap,
    val links: List<DeckSlideLink>,
    val widthPx: Int,
    val heightPx: Int
)

/**
 * Reuses the exact `filesDir/word-fonts` directory used by [com.leafpress.app.engine.WordNativeBridge],
 * extracting any bundled font assets if not yet present.
 */
internal fun ensureSharedWordFontsDir(context: Context): File {
    val targetDir = File(context.filesDir, "word-fonts")
    if (!targetDir.exists()) {
        targetDir.mkdirs()
    }
    val assetFonts = runCatching { context.assets.list("word-fonts").orEmpty() }
        .getOrDefault(emptyArray())
    for (fileName in assetFonts) {
        val outFile = File(targetDir, fileName)
        if (!outFile.exists() || outFile.length() == 0L) {
            runCatching {
                context.assets.open("word-fonts/$fileName").use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }
    return targetDir
}

internal fun copyPresentationUriToTempFile(
    context: Context,
    uriString: String,
    displayName: String,
    documentType: DocumentType
): Result<File> = runCatching {
    val ext = displayName.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase(Locale.US)
        .takeIf { it in setOf("pptx", "ppt", "potx", "ppsx", "pot", "pps") }
        ?: when (documentType) {
            DocumentType.PPT -> "ppt"
            DocumentType.POTX -> "potx"
            DocumentType.PPSX -> "ppsx"
            else -> "pptx"
        }

    val tempDir = File(context.cacheDir, "deck_tmp").apply { mkdirs() }
    val tempFile = File(tempDir, "deck_${System.nanoTime()}.$ext")
    val uri = Uri.parse(uriString)
    val copied = if (uri.scheme == "file" || uri.scheme == null) {
        val src = File(uri.path ?: uriString)
        if (!src.exists()) {
            throw IllegalArgumentException("Presentation file not found.")
        }
        src.inputStream().use { input ->
            FileOutputStream(tempFile).use { out -> input.copyTo(out) }
        }
        true
    } else {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { out -> input.copyTo(out) }
            true
        } ?: false
    }
    if (!copied || tempFile.length() == 0L) {
        runCatching { tempFile.delete() }
        throw IllegalArgumentException("Could not read presentation file.")
    }
    tempFile
}

private fun sha256Short(input: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    val digest = md.digest(input.toByteArray(Charsets.UTF_8))
    return digest.take(12).joinToString("") { "%02x".format(it) }
}

/**
 * Finds the smallest [DeckSlideLink] whose normalized bounds contain `(tapX, tapY)` with
 * finger-friendly touch forgiveness.
 */
internal fun findDeckLinkAt(
    links: List<DeckSlideLink>,
    tapX: Float,
    tapY: Float,
    touchMargin: Float = 0.012f
): DeckSlideLink? {
    if (links.isEmpty()) return null
    var best: DeckSlideLink? = null
    var bestArea = Float.MAX_VALUE
    for (link in links) {
        val minX = min(link.x1, link.x2) - touchMargin
        val maxX = max(link.x1, link.x2) + touchMargin
        val minY = min(link.y1, link.y2) - touchMargin
        val maxY = max(link.y1, link.y2) + touchMargin
        if (tapX in minX..maxX && tapY in minY..maxY) {
            val area = (maxX - minX) * (maxY - minY)
            if (area < bestArea) {
                bestArea = area
                best = link
            }
        }
    }
    return best
}

/**
 * Coordinates serialized JNI rendering against [DeckNativeBridge] with both:
 * - Disk PNG cache (`cacheDir/deck_cache/<uriHash>/slide_<idx>_<w>.png`)
 * - Bounded in-memory LRU cache (max 12 decoded [ImageBitmap]s)
 */
internal class DeckRenderController(
    context: Context,
    private val inputFile: File,
    private val fontDir: File,
    uriString: String,
    val metadata: DeckMetadata
) {
    private val cacheDir = File(context.cacheDir, "deck_cache/${sha256Short(uriString)}").apply { mkdirs() }
    private val nativeMutex = Mutex()
    private val linksByKey = ConcurrentHashMap<String, List<DeckSlideLink>>()
    private val memoryCache = object : LruCache<String, CachedDeckSlide>(12) {}

    private fun cacheKey(slideIndex: Int, widthPx: Int): String = "${slideIndex}_$widthPx"

    private fun pngFileFor(slideIndex: Int, widthPx: Int): File =
        File(cacheDir, "slide_${slideIndex}_${widthPx}.png")

    fun peekCached(slideIndex: Int, widthPx: Int): CachedDeckSlide? =
        memoryCache.get(cacheKey(slideIndex, widthPx))

    suspend fun getOrRenderSlide(
        slideIndex: Int,
        targetWidthPx: Int
    ): Result<CachedDeckSlide> = withContext(Dispatchers.IO) {
        if (slideIndex !in 0 until metadata.slideCount) {
            return@withContext Result.failure(IndexOutOfBoundsException("Slide index $slideIndex out of bounds"))
        }
        val key = cacheKey(slideIndex, targetWidthPx)
        memoryCache.get(key)?.let { return@withContext Result.success(it) }

        val pngFile = pngFileFor(slideIndex, targetWidthPx)
        val cachedLinks = linksByKey[key]
        if (pngFile.exists() && pngFile.length() > 0L && cachedLinks != null) {
            val decoded = decodeBitmapSafe(pngFile)
            if (decoded != null) {
                val entry = CachedDeckSlide(
                    imageBitmap = decoded.asImageBitmap(),
                    links = cachedLinks,
                    widthPx = decoded.width,
                    heightPx = decoded.height
                )
                memoryCache.put(key, entry)
                return@withContext Result.success(entry)
            }
        }

        val renderResult = nativeMutex.withLock {
            // Re-check inside lock in case prefetch just finished
            memoryCache.get(key)?.let { return@withLock Result.success(it) }
            val rendered = DeckNativeBridge.renderSlide(
                inputFile = inputFile,
                slideIndex = slideIndex,
                targetWidthPx = targetWidthPx,
                outputPngFile = pngFile,
                fontDir = fontDir
            )
            rendered.mapCatching { slide ->
                linksByKey[key] = slide.links
                val decoded = decodeBitmapSafe(slide.pngFile)
                    ?: throw IllegalStateException("Failed to decode rendered slide image.")
                val entry = CachedDeckSlide(
                    imageBitmap = decoded.asImageBitmap(),
                    links = slide.links,
                    widthPx = decoded.width,
                    heightPx = decoded.height
                )
                memoryCache.put(key, entry)
                entry
            }
        }
        renderResult
    }

    /**
     * Renders (or reuses cached PNG for) every slide in the deck and writes an exact-size PDF
     * (`widthPt x heightPt`) using Android's built-in [PdfDocument].
     */
    suspend fun exportToPdf(
        context: Context,
        outputUri: Uri,
        exportWidthPx: Int = DECK_CARD_RENDER_WIDTH_PX
    ): Result<Int> = withContext(Dispatchers.IO) {
        val count = metadata.slideCount
        if (count <= 0) {
            return@withContext Result.failure(IllegalStateException("No slides to export."))
        }

        val pageW = max(72, metadata.widthPt.roundToInt())
        val pageH = max(72, metadata.heightPt.roundToInt())
        val pdfDocument = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            for (idx in 0 until count) {
                val pngFile = pngFileFor(idx, exportWidthPx)
                val readyPng = if (pngFile.exists() && pngFile.length() > 0L) {
                    pngFile
                } else {
                    val res = nativeMutex.withLock {
                        DeckNativeBridge.renderSlide(
                            inputFile = inputFile,
                            slideIndex = idx,
                            targetWidthPx = exportWidthPx,
                            outputPngFile = pngFile,
                            fontDir = fontDir
                        )
                    }
                    val rendered = res.getOrElse { return@withContext Result.failure(it) }
                    linksByKey[cacheKey(idx, exportWidthPx)] = rendered.links
                    rendered.pngFile
                }

                val bmp = decodeBitmapSafe(readyPng)
                    ?: return@withContext Result.failure(IllegalStateException("Failed to decode slide ${idx + 1}."))

                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                val page = pdfDocument.startPage(pageInfo)
                try {
                    val canvas: Canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val dst = fitRect(
                        srcW = bmp.width.toFloat(),
                        srcH = bmp.height.toFloat(),
                        dstW = pageW.toFloat(),
                        dstH = pageH.toFloat()
                    )
                    canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), dst, paint)
                } finally {
                    pdfDocument.finishPage(page)
                    bmp.recycle()
                }
            }

            val outStream = context.contentResolver.openOutputStream(outputUri)
                ?: return@withContext Result.failure(IllegalStateException("Could not open destination file."))
            outStream.use { stream ->
                pdfDocument.writeTo(stream)
            }
            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { pdfDocument.close() }
        }
    }

    fun release() {
        memoryCache.evictAll()
        linksByKey.clear()
        DeckNativeBridge.closeDeck()
        runCatching { inputFile.delete() }
    }
}

private fun decodeBitmapSafe(file: File): Bitmap? {
    if (!file.exists() || file.length() == 0L) return null
    return runCatching {
        BitmapFactory.decodeFile(file.absolutePath)
    }.getOrNull()
}

private fun fitRect(srcW: Float, srcH: Float, dstW: Float, dstH: Float): RectF {
    val scale = min(dstW / srcW, dstH / srcH)
    val fitW = srcW * scale
    val fitH = srcH * scale
    val x = (dstW - fitW) / 2f
    val y = (dstH - fitH) / 2f
    return RectF(x, y, x + fitW, y + fitH)
}
