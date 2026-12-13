package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.domain.model.NormalizedCropRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PdfPageMetadata(
    val pageIndex: Int,
    val widthPoints: Int,
    val heightPoints: Int
) {
    val aspectRatio: Float
        get() = if (heightPoints > 0) widthPoints.toFloat() / heightPoints.toFloat() else 0.707f
}

data class PdfHighDpiTile(
    val pageIndex: Int,
    val bitmap: Bitmap,
    val regionLeft: Float,
    val regionTop: Float,
    val regionRight: Float,
    val regionBottom: Float
)

/**
 * Offline PDF rendering engine backed by Android native PdfRenderer and a bounded LruCache
 * keyed strictly by "docKey_docVersion_pageIndex_scaleBucket".
 * All PdfRenderer, Page, and ParcelFileDescriptor instances are closed inside .use {} blocks on Dispatchers.IO.
 */
class PdfRenderEngine(private val context: Context) {

    private val renderMutex = Mutex()

    // Cap cache at ~20% of max JVM memory (or 40MB max) to prevent OutOfMemoryError
    private val cacheSizeKb: Int = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        min(maxKb / 5, 40 * 1024).coerceAtLeast(8 * 1024)
    }

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private fun buildCacheKey(docKey: String, docVersion: Int, pageIndex: Int, targetWidthPx: Int): String {
        val bucket = ((targetWidthPx + 63) / 64) * 64
        return "${docKey}_${docVersion}_${pageIndex}_${bucket}"
    }

    fun getCachedBitmap(docKey: String, docVersion: Int, pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val key = buildCacheKey(docKey, docVersion, pageIndex, targetWidthPx)
        return bitmapCache.get(key)
    }

    fun evictDocument(docKey: String) {
        val prefix = "${docKey}_"
        val snapshot = bitmapCache.snapshot()
        for (key in snapshot.keys) {
            if (key.startsWith(prefix)) {
                bitmapCache.remove(key)
            }
        }
    }

    fun clearAll() {
        bitmapCache.evictAll()
    }

    suspend fun loadDocumentMetadata(uriString: String): List<PdfPageMetadata> = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            openParcelFileDescriptor(uriString)?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pages = mutableListOf<PdfPageMetadata>()
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            pages.add(
                                PdfPageMetadata(
                                    pageIndex = i,
                                    widthPoints = page.width.coerceAtLeast(1),
                                    heightPoints = page.height.coerceAtLeast(1)
                                )
                            )
                        }
                    }
                    pages
                }
            } ?: emptyList()
        }
    }

    suspend fun getPageCount(uriString: String): Int = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            openParcelFileDescriptor(uriString)?.use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            } ?: 0
        }
    }

    suspend fun renderPage(
        uriString: String,
        docKey: String,
        docVersion: Int,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidthPx.coerceIn(180, 2200)
        val cacheKey = buildCacheKey(docKey, docVersion, pageIndex, clampedWidth)
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        renderMutex.withLock {
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }

            openParcelFileDescriptor(uriString)?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null
                    renderer.openPage(pageIndex).use { page ->
                        val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val renderWidth = clampedWidth
                        val renderHeight = (renderWidth * ratio).roundToInt().coerceIn(180, 3200)

                        val bitmap = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        bitmapCache.put(cacheKey, bitmap)
                        bitmap
                    }
                }
            }
        }
    }

    /**
     * Renders a razor-sharp viewport-sized high-DPI tile for a zoomed PDF page region using
     * PdfRenderer.Page.render(bitmap, null, transformMatrix, RENDER_MODE_FOR_DISPLAY).
     * Capped at max 2400px on the longest edge to prevent OutOfMemoryError.
     */
    suspend fun renderZoomedTile(
        uriString: String,
        pageIndex: Int,
        regionLeft: Float,
        regionTop: Float,
        regionRight: Float,
        regionBottom: Float,
        targetWidthPx: Int,
        targetHeightPx: Int
    ): PdfHighDpiTile? = withContext(Dispatchers.IO) {
        val left = regionLeft.coerceIn(0f, 0.95f)
        val top = regionTop.coerceIn(0f, 0.95f)
        val right = regionRight.coerceIn(left + 0.04f, 1f)
        val bottom = regionBottom.coerceIn(top + 0.04f, 1f)

        val maxEdge = 2400f
        var outW = targetWidthPx.coerceAtLeast(64).toFloat()
        var outH = targetHeightPx.coerceAtLeast(64).toFloat()
        val longest = max(outW, outH)
        if (longest > maxEdge) {
            val downscale = maxEdge / longest
            outW *= downscale
            outH *= downscale
        }
        val bmpW = outW.roundToInt().coerceIn(64, 2400)
        val bmpH = outH.roundToInt().coerceIn(64, 2400)

        renderMutex.withLock {
            openParcelFileDescriptor(uriString)?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null
                    renderer.openPage(pageIndex).use { page ->
                        val spanX = (right - left).coerceAtLeast(0.04f)
                        val spanY = (bottom - top).coerceAtLeast(0.04f)
                        val fullScaledW = bmpW.toFloat() / spanX
                        val fullScaledH = bmpH.toFloat() / spanY

                        val sx = fullScaledW / page.width.coerceAtLeast(1).toFloat()
                        val sy = fullScaledH / page.height.coerceAtLeast(1).toFloat()
                        val tx = -left * fullScaledW
                        val ty = -top * fullScaledH

                        val matrix = android.graphics.Matrix().apply {
                            setScale(sx, sy)
                            postTranslate(tx, ty)
                        }

                        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        PdfHighDpiTile(
                            pageIndex = pageIndex,
                            bitmap = bitmap,
                            regionLeft = left,
                            regionTop = top,
                            regionRight = right,
                            regionBottom = bottom
                        )
                    }
                }
            }
        }
    }

    /**
     * Scans a rendered page bitmap to detect non-white content boundaries for Auto-Trim Margins.
     */
    suspend fun detectAutoTrimBounds(
        uriString: String,
        docKey: String,
        docVersion: Int,
        pageIndex: Int
    ): NormalizedCropRect = withContext(Dispatchers.IO) {
        val bitmap = renderPage(
            uriString = uriString,
            docKey = docKey,
            docVersion = docVersion,
            pageIndex = pageIndex,
            targetWidthPx = 420
        ) ?: return@withContext NormalizedCropRect()

        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0
        var foundContent = false

        val threshold = 244 // treat near-white pixels as blank margin
        for (y in 0 until h step 2) {
            val rowOffset = y * w
            for (x in 0 until w step 2) {
                val color = pixels[rowOffset + x]
                val r = (color shr 16) and 0xFF
                val g = (color shr 8) and 0xFF
                val b = color and 0xFF
                if (r < threshold || g < threshold || b < threshold) {
                    foundContent = true
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (!foundContent || maxX <= minX || maxY <= minY) {
            return@withContext NormalizedCropRect()
        }

        // Add subtle 2% breathing margin around detected content
        val pad = 0.02f
        val left = ((minX.toFloat() / w) - pad).coerceIn(0f, 0.45f)
        val top = ((minY.toFloat() / h) - pad).coerceIn(0f, 0.45f)
        val right = ((maxX.toFloat() / w) + pad).coerceIn(left + 0.1f, 1f)
        val bottom = ((maxY.toFloat() / h) + pad).coerceIn(top + 0.1f, 1f)

        NormalizedCropRect(
            left = left,
            top = top,
            right = right,
            bottom = bottom
        )
    }

    private fun openParcelFileDescriptor(uriString: String): ParcelFileDescriptor? {
        return try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file" || uri.scheme == null) {
                val path = uri.path ?: uriString
                val file = File(path)
                if (file.exists()) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                } else null
            } else {
                context.contentResolver.openFileDescriptor(uri, "r")
            }
        } catch (_: Exception) {
            null
        }
    }
}
