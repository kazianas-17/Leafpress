package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.PdfViewportTile
import com.leafpress.app.engine.PdfLinkTarget
import com.leafpress.app.engine.PdfPageLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shared, high-performance Zoomable PDF Viewer used by:
 * - QuickPreviewActivity
 * - PdfViewerScreen (Studio Viewer + Editor)
 * - PdfBookReaderScreen (Books Sanctuary Reader)
 *
 * Key guarantees:
 * 1. Live container measurement (`onSizeChanged`) + `TransformOrigin(0f, 0f)` focal-point zoom math
 *    so pinching and double-tapping stay pinned directly under the user's fingers in BOTH portrait
 *    and landscape orientations.
 * 2. Cached screen-width base page bitmaps render instantly at 60fps during pinch/pan gestures,
 *    with adjacent-page prefetching cancelled immediately on fast scroll.
 * 3. Debounced (~120ms) full-DPI viewport tile rendering whenever `zoomScale > 1.15f`, clipped
 *    strictly to screen pixel dimensions so text stays razor-sharp even at 6x max zoom.
 * 4. Right-edge vertical fast-scroll slider (scrubber) for effortless navigation across 300+ pages.
 * 5. Auto-hiding interactive page number chip (long-press or tap -> Material 3 Jump-to-Page dialog)
 *    that stays hidden while quietly reading and fades out ~2.5s after scroll/scrub inactivity.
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

    // Double-buffered overscan high-DPI viewport tiles keyed by pageIndex.
    // NEVER cleared on touch/pan/zoom start — existing crisp tiles stay projected live on screen
    // and are swapped atomically only AFTER background rendering finishes.
    var activeTiles by remember(docKey) { mutableStateOf<Map<Int, PdfViewportTile>>(emptyMap()) }

    // Fast-scroll & interactive page chip visibility (hidden while quietly reading, auto-hides after ~2.5s)
    var isNavChromeVisible by remember(docKey) { mutableStateOf(false) }
    var isScrubbing by remember(docKey) { mutableStateOf(false) }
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

    // In-memory LRU cache of PDF hyperlink rects per page
    val pageLinksCache = remember(docKey, documentVersion) {
        android.util.LruCache<Int, List<PdfPageLink>>(32)
    }
    val latestRenderTile by rememberUpdatedState(renderViewportTile)
    val latestReleaseTile by rememberUpdatedState(onReleaseTileBitmap)
    val latestSuppressTile by rememberUpdatedState(suppressTileForPage)

    // Safely detach and recycle superseded tile bitmaps back to BitmapPool one frame after swap
    fun scheduleReleaseTiles(oldTiles: Collection<PdfViewportTile>) {
        if (oldTiles.isEmpty()) return
        val toRelease = oldTiles.toList()
        scope.launch {
            withFrameNanos { }
            toRelease.forEach { tile -> latestReleaseTile(tile.bitmap) }
        }
    }

    DisposableEffect(docKey) {
        onDispose {
            activeTiles.values.forEach { latestReleaseTile(it.bitmap) }
            activeTiles = emptyMap()
        }
    }

    // Clear cached tiles only when the underlying PDF document version actually changes (e.g. after Save)
    LaunchedEffect(docKey, documentVersion) {
        if (activeTiles.isNotEmpty()) {
            val stale = activeTiles.values
            activeTiles = emptyMap()
            scheduleReleaseTiles(stale)
        }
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

    // Current page index & scroll signature for tile invalidation and prefetching
    val currentPageIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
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

    // Show fast-scroll scrubber & interactive page chip ONLY when scrolling or touching the right edge;
    // auto-hide cleanly after 2.5 seconds of inactivity so passive reading stays distraction-free.
    LaunchedEffect(isScrolling, isScrubbing, showJumpDialog, navActivityNonce) {
        if (isScrolling || isScrubbing || showJumpDialog) {
            isNavChromeVisible = true
        } else if (isNavChromeVisible) {
            delay(2500L)
            isNavChromeVisible = false
        }
    }

    val viewportWidthPx = viewportSize.width.toFloat().coerceAtLeast(1f)
    val viewportWidthDp = with(density) { viewportSize.width.toDp() }
    val baseRenderWidthPx = viewportSize.width.coerceIn(480, 1440)

    // Adjacent-page prefetching (currentPage - 1, currentPage + 1, currentPage + 2), cancelled on fast scroll
    LaunchedEffect(docKey, documentVersion, currentPageIndex, baseRenderWidthPx, pages.size) {
        if (viewportSize.width > 0 && pages.size > 1) {
            onPrefetchAdjacent(currentPageIndex, baseRenderWidthPx)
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

    // Double-buffered overscan high-DPI tile rendering (zero blurry flash on touch/pan/zoom).
    // Existing sharp tiles stay visible and mapped live onto screen until background render completes.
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
        val tileRenderer = latestRenderTile
        if (tileRenderer == null ||
            gesturesDisabled ||
            zoomScale <= PdfZoomMath.TILE_ZOOM_THRESHOLD ||
            viewportSize.width <= 0 ||
            viewportSize.height <= 0 ||
            pages.isEmpty()
        ) {
            if (activeTiles.isNotEmpty()) {
                val stale = activeTiles.values
                activeTiles = emptyMap()
                scheduleReleaseTiles(stale)
            }
            return@LaunchedEffect
        }

        // Fast check: if all currently visible pages are already covered inside their buffered
        // overscan tiles and zoom scale stayed within 12%, do zero work and touch nothing.
        val initialLayout = listState.layoutInfo
        val initialViewportStart = initialLayout.viewportStartOffset
        val initialVwPx = viewportSize.width.toFloat().coerceAtLeast(1f)
        var needsRefresh = false

        for (itemInfo in initialLayout.visibleItemsInfo) {
            val pageIdx = itemInfo.index
            if (pageIdx !in pages.indices) continue
            if (latestSuppressTile(pageIdx)) {
                if (activeTiles.containsKey(pageIdx)) {
                    needsRefresh = true
                    break
                }
                continue
            }

            val pageMeta = pages[pageIdx]
            val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
            val baseHeightPx = initialVwPx / aspectRatio
            val itemTopPx = (itemInfo.offset - initialViewportStart).toFloat()

            val visibleRect = PdfZoomMath.computeVisiblePageRect(
                itemTopInLazyColumnPx = itemTopPx,
                pageBaseWidthPx = initialVwPx,
                pageBaseHeightPx = baseHeightPx,
                zoomScale = zoomScale,
                offset = panOffset,
                viewportSize = viewportSize
            ) ?: continue

            val existing = activeTiles[pageIdx]
            val existingNormRect = existing?.takeUnless { it.bitmap.isRecycled }?.let { tile ->
                NormalizedPageRect(
                    left = tile.tilePageRect.left,
                    top = tile.tilePageRect.top,
                    right = tile.tilePageRect.right,
                    bottom = tile.tilePageRect.bottom
                )
            }
            if (PdfZoomMath.shouldRerenderTile(
                    existingTileRect = existingNormRect,
                    existingTileScale = existing?.tileScale ?: 0f,
                    visiblePageRect = visibleRect,
                    currentScale = zoomScale
                )
            ) {
                needsRefresh = true
                break
            }
        }

        if (!needsRefresh) {
            return@LaunchedEffect
        }

        // Debounce ~100ms while keeping currently sharp tiles projected live on screen
        delay(100L)
        ensureActive()

        val liveViewport = latestViewportSize
        val liveZoom = latestZoom
        val livePan = latestPan
        if (liveViewport.width <= 0 || liveViewport.height <= 0 || liveZoom <= PdfZoomMath.TILE_ZOOM_THRESHOLD) {
            return@LaunchedEffect
        }

        val liveVwPx = liveViewport.width.toFloat().coerceAtLeast(1f)
        val layoutInfo = listState.layoutInfo
        val viewportStartOffset = layoutInfo.viewportStartOffset
        val currentMap = activeTiles
        val nextTiles = LinkedHashMap<Int, PdfViewportTile>()
        val newlyRendered = mutableListOf<PdfViewportTile>()

        try {
            for (itemInfo in layoutInfo.visibleItemsInfo) {
                ensureActive()
                val pageIdx = itemInfo.index
                if (pageIdx !in pages.indices) continue
                if (latestSuppressTile(pageIdx)) continue

                val pageMeta = pages[pageIdx]
                val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
                val baseHeightPx = liveVwPx / aspectRatio
                val itemTopPx = (itemInfo.offset - viewportStartOffset).toFloat()

                val visibleRect = PdfZoomMath.computeVisiblePageRect(
                    itemTopInLazyColumnPx = itemTopPx,
                    pageBaseWidthPx = liveVwPx,
                    pageBaseHeightPx = baseHeightPx,
                    zoomScale = liveZoom,
                    offset = livePan,
                    viewportSize = liveViewport
                ) ?: continue

                val existing = currentMap[pageIdx]?.takeUnless { it.bitmap.isRecycled }
                val existingNormRect = existing?.let { tile ->
                    NormalizedPageRect(
                        left = tile.tilePageRect.left,
                        top = tile.tilePageRect.top,
                        right = tile.tilePageRect.right,
                        bottom = tile.tilePageRect.bottom
                    )
                }

                if (existing != null && !PdfZoomMath.shouldRerenderTile(
                        existingTileRect = existingNormRect,
                        existingTileScale = existing.tileScale,
                        visiblePageRect = visibleRect,
                        currentScale = liveZoom
                    )
                ) {
                    nextTiles[pageIdx] = existing
                    continue
                }

                val spec = PdfZoomMath.computeOverscanTileSpec(
                    pageIndex = pageIdx,
                    itemTopInLazyColumnPx = itemTopPx,
                    pageBaseWidthPx = liveVwPx,
                    pageBaseHeightPx = baseHeightPx,
                    zoomScale = liveZoom,
                    offset = livePan,
                    viewportSize = liveViewport
                ) ?: continue

                val rendered = tileRenderer(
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
                if (rendered != null) {
                    newlyRendered.add(rendered)
                    nextTiles[pageIdx] = rendered
                } else if (existing != null) {
                    nextTiles[pageIdx] = existing
                }
            }

            ensureActive()

            // Atomic swap on the main thread; recycle only superseded bitmaps one frame later
            val retainedBitmaps = nextTiles.values.map { it.bitmap }.toSet()
            val superseded = currentMap.values.filter { it.bitmap !in retainedBitmaps }
            activeTiles = nextTiles
            scheduleReleaseTiles(superseded)
        } catch (cancel: CancellationException) {
            // Recycle any freshly rendered uncommitted bitmaps so rapid gestures never leak memory
            newlyRendered.forEach { latestReleaseTile(it.bitmap) }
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
                                                        isNavChromeVisible = true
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

                        var pageBitmap by remember(docKey, pageMeta.pageIndex) {
                            mutableStateOf<Bitmap?>(null)
                        }

                        LaunchedEffect(
                            docKey,
                            documentVersion,
                            pageMeta.pageIndex,
                            baseRenderWidthPx
                        ) {
                            renderPage(pageMeta.pageIndex, baseRenderWidthPx)?.let { bmp ->
                                pageBitmap = bmp
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(baseHeightDp)
                                .shadow(elevation = 3.dp, shape = RoundedCornerShape(4.dp))
                                .clip(RoundedCornerShape(4.dp))
                                .background(pagePlaceholderBackground)
                        ) {
                            val bmp = pageBitmap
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

            // Double-Buffered Overscan High-DPI Tile Overlay projected live with zoom/pan/scroll
            if (activeTiles.isNotEmpty() &&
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
                    val viewportStartOffset = layoutInfo.viewportStartOffset

                    for (itemInfo in layoutInfo.visibleItemsInfo) {
                        val pageIdx = itemInfo.index
                        if (pageIdx !in pages.indices) continue
                        val tile = activeTiles[pageIdx] ?: continue
                        val bmp = tile.bitmap
                        if (bmp.isRecycled) continue

                        val pageMeta = pages[pageIdx]
                        val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
                        val baseHeightPx = viewportWidthPx / aspectRatio
                        val itemTopPx = (itemInfo.offset - viewportStartOffset).toFloat()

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
                                image = bmp.asImageBitmap(),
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
        }

        // Right-Edge Vertical Fast-Scroll Scrubber (for multi-page PDFs when not zoomed/drawing)
        if (enableFastScroller && pages.size > 1 && zoomScale <= 1.05f && !gesturesDisabled) {
            PdfFastScrollbar(
                currentPageIndex = currentPageIndex,
                pageCount = pages.size,
                visible = isNavChromeVisible,
                isDragging = isScrubbing,
                onDraggingChange = { dragging ->
                    isScrubbing = dragging
                    if (dragging) {
                        isNavChromeVisible = true
                    } else {
                        navActivityNonce++
                    }
                },
                onTouchEdge = {
                    isNavChromeVisible = true
                    navActivityNonce++
                },
                onScrubToPage = { targetIdx ->
                    scope.launch {
                        listState.scrollToItem(targetIdx)
                    }
                },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .navigationBarsPadding()
                    .padding(
                        top = topContentPadding + 8.dp,
                        bottom = bottomPillPadding + 56.dp
                    )
            )
        }

        // Bottom-End Floating Pills: Temporary Zoom Reset Pill + Auto-Hiding Interactive Page Chip
        if (pages.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = if (enableFastScroller && pages.size > 1) 24.dp else 14.dp, bottom = bottomPillPadding)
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

                InteractivePageChip(
                    currentPageNumber = (currentPageIndex + 1).coerceIn(1, pages.size),
                    totalPages = pages.size,
                    visible = isNavChromeVisible && !isScrubbing,
                    testTag = pagePillTestTag,
                    onOpenJumpDialog = {
                        isNavChromeVisible = true
                        showJumpDialog = true
                    }
                )
            }
        }
    }

    if (showJumpDialog && pages.isNotEmpty()) {
        JumpToPageDialog(
            currentPageNumber = (currentPageIndex + 1).coerceIn(1, pages.size),
            totalPages = pages.size,
            onJumpToPage = { targetIndex ->
                showJumpDialog = false
                zoomScale = PdfZoomMath.MIN_SCALE
                panOffset = Offset.Zero
                isNavChromeVisible = true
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
