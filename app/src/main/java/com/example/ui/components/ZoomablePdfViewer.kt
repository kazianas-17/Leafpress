package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.PdfViewportTile
import com.leafpress.app.engine.PdfLinkTarget
import com.leafpress.app.engine.PdfPageLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val TILE_SIZE_PX = 512

private fun zoomToTier(zoom: Float): Int = when {
    zoom <= 1.35f -> 1
    zoom <= 2.35f -> 2
    zoom <= 4.25f -> 4
    else -> 6
}

private data class PdfTileKey(
    val pageIndex: Int,
    val tier: Int,
    val col: Int,
    val row: Int
)

private data class TileRenderCandidate(
    val key: PdfTileKey,
    val tileX: Int,
    val tileY: Int,
    val tileW: Int,
    val tileH: Int,
    val fullW: Float,
    val fullH: Float,
    val tier: Int,
    val isPrefetch: Boolean,
    val distanceSqToCenter: Float
)

private data class TileViewportSnapshot(
    val tier: Int,
    val zoom: Float,
    val pan: Offset,
    val scrollSignature: Long,
    val viewportSize: IntSize
)

/**
 * Shared, high-performance Zoomable PDF Viewer used by:
 * - QuickPreviewActivity
 * - PdfViewerScreen (Studio Viewer + Editor)
 * - PdfBookReaderScreen (Books Sanctuary Reader)
 * - DocxViewerScreen (Native Word -> PDF Viewer)
 *
 * Key guarantees:
 * 1. Centralized visible-first priority base-page render scheduler driven by `LazyListState.layoutInfo`.
 * 2. Persistent fixed-grid 512px tile pyramid cache (tiers 1/2/4/6, ~48–56 MB LRU). Tiles live
 *    inside each page's own coordinate space and are NEVER cleared or hidden on touch, tap, or pan.
 *    During tier transitions, cached tiles from the previous/closest tier draw underneath until
 *    the new tier's blocks pop in seamlessly with a 0.5px overlap.
 * 3. Progressive visible-block rendering starts within ~45ms of movement and prefetches a 1-tile
 *    margin around the viewport once all visible blocks are cached.
 * 4. Distraction-free chrome coupling: both the floating bottom page pill and the right-edge
 *    fast-scrub handle hide cleanly with [showControls] (briefly peeking on scroll for 1.5s),
 *    with the scrub handle fading fully to 0f opacity and disabling touch interception when idle.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZoomablePdfViewer(
    docKey: String,
    documentVersion: Int,
    pages: List<PdfPageMetadata>,
    renderPage: suspend (pageIndex: Int, targetWidthPx: Int) -> Bitmap?,
    modifier: Modifier = Modifier,
    showControls: Boolean = true,
    renderViewportTile: (suspend (
        pageIndex: Int,
        tilePageRect: RectF,
        tileScale: Float,
        bitmapWidthPx: Int,
        bitmapHeightPx: Int
    ) -> PdfViewportTile?)? = null,
    onReleaseTileBitmap: (Bitmap) -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    onPrefetchAdjacent: (currentPage: Int, targetWidthPx: Int) -> Unit = { _, _ -> },
    suppressTileForPage: (pageIndex: Int) -> Boolean = { false },
    enableFastScroller: Boolean = true,
    listState: LazyListState = rememberLazyListState(),
    topContentPadding: Dp = 76.dp,
    bottomContentPadding: Dp = 64.dp,
    bottomPillPadding: Dp = 16.dp,
    pageColorFilter: ColorFilter? = null,
    pagePlaceholderBackground: Color = Color.White,
    gesturesDisabled: Boolean = false,
    disableTapGestures: Boolean = false,
    listTestTag: String = "zoomable_pdf_list",
    pagePillTestTag: String = "pdf_page_indicator_pill",
    onCurrentPageChanged: (Int) -> Unit = {},
    onLoadPageLinks: (suspend (pageIndex: Int) -> List<PdfPageLink>)? = null,
    onExternalLinkClick: ((String) -> Unit)? = null,
    onInternalPageJump: ((targetPage: Int, previousPage: Int) -> Unit)? = null,
    onSingleTap: (() -> Unit)? = null,
    pageOverlay: @Composable BoxScope.(pageMeta: PdfPageMetadata, pageWidthPx: Float, pageHeightPx: Float) -> Unit = { _, _, _ -> }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // Live viewer dimensions updated automatically on portrait <-> landscape rotation
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var zoomScale by remember(docKey) { mutableFloatStateOf(PdfZoomMath.MIN_SCALE) }
    var panOffset by remember(docKey) { mutableStateOf(Offset.Zero) }
    var showZoomPill by remember(docKey) { mutableStateOf(false) }

    // Persistent fixed-grid tile pyramid state (NEVER cleared on touch/drag/pan)
    val baseViewportWidthInt = viewportSize.width.coerceAtLeast(1)
    val activeTier = zoomToTier(zoomScale)
    var lastRenderedTier by remember(docKey, documentVersion, baseViewportWidthInt) { mutableIntStateOf(1) }
    var previousTier by remember(docKey, documentVersion, baseViewportWidthInt) { mutableIntStateOf(1) }

    LaunchedEffect(activeTier, docKey, documentVersion, baseViewportWidthInt) {
        if (activeTier >= 2 && activeTier != lastRenderedTier) {
            previousTier = lastRenderedTier
            lastRenderedTier = activeTier
        }
    }

    val tileCacheMaxKb = remember {
        minOf(56 * 1024, (Runtime.getRuntime().maxMemory() / 1024L / 6L).toInt())
            .coerceAtLeast(16 * 1024)
    }
    val tileCache = remember(docKey, documentVersion, baseViewportWidthInt) {
        object : LruCache<PdfTileKey, Bitmap>(tileCacheMaxKb) {
            override fun sizeOf(key: PdfTileKey, value: Bitmap): Int {
                return (value.allocationByteCount / 1024).coerceAtLeast(1)
            }
        }
    }
    var tileCacheVersion by remember(docKey, documentVersion, baseViewportWidthInt) {
        mutableIntStateOf(0)
    }

    // Navigation & distraction-free reading chrome state
    var isScrollPeeking by remember(docKey) { mutableStateOf(false) }
    var isScrubbingHandle by remember(docKey) { mutableStateOf(false) }
    var isScrubberOpen by remember(docKey) { mutableStateOf(false) }
    var showJumpDialog by remember(docKey) { mutableStateOf(false) }

    val latestViewportSize by rememberUpdatedState(viewportSize)
    val latestZoom by rememberUpdatedState(zoomScale)
    val latestPan by rememberUpdatedState(panOffset)
    val latestActiveTier by rememberUpdatedState(activeTier)
    val latestDisableTap by rememberUpdatedState(disableTapGestures)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestLoadPageLinks by rememberUpdatedState(onLoadPageLinks)
    val latestOnExternalLink by rememberUpdatedState(onExternalLinkClick)
    val latestOnInternalJump by rememberUpdatedState(onInternalPageJump)
    val latestRenderPage by rememberUpdatedState(renderPage)
    val latestRenderTile by rememberUpdatedState(renderViewportTile)
    val latestReleaseTile by rememberUpdatedState(onReleaseTileBitmap)
    val latestSuppressTile by rememberUpdatedState(suppressTileForPage)

    // Shared Paint for Canvas page + tile drawing (preserves dark/sepia color filter with zero flash)
    val tilePaint = remember(pageColorFilter) {
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            isDither = true
            colorFilter = pageColorFilter?.asAndroidColorFilter()
        }
    }

    // In-memory LRU cache of PDF hyperlink rects per page
    val pageLinksCache = remember(docKey, documentVersion) {
        LruCache<Int, List<PdfPageLink>>(32)
    }

    // Re-clamp pan offset cleanly whenever viewport rotates between portrait and landscape
    LaunchedEffect(viewportSize) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            panOffset = PdfZoomMath.clampOffsetForViewport(panOffset, zoomScale, viewportSize)
        }
    }

    // Temporary zoom percentage reset pill visibility
    LaunchedEffect(zoomScale) {
        if (zoomScale <= 1.02f) {
            panOffset = Offset.Zero
            showZoomPill = false
        } else {
            showZoomPill = true
            delay(1800L)
            showZoomPill = false
        }
    }

    // Sync active page index with the visible item closest to viewport center
    val currentPageIndex by remember(pages.size) {
        derivedStateOf {
            val maxIdx = (pages.size - 1).coerceAtLeast(0)
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) {
                listState.firstVisibleItemIndex.coerceIn(0, maxIdx)
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visible.minByOrNull { item ->
                    val itemCenter = item.offset + item.size / 2
                    abs(itemCenter - viewportCenter)
                }?.index?.coerceIn(0, maxIdx) ?: listState.firstVisibleItemIndex.coerceIn(0, maxIdx)
            }
        }
    }
    val scrollSignature by remember {
        derivedStateOf {
            (listState.firstVisibleItemIndex.toLong() shl 32) or
                (listState.firstVisibleItemScrollOffset.toLong() and 0xFFFFFFFFL)
        }
    }
    val isScrolling by remember {
        derivedStateOf { listState.isScrollInProgress }
    }

    LaunchedEffect(currentPageIndex) {
        onCurrentPageChanged(currentPageIndex)
    }

    // Brief 1.5s scroll peek for bottom page pill and right-edge scrub handle when reading
    LaunchedEffect(isScrolling, isScrubberOpen, isScrubbingHandle) {
        if (isScrolling || isScrubberOpen || isScrubbingHandle) {
            isScrollPeeking = true
        } else if (isScrollPeeking) {
            delay(1500L)
            isScrollPeeking = false
        }
    }

    // Dismiss expanded scrubber card immediately whenever top bar hides
    LaunchedEffect(showControls) {
        if (!showControls) {
            isScrubberOpen = false
        }
    }

    val viewportWidthPx = viewportSize.width.toFloat().coerceAtLeast(1f)
    val viewportWidthDp = with(density) { viewportSize.width.toDp() }
    val baseRenderWidthPx = remember(viewportSize.width) {
        min(viewportSize.width * 1.5f, 1600f).roundToInt().coerceIn(480, 1600)
    }

    // Centralized visible-first priority render scheduler for base page bitmaps
    val renderedPages = remember(docKey, documentVersion, baseRenderWidthPx) {
        mutableStateMapOf<Int, Bitmap>()
    }
    val visibleIndicesFlow = remember(docKey, documentVersion) {
        MutableStateFlow<List<Int>>(emptyList())
    }

    LaunchedEffect(docKey, documentVersion, listState) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.map { it.index }
        }.collect { indices ->
            visibleIndicesFlow.value = indices
        }
    }

    LaunchedEffect(docKey, documentVersion, baseRenderWidthPx, pages.size, viewportSize.width) {
        if (viewportSize.width <= 0 || pages.isEmpty()) return@LaunchedEffect

        fun needsRender(idx: Int): Boolean {
            if (idx !in pages.indices) return false
            val existing = renderedPages[idx]
            return existing == null || existing.isRecycled
        }

        fun pickNextPriorityPage(visible: List<Int>): Int? {
            val visibleCandidate = visible.firstOrNull { needsRender(it) }
            if (visibleCandidate != null) return visibleCandidate

            if (visible.isNotEmpty()) {
                val firstVis = visible.minOrNull() ?: 0
                val lastVis = visible.maxOrNull() ?: 0
                val prefetchOrder = listOf(lastVis + 1, firstVis - 1)
                return prefetchOrder.firstOrNull { needsRender(it) }
            }

            val startIdx = listState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex)
            return if (needsRender(startIdx)) startIdx else null
        }

        while (true) {
            ensureActive()
            val nextIdx = pickNextPriorityPage(visibleIndicesFlow.value)
            if (nextIdx == null) {
                visibleIndicesFlow.first { latest -> pickNextPriorityPage(latest) != null }
                continue
            }

            val bmp = latestRenderPage(nextIdx, baseRenderWidthPx)
            ensureActive()
            if (bmp != null && !bmp.isRecycled) {
                renderedPages[nextIdx] = bmp

                if (renderedPages.size > 24) {
                    val vis = visibleIndicesFlow.value
                    val anchor = vis.firstOrNull() ?: nextIdx
                    val staleKeys = renderedPages.keys
                        .filter { key -> key !in vis && abs(key - anchor) > 8 }
                        .sortedByDescending { key -> abs(key - anchor) }
                        .take(renderedPages.size - 20)
                    staleKeys.forEach { renderedPages.remove(it) }
                }
            }
        }
    }

    // Preload PDF hyperlinks for currently visible pages
    LaunchedEffect(docKey, documentVersion, currentPageIndex, pages.size, onLoadPageLinks) {
        val loader = latestLoadPageLinks ?: return@LaunchedEffect
        val visibleIndices = listState.layoutInfo.visibleItemsInfo.map { it.index }
            .ifEmpty { listOf(currentPageIndex) }
        for (idx in visibleIndices) {
            if (idx in pages.indices && pageLinksCache.get(idx) == null) {
                val loaded = loader(idx)
                pageLinksCache.put(idx, loaded)
            }
        }
    }

    // Helper: compute next missing visible (or 1-tile margin prefetch) block for the active tier
    fun findNextTileCandidate(snapshot: TileViewportSnapshot): TileRenderCandidate? {
        val tier = snapshot.tier
        val liveViewport = snapshot.viewportSize
        if (tier < 2 || liveViewport.width <= 0 || liveViewport.height <= 0 || pages.isEmpty()) {
            return null
        }

        val liveZoom = snapshot.zoom
        val livePan = snapshot.pan
        val vwPx = liveViewport.width.toFloat().coerceAtLeast(1f)
        val vhPx = liveViewport.height.toFloat().coerceAtLeast(1f)
        val viewportCenterX = vwPx * 0.5f
        val viewportCenterY = vhPx * 0.5f

        val layoutInfo = listState.layoutInfo
        val viewportStartOffset = layoutInfo.viewportStartOffset

        val visibleCandidates = ArrayList<TileRenderCandidate>()
        val prefetchCandidates = ArrayList<TileRenderCandidate>()

        for (itemInfo in layoutInfo.visibleItemsInfo) {
            val pageIdx = itemInfo.index
            if (pageIdx !in pages.indices) continue
            if (latestSuppressTile(pageIdx)) continue

            val pageMeta = pages[pageIdx]
            val pageWidthPt = pageMeta.widthPoints.coerceAtLeast(1).toFloat()
            val pageHeightPt = pageMeta.heightPoints.coerceAtLeast(1).toFloat()
            val baseHeightPx = vwPx * (pageHeightPt / pageWidthPt)
            val itemTopPx = (itemInfo.offset - viewportStartOffset).toFloat()

            val pageScreenLeft = livePan.x
            val pageScreenTop = itemTopPx * liveZoom + livePan.y
            val scaledPageW = vwPx * liveZoom
            val scaledPageH = baseHeightPx * liveZoom
            val pageScreenRight = pageScreenLeft + scaledPageW
            val pageScreenBottom = pageScreenTop + scaledPageH

            val visScreenLeft = max(0f, pageScreenLeft)
            val visScreenTop = max(0f, pageScreenTop)
            val visScreenRight = min(vwPx, pageScreenRight)
            val visScreenBottom = min(vhPx, pageScreenBottom)
            if (visScreenRight - visScreenLeft < 1f || visScreenBottom - visScreenTop < 1f) continue

            val fullW = (vwPx * tier).coerceAtLeast(1f)
            val fullH = (fullW * (pageHeightPt / pageWidthPt)).coerceAtLeast(1f)
            val fullWInt = ceil(fullW).toInt().coerceAtLeast(1)
            val fullHInt = ceil(fullH).toInt().coerceAtLeast(1)
            val numCols = ceil(fullW / TILE_SIZE_PX).toInt().coerceAtLeast(1)
            val numRows = ceil(fullH / TILE_SIZE_PX).toInt().coerceAtLeast(1)

            val normLeft = ((visScreenLeft - pageScreenLeft) / scaledPageW).coerceIn(0f, 1f)
            val normTop = ((visScreenTop - pageScreenTop) / scaledPageH).coerceIn(0f, 1f)
            val normRight = ((visScreenRight - pageScreenLeft) / scaledPageW).coerceIn(normLeft, 1f)
            val normBottom = ((visScreenBottom - pageScreenTop) / scaledPageH).coerceIn(normTop, 1f)

            val visMinCol = floor((normLeft * fullW) / TILE_SIZE_PX).toInt().coerceIn(0, numCols - 1)
            val visMaxCol = floor((normRight * fullW - 0.001f).coerceAtLeast(0f) / TILE_SIZE_PX).toInt().coerceIn(visMinCol, numCols - 1)
            val visMinRow = floor((normTop * fullH) / TILE_SIZE_PX).toInt().coerceIn(0, numRows - 1)
            val visMaxRow = floor((normBottom * fullH - 0.001f).coerceAtLeast(0f) / TILE_SIZE_PX).toInt().coerceIn(visMinRow, numRows - 1)

            val pfMinCol = (visMinCol - 1).coerceAtLeast(0)
            val pfMaxCol = (visMaxCol + 1).coerceAtMost(numCols - 1)
            val pfMinRow = (visMinRow - 1).coerceAtLeast(0)
            val pfMaxRow = (visMaxRow + 1).coerceAtMost(numRows - 1)

            for (row in pfMinRow..pfMaxRow) {
                for (col in pfMinCol..pfMaxCol) {
                    val key = PdfTileKey(pageIndex = pageIdx, tier = tier, col = col, row = row)
                    val existing = tileCache.get(key)
                    if (existing != null && !existing.isRecycled) continue

                    val tileX = col * TILE_SIZE_PX
                    val tileY = row * TILE_SIZE_PX
                    val tw = min(TILE_SIZE_PX, fullWInt - tileX).coerceAtLeast(1)
                    val th = min(TILE_SIZE_PX, fullHInt - tileY).coerceAtLeast(1)

                    val tileCenterScreenX = pageScreenLeft + ((tileX + tw * 0.5f) / fullW) * scaledPageW
                    val tileCenterScreenY = pageScreenTop + ((tileY + th * 0.5f) / fullH) * scaledPageH
                    val dx = tileCenterScreenX - viewportCenterX
                    val dy = tileCenterScreenY - viewportCenterY
                    val distSq = dx * dx + dy * dy

                    val isVisible = row in visMinRow..visMaxRow && col in visMinCol..visMaxCol
                    val candidate = TileRenderCandidate(
                        key = key,
                        tileX = tileX,
                        tileY = tileY,
                        tileW = tw,
                        tileH = th,
                        fullW = fullW,
                        fullH = fullH,
                        tier = tier,
                        isPrefetch = !isVisible,
                        distanceSqToCenter = distSq
                    )
                    if (isVisible) {
                        visibleCandidates.add(candidate)
                    } else {
                        prefetchCandidates.add(candidate)
                    }
                }
            }
        }

        if (visibleCandidates.isNotEmpty()) {
            return visibleCandidates.minWithOrNull(
                compareBy<TileRenderCandidate> { it.distanceSqToCenter }
                    .thenBy { it.key.row }
                    .thenBy { it.key.col }
            )
        }
        return prefetchCandidates.minWithOrNull(
            compareBy<TileRenderCandidate> { it.distanceSqToCenter }
                .thenBy { it.key.row }
                .thenBy { it.key.col }
        )
    }

    // Track live viewport state for progressive block-by-block tile rendering (never clears cache!)
    val tileViewportFlow = remember(docKey, documentVersion, baseViewportWidthInt) {
        MutableStateFlow(
            TileViewportSnapshot(
                tier = activeTier,
                zoom = zoomScale,
                pan = panOffset,
                scrollSignature = scrollSignature,
                viewportSize = viewportSize
            )
        )
    }

    LaunchedEffect(activeTier, zoomScale, panOffset, scrollSignature, viewportSize) {
        tileViewportFlow.value = TileViewportSnapshot(
            tier = activeTier,
            zoom = zoomScale,
            pan = panOffset,
            scrollSignature = scrollSignature,
            viewportSize = viewportSize
        )
    }

    // Progressive visible-block tile scheduler: renders one 512px tile at a time within ~45ms of
    // movement, saves every finished tile into the persistent LruCache, and never clears on pan/touch.
    LaunchedEffect(docKey, documentVersion, baseViewportWidthInt, gesturesDisabled, pages.size) {
        val tileRenderer = latestRenderTile
        if (tileRenderer == null || gesturesDisabled || pages.isEmpty()) return@LaunchedEffect

        var lastProcessedViewportChangeMs = 0L
        while (true) {
            ensureActive()
            val snapshot = tileViewportFlow.value
            val next = if (snapshot.tier >= 2 && snapshot.viewportSize.width > 0) {
                findNextTileCandidate(snapshot)
            } else {
                null
            }

            if (next == null) {
                // Suspend cleanly until user zooms into tier >= 2 or pans/scrolls to uncovered tiles
                tileViewportFlow.first { latest ->
                    latest.tier >= 2 &&
                        latest.viewportSize.width > 0 &&
                        findNextTileCandidate(latest) != null
                }
                // Short ~45ms settle before kicking off newly exposed edge blocks
                delay(45L)
                lastProcessedViewportChangeMs = System.currentTimeMillis()
                continue
            }

            // Re-check gently if we just started moving and a new tile is queued
            val elapsed = System.currentTimeMillis() - lastProcessedViewportChangeMs
            if (elapsed < 0L) {
                delay(45L)
            }

            // Skip if another block already populated this key or tier changed before render started
            if (latestActiveTier != next.tier) continue
            val existing = tileCache.get(next.key)
            if (existing != null && !existing.isRecycled) continue

            val normLeft = (next.tileX / next.fullW).coerceIn(0f, 1f)
            val normTop = (next.tileY / next.fullH).coerceIn(0f, 1f)
            val normRight = ((next.tileX + next.tileW) / next.fullW).coerceIn(normLeft, 1f)
            val normBottom = ((next.tileY + next.tileH) / next.fullH).coerceIn(normTop, 1f)

            var rendered: PdfViewportTile? = null
            try {
                rendered = tileRenderer(
                    next.key.pageIndex,
                    RectF(normLeft, normTop, normRight, normBottom),
                    next.tier.toFloat(),
                    next.tileW,
                    next.tileH
                )
                ensureActive()
                if (rendered != null && !rendered.bitmap.isRecycled) {
                    tileCache.put(next.key, rendered.bitmap)
                    rendered = null
                    tileCacheVersion++
                }
            } catch (cancel: CancellationException) {
                rendered?.let { latestReleaseTile(it.bitmap) }
                throw cancel
            }
        }
    }

    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }
    var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { measured -> viewportSize = measured }
            .clipToBounds()
    ) {
        // Gesture & Zoomable Viewport Layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(gesturesDisabled) {
                    if (gesturesDisabled) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downPos = firstDown.position
                        var totalDragDistance = 0f
                        var isMultiTouch = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break

                            val currentSize = latestViewportSize
                            if (pressed.size >= 2) {
                                isMultiTouch = true
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null

                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)

                                val result = PdfZoomMath.computeFocalZoomStep(
                                    currentScale = latestZoom,
                                    currentOffset = latestPan,
                                    centroid = centroid,
                                    zoomChange = zoomChange,
                                    panChange = panChange,
                                    viewportSize = currentSize,
                                    maxScale = PdfZoomMath.MAX_SCALE
                                )

                                zoomScale = result.scale
                                panOffset = result.offset

                                if (result.scale > 1.01f && abs(result.verticalOverflowPx) > 0.25f) {
                                    val unscaledScroll = -result.verticalOverflowPx / result.scale
                                    scope.launch { listState.scrollBy(unscaledScroll) }
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (!isMultiTouch && latestZoom > 1.02f) {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                totalDragDistance += hypot(delta.x, delta.y)

                                if (totalDragDistance > touchSlop * 0.4f) {
                                    val result = PdfZoomMath.computeFocalZoomStep(
                                        currentScale = latestZoom,
                                        currentOffset = latestPan,
                                        centroid = Offset.Zero,
                                        zoomChange = 1f,
                                        panChange = delta,
                                        viewportSize = currentSize,
                                        maxScale = PdfZoomMath.MAX_SCALE
                                    )
                                    panOffset = result.offset
                                    if (abs(result.verticalOverflowPx) > 0.2f) {
                                        val unscaledScroll = -result.verticalOverflowPx / latestZoom
                                        scope.launch { listState.scrollBy(unscaledScroll) }
                                    }
                                    change.consume()
                                }
                            } else {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                totalDragDistance += hypot(delta.x, delta.y)
                            }
                        }

                        // Reliable single-tap & double-tap detection at any zoom level and orientation
                        if (!isMultiTouch && totalDragDistance < touchSlop && !latestDisableTap) {
                            val now = System.currentTimeMillis()
                            val isDoubleTap = (now - lastTapTimeMs) <= 280L &&
                                hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y) <= touchSlop * 4.5f

                            if (isDoubleTap) {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                lastTapTimeMs = 0L

                                val result = PdfZoomMath.computeDoubleTapZoom(
                                    currentScale = latestZoom,
                                    currentOffset = latestPan,
                                    tapPosition = downPos,
                                    viewportSize = latestViewportSize
                                )
                                zoomScale = result.scale
                                panOffset = result.offset
                            } else {
                                lastTapTimeMs = now
                                lastTapPos = downPos
                                val tapAction = latestOnSingleTap
                                val hasLinks = latestLoadPageLinks != null
                                if (tapAction != null || hasLinks) {
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = scope.launch {
                                        delay(240L)
                                        val handledLink = if (hasLinks && latestViewportSize.width > 0) {
                                            val layoutInfo = listState.layoutInfo
                                            val unscaledX = (downPos.x - latestPan.x) / latestZoom
                                            val unscaledY = (downPos.y - latestPan.y) / latestZoom
                                            val vwPx = latestViewportSize.width.toFloat().coerceAtLeast(1f)
                                            val hitItem = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                                val top = (item.offset - layoutInfo.viewportStartOffset).toFloat()
                                                val bottom = top + item.size.toFloat()
                                                unscaledY in top..bottom
                                            }
                                            if (hitItem != null && hitItem.index in pages.indices) {
                                                val pageIdx = hitItem.index
                                                val top = (hitItem.offset - layoutInfo.viewportStartOffset).toFloat()
                                                val pageMeta = pages[pageIdx]
                                                val pageW = pageMeta.widthPoints.coerceAtLeast(1).toFloat()
                                                val pageH = pageMeta.heightPoints.coerceAtLeast(1).toFloat()
                                                val baseHeightPx = vwPx * (pageH / pageW)
                                                val normX = (unscaledX / vwPx).coerceIn(0f, 1f)
                                                val normY = ((unscaledY - top) / baseHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                                                val links = pageLinksCache.get(pageIdx)
                                                    ?: latestLoadPageLinks?.invoke(pageIdx)?.also {
                                                        pageLinksCache.put(pageIdx, it)
                                                    }.orEmpty()
                                                val hitLink = LinkLauncher.findPdfLinkAt(
                                                    links = links,
                                                    tapX = normX,
                                                    tapY = normY,
                                                    rotationDegrees = 0,
                                                    touchMargin = 0.012f
                                                )
                                                when (val target = hitLink?.target) {
                                                    is PdfLinkTarget.GoToPage -> {
                                                        val prev = currentPageIndex
                                                        val dest = target.pageIndex.coerceIn(0, pages.lastIndex)
                                                        zoomScale = PdfZoomMath.MIN_SCALE
                                                        panOffset = Offset.Zero
                                                        isScrollPeeking = true
                                                        listState.animateScrollToItem(dest)
                                                        latestOnInternalJump?.invoke(dest, prev)
                                                        true
                                                    }
                                                    is PdfLinkTarget.Uri -> {
                                                        latestOnExternalLink?.invoke(target.url)
                                                        true
                                                    }
                                                    null -> false
                                                }
                                            } else {
                                                false
                                            }
                                        } else {
                                            false
                                        }
                                        if (!handledLink) {
                                            tapAction?.invoke()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            if (viewportSize.width > 0) {
                // Base 1x LazyColumn scaled uniformly from TransformOrigin(0f, 0f) for 60/120fps zoom/pan.
                // Each page renders its base bitmap AND all cached high-DPI blocks directly inside its
                // own Canvas coordinate space so panning never clears or blurs cached tiles.
                LazyColumn(
                    state = listState,
                    userScrollEnabled = !gesturesDisabled && zoomScale <= 1.02f,
                    contentPadding = PaddingValues(
                        top = topContentPadding,
                        bottom = bottomContentPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                        }
                        .testTag(listTestTag)
                ) {
                    itemsIndexed(
                        items = pages,
                        key = { _, meta -> "${docKey}_${meta.pageIndex}" }
                    ) { _, pageMeta ->
                        val pageWidthPt = pageMeta.widthPoints.coerceAtLeast(1).toFloat()
                        val pageHeightPt = pageMeta.heightPoints.coerceAtLeast(1).toFloat()
                        val aspectRatio = (pageWidthPt / pageHeightPt).coerceIn(0.35f, 2.5f)
                        val baseHeightDp = viewportWidthDp / aspectRatio
                        val baseHeightPx = viewportWidthPx / aspectRatio
                        val bmp = renderedPages[pageMeta.pageIndex]

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(baseHeightDp)
                                .shadow(elevation = 3.dp, shape = RoundedCornerShape(4.dp))
                                .clip(RoundedCornerShape(4.dp))
                                .background(pagePlaceholderBackground)
                        ) {
                            if (bmp != null && !bmp.isRecycled) {
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .semantics {
                                            contentDescription = "Page ${pageMeta.pageIndex + 1}"
                                        }
                                ) {
                                    // Subscribe draw phase directly to tileCacheVersion so each finished
                                    // 512px tile block pops in immediately without full recomposition churn.
                                    val cacheRev = tileCacheVersion
                                    if (cacheRev < 0) return@Canvas

                                    val pageIdx = pageMeta.pageIndex
                                    val canDrawTiles = activeTier >= 2 &&
                                        !gesturesDisabled &&
                                        !latestSuppressTile(pageIdx)

                                    drawIntoCanvas { canvas ->
                                        val nativeCanvas = canvas.nativeCanvas

                                        // Step A: Base page bitmap stretched cleanly across page bounds
                                        if (!bmp.isRecycled) {
                                            val dstFull = RectF(0f, 0f, size.width, size.height)
                                            nativeCanvas.drawBitmap(bmp, null, dstFull, tilePaint)
                                        }

                                        if (!canDrawTiles) return@drawIntoCanvas

                                        // Helper to paint all cached blocks for a single zoom tier
                                        fun drawTierTiles(tier: Int) {
                                            if (tier < 2) return
                                            val fullW = (viewportWidthPx * tier).coerceAtLeast(1f)
                                            val fullH = (fullW * (pageHeightPt / pageWidthPt)).coerceAtLeast(1f)
                                            val fullWInt = ceil(fullW).toInt().coerceAtLeast(1)
                                            val fullHInt = ceil(fullH).toInt().coerceAtLeast(1)
                                            val numCols = ceil(fullW / TILE_SIZE_PX).toInt().coerceAtLeast(1)
                                            val numRows = ceil(fullH / TILE_SIZE_PX).toInt().coerceAtLeast(1)
                                            val reusableDst = RectF()

                                            for (row in 0 until numRows) {
                                                val tileY = row * TILE_SIZE_PX
                                                val th = min(TILE_SIZE_PX, fullHInt - tileY).coerceAtLeast(1)
                                                val dstTop = (tileY / fullH) * size.height
                                                val dstBottom = ((tileY + th) / fullH) * size.height + 0.5f

                                                for (col in 0 until numCols) {
                                                    val tileBmp = tileCache.get(PdfTileKey(pageIdx, tier, col, row))
                                                    if (tileBmp == null || tileBmp.isRecycled) continue

                                                    val tileX = col * TILE_SIZE_PX
                                                    val tw = min(TILE_SIZE_PX, fullWInt - tileX).coerceAtLeast(1)
                                                    val dstLeft = (tileX / fullW) * size.width
                                                    val dstRight = ((tileX + tw) / fullW) * size.width + 0.5f

                                                    reusableDst.set(dstLeft, dstTop, dstRight, dstBottom)
                                                    nativeCanvas.drawBitmap(tileBmp, null, reusableDst, tilePaint)
                                                }
                                            }
                                        }

                                        // Step B: Draw previous/fallback tier underneath so zooming in/out
                                        // transitions smoothly block-by-block until activeTier fills in.
                                        if (previousTier >= 2 && previousTier != activeTier) {
                                            drawTierTiles(previousTier)
                                        }

                                        // Step C: Draw cached blocks for the active zoom tier on top
                                        drawTierTiles(activeTier)
                                    }
                                }
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .align(Alignment.Center),
                                    strokeWidth = 2.5.dp
                                )
                            }

                            pageOverlay(pageMeta, viewportWidthPx, baseHeightPx)
                        }
                    }
                }
            }
        }

        // Right-Edge Drag-Only Anti-Accidental Fast-Scrub Handle.
        // Completely hides (alpha = 0f, non-interactive) when calm reading with controls hidden.
        val showFastHandle = showControls || isScrollPeeking || isScrubbingHandle
        if (enableFastScroller && pages.size > 1 && zoomScale <= 1.05f && !gesturesDisabled) {
            LeafpressFastScrubHandle(
                currentIndex = currentPageIndex,
                totalCount = pages.size,
                unitLabel = "Page",
                active = showFastHandle,
                isDragging = isScrubbingHandle,
                onDraggingChange = { dragging ->
                    isScrubbingHandle = dragging
                    if (dragging) {
                        isScrubberOpen = false
                        isScrollPeeking = true
                    }
                },
                onScrubToIndex = { targetIdx ->
                    scope.launch {
                        listState.scrollToItem(targetIdx)
                    }
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .navigationBarsPadding()
                    .padding(
                        top = topContentPadding + 8.dp,
                        bottom = bottomPillPadding + 60.dp
                    )
            )
        }

        // Transparent tap-outside scrim to dismiss expanded scrubber popover
        if (isScrubberOpen && showControls) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(7f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        isScrubberOpen = false
                    }
            )
        }

        // Temporary Zoom Reset Pill + Floating Bottom Page Pill bound cleanly to showControls + scroll peek
        val showPagePill = showControls || isScrollPeeking || isScrubberOpen
        if (pages.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = bottomPillPadding)
                    .zIndex(6f)
            ) {
                AnimatedVisibility(
                    visible = showZoomPill,
                    enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shadowElevation = 3.dp,
                        onClick = {
                            zoomScale = PdfZoomMath.MIN_SCALE
                            panOffset = Offset.Zero
                        },
                        modifier = Modifier.testTag("pdf_zoom_reset_pill")
                    ) {
                        Text(
                            text = "${(zoomScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showPagePill && !isScrubberOpen && !isScrubbingHandle,
                    enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                        slideInVertically(
                            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                            initialOffsetY = { it / 2 }
                        ),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                        slideOutVertically(
                            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                            targetOffsetY = { it / 2 }
                        )
                ) {
                    LeafpressPagePill(
                        currentNumber = (currentPageIndex + 1).coerceIn(1, pages.size),
                        totalCount = pages.size,
                        unitLabel = "Page",
                        testTag = pagePillTestTag,
                        onClick = {
                            isScrubberOpen = true
                            isScrollPeeking = true
                        }
                    )
                }
            }
        }

        // Expanded Intentional Scrubber Popover (also hides immediately when top bar hides)
        if (pages.isNotEmpty()) {
            LeafpressScrubberPopover(
                visible = isScrubberOpen && showPagePill,
                currentIndex = currentPageIndex,
                totalCount = pages.size,
                unitLabel = "Page",
                onScrubToIndex = { targetIdx ->
                    zoomScale = PdfZoomMath.MIN_SCALE
                    panOffset = Offset.Zero
                    scope.launch {
                        listState.scrollToItem(targetIdx.coerceIn(0, pages.lastIndex))
                    }
                },
                onOpenGoToDialog = {
                    isScrubberOpen = false
                    showJumpDialog = true
                },
                onDismiss = {
                    isScrubberOpen = false
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = bottomPillPadding)
                    .zIndex(8f)
            )
        }
    }

    if (showJumpDialog && pages.isNotEmpty()) {
        JumpToPageDialog(
            currentPageNumber = (currentPageIndex + 1).coerceIn(1, pages.size),
            totalPages = pages.size,
            unitLabel = "Page",
            onJumpToPage = { targetIndex ->
                showJumpDialog = false
                zoomScale = PdfZoomMath.MIN_SCALE
                panOffset = Offset.Zero
                isScrollPeeking = true
                scope.launch {
                    listState.scrollToItem(targetIndex.coerceIn(0, pages.size - 1))
                }
            },
            onDismiss = {
                showJumpDialog = false
            }
        )
    }
}
