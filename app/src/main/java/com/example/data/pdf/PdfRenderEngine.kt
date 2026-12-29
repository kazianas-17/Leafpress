package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.domain.model.NormalizedCropRect
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class PdfPageMetadata(
    val pageIndex: Int,
    val widthPoints: Int,
    val heightPoints: Int
) {
    val aspectRatio: Float
        get() = if (heightPoints > 0) widthPoints.toFloat() / heightPoints.toFloat() else 0.707f
}

/**
 * Full-DPI overscan tile rendered for a normalized page-space rectangle `[0f..1f]` on a PDF page.
 * Storing [tilePageRect] and [tileScale] allows live GPU projection during pan/zoom with zero flash.
 */
data class PdfViewportTile(
    val pageIndex: Int,
    val tilePageRect: RectF,
    val tileScale: Float,
    val bitmap: Bitmap
)

/**
 * Computes the memory-aware LruCache budget (~1/8th of Runtime.getRuntime().maxMemory(), in KB).
 */
internal fun computePdfCacheSizeKb(maxMemoryBytes: Long = Runtime.getRuntime().maxMemory()): Int {
    val maxKb = (maxMemoryBytes / 1024L).coerceAtLeast(8L * 1024L)
    return (maxKb / 8L).toInt().coerceIn(16 * 1024, 48 * 1024)
}

/**
 * Bounded, thread-safe ARGB_8888 BitmapPool to minimize GC allocations during rapid scrolling
 * and zoomed tile rendering on low-end devices.
 *
 * Uses an optional FIFO quarantine buffer for LruCache evictions so Compose/RenderThread finishes
 * any in-flight frame referencing a recently evicted bitmap before its pixels can be reused.
 */
internal class PdfBitmapPool(
    private val maxPoolEntries: Int = 8,
    private val maxPoolBytes: Int = 24 * 1024 * 1024,
    private val quarantineCapacity: Int = 4,
    private val allocator: (width: Int, height: Int) -> Bitmap = { w, h ->
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }
) {
    private val lock = Any()
    private val available = ArrayDeque<Bitmap>()
    private val quarantine = ArrayDeque<Bitmap>()
    private var pooledBytes: Int = 0

    val availableCount: Int
        get() = synchronized(lock) { available.size }

    fun acquire(width: Int, height: Int): Bitmap {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val reused = synchronized(lock) {
            val idx = available.indexOfFirst { bmp ->
                !bmp.isRecycled &&
                    bmp.isMutable &&
                    bmp.config == Bitmap.Config.ARGB_8888 &&
                    bmp.width == safeW &&
                    bmp.height == safeH
            }
            if (idx >= 0) {
                val bmp = available.removeAt(idx)
                pooledBytes = (pooledBytes - safeByteCount(bmp)).coerceAtLeast(0)
                bmp
            } else {
                null
            }
        }
        return if (reused != null) {
            reused.eraseColor(Color.WHITE)
            reused
        } else {
            allocator(safeW, safeH).apply {
                eraseColor(Color.WHITE)
            }
        }
    }

    /**
     * Releases a known-detached mutable ARGB_8888 bitmap (such as a superseded viewport tile)
     * directly into the reusable pool.
     */
    fun release(bitmap: Bitmap) {
        if (bitmap.isRecycled || !bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) return
        val bytes = safeByteCount(bitmap)
        val maxSingleBitmapBytes = maxPoolBytes.coerceAtMost(18 * 1024 * 1024)
        if (bytes <= 0 || bytes > maxSingleBitmapBytes) return
        synchronized(lock) {
            if (available.any { it === bitmap } || quarantine.any { it === bitmap }) return
            insertAvailableLocked(bitmap, bytes)
        }
    }

    /**
     * Stages a bitmap evicted from LruCache through a short FIFO quarantine before making it
     * eligible for reuse, preventing race conditions with frames still being drawn by Compose.
     */
    fun releaseAfterQuarantine(bitmap: Bitmap) {
        if (bitmap.isRecycled || !bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) return
        val bytes = safeByteCount(bitmap)
        val maxSingleBitmapBytes = maxPoolBytes.coerceAtMost(18 * 1024 * 1024)
        if (bytes <= 0 || bytes > maxSingleBitmapBytes) return
        synchronized(lock) {
            if (available.any { it === bitmap } || quarantine.any { it === bitmap }) return
            quarantine.addLast(bitmap)
            while (quarantine.size > quarantineCapacity) {
                val matured = quarantine.removeFirst()
                if (!matured.isRecycled && matured.isMutable) {
                    insertAvailableLocked(matured, safeByteCount(matured))
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            available.clear()
            quarantine.clear()
            pooledBytes = 0
        }
    }

    private fun insertAvailableLocked(bitmap: Bitmap, bytes: Int) {
        while (available.size >= maxPoolEntries || (pooledBytes + bytes > maxPoolBytes && available.isNotEmpty())) {
            val oldest = available.removeFirst()
            pooledBytes = (pooledBytes - safeByteCount(oldest)).coerceAtLeast(0)
        }
        if (pooledBytes + bytes <= maxPoolBytes) {
            available.addLast(bitmap)
            pooledBytes += bytes
        }
    }

    private fun safeByteCount(bitmap: Bitmap): Int {
        return try {
            bitmap.allocationByteCount.coerceAtLeast(bitmap.width * bitmap.height * 4)
        } catch (_: Throwable) {
            bitmap.width * bitmap.height * 4
        }
    }
}

/**
 * High-performance offline PDF rendering engine backed by Android's native [PdfRenderer].
 *
 * Design guarantees:
 * - All [PdfRenderer] operations (`openPage`, `render`, `close`) run on a dedicated single-thread
 *   coroutine dispatcher guarded by a coroutine [Mutex], ensuring only one [PdfRenderer.Page]
 *   is ever open at a time (closed strictly via `.use {}`) and never blocking the UI thread.
 * - Keeps the active [PdfRenderer] + [ParcelFileDescriptor] open for the current URI so scrolling
 *   and viewport tile renders avoid repeatedly reopening file descriptors.
 * - Memory-aware [LruCache] sized to ~1/8th of max JVM memory for screen-width base page bitmaps.
 * - Reusable [PdfBitmapPool] for ARGB_8888 bitmaps to prevent GC stutter on low-end devices.
 * - Cancellable adjacent-page prefetching (`currentPage - 1`, `currentPage + 1`, `currentPage + 2`).
 * - Full-DPI viewport tile rendering via affine [Matrix] + `destClip` at max zoom (up to 8x)
 *   bounded strictly to screen pixel dimensions.
 */
class PdfRenderEngine(private val context: Context) : Closeable {

    private val renderExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "leafpress-pdf-render").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }
    private val renderDispatcher: CoroutineDispatcher = renderExecutor.asCoroutineDispatcher()
    private val renderMutex = Mutex()

    // Active PdfRenderer session — accessed ONLY while holding renderMutex on renderDispatcher
    private var openUriString: String? = null
    private var openPfd: ParcelFileDescriptor? = null
    private var openRenderer: PdfRenderer? = null
    private val invalidateActiveRenderer = AtomicBoolean(false)
    private val isClosed = AtomicBoolean(false)

    // Adjacent-page prefetch job — cancelled immediately on fast scroll
    private val prefetchLock = Any()
    private var prefetchJob: Job? = null

    private val cacheSizeKb: Int = computePdfCacheSizeKb()

    private val bitmapPool = PdfBitmapPool(
        maxPoolEntries = 8,
        maxPoolBytes = ((Runtime.getRuntime().maxMemory() / 12L)
            .coerceIn(16L * 1024L * 1024L, 32L * 1024L * 1024L)).toInt()
    )

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (evicted && newValue == null) {
                bitmapPool.releaseAfterQuarantine(oldValue)
            }
        }
    }

    private fun buildCacheKey(docKey: String, docVersion: Int, pageIndex: Int, targetWidthPx: Int): String {
        val bucket = ((targetWidthPx + 63) / 64) * 64
        return "${docKey}_${docVersion}_${pageIndex}_${bucket}"
    }

    fun getCachedBitmap(docKey: String, docVersion: Int, pageIndex: Int, targetWidthPx: Int): Bitmap? {
        val key = buildCacheKey(docKey, docVersion, pageIndex, targetWidthPx)
        return bitmapCache.get(key)?.takeUnless { it.isRecycled }
    }

    fun evictDocument(docKey: String) {
        cancelPrefetch()
        invalidateActiveRenderer.set(true)
        val prefix = "${docKey}_"
        val snapshot = bitmapCache.snapshot()
        for (key in snapshot.keys) {
            if (key.startsWith(prefix)) {
                bitmapCache.remove(key)
            }
        }
    }

    fun clearAll() {
        cancelPrefetch()
        invalidateActiveRenderer.set(true)
        bitmapCache.evictAll()
        bitmapPool.clear()
    }

    fun cancelPrefetch() {
        synchronized(prefetchLock) {
            prefetchJob?.cancel()
            prefetchJob = null
        }
    }

    /**
     * Immediately cancels any in-flight prefetch and warms adjacent pages
     * (`currentPage + 1`, `currentPage - 1`, `currentPage + 2`) in the background.
     */
    fun prefetchAdjacentPages(
        scope: CoroutineScope,
        uriString: String,
        docKey: String,
        docVersion: Int,
        currentPage: Int,
        pageCount: Int,
        targetWidthPx: Int
    ) {
        if (pageCount <= 1 || targetWidthPx <= 0) {
            cancelPrefetch()
            return
        }
        val clampedWidth = targetWidthPx.coerceIn(180, 1600)
        val targets = listOf(currentPage + 1, currentPage - 1, currentPage + 2)
            .filter { it in 0 until pageCount }
            .distinct()

        synchronized(prefetchLock) {
            prefetchJob?.cancel()
            prefetchJob = scope.launch(renderDispatcher) {
                for (pageIndex in targets) {
                    ensureActive()
                    val cacheKey = buildCacheKey(docKey, docVersion, pageIndex, clampedWidth)
                    val existing = bitmapCache.get(cacheKey)
                    if (existing != null && !existing.isRecycled) continue
                    renderPage(
                        uriString = uriString,
                        docKey = docKey,
                        docVersion = docVersion,
                        pageIndex = pageIndex,
                        targetWidthPx = clampedWidth
                    )
                }
            }
        }
    }

    /**
     * Returns a detached high-DPI tile bitmap back to the reusable [PdfBitmapPool].
     */
    fun releaseTileBitmap(bitmap: Bitmap) {
        bitmapPool.release(bitmap)
    }

    suspend fun loadDocumentMetadata(uriString: String): List<PdfPageMetadata> = withContext(renderDispatcher) {
        if (isClosed.get()) return@withContext emptyList()
        renderMutex.withLock {
            if (isClosed.get()) return@withLock emptyList()
            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock emptyList()
            val pages = ArrayList<PdfPageMetadata>(renderer.pageCount)
            try {
                for (i in 0 until renderer.pageCount) {
                    if (isClosed.get()) return@withLock emptyList()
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
            } catch (_: IllegalStateException) {
                return@withLock emptyList()
            }
            pages
        }
    }

    suspend fun getPageCount(uriString: String): Int = withContext(renderDispatcher) {
        if (isClosed.get()) return@withContext 0
        renderMutex.withLock {
            if (isClosed.get()) return@withLock 0
            try {
                getOrOpenRendererLocked(uriString)?.pageCount ?: 0
            } catch (_: IllegalStateException) {
                0
            }
        }
    }

    /**
     * Private directory inside app `cacheDir` holding temporary copies of encrypted/unlocked PDFs
     * during active viewing sessions. Cleaned up automatically when the viewer closes.
     */
    fun unlockedTempDir(): File = File(context.cacheDir, "pdf_unlocked_tmp").apply { mkdirs() }

    /**
     * Copies a readable `content://` or `file://` URI into a private temp file inside app cacheDir
     * so native encryption checks and unlocking can run against a filesystem path.
     */
    suspend fun copyUriToTempPdf(uriString: String, prefix: String = "enc_"): File? =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                val outFile = File.createTempFile(prefix, ".pdf", unlockedTempDir())
                val inputStream = if (uri.scheme == "file" || uri.scheme == null) {
                    val f = File(uri.path ?: uriString)
                    if (!f.exists()) {
                        outFile.delete()
                        return@runCatching null
                    }
                    f.inputStream()
                } else {
                    context.contentResolver.openInputStream(uri) ?: run {
                        outFile.delete()
                        return@runCatching null
                    }
                }
                inputStream.use { input ->
                    outFile.outputStream().use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                }
                if (outFile.length() == 0L) {
                    outFile.delete()
                    null
                } else {
                    outFile
                }
            }.getOrNull()
        }

    /**
     * Checks whether [PdfRenderer] throws [SecurityException] when opening [uriString].
     */
    suspend fun isPdfPasswordProtected(uriString: String): Boolean = withContext(renderDispatcher) {
        renderMutex.withLock {
            val pfd = openParcelFileDescriptor(uriString) ?: return@withLock false
            var renderer: PdfRenderer? = null
            try {
                renderer = PdfRenderer(pfd)
                false
            } catch (_: SecurityException) {
                true
            } catch (_: Exception) {
                false
            } finally {
                try {
                    renderer?.close()
                } catch (_: Exception) {
                }
                try {
                    pfd.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Renders a screen-width base page bitmap (ARGB_8888) and caches it in the memory-aware LruCache.
     */
    suspend fun renderPage(
        uriString: String,
        docKey: String,
        docVersion: Int,
        pageIndex: Int,
        targetWidthPx: Int
    ): Bitmap? = withContext(renderDispatcher) {
        if (isClosed.get()) return@withContext null
        val clampedWidth = targetWidthPx.coerceIn(180, 1600)
        val cacheKey = buildCacheKey(docKey, docVersion, pageIndex, clampedWidth)
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        renderMutex.withLock {
            if (isClosed.get()) return@withLock null
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }

            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null

            try {
                renderer.openPage(pageIndex).use { page ->
                    val aspectRatio = page.width.coerceAtLeast(1).toFloat() /
                        page.height.coerceAtLeast(1).toFloat()
                    var renderWidth = clampedWidth
                    var renderHeight = (renderWidth / aspectRatio).roundToInt().coerceAtLeast(180)
                    val maxHeightPx = 3200
                    if (renderHeight > maxHeightPx) {
                        renderHeight = maxHeightPx
                        renderWidth = (renderHeight * aspectRatio).roundToInt().coerceAtLeast(180)
                    }

                    val bitmap = bitmapPool.acquire(renderWidth, renderHeight)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    bitmapCache.put(cacheKey, bitmap)
                    bitmap
                }
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    /**
     * Renders a normalized page-space region [tilePageRect] (`[0f..1f]` on the PDF page) into an
     * ARGB_8888 tile bitmap capped safely at 2048px on the longest side.
     *
     * Computes the affine [Matrix] directly from PDF page points (`srcLeftPts..srcRightPts`,
     * `srcTopPts..srcBottomPts`) -> `(0..safeW, 0..safeH)` via `postTranslate(-srcLeftPts, -srcTopPts)`
     * followed by `postScale(scaleX, scaleY)` so extreme zoom levels up to 800% (8x) remain
     * razor-sharp with zero integer overflow or skipped renders.
     */
    suspend fun renderViewportTile(
        uriString: String,
        pageIndex: Int,
        tilePageRect: RectF,
        tileScale: Float,
        bitmapWidthPx: Int,
        bitmapHeightPx: Int
    ): PdfViewportTile? = withContext(renderDispatcher) {
        if (isClosed.get() || tileScale <= 1.0f || bitmapWidthPx < 1 || bitmapHeightPx < 1) {
            return@withContext null
        }

        val normLeft = tilePageRect.left.coerceIn(0f, 1f)
        val normTop = tilePageRect.top.coerceIn(0f, 1f)
        val normRight = tilePageRect.right.coerceIn(normLeft, 1f)
        val normBottom = tilePageRect.bottom.coerceIn(normTop, 1f)
        val normW = normRight - normLeft
        val normH = normBottom - normTop
        if (normW <= 0.0001f || normH <= 0.0001f) return@withContext null

        var safeW = bitmapWidthPx.coerceIn(1, MAX_TILE_DIMENSION_PX)
        var safeH = bitmapHeightPx.coerceIn(1, MAX_TILE_DIMENSION_PX)
        // Enforce strict ~8 MB memory cap on single zoomed viewport tile bitmaps
        val requestedBytes = safeW.toLong() * safeH.toLong() * 4L
        if (requestedBytes > MAX_TILE_BYTES) {
            val downscale = kotlin.math.sqrt(MAX_TILE_BYTES.toDouble() / requestedBytes.toDouble()).toFloat()
            safeW = (safeW * downscale).roundToInt().coerceIn(2, MAX_TILE_DIMENSION_PX)
            safeH = (safeH * downscale).roundToInt().coerceIn(2, MAX_TILE_DIMENSION_PX)
        }

        renderMutex.withLock {
            if (isClosed.get()) return@withLock null
            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null

            try {
                renderer.openPage(pageIndex).use { page ->
                    val pageW = page.width.coerceAtLeast(1).toFloat()
                    val pageH = page.height.coerceAtLeast(1).toFloat()

                    val srcLeftPts = normLeft * pageW
                    val srcTopPts = normTop * pageH
                    val srcWidthPts = normW * pageW
                    val srcHeightPts = normH * pageH
                    if (srcWidthPts <= 0.0005f || srcHeightPts <= 0.0005f) return@withLock null

                    val scaleX = safeW.toFloat() / srcWidthPts
                    val scaleY = safeH.toFloat() / srcHeightPts
                    if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f) {
                        return@withLock null
                    }

                    // Scale from PDF points to full zoomed pixel size, then translate by (-tileLeftPx, -tileTopPx)
                    val tileLeftPx = srcLeftPts * scaleX
                    val tileTopPx = srcTopPts * scaleY
                    val transformMatrix = Matrix().apply {
                        postScale(scaleX, scaleY)
                        postTranslate(-tileLeftPx, -tileTopPx)
                    }

                    val tileBitmap = bitmapPool.acquire(safeW, safeH)
                    val canvas = Canvas(tileBitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(
                        tileBitmap,
                        null,
                        transformMatrix,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                    )

                    PdfViewportTile(
                        pageIndex = pageIndex,
                        tilePageRect = RectF(normLeft, normTop, normRight, normBottom),
                        tileScale = tileScale,
                        bitmap = tileBitmap
                    )
                }
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    /**
     * Renders a single fixed-grid pyramid tile with a [bleedPx] bleed gutter (default 8px)
     * around `(tileX, tileY, tileW, tileH)` in virtual `(fullW x fullH)` page coordinates,
     * then crops cleanly back to `(tileW x tileH)` and recycles the padded buffer so glyphs
     * and Bangla conjuncts straddling tile edges are never clipped.
     */
    suspend fun renderPyramidTile(
        uriString: String,
        pageIndex: Int,
        fullW: Int,
        fullH: Int,
        tileX: Int,
        tileY: Int,
        tileW: Int,
        tileH: Int,
        bleedPx: Int = DEFAULT_TILE_BLEED_PX
    ): Bitmap? = withContext(renderDispatcher) {
        if (isClosed.get() || fullW < 1 || fullH < 1 || tileW < 1 || tileH < 1) {
            return@withContext null
        }
        val safeBleed = bleedPx.coerceIn(0, 32)
        val paddedW = tileW + safeBleed * 2
        val paddedH = tileH + safeBleed * 2

        renderMutex.withLock {
            if (isClosed.get()) return@withLock null
            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null

            var paddedBitmap: Bitmap? = null
            try {
                renderer.openPage(pageIndex).use { page ->
                    val pageW = page.width.coerceAtLeast(1).toFloat()
                    val pageH = page.height.coerceAtLeast(1).toFloat()

                    val padded = Bitmap.createBitmap(paddedW, paddedH, Bitmap.Config.ARGB_8888)
                    paddedBitmap = padded
                    padded.eraseColor(Color.WHITE)

                    val matrix = Matrix().apply {
                        postScale(fullW.toFloat() / pageW, fullH.toFloat() / pageH)
                        postTranslate((-tileX + safeBleed).toFloat(), (-tileY + safeBleed).toFloat())
                    }
                    page.render(padded, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                    val cleanTile = Bitmap.createBitmap(padded, safeBleed, safeBleed, tileW, tileH)
                    padded.recycle()
                    paddedBitmap = null
                    cleanTile
                }
            } catch (_: Throwable) {
                paddedBitmap?.recycle()
                null
            }
        }
    }

    companion object {
        const val MAX_TILE_DIMENSION_PX = 2048
        const val DEFAULT_TILE_BLEED_PX = 8
        private const val MAX_TILE_BYTES = 8L * 1024L * 1024L
    }

    /**
     * Scans a rendered page bitmap to detect non-white content boundaries for Auto-Trim Margins.
     */
    suspend fun detectAutoTrimBounds(
        uriString: String,
        docKey: String,
        docVersion: Int,
        pageIndex: Int
    ): NormalizedCropRect = withContext(renderDispatcher) {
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

    override fun close() {
        if (!isClosed.compareAndSet(false, true)) return
        cancelPrefetch()
        try {
            renderExecutor.execute {
                closeActiveRendererLocked()
            }
        } catch (_: Exception) {
        }
        renderExecutor.shutdown()
    }

    private fun getOrOpenRendererLocked(uriString: String): PdfRenderer? {
        if (isClosed.get()) return null
        if (invalidateActiveRenderer.compareAndSet(true, false)) {
            closeActiveRendererLocked()
        }
        if (openUriString == uriString && openRenderer != null) {
            return openRenderer
        }
        closeActiveRendererLocked()
        val pfd = openParcelFileDescriptor(uriString) ?: return null
        return try {
            val renderer = PdfRenderer(pfd)
            openUriString = uriString
            openPfd = pfd
            openRenderer = renderer
            renderer
        } catch (_: Exception) {
            try {
                pfd.close()
            } catch (_: Exception) {
            }
            null
        }
    }

    private fun closeActiveRendererLocked() {
        try {
            openRenderer?.close()
        } catch (_: Exception) {
        }
        try {
            openPfd?.close()
        } catch (_: Exception) {
        }
        openRenderer = null
        openPfd = null
        openUriString = null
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
