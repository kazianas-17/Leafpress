package com.example.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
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
 * Exact screen-space intersection and zoomed-page crop coordinates for rendering
 * a full-DPI viewport tile of a visible zoomed PDF page.
 */
data class ViewportTileSpec(
    val pageIndex: Int,
    val screenLeftPx: Float,
    val screenTopPx: Float,
    val tileWidthPx: Int,
    val tileHeightPx: Int,
    val cropOffsetXPx: Float,
    val cropOffsetYPx: Float
)

/**
 * Pure-Kotlin focal-point zoom, orientation-safe clamping, and high-DPI viewport tile math.
 * Designed around `Modifier.graphicsLayer { transformOrigin = TransformOrigin(0f, 0f) }`.
 */
object PdfZoomMath {

    const val MIN_SCALE = 1f
    const val MAX_SCALE = 8f
    const val DOUBLE_TAP_SCALE = 2.75f
    const val TILE_ZOOM_THRESHOLD = 1.15f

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
     * Computes the exact screen-space intersection and zoomed-page crop offset for rendering a
     * viewport-clipped full-DPI tile of a visible page inside a `TransformOrigin(0f, 0f)` scaled
     * LazyColumn viewport.
     */
    fun computeVisibleTileSpec(
        pageIndex: Int,
        itemTopInLazyColumnPx: Float,
        pageBaseWidthPx: Float,
        pageBaseHeightPx: Float,
        zoomScale: Float,
        offset: Offset,
        viewportSize: IntSize
    ): ViewportTileSpec? {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 || zoomScale <= TILE_ZOOM_THRESHOLD) {
            return null
        }
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()

        val pageScreenLeft = offset.x
        val pageScreenTop = itemTopInLazyColumnPx * zoomScale + offset.y
        val pageScreenRight = pageScreenLeft + pageBaseWidthPx * zoomScale
        val pageScreenBottom = pageScreenTop + pageBaseHeightPx * zoomScale

        val visLeft = max(0f, pageScreenLeft)
        val visTop = max(0f, pageScreenTop)
        val visRight = min(vw, pageScreenRight)
        val visBottom = min(vh, pageScreenBottom)

        val tileW = (visRight - visLeft).roundToInt()
        val tileH = (visBottom - visTop).roundToInt()
        if (tileW < 2 || tileH < 2) return null

        val cropOffsetX = (visLeft - pageScreenLeft).coerceAtLeast(0f)
        val cropOffsetY = (visTop - pageScreenTop).coerceAtLeast(0f)

        return ViewportTileSpec(
            pageIndex = pageIndex,
            screenLeftPx = visLeft,
            screenTopPx = visTop,
            tileWidthPx = tileW.coerceAtMost(viewportSize.width),
            tileHeightPx = tileH.coerceAtMost(viewportSize.height),
            cropOffsetXPx = cropOffsetX,
            cropOffsetYPx = cropOffsetY
        )
    }
}
