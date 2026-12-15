package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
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
 * Full-DPI viewport tile rendered strictly for the visible zoomed region of a PDF page.
 */
data class PdfViewportTile(
    val pageIndex: Int,
    val screenLeftPx: Float,
    val screenTopPx: Float,
    val widthPx: Int,
    val heightPx: Int,
    val bitmap: Bitmap
)

/**
 * Computes the memory-aware LruCache budget (~1/8th of Runtime.getRuntime().maxMemory(), in KB).
 */
internal fun computePdfCacheSizeKb(maxMemoryBytes: Long = Runtime.getRuntime().maxMemory()): Int {
    val maxKb = (maxMemoryBytes / 1024L).coerceAtLeast(8L * 1024L)
    return (maxKb / 8L).toInt().coerceAtLeast(8 * 1024)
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
        if (bytes <= 0 || bytes > maxPoolBytes / 2) return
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
        if (bytes <= 0 || bytes > maxPoolBytes / 2) return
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

    // Adjacent-page prefetch job — cancelled immediately on fast scroll
    private val prefetchLock = Any()
    private var prefetchJob: Job? = null

    private val cacheSizeKb: Int = computePdfCacheSizeKb()

    private val bitmapPool = PdfBitmapPool(
        maxPoolEntries = 8,
        maxPoolBytes = ((Runtime.getRuntime().maxMemory() / 16L)
            .coerceIn(8L * 1024L * 1024L, 24L * 1024L * 1024L)).toInt()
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
        renderMutex.withLock {
            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock emptyList()
            val pages = ArrayList<PdfPageMetadata>(renderer.pageCount)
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
    }

    suspend fun getPageCount(uriString: String): Int = withContext(renderDispatcher) {
        renderMutex.withLock {
            getOrOpenRendererLocked(uriString)?.pageCount ?: 0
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
        val clampedWidth = targetWidthPx.coerceIn(180, 1800)
        val cacheKey = buildCacheKey(docKey, docVersion, pageIndex, clampedWidth)
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }

        renderMutex.withLock {
            bitmapCache.get(cacheKey)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }

            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null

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
        }
    }

    /**
     * Renders ONLY the currently visible viewport region of a zoomed PDF page at true full screen DPI
     * using an affine [Matrix] and `destClip`.
     *
     * The resulting bitmap is strictly clamped to screen pixel dimensions (`maxViewportWidthPx` x
     * `maxViewportHeightPx`) so memory remains bounded even at 6x-8x zoom.
     */
    suspend fun renderViewportTile(
        uriString: String,
        pageIndex: Int,
        pageBaseWidthPx: Float,
        zoomScale: Float,
        cropOffsetXPx: Float,
        cropOffsetYPx: Float,
        tileWidthPx: Int,
        tileHeightPx: Int,
        screenLeftPx: Float,
        screenTopPx: Float,
        maxViewportWidthPx: Int,
        maxViewportHeightPx: Int
    ): PdfViewportTile? = withContext(renderDispatcher) {
        if (pageBaseWidthPx <= 0f || zoomScale <= 1.0f) return@withContext null
        val safeW = tileWidthPx.coerceIn(1, maxViewportWidthPx.coerceAtLeast(1))
        val safeH = tileHeightPx.coerceIn(1, maxViewportHeightPx.coerceAtLeast(1))

        renderMutex.withLock {
            val renderer = getOrOpenRendererLocked(uriString) ?: return@withLock null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null

            renderer.openPage(pageIndex).use { page ->
                val baseScale = pageBaseWidthPx / page.width.coerceAtLeast(1).toFloat()
                val totalScale = baseScale * zoomScale

                val transformMatrix = Matrix().apply {
                    setScale(totalScale, totalScale)
                    postTranslate(-cropOffsetXPx, -cropOffsetYPx)
                }
                val destClip = Rect(0, 0, safeW, safeH)

                val tileBitmap = bitmapPool.acquire(safeW, safeH)
                val canvas = Canvas(tileBitmap)
                canvas.drawColor(Color.WHITE)
                page.render(
                    tileBitmap,
                    destClip,
                    transformMatrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )

                PdfViewportTile(
                    pageIndex = pageIndex,
                    screenLeftPx = screenLeftPx,
                    screenTopPx = screenTopPx,
                    widthPx = safeW,
                    heightPx = safeH,
                    bitmap = tileBitmap
                )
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
        cancelPrefetch()
        renderExecutor.execute {
            closeActiveRendererLocked()
        }
        renderExecutor.shutdown()
    }

    private fun getOrOpenRendererLocked(uriString: String): PdfRenderer? {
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
