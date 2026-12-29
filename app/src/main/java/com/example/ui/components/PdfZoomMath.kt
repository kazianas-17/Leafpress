package com.example.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Result of a focal-point zoom/pan step using top-left [TransformOrigin(0f, 0f)] math.
 */
data class FocalZoomResult(
    val scale: Float,
    val offset: Offset,
    /**
     * Vertical pan pixels that overflowed the viewport bounds `[minOffsetY, 0f]`.
     * Callers forward `-verticalOverflowPx / scale` to `LazyListState.scrollBy(...)`
     * so users can scroll seamlessly across multi-page PDFs while zoomed in.
     */
    val verticalOverflowPx: Float
)

/**
 * Normalized `[0f..1f]` page-space rectangle describing a region of a single PDF page.
 * Pure Kotlin (no Android framework dependency) so math is directly unit-testable on the JVM.
 */
data class NormalizedPageRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val isEmpty: Boolean get() = width <= 0.0001f || height <= 0.0001f
}

/**
 * Buffered high-DPI tile request in normalized PDF page space `[0f..1f]`, including target
 * bitmap pixel dimensions capped safely at [PdfZoomMath.MAX_TILE_DIMENSION_PX].
 */
data class ViewportTileSpec(
    val pageIndex: Int,
    val tilePageRect: NormalizedPageRect,
    val bitmapWidthPx: Int,
    val bitmapHeightPx: Int,
    val tileScale: Float
)

/**
 * Live screen-space destination coordinates for projecting an already-rendered [NormalizedPageRect]
 * tile onto the current zoom/pan/scroll viewport at 60fps.
 */
data class ProjectedTileBounds(
    val dstLeftPx: Float,
    val dstTopPx: Float,
    val dstWidthPx: Float,
    val dstHeightPx: Float,
    val pageScreenLeftPx: Float,
    val pageScreenTopPx: Float,
    val pageScreenRightPx: Float,
    val pageScreenBottomPx: Float
)

/**
 * Pure-Kotlin focal-point zoom, orientation-safe clamping, overscan tile budgeting,
 * invalidation threshold checks, and live GPU tile projection math.
 *
 * Designed around `Modifier.graphicsLayer { transformOrigin = TransformOrigin(0f, 0f) }`.
 */
object PdfZoomMath {

    const val MIN_SCALE = 1f
    const val MAX_SCALE = 8f
    const val DOUBLE_TAP_SCALE = 2.75f
    const val TILE_ZOOM_THRESHOLD = 1.35f
    const val TILE_OVERSCAN_FRACTION = 0.30f
    const val TILE_SCALE_RERENDER_THRESHOLD = 0.12f
    const val MAX_TILE_DIMENSION_PX = 2048

    /**
     * Clamps translation offset to valid top-left bounds `[viewport - viewport * scale, 0f]`
     * for the current live viewport dimensions (portrait or landscape).
     */
    fun clampOffsetForViewport(
        offset: Offset,
        scale: Float,
        viewportSize: IntSize
    ): Offset {
        if (scale <= 1.005f || viewportSize.width <= 0 || viewportSize.height <= 0) {
            return Offset.Zero
        }
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val minX = (vw - vw * scale).coerceAtMost(0f)
        val minY = (vh - vh * scale).coerceAtMost(0f)
        return Offset(
            x = offset.x.coerceIn(minX, 0f),
            y = offset.y.coerceIn(minY, 0f)
        )
    }

    /**
     * Computes the exact focal-point-preserving zoom and pan transform for a pinch or drag step:
     *
     * ```
     * newScale = (currentScale * zoomChange).coerceIn(1f, maxScale)
     * scaleRatio = newScale / currentScale
     * targetOffset = (currentOffset - centroid) * scaleRatio + centroid + panChange
     * ```
     *
     * Keeps the content point directly under [centroid] invariant in both portrait and landscape.
     */
    fun computeFocalZoomStep(
        currentScale: Float,
        currentOffset: Offset,
        centroid: Offset,
        zoomChange: Float,
        panChange: Offset,
        viewportSize: IntSize,
        maxScale: Float = MAX_SCALE
    ): FocalZoomResult {
        if (viewportSize.width <= 0 || viewportSize.height <= 0) {
            return FocalZoomResult(MIN_SCALE, Offset.Zero, 0f)
        }
        val safeCurrentScale = currentScale.coerceIn(MIN_SCALE, maxScale)
        val newScale = (safeCurrentScale * zoomChange).coerceIn(MIN_SCALE, maxScale)
        if (newScale <= 1.005f) {
            return FocalZoomResult(MIN_SCALE, Offset.Zero, 0f)
        }

        val scaleRatio = newScale / safeCurrentScale
        val rawTarget = (currentOffset - centroid) * scaleRatio + centroid + panChange

        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val minX = (vw - vw * newScale).coerceAtMost(0f)
        val minY = (vh - vh * newScale).coerceAtMost(0f)

        val clampedX = rawTarget.x.coerceIn(minX, 0f)
        val clampedY = rawTarget.y.coerceIn(minY, 0f)
        val overflowY = rawTarget.y - clampedY

        return FocalZoomResult(
            scale = newScale,
            offset = Offset(clampedX, clampedY),
            verticalOverflowPx = overflowY
        )
    }

    /**
     * Computes double-tap zoom toggle (1x <-> [doubleTapScale]) anchored directly on [tapPosition]
     * using live [viewportSize] bounds so portrait and landscape orientations stay exact.
     */
    fun computeDoubleTapZoom(
        currentScale: Float,
        currentOffset: Offset,
        tapPosition: Offset,
        viewportSize: IntSize,
        doubleTapScale: Float = DOUBLE_TAP_SCALE,
        maxScale: Float = MAX_SCALE
    ): FocalZoomResult {
        if (currentScale > 1.15f) {
            return FocalZoomResult(MIN_SCALE, Offset.Zero, 0f)
        }
        val safeCurrent = currentScale.coerceAtLeast(MIN_SCALE)
        val targetScale = doubleTapScale.coerceIn(MIN_SCALE, maxScale)
        val zoomFactor = targetScale / safeCurrent
        return computeFocalZoomStep(
            currentScale = safeCurrent,
            currentOffset = currentOffset,
            centroid = tapPosition,
            zoomChange = zoomFactor,
            panChange = Offset.Zero,
            viewportSize = viewportSize,
            maxScale = maxScale
        )
    }

    /**
     * Computes the exact currently visible region of a zoomed PDF page in normalized `[0f..1f]`
     * page coordinates (without overscan). Returns `null` if the page is offscreen.
     */
    fun computeVisiblePageRect(
        itemTopInLazyColumnPx: Float,
        pageBaseWidthPx: Float,
        pageBaseHeightPx: Float,
        zoomScale: Float,
        offset: Offset,
        viewportSize: IntSize
    ): NormalizedPageRect? {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 ||
            pageBaseWidthPx <= 0f || pageBaseHeightPx <= 0f ||
            zoomScale <= 0f
        ) {
            return null
        }

        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val scaledPageW = pageBaseWidthPx * zoomScale
        val scaledPageH = pageBaseHeightPx * zoomScale

        val pageScreenLeft = offset.x
        val pageScreenTop = itemTopInLazyColumnPx * zoomScale + offset.y
        val pageScreenRight = pageScreenLeft + scaledPageW
        val pageScreenBottom = pageScreenTop + scaledPageH

        val visLeft = max(0f, pageScreenLeft)
        val visTop = max(0f, pageScreenTop)
        val visRight = min(vw, pageScreenRight)
        val visBottom = min(vh, pageScreenBottom)

        if (visRight - visLeft < 2f || visBottom - visTop < 2f) return null

        val normLeft = ((visLeft - pageScreenLeft) / scaledPageW).coerceIn(0f, 1f)
        val normTop = ((visTop - pageScreenTop) / scaledPageH).coerceIn(0f, 1f)
        val normRight = ((visRight - pageScreenLeft) / scaledPageW).coerceIn(normLeft, 1f)
        val normBottom = ((visBottom - pageScreenTop) / scaledPageH).coerceIn(normTop, 1f)

        val rect = NormalizedPageRect(normLeft, normTop, normRight, normBottom)
        return rect.takeUnless { it.isEmpty }
    }

    /**
     * Computes an overscan-buffered [ViewportTileSpec] around the visible viewport (~30% overscan
     * clamped cleanly to PDF page bounds `[0f..1f]` and capped at [maxTileDimensionPx] on the
     * longest texture edge) so minor touches and small pans remain completely inside the rendered
     * high-res tile with zero re-renders.
     */
    fun computeOverscanTileSpec(
        pageIndex: Int,
        itemTopInLazyColumnPx: Float,
        pageBaseWidthPx: Float,
        pageBaseHeightPx: Float,
        zoomScale: Float,
        offset: Offset,
        viewportSize: IntSize,
        overscanFraction: Float = TILE_OVERSCAN_FRACTION,
        maxTileDimensionPx: Int = MAX_TILE_DIMENSION_PX
    ): ViewportTileSpec? {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 ||
            pageBaseWidthPx <= 0f || pageBaseHeightPx <= 0f ||
            zoomScale <= TILE_ZOOM_THRESHOLD
        ) {
            return null
        }

        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val scaledPageW = pageBaseWidthPx * zoomScale
        val scaledPageH = pageBaseHeightPx * zoomScale

        val pageScreenLeft = offset.x
        val pageScreenTop = itemTopInLazyColumnPx * zoomScale + offset.y
        val pageScreenRight = pageScreenLeft + scaledPageW
        val pageScreenBottom = pageScreenTop + scaledPageH

        val visLeft = max(0f, pageScreenLeft)
        val visTop = max(0f, pageScreenTop)
        val visRight = min(vw, pageScreenRight)
        val visBottom = min(vh, pageScreenBottom)

        val visW = visRight - visLeft
        val visH = visBottom - visTop
        if (visW < 2f || visH < 2f) return null

        // Target ~30% overscan on each side, gently bounded on very tall screens so native DPI
        // remains razor-sharp beneath the 2048px safe max texture dimension.
        val desiredPadX = visW * overscanFraction
        val desiredPadY = visH * overscanFraction
        val maxSafePadX = ((maxTileDimensionPx - visW) * 0.5f).coerceAtLeast(visW * 0.15f)
        val maxSafePadY = ((maxTileDimensionPx - visH) * 0.5f).coerceAtLeast(visH * 0.12f)
        val padX = min(desiredPadX, maxSafePadX)
        val padY = min(desiredPadY, maxSafePadY)

        val bufLeft = max(pageScreenLeft, visLeft - padX)
        val bufTop = max(pageScreenTop, visTop - padY)
        val bufRight = min(pageScreenRight, visRight + padX)
        val bufBottom = min(pageScreenBottom, visBottom + padY)

        val bufW = bufRight - bufLeft
        val bufH = bufBottom - bufTop
        if (bufW < 2f || bufH < 2f) return null

        val normLeft = ((bufLeft - pageScreenLeft) / scaledPageW).coerceIn(0f, 1f)
        val normTop = ((bufTop - pageScreenTop) / scaledPageH).coerceIn(0f, 1f)
        val normRight = ((bufRight - pageScreenLeft) / scaledPageW).coerceIn(normLeft, 1f)
        val normBottom = ((bufBottom - pageScreenTop) / scaledPageH).coerceIn(normTop, 1f)
        val tilePageRect = NormalizedPageRect(normLeft, normTop, normRight, normBottom)
        if (tilePageRect.isEmpty) return null

        val longestEdge = max(bufW, bufH).coerceAtLeast(1f)
        val capScale = min(1f, maxTileDimensionPx.toFloat() / longestEdge)
        val bitmapW = (bufW * capScale).roundToInt().coerceIn(2, maxTileDimensionPx)
        val bitmapH = (bufH * capScale).roundToInt().coerceIn(2, maxTileDimensionPx)

        return ViewportTileSpec(
            pageIndex = pageIndex,
            tilePageRect = tilePageRect,
            bitmapWidthPx = bitmapW,
            bitmapHeightPx = bitmapH,
            tileScale = zoomScale
        )
    }

    /**
     * Computes an exact 1:1 native-resolution [ViewportTileSpec] for the visible intersection
     * between the viewport and a single zoomed PDF page, clamped strictly to viewport width/height
     * and [maxTileDimensionPx] with zero wasted offscreen pixels.
     */
    fun computeViewportTileSpec(
        pageIndex: Int,
        itemTopInLazyColumnPx: Float,
        pageBaseWidthPx: Float,
        pageBaseHeightPx: Float,
        zoomScale: Float,
        offset: Offset,
        viewportSize: IntSize,
        maxTileDimensionPx: Int = MAX_TILE_DIMENSION_PX
    ): ViewportTileSpec? {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 ||
            pageBaseWidthPx <= 0f || pageBaseHeightPx <= 0f ||
            zoomScale <= TILE_ZOOM_THRESHOLD
        ) {
            return null
        }

        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val scaledPageW = pageBaseWidthPx * zoomScale
        val scaledPageH = pageBaseHeightPx * zoomScale

        val pageScreenLeft = offset.x
        val pageScreenTop = itemTopInLazyColumnPx * zoomScale + offset.y
        val pageScreenRight = pageScreenLeft + scaledPageW
        val pageScreenBottom = pageScreenTop + scaledPageH

        val visLeft = max(0f, pageScreenLeft)
        val visTop = max(0f, pageScreenTop)
        val visRight = min(vw, pageScreenRight)
        val visBottom = min(vh, pageScreenBottom)

        val visW = visRight - visLeft
        val visH = visBottom - visTop
        if (visW < 2f || visH < 2f) return null

        val normLeft = ((visLeft - pageScreenLeft) / scaledPageW).coerceIn(0f, 1f)
        val normTop = ((visTop - pageScreenTop) / scaledPageH).coerceIn(0f, 1f)
        val normRight = ((visRight - pageScreenLeft) / scaledPageW).coerceIn(normLeft, 1f)
        val normBottom = ((visBottom - pageScreenTop) / scaledPageH).coerceIn(normTop, 1f)
        val tilePageRect = NormalizedPageRect(normLeft, normTop, normRight, normBottom)
        if (tilePageRect.isEmpty) return null

        val maxW = min(viewportSize.width, maxTileDimensionPx).coerceAtLeast(2)
        val maxH = min(viewportSize.height, maxTileDimensionPx).coerceAtLeast(2)
        val bitmapW = visW.roundToInt().coerceIn(2, maxW)
        val bitmapH = visH.roundToInt().coerceIn(2, maxH)

        return ViewportTileSpec(
            pageIndex = pageIndex,
            tilePageRect = tilePageRect,
            bitmapWidthPx = bitmapW,
            bitmapHeightPx = bitmapH,
            tileScale = zoomScale
        )
    }

    /**
     * Determines whether an existing rendered high-DPI tile needs a background refresh.
     *
     * Returns `true` ONLY when:
     * 1. No valid tile exists yet, OR
     * 2. Relative zoom scale change exceeds [scaleThreshold] (`abs(currentScale - tileScale) / tileScale > 0.12f`), OR
     * 3. The currently visible page rect approaches or crosses outside the buffered [existingTileRect]
     *    (ignoring edges already clamped to the PDF page's `0f` or `1f` border).
     */
    fun shouldRerenderTile(
        existingTileRect: NormalizedPageRect?,
        existingTileScale: Float,
        visiblePageRect: NormalizedPageRect,
        currentScale: Float,
        scaleThreshold: Float = TILE_SCALE_RERENDER_THRESHOLD
    ): Boolean {
        if (existingTileRect == null || existingTileRect.isEmpty || existingTileScale <= 0f) {
            return true
        }
        val relativeScaleDelta = abs(currentScale - existingTileScale) / existingTileScale
        if (relativeScaleDelta > scaleThreshold) {
            return true
        }

        // Trigger slightly before reaching the outer overscan border so swapping completes seamlessly
        val edgeMarginX = visiblePageRect.width * 0.04f
        val edgeMarginY = visiblePageRect.height * 0.04f
        val boundaryEps = 0.0005f

        val approachingLeft = existingTileRect.left > boundaryEps &&
            visiblePageRect.left <= existingTileRect.left + edgeMarginX
        val approachingTop = existingTileRect.top > boundaryEps &&
            visiblePageRect.top <= existingTileRect.top + edgeMarginY
        val approachingRight = existingTileRect.right < 1f - boundaryEps &&
            visiblePageRect.right >= existingTileRect.right - edgeMarginX
        val approachingBottom = existingTileRect.bottom < 1f - boundaryEps &&
            visiblePageRect.bottom >= existingTileRect.bottom - edgeMarginY

        return approachingLeft || approachingTop || approachingRight || approachingBottom
    }

    /**
     * Maps a cached tile's normalized [tilePageRect] onto live screen pixel coordinates using the
     * active [zoomScale], [offset], and LazyColumn item offset so already-rendered sharp tiles
     * track touch/pan/pinch gestures smoothly at 60fps without flashing back to blurry base pages.
     */
    fun projectTileToScreen(
        tilePageRect: NormalizedPageRect,
        itemTopInLazyColumnPx: Float,
        pageBaseWidthPx: Float,
        pageBaseHeightPx: Float,
        zoomScale: Float,
        offset: Offset
    ): ProjectedTileBounds {
        val scaledPageW = pageBaseWidthPx * zoomScale
        val scaledPageH = pageBaseHeightPx * zoomScale
        val pageScreenLeft = offset.x
        val pageScreenTop = itemTopInLazyColumnPx * zoomScale + offset.y
        val pageScreenRight = pageScreenLeft + scaledPageW
        val pageScreenBottom = pageScreenTop + scaledPageH

        val dstLeft = pageScreenLeft + tilePageRect.left * scaledPageW
        val dstTop = pageScreenTop + tilePageRect.top * scaledPageH
        val dstRight = pageScreenLeft + tilePageRect.right * scaledPageW
        val dstBottom = pageScreenTop + tilePageRect.bottom * scaledPageH

        return ProjectedTileBounds(
            dstLeftPx = dstLeft,
            dstTopPx = dstTop,
            dstWidthPx = (dstRight - dstLeft).coerceAtLeast(1f),
            dstHeightPx = (dstBottom - dstTop).coerceAtLeast(1f),
            pageScreenLeftPx = pageScreenLeft,
            pageScreenTopPx = pageScreenTop,
            pageScreenRightPx = pageScreenRight,
            pageScreenBottomPx = pageScreenBottom
        )
    }
}
