package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.pdf.PdfPageMetadata
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shared, aspect-ratio-locked, seam-free Zoomable PDF Viewer used by:
 * - QuickPreviewActivity
 * - PdfViewerScreen (Studio Viewer + Editor)
 * - PdfBookReaderScreen (Books Sanctuary Reader)
 *
 * Guarantees:
 * - Strict 1:1 aspect ratio lock (`requiredSize(scaledWidthDp, scaledHeightDp)` + `ContentScale.Fit`)
 *   inside `fillMaxWidth().height(scaledHeightDp).clipToBounds()` slots so pages never stretch or squish.
 * - Single high-resolution bitmap swap per visible page (debounced 150ms after pinch/double-tap settles,
 *   capped at 2400px width) — zero floating tile overlays and zero vertical split seams.
 * - Unified `pointerInput` gesture handling for pinch-to-zoom (1x..5x), 2D pan/scroll when zoomed,
 *   double-tap zoom (1x <-> 2.5x), and single-tap chrome toggling (using `viewConfiguration.touchSlop`)
 *   that remains 100% reliable even while zoomed in.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ZoomablePdfViewer(
    docKey: String,
    documentVersion: Int,
    pages: List<PdfPageMetadata>,
    renderPage: suspend (pageIndex: Int, targetWidthPx: Int) -> Bitmap?,
    modifier: Modifier = Modifier,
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
    pageOverlay: @Composable BoxScope.(pageMeta: PdfPageMetadata, scaledWidthPx: Float, scaledHeightPx: Float) -> Unit = { _, _, _ -> }
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var zoomScale by remember(docKey) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(docKey) { mutableFloatStateOf(0f) }
    var settledZoomScale by remember(docKey) { mutableFloatStateOf(1f) }
    var showZoomPill by remember(docKey) { mutableStateOf(false) }

    val latestZoom by rememberUpdatedState(zoomScale)
    val latestPanX by rememberUpdatedState(panOffsetX)
    val latestDisableTap by rememberUpdatedState(disableTapGestures)
    val latestOnSingleTap by rememberUpdatedState(onSingleTap)

    // Debounced 150ms crisp single-bitmap re-render trigger after zoom settles
    LaunchedEffect(zoomScale) {
        if (zoomScale <= 1.02f) {
            panOffsetX = 0f
            showZoomPill = false
        } else {
            showZoomPill = true
        }
        delay(150L)
        settledZoomScale = zoomScale
        if (zoomScale > 1.02f) {
            delay(1650L)
            showZoomPill = false
        }
    }

    val currentPageIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }
    LaunchedEffect(currentPageIndex) {
        onCurrentPageChanged(currentPageIndex)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportWidthDp = maxWidth
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        val baseRenderWidthPx = viewportWidthPx.roundToInt().coerceIn(480, 1440)
        val crispRenderWidthPx = (viewportWidthPx * settledZoomScale.coerceAtMost(2.5f))
            .toInt()
            .coerceIn(baseRenderWidthPx, 2400)

        var lastTapTimeMs by remember { mutableLongStateOf(0L) }
        var lastTapPos by remember { mutableStateOf(Offset.Zero) }
        var pendingSingleTapJob by remember { mutableStateOf<Job?>(null) }

        fun clampPanX(rawX: Float, scale: Float): Float {
            val maxPan = ((viewportWidthPx * scale) - viewportWidthPx).coerceAtLeast(0f) / 2f
            return rawX.coerceIn(-maxPan, maxPan)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(gesturesDisabled, viewportWidthPx, viewportHeightPx) {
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

                            if (pressed.size >= 2) {
                                isMultiTouch = true
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null

                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)

                                val oldScale = latestZoom
                                val newScale = (oldScale * zoomChange).coerceIn(1f, 5f)
                                val scaleFactor = if (oldScale > 0f) newScale / oldScale else 1f

                                val cxFromCenter = centroid.x - (viewportWidthPx / 2f)
                                val nextPanX = if (newScale <= 1.01f) {
                                    0f
                                } else {
                                    clampPanX(
                                        (latestPanX - cxFromCenter) * scaleFactor + cxFromCenter + panChange.x,
                                        newScale
                                    )
                                }

                                zoomScale = newScale
                                panOffsetX = nextPanX

                                val verticalShift = centroid.y * (scaleFactor - 1f) - panChange.y
                                if (abs(verticalShift) > 0.25f) {
                                    scope.launch { listState.scrollBy(verticalShift) }
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (!isMultiTouch && latestZoom > 1.02f) {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                totalDragDistance += hypot(delta.x, delta.y)

                                if (totalDragDistance > touchSlop * 0.45f) {
                                    panOffsetX = clampPanX(latestPanX + delta.x, latestZoom)
                                    if (abs(delta.y) > 0.2f) {
                                        scope.launch { listState.scrollBy(-delta.y) }
                                    }
                                    change.consume()
                                }
                            } else {
                                val change = pressed.first()
                                val delta = change.position - change.previousPosition
                                totalDragDistance += hypot(delta.x, delta.y)
                            }
                        }

                        // Clean single-tap & double-tap detection even while zoomed in
                        if (!isMultiTouch && totalDragDistance < touchSlop && !latestDisableTap) {
                            val now = System.currentTimeMillis()
                            val isDoubleTap = (now - lastTapTimeMs) <= 280L &&
                                hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y) <= touchSlop * 4.5f

                            if (isDoubleTap) {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                lastTapTimeMs = 0L

                                val oldScale = latestZoom
                                val targetScale = if (oldScale > 1.25f) 1f else 2.5f
                                val factor = targetScale / oldScale
                                val tapFromCenterX = downPos.x - (viewportWidthPx / 2f)
                                val targetPanX = if (targetScale <= 1.02f) {
                                    0f
                                } else {
                                    clampPanX((latestPanX - tapFromCenterX) * factor, targetScale)
                                }

                                zoomScale = targetScale
                                panOffsetX = targetPanX

                                val scrollDeltaY = downPos.y * (factor - 1f)
                                if (abs(scrollDeltaY) > 1f) {
                                    scope.launch { listState.scrollBy(scrollDeltaY) }
                                }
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
            val dynamicBottomPad = bottomContentPadding + ((zoomScale - 1f) * 36f).dp

            LazyColumn(
                state = listState,
                userScrollEnabled = !gesturesDisabled && zoomScale <= 1.02f,
                contentPadding = PaddingValues(
                    top = topContentPadding,
                    bottom = dynamicBottomPad
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(listTestTag)
            ) {
                itemsIndexed(
                    items = pages,
                    key = { _, meta -> "${docKey}_${meta.pageIndex}" }
                ) { _, pageMeta ->
                    val aspectRatio = pageMeta.aspectRatio.coerceIn(0.35f, 2.5f)
                    val baseHeightDp = viewportWidthDp / aspectRatio
                    val scaledWidthDp = viewportWidthDp * zoomScale
                    val scaledHeightDp = baseHeightDp * zoomScale
                    val scaledWidthPx = viewportWidthPx * zoomScale
                    val scaledHeightPx = (viewportWidthPx / aspectRatio) * zoomScale

                    var pageBitmap by remember(docKey, pageMeta.pageIndex) {
                        mutableStateOf<Bitmap?>(null)
                    }

                    LaunchedEffect(
                        docKey,
                        documentVersion,
                        pageMeta.pageIndex,
                        baseRenderWidthPx,
                        crispRenderWidthPx
                    ) {
                        // Fast initial paint at base width if no bitmap is rendered yet
                        if (pageBitmap == null && crispRenderWidthPx > baseRenderWidthPx) {
                            renderPage(pageMeta.pageIndex, baseRenderWidthPx)?.let { fastBmp ->
                                pageBitmap = fastBmp
                            }
                        }
                        // Single high-resolution bitmap swap (seam-free)
                        renderPage(pageMeta.pageIndex, crispRenderWidthPx)?.let { crispBmp ->
                            pageBitmap = crispBmp
                        }
                    }

                    // Strict Aspect Ratio Lock: slot clips horizontally while inner container preserves full scaledWidthDp
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(scaledHeightDp)
                            .clipToBounds(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .requiredSize(width = scaledWidthDp, height = scaledHeightDp)
                                .graphicsLayer { translationX = panOffsetX }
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

                            pageOverlay(pageMeta, scaledWidthPx, scaledHeightPx)
                        }
                    }
                }
            }

            // Floating bottom-end pills (page indicator + temporary zoom reset pill)
            // Never overlaps the Top App Bar or document header text
            if (pages.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 14.dp, bottom = bottomPillPadding)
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
                                zoomScale = 1f
                                panOffsetX = 0f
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

                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shadowElevation = 3.dp,
                        modifier = Modifier.testTag(pagePillTestTag)
                    ) {
                        Text(
                            text = "${(currentPageIndex + 1).coerceIn(1, pages.size)} / ${pages.size}",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}
