package com.example.ui.components

import android.graphics.Bitmap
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

    // High-DPI viewport tiles rendered strictly for visible zoomed regions
    var activeTiles by remember(docKey) { mutableStateOf<List<PdfViewportTile>>(emptyList()) }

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
    val latestRenderTile by rememberUpdatedState(renderViewportTile)
    val latestReleaseTile by rememberUpdatedState(onReleaseTileBitmap)
    val latestSuppressTile by rememberUpdatedState(suppressTileForPage)

    // Safely detach and recycle tile bitmaps back to BitmapPool after Compose finishes the frame
    fun scheduleReleaseTiles(oldTiles: List<PdfViewportTile>) {
        if (oldTiles.isEmpty()) return
        scope.launch {
            withFrameNanos { }
            oldTiles.forEach { tile -> latestReleaseTile(tile.bitmap) }
        }
    }

    DisposableEffect(docKey) {
        onDispose {
            activeTiles.forEach { latestReleaseTile(it.bitmap) }
            activeTiles = emptyList()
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

    // Full-DPI Viewport Tile Rendering (~120ms debounce after pinch/pan settles when scale > 1.15f)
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
        // Clear any stale tiles immediately whenever zoom, pan, scroll, or orientation changes
        if (activeTiles.isNotEmpty()) {
            val stale = activeTiles
            activeTiles = emptyList()
            scheduleReleaseTiles(stale)
        }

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

        delay(120L)
        ensureActive()

        val layoutInfo = listState.layoutInfo
        val viewportStartOffset = layoutInfo.viewportStartOffset
        val renderedTiles = mutableListOf<PdfViewportTile>()

        for (itemInfo in layoutInfo.visibleItemsInfo) {
            ensureActive()
            val pageIdx = itemInfo.index
            if (pageIdx !in pages.indices) continue
            if (latestSuppressTile(pageIdx)) continue

            val pageMeta = pages[pageIdx]
            val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
            val baseHeightPx = viewportWidthPx / aspectRatio
            val itemTopInLazyColumnPx = (itemInfo.offset - viewportStartOffset).toFloat()

            val spec = PdfZoomMath.computeVisibleTileSpec(
                pageIndex = pageIdx,
                itemTopInLazyColumnPx = itemTopInLazyColumnPx,
                pageBaseWidthPx = viewportWidthPx,
                pageBaseHeightPx = baseHeightPx,
                zoomScale = zoomScale,
                offset = panOffset,
                viewportSize = viewportSize
            ) ?: continue

            val tile = tileRenderer(
                spec.pageIndex,
                viewportWidthPx,
                zoomScale,
                spec.cropOffsetXPx,
                spec.cropOffsetYPx,
                spec.tileWidthPx,
                spec.tileHeightPx,
                spec.screenLeftPx,
                spec.screenTopPx,
                viewportSize.width,
                viewportSize.height
            )
            if (tile != null) {
                renderedTiles.add(tile)
            }
        }

        ensureActive()
        activeTiles = renderedTiles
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
                                if (tapAction != null) {
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = scope.launch {
                                        delay(240L)
                                        tapAction()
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

            // Full-DPI Screen-Space Viewport Tile Overlay (sharp vector rendering at up to 6x zoom)
            if (activeTiles.isNotEmpty() && zoomScale > PdfZoomMath.TILE_ZOOM_THRESHOLD && !gesturesDisabled) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    for (tile in activeTiles) {
                        val bmp = tile.bitmap
                        if (!bmp.isRecycled) {
                            drawImage(
                                image = bmp.asImageBitmap(),
                                dstOffset = IntOffset(
                                    x = tile.screenLeftPx.roundToInt(),
                                    y = tile.screenTopPx.roundToInt()
                                ),
                                dstSize = IntSize(tile.widthPx, tile.heightPx),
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
