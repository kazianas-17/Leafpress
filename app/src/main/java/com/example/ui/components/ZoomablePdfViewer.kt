package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared, high-performance Zoomable PDF Viewer used by:
 * - QuickPreviewActivity
 * - PdfViewerScreen (Studio Viewer + Editor)
 * - PdfBookReaderScreen (Books Sanctuary Reader)
 * - DocxViewerScreen (Native Word -> PDF Viewer)
 *
 * Key guarantees:
 * 1. Centralized visible-first priority render scheduler driven by `LazyListState.layoutInfo`
 *    so jumping directly to Page 60 renders Page 60 immediately without queueing Pages 2–59.
 * 2. Crisp base bitmaps rendered at `min(screenWidthPx * 1.5f, 1600f)` in `ARGB_8888`.
 * 3. Debounced (~150ms) viewport-bounded high-DPI tile re-rendering for the primary visible
 *    page when `zoom > 1.35f`, cleared cleanly during active transforms or when zooming out.
 * 4. Anti-accidental Leafpress navigation: compact floating `"12 / 84"` pill that opens a
 *    deliberate scrubber popover, plus a drag-only right-edge capsule handle that auto-fades
 *    to ~0.22f alpha when idle and never jumps on stray edge taps.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZoomablePdfViewer(
    docKey: String,
    documentVersion: Int,
    pages: List<PdfPageMetadata>,
    renderPage: suspend (pageIndex: Int, targetWidthPx: Int) -> Bitmap?,
    modifier: Modifier = Modifier,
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

    // Single viewport-bounded high-DPI tile for the primary visible zoomed page
    var activeTile by remember(docKey) { mutableStateOf<PdfViewportTile?>(null) }

    // Anti-accidental navigation UI state
    var isHandleActive by remember(docKey) { mutableStateOf(true) }
    var isScrubbingHandle by remember(docKey) { mutableStateOf(false) }
    var isScrubberOpen by remember(docKey) { mutableStateOf(false) }
    var showJumpDialog by remember(docKey) { mutableStateOf(false) }
    var navActivityNonce by remember(docKey) { mutableLongStateOf(0L) }

    val latestViewportSize by rememberUpdatedState(viewportSize)
    val latestZoom by rememberUpdatedState(zoomScale)
    val latestPan by rememberUpdatedState(panOffset)
    val latestDisableTap by rememberUpdatedState(disableTapGestures)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)
    val latestLoadPageLinks by rememberUpdatedState(onLoadPageLinks)
    val latestOnExternalLink by rememberUpdatedState(onExternalLinkClick)
    val latestOnInternalJump by rememberUpdatedState(onInternalPageJump)
    val latestRenderPage by rememberUpdatedState(renderPage)
    val latestRenderTile by rememberUpdatedState(renderViewportTile)
    val latestReleaseTile by rememberUpdatedState(onReleaseTileBitmap)
    val latestSuppressTile by rememberUpdatedState(suppressTileForPage)

    // In-memory LRU cache of PDF hyperlink rects per page
    val pageLinksCache = remember(docKey, documentVersion) {
        android.util.LruCache<Int, List<PdfPageLink>>(32)
    }

    // Safely detach and recycle superseded tile bitmaps back to BitmapPool one frame after swap
    fun scheduleReleaseTile(oldTile: PdfViewportTile?) {
        if (oldTile == null) return
        scope.launch {
            withFrameNanos { }
            latestReleaseTile(oldTile.bitmap)
        }
    }

    fun clearActiveTile() {
        val prev = activeTile
        if (prev != null) {
            activeTile = null
            scheduleReleaseTile(prev)
        }
    }

    DisposableEffect(docKey) {
        onDispose {
            activeTile?.let { latestReleaseTile(it.bitmap) }
            activeTile = null
        }
    }

    // Clear active tile whenever underlying document version changes (e.g., after Save)
    LaunchedEffect(docKey, documentVersion) {
        clearActiveTile()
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

    // Wake right-edge handle during scroll/drag, auto-fade back to 0.22f after 2.5s idle
    LaunchedEffect(isScrolling, isScrubbingHandle, isScrubberOpen, showJumpDialog, navActivityNonce) {
        if (isScrolling || isScrubbingHandle || isScrubberOpen || showJumpDialog) {
            isHandleActive = true
        } else {
            delay(2500L)
            isHandleActive = false
        }
    }

    val viewportWidthPx = viewportSize.width.toFloat().coerceAtLeast(1f)
    val viewportWidthDp = with(density) { viewportSize.width.toDp() }
    val baseRenderWidthPx = remember(viewportSize.width) {
        min(viewportSize.width * 1.5f, 1600f).roundToInt().coerceIn(480, 1600)
    }

    // Centralized visible-first priority render scheduler driven by LazyListState.layoutInfo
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
            // 1. Always render the first unrendered currently-visible page immediately
            val visibleCandidate = visible.firstOrNull { needsRender(it) }
            if (visibleCandidate != null) return visibleCandidate

            // 2. Only once all visible pages are rendered, quietly prefetch firstVisible - 1 and lastVisible + 1
            if (visible.isNotEmpty()) {
                val firstVis = visible.minOrNull() ?: 0
                val lastVis = visible.maxOrNull() ?: 0
                val prefetchOrder = listOf(lastVis + 1, firstVis - 1)
                return prefetchOrder.firstOrNull { needsRender(it) }
            }

            // Fallback before first layout pass completes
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

                // Keep Compose snapshot map compact during long reading sessions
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

    // High-DPI viewport-bounded tile re-rendering for the PRIMARY visible page when zoom > 1.35f.
    // Clears immediately on zoom <= 1.35f, page switch, or active gesture/scroll, then renders
    // razor-sharp native-resolution pixels ~150ms after movement pauses.
    LaunchedEffect(
        docKey,
        documentVersion,
        zoomScale,
        panOffset,
        scrollSignature,
        viewportSize,
        gesturesDisabled,
        pages.size
    ) {
        clearActiveTile()

        val tileRenderer = latestRenderTile
        if (tileRenderer == null ||
            gesturesDisabled ||
            zoomScale <= PdfZoomMath.TILE_ZOOM_THRESHOLD ||
            viewportSize.width <= 0 ||
            viewportSize.height <= 0 ||
            pages.isEmpty()
        ) {
            return@LaunchedEffect
        }

        // Debounce ~150ms after user pauses pinching/panning/scrolling
        delay(150L)
        ensureActive()

        val liveViewport = latestViewportSize
        val liveZoom = latestZoom
        val livePan = latestPan
        if (liveViewport.width <= 0 || liveViewport.height <= 0 || liveZoom <= PdfZoomMath.TILE_ZOOM_THRESHOLD) {
            return@LaunchedEffect
        }

        val liveVwPx = liveViewport.width.toFloat().coerceAtLeast(1f)
        val liveVhPx = liveViewport.height.toFloat().coerceAtLeast(1f)
        val layoutInfo = listState.layoutInfo
        val viewportStartOffset = layoutInfo.viewportStartOffset

        // Pick the primary visible PDF page with the largest visible vertical overlap inside the viewport
        var primaryItemIdx = -1
        var primaryItemTopPx = 0f
        var primaryBaseHeightPx = 0f
        var maxOverlapPx = 0f

        for (itemInfo in layoutInfo.visibleItemsInfo) {
            val pageIdx = itemInfo.index
            if (pageIdx !in pages.indices) continue
            if (latestSuppressTile(pageIdx)) continue

            val pageMeta = pages[pageIdx]
            val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
            val baseHeightPx = liveVwPx / aspectRatio
            val itemTopPx = (itemInfo.offset - viewportStartOffset).toFloat()

            val pageScreenTop = itemTopPx * liveZoom + livePan.y
            val pageScreenBottom = pageScreenTop + baseHeightPx * liveZoom
            val overlapH = (min(liveVhPx, pageScreenBottom) - maxOf(0f, pageScreenTop)).coerceAtLeast(0f)
            if (overlapH > maxOverlapPx) {
                maxOverlapPx = overlapH
                primaryItemIdx = pageIdx
                primaryItemTopPx = itemTopPx
                primaryBaseHeightPx = baseHeightPx
            }
        }

        if (primaryItemIdx < 0 || maxOverlapPx < 2f) return@LaunchedEffect

        val spec = PdfZoomMath.computeViewportTileSpec(
            pageIndex = primaryItemIdx,
            itemTopInLazyColumnPx = primaryItemTopPx,
            pageBaseWidthPx = liveVwPx,
            pageBaseHeightPx = primaryBaseHeightPx,
            zoomScale = liveZoom,
            offset = livePan,
            viewportSize = liveViewport
        ) ?: return@LaunchedEffect

        var rendered: PdfViewportTile? = null
        try {
            rendered = tileRenderer(
                spec.pageIndex,
                RectF(
                    spec.tilePageRect.left,
                    spec.tilePageRect.top,
                    spec.tilePageRect.right,
                    spec.tilePageRect.bottom
                ),
                spec.tileScale,
                spec.bitmapWidthPx,
                spec.bitmapHeightPx
            )
            ensureActive()
            if (rendered != null) {
                val previous = activeTile
                activeTile = rendered
                rendered = null
                scheduleReleaseTile(previous)
            }
        } catch (cancel: CancellationException) {
            rendered?.let { latestReleaseTile(it.bitmap) }
            throw cancel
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
                                                val aspect = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
                                                val baseHeightPx = vwPx / aspect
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
                                                        isHandleActive = true
                                                        navActivityNonce++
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
                // Base 1x LazyColumn scaled uniformly from TransformOrigin(0f, 0f) for 60fps zoom/pan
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
                        val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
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
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Page ${pageMeta.pageIndex + 1}",
                                    contentScale = ContentScale.Fit,
                                    colorFilter = pageColorFilter,
                                    modifier = Modifier.fillMaxSize()
                                )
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

            // Razor-sharp High-DPI Viewport Tile Overlay for the primary zoomed page
            val tile = activeTile
            if (tile != null &&
                !tile.bitmap.isRecycled &&
                zoomScale > PdfZoomMath.TILE_ZOOM_THRESHOLD &&
                !gesturesDisabled &&
                viewportSize.width > 0
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    val layoutInfo = listState.layoutInfo
                    val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == tile.pageIndex }
                        ?: return@Canvas
                    if (tile.pageIndex !in pages.indices) return@Canvas

                    val pageMeta = pages[tile.pageIndex]
                    val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
                    val baseHeightPx = viewportWidthPx / aspectRatio
                    val itemTopPx = (itemInfo.offset - layoutInfo.viewportStartOffset).toFloat()

                    val projected = PdfZoomMath.projectTileToScreen(
                        tilePageRect = NormalizedPageRect(
                            left = tile.tilePageRect.left,
                            top = tile.tilePageRect.top,
                            right = tile.tilePageRect.right,
                            bottom = tile.tilePageRect.bottom
                        ),
                        itemTopInLazyColumnPx = itemTopPx,
                        pageBaseWidthPx = viewportWidthPx,
                        pageBaseHeightPx = baseHeightPx,
                        zoomScale = zoomScale,
                        offset = panOffset
                    )

                    clipRect(
                        left = projected.pageScreenLeftPx.coerceAtLeast(0f),
                        top = projected.pageScreenTopPx.coerceAtLeast(0f),
                        right = projected.pageScreenRightPx.coerceAtMost(size.width),
                        bottom = projected.pageScreenBottomPx.coerceAtMost(size.height)
                    ) {
                        drawImage(
                            image = tile.bitmap.asImageBitmap(),
                            dstOffset = IntOffset(
                                x = projected.dstLeftPx.roundToInt(),
                                y = projected.dstTopPx.roundToInt()
                            ),
                            dstSize = IntSize(
                                width = projected.dstWidthPx.roundToInt().coerceAtLeast(1),
                                height = projected.dstHeightPx.roundToInt().coerceAtLeast(1)
                            ),
                            colorFilter = pageColorFilter
                        )
                    }
                }
            }
        }

        // Right-Edge Drag-Only Anti-Accidental Fast-Scrub Handle
        if (enableFastScroller && pages.size > 1 && zoomScale <= 1.05f && !gesturesDisabled) {
            LeafpressFastScrubHandle(
                currentIndex = currentPageIndex,
                totalCount = pages.size,
                unitLabel = "Page",
                active = isHandleActive,
                isDragging = isScrubbingHandle,
                onDraggingChange = { dragging ->
                    isScrubbingHandle = dragging
                    if (dragging) {
                        isScrubberOpen = false
                        isHandleActive = true
                    } else {
                        navActivityNonce++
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
        if (isScrubberOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(7f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        isScrubberOpen = false
                        navActivityNonce++
                    }
            )
        }

        // Temporary Zoom Reset Pill + Compact Floating Page Pill (taps open intentional scrubber)
        if (pages.isNotEmpty() && !isScrubberOpen) {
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

                if (!isScrubbingHandle) {
                    LeafpressPagePill(
                        currentNumber = (currentPageIndex + 1).coerceIn(1, pages.size),
                        totalCount = pages.size,
                        unitLabel = "Page",
                        testTag = pagePillTestTag,
                        onClick = {
                            isScrubberOpen = true
                            isHandleActive = true
                        }
                    )
                }
            }
        }

        // Expanded Intentional Scrubber Popover
        if (pages.isNotEmpty()) {
            LeafpressScrubberPopover(
                visible = isScrubberOpen,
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
                    navActivityNonce++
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
                isHandleActive = true
                navActivityNonce++
                scope.launch {
                    listState.scrollToItem(targetIndex.coerceIn(0, pages.size - 1))
                }
            },
            onDismiss = {
                showJumpDialog = false
                navActivityNonce++
            }
        )
    }
}
