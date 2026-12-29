package com.example.ui.spreadsheet

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.leafpress.app.engine.GridCellData
import com.leafpress.app.engine.GridCellStyle
import com.leafpress.app.engine.GridMergeSpan
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val COL_HEADER_HEIGHT_PT = 22f
private const val ROW_HEADER_WIDTH_PT = 40f

/**
 * Viewport-culled 2D Compose Canvas spreadsheet renderer with:
 * - Accurate column widths, row heights, auto-fitted wrapped/multiline rows
 * - Full merged cells, Excel borders, text alignment, bold/italic/underline/strike
 * - Rightward text overflow into empty unstyled cells for unwrapped left-aligned text
 * - Embedded anchored images decoded on-demand into an in-memory cache
 * - Sticky frozen panes (`freezeRows`, `freezeCols`) and sticky A/B/C & 1/2/3 headers
 * - Smooth 2D pan + pinch-to-zoom (0.20x..3.0x) and exact inverse-transform tap hit-testing
 * - Original White / Neutral Paper default & Adaptive Dark rendering modes
 */
internal const val SHEET_MIN_ZOOM = 0.20f
internal const val SHEET_MAX_ZOOM = 3.0f

internal fun computeSheetFitWidthZoom(
    sheet: PreparedGridSheet,
    availWidthPx: Float,
    basePtToPx: Float
): Float {
    if (availWidthPx <= 0f || basePtToPx <= 0f || sheet.totalWidthPt <= 0f) return 1.0f
    val totalUsedWidthPx = sheet.totalWidthPt * basePtToPx
    return if (totalUsedWidthPx > availWidthPx) {
        (availWidthPx / totalUsedWidthPx).coerceIn(0.35f, 1.0f)
    } else {
        1.0f
    }
}

private data class GridViewportGeometry(
    val viewW: Float,
    val viewH: Float,
    val rowHeaderPx: Float,
    val colHeaderPx: Float,
    val ptToPx: Float,
    val visFreezeWPx: Float,
    val visFreezeHPx: Float,
    val scrollXPt: Float,
    val scrollYPt: Float
) {
    /**
     * Exact inverse of the canvas draw translation (`contentLeft - scrollXPt * ptToPx`),
     * handling frozen rows/columns and returning `null` for header/corner taps.
     */
    fun screenToSheetPt(tapX: Float, tapY: Float): Pair<Float, Float>? {
        if (tapX < rowHeaderPx || tapY < colHeaderPx || ptToPx <= 0f) return null
        val localX = tapX - rowHeaderPx
        val localY = tapY - colHeaderPx
        val sheetXPt = if (localX < visFreezeWPx) {
            localX / ptToPx
        } else {
            scrollXPt + (localX / ptToPx)
        }
        val sheetYPt = if (localY < visFreezeHPx) {
            localY / ptToPx
        } else {
            scrollYPt + (localY / ptToPx)
        }
        return sheetXPt to sheetYPt
    }
}

private fun buildGridViewportGeometry(
    sheet: PreparedGridSheet,
    viewW: Float,
    viewH: Float,
    scrollXPt: Float,
    scrollYPt: Float,
    zoomScale: Float,
    basePtToPx: Float
): GridViewportGeometry {
    val showHeadings = sheet.model.showHeadings
    val headerZoom = zoomScale.coerceIn(0.75f, 1.4f)
    val rowHeaderPx = if (showHeadings) ROW_HEADER_WIDTH_PT * basePtToPx * headerZoom else 0f
    val colHeaderPx = if (showHeadings) COL_HEADER_HEIGHT_PT * basePtToPx * headerZoom else 0f
    val ptToPx = basePtToPx * zoomScale
    val contentW = max(1f, viewW - rowHeaderPx)
    val contentH = max(1f, viewH - colHeaderPx)
    val visFreezeWPx = min(sheet.freezeWidthPt * ptToPx, contentW)
    val visFreezeHPx = min(sheet.freezeHeightPt * ptToPx, contentH)
    return GridViewportGeometry(
        viewW = viewW,
        viewH = viewH,
        rowHeaderPx = rowHeaderPx,
        colHeaderPx = colHeaderPx,
        ptToPx = ptToPx,
        visFreezeWPx = visFreezeWPx,
        visFreezeHPx = visFreezeHPx,
        scrollXPt = scrollXPt,
        scrollYPt = scrollYPt
    )
}

/**
 * Single shared geometry helper used by BOTH the cell drawing pass AND the selection highlight pass.
 * Computes exact screen-space pixel bounds for a cell or merged span `[startRow..endRow, startCol..endCol]`,
 * handling frozen rows/columns and scroll offsets identically everywhere.
 */
private fun computeCellScreenRect(
    startRow: Int,
    startCol: Int,
    endRow: Int,
    endCol: Int,
    colLeft: FloatArray,
    rowTop: FloatArray,
    freezeRows: Int,
    freezeCols: Int,
    zoom: Float,
    scrollX: Float,
    scrollY: Float,
    rowHeaderW: Float,
    colHeaderH: Float
): RectF {
    val maxColIdx = (colLeft.size - 1).coerceAtLeast(0)
    val maxRowIdx = (rowTop.size - 1).coerceAtLeast(0)
    val sc = startCol.coerceIn(0, (maxColIdx - 1).coerceAtLeast(0))
    val ec = endCol.coerceIn(sc, (maxColIdx - 1).coerceAtLeast(0))
    val sr = startRow.coerceIn(0, (maxRowIdx - 1).coerceAtLeast(0))
    val er = endRow.coerceIn(sr, (maxRowIdx - 1).coerceAtLeast(0))

    val isFrozenCol = sc < freezeCols
    val isFrozenRow = sr < freezeRows
    val left = rowHeaderW + colLeft[sc] * zoom - if (isFrozenCol) 0f else scrollX
    val right = rowHeaderW + colLeft[(ec + 1).coerceAtMost(maxColIdx)] * zoom - if (ec < freezeCols) 0f else scrollX
    val top = colHeaderH + rowTop[sr] * zoom - if (isFrozenRow) 0f else scrollY
    val bottom = colHeaderH + rowTop[(er + 1).coerceAtMost(maxRowIdx)] * zoom - if (er < freezeRows) 0f else scrollY
    return RectF(left, top, right, bottom)
}

@Composable
internal fun SpreadsheetCanvasView(
    sheet: PreparedGridSheet,
    scrollXPt: Float,
    scrollYPt: Float,
    zoomScale: Float,
    adaptiveDark: Boolean,
    selectedCell: SheetCellCoord?,
    searchMatchesSet: Set<SheetCellCoord>,
    activeSearchMatch: SheetCellCoord?,
    imageCache: Map<String, Bitmap>,
    onScrollAndZoomChange: (newScrollXPt: Float, newScrollYPt: Float, newZoom: Float) -> Unit,
    onViewportSizeChanged: (availWidthPx: Float, availHeightPx: Float, ptToPx: Float, basePtToPx: Float) -> Unit,
    onCellTap: (row: Int, col: Int) -> Unit,
    onCellDeselect: () -> Unit,
    onDoubleTapReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    // 1 Excel pt = ~1.333dp for comfortable mobile legibility at 1.0x zoom
    val basePtToPx = remember(density) { density.density * 1.333f }

    val bgPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val strokePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    val textPaint = remember { TextPaint(Paint.ANTI_ALIAS_FLAG) }
    val headerTextPaint = remember {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val bmpPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }

    val palette = remember(adaptiveDark) {
        if (adaptiveDark) {
            GridRenderPalette(
                sheetBg = Color.rgb(20, 25, 31),
                gridline = Color.rgb(44, 53, 64),
                headerBg = Color.rgb(29, 36, 45),
                headerBorder = Color.rgb(52, 62, 74),
                headerText = Color.rgb(168, 180, 194),
                headerSelectedBg = Color.rgb(41, 66, 98),
                headerSelectedText = Color.rgb(138, 196, 255),
                selectionFill = Color.argb(46, 88, 166, 255),
                selectionStroke = Color.rgb(96, 172, 255),
                matchFill = Color.argb(85, 219, 172, 48),
                activeMatchFill = Color.argb(150, 240, 176, 40),
                freezeDivider = Color.rgb(88, 108, 128)
            )
        } else {
            GridRenderPalette(
                sheetBg = Color.WHITE,
                gridline = Color.rgb(0xD8, 0xDE, 0xE4),
                headerBg = Color.rgb(0xF1, 0xF3, 0xF5),
                headerBorder = Color.rgb(0xD8, 0xDE, 0xE4),
                headerText = Color.rgb(0x4A, 0x55, 0x68),
                headerSelectedBg = Color.rgb(214, 232, 252),
                headerSelectedText = Color.rgb(18, 92, 196),
                selectionFill = Color.argb(38, 26, 115, 232),
                selectionStroke = Color.rgb(26, 115, 232),
                matchFill = Color.argb(85, 255, 224, 102),
                activeMatchFill = Color.argb(170, 255, 196, 61),
                freezeDivider = Color.rgb(120, 134, 150)
            )
        }
    }

    val latestSheet by rememberUpdatedState(sheet)
    val latestScrollX by rememberUpdatedState(scrollXPt)
    val latestScrollY by rememberUpdatedState(scrollYPt)
    val latestZoom by rememberUpdatedState(zoomScale)
    val latestOnCellTap by rememberUpdatedState(onCellTap)
    val latestOnCellDeselect by rememberUpdatedState(onCellDeselect)
    val latestOnDoubleTapReset by rememberUpdatedState(onDoubleTapReset)
    val latestOnScrollAndZoomChange by rememberUpdatedState(onScrollAndZoomChange)
    val scope = rememberCoroutineScope()
    val flingState = remember { arrayOfNulls<Job>(1) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("sheet_canvas_grid")
            .pointerInput(basePtToPx) {
                detectTapGestures(
                    onDoubleTap = {
                        flingState[0]?.cancel()
                        latestOnDoubleTapReset()
                    },
                    onTap = { tap ->
                        flingState[0]?.cancel()
                        val curSheet = latestSheet
                        val geom = buildGridViewportGeometry(
                            sheet = curSheet,
                            viewW = size.width.toFloat(),
                            viewH = size.height.toFloat(),
                            scrollXPt = latestScrollX,
                            scrollYPt = latestScrollY,
                            zoomScale = latestZoom,
                            basePtToPx = basePtToPx
                        )
                        // Corner header or row/col header taps clear selection cleanly
                        val sheetPt = geom.screenToSheetPt(tap.x, tap.y)
                        if (sheetPt == null) {
                            latestOnCellDeselect()
                            return@detectTapGestures
                        }
                        val (sheetXPt, sheetYPt) = sheetPt
                        // Tapping outside used grid bounds clears selection cleanly
                        if (sheetXPt < 0f || sheetYPt < 0f ||
                            sheetXPt >= curSheet.totalWidthPt || sheetYPt >= curSheet.totalHeightPt ||
                            curSheet.rowCount <= 0 || curSheet.colCount <= 0
                        ) {
                            latestOnCellDeselect()
                            return@detectTapGestures
                        }
                        val col = findFirstVisibleIndex(curSheet.colLeft, sheetXPt)
                        val row = findFirstVisibleIndex(curSheet.rowTop, sheetYPt)
                        val (anchorRow, anchorCol) = curSheet.resolveAnchor(row, col)
                        latestOnCellTap(anchorRow, anchorCol)
                    }
                )
            }
            .pointerInput(basePtToPx) {
                val decay = FloatExponentialDecaySpec(frictionMultiplier = 1.6f)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    flingState[0]?.cancel()
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var liveScrollX = latestScrollX
                    var liveScrollY = latestScrollY
                    var liveZoom = latestZoom
                    var didPan = false
                    var didPinch = false

                    do {
                        val event = awaitPointerEvent()
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.size == 1) {
                            val ch = pressedChanges.first()
                            velocityTracker.addPosition(ch.uptimeMillis, ch.position)
                        }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val isPinch = pressedChanges.size >= 2 && abs(zoomChange - 1f) > 0.002f
                        val isPan = panChange.getDistance() > 0.5f

                        if ((isPinch || isPan) && pressedChanges.isNotEmpty()) {
                            if (isPinch) didPinch = true
                            if (isPan && !isPinch) didPan = true

                            val curSheet = latestSheet
                            val newZoom = (liveZoom * zoomChange).coerceIn(SHEET_MIN_ZOOM, SHEET_MAX_ZOOM)
                            val newGeom = buildGridViewportGeometry(
                                sheet = curSheet,
                                viewW = size.width.toFloat(),
                                viewH = size.height.toFloat(),
                                scrollXPt = liveScrollX,
                                scrollYPt = liveScrollY,
                                zoomScale = newZoom,
                                basePtToPx = basePtToPx
                            )
                            val availW = max(1f, size.width - newGeom.rowHeaderPx)
                            val availH = max(1f, size.height - newGeom.colHeaderPx)
                            val maxScrollX = max(0f, curSheet.totalWidthPt - availW / newGeom.ptToPx)
                            val maxScrollY = max(0f, curSheet.totalHeightPt - availH / newGeom.ptToPx)

                            liveScrollX = (liveScrollX - panChange.x / newGeom.ptToPx).coerceIn(0f, maxScrollX)
                            liveScrollY = (liveScrollY - panChange.y / newGeom.ptToPx).coerceIn(0f, maxScrollY)
                            liveZoom = newZoom

                            latestOnScrollAndZoomChange(liveScrollX, liveScrollY, liveZoom)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (pressedChanges.isNotEmpty())

                    if (didPan && !didPinch) {
                        val vel = velocityTracker.calculateVelocity()
                        val curSheet = latestSheet
                        val activeGeom = buildGridViewportGeometry(
                            sheet = curSheet,
                            viewW = size.width.toFloat(),
                            viewH = size.height.toFloat(),
                            scrollXPt = liveScrollX,
                            scrollYPt = liveScrollY,
                            zoomScale = liveZoom,
                            basePtToPx = basePtToPx
                        )
                        val availW = max(1f, size.width - activeGeom.rowHeaderPx)
                        val availH = max(1f, size.height - activeGeom.colHeaderPx)
                        val maxScrollX = max(0f, curSheet.totalWidthPt - availW / activeGeom.ptToPx)
                        val maxScrollY = max(0f, curSheet.totalHeightPt - availH / activeGeom.ptToPx)
                        val vxPt = -vel.x / activeGeom.ptToPx
                        val vyPt = -vel.y / activeGeom.ptToPx
                        if (abs(vxPt) > 60f || abs(vyPt) > 60f) {
                            flingState[0] = scope.launch {
                                var prevX = 0f
                                var prevY = 0f
                                var curX = liveScrollX
                                var curY = liveScrollY
                                val jobX = launch {
                                    if (abs(vxPt) > 60f) {
                                        animateDecay(0f, vxPt, decay) { value, _ ->
                                            val delta = value - prevX
                                            prevX = value
                                            curX = (curX + delta).coerceIn(0f, maxScrollX)
                                            latestOnScrollAndZoomChange(curX, curY, liveZoom)
                                        }
                                    }
                                }
                                val jobY = launch {
                                    if (abs(vyPt) > 60f) {
                                        animateDecay(0f, vyPt, decay) { value, _ ->
                                            val delta = value - prevY
                                            prevY = value
                                            curY = (curY + delta).coerceIn(0f, maxScrollY)
                                            latestOnScrollAndZoomChange(curX, curY, liveZoom)
                                        }
                                    }
                                }
                                jobX.join()
                                jobY.join()
                            }
                        }
                    }
                }
            }
    ) {
        val viewW = size.width
        val viewH = size.height
        val geom = buildGridViewportGeometry(
            sheet = sheet,
            viewW = viewW,
            viewH = viewH,
            scrollXPt = scrollXPt,
            scrollYPt = scrollYPt,
            zoomScale = zoomScale,
            basePtToPx = basePtToPx
        )
        val ptToPx = geom.ptToPx
        val contentLeft = geom.rowHeaderPx
        val contentTop = geom.colHeaderPx
        val contentW = max(1f, viewW - contentLeft)
        val contentH = max(1f, viewH - contentTop)
        val visFreezeW = geom.visFreezeWPx
        val visFreezeH = geom.visFreezeHPx
        val showHeadings = sheet.model.showHeadings

        onViewportSizeChanged(viewW - contentLeft, viewH - contentTop, ptToPx, basePtToPx)

        val scrollXPx = scrollXPt * ptToPx
        val scrollYPx = scrollYPt * ptToPx
        val freezeRows = sheet.model.freezeRows.coerceIn(0, sheet.rowCount)
        val freezeCols = sheet.model.freezeCols.coerceIn(0, sheet.colCount)

        drawIntoCanvas { composeCanvas ->
            val nc = composeCanvas.nativeCanvas

            // Full sheet background
            bgPaint.color = palette.sheetBg
            nc.drawRect(0f, 0f, viewW, viewH, bgPaint)

            val bodyStartXPt = scrollXPt
            val bodyEndXPt = scrollXPt + contentW / ptToPx
            val bodyStartYPt = scrollYPt
            val bodyEndYPt = scrollYPt + contentH / ptToPx

            // 1. Main scrollable body quadrant (no extra canvas.translate — unified screen coordinates)
            if (sheet.rowCount > freezeRows && sheet.colCount > freezeCols) {
                nc.withClip(contentLeft + visFreezeW, contentTop + visFreezeH, viewW, viewH) {
                    drawGridRegion(
                        canvas = nc,
                        sheet = sheet,
                        rowStart = findFirstVisibleIndex(sheet.rowTop, max(0f, bodyStartYPt + visFreezeH / ptToPx))
                            .coerceAtLeast(freezeRows),
                        rowEnd = findFirstVisibleIndex(sheet.rowTop, bodyEndYPt)
                            .coerceAtLeast(freezeRows),
                        colStart = findFirstVisibleIndex(sheet.colLeft, max(0f, bodyStartXPt + visFreezeW / ptToPx))
                            .coerceAtLeast(freezeCols),
                        colEnd = findFirstVisibleIndex(sheet.colLeft, bodyEndXPt)
                            .coerceAtLeast(freezeCols),
                        freezeRows = freezeRows,
                        freezeCols = freezeCols,
                        ptToPx = ptToPx,
                        scrollXPx = scrollXPx,
                        scrollYPx = scrollYPx,
                        rowHeaderW = contentLeft,
                        colHeaderH = contentTop,
                        adaptiveDark = adaptiveDark,
                        palette = palette,
                        searchMatchesSet = searchMatchesSet,
                        activeSearchMatch = activeSearchMatch,
                        imageCache = imageCache,
                        bgPaint = bgPaint,
                        strokePaint = strokePaint,
                        textPaint = textPaint,
                        bmpPaint = bmpPaint
                    )
                }
            }

            // 2. Frozen top rows (scroll horizontally with body, pinned vertically)
            if (freezeRows > 0 && sheet.colCount > freezeCols) {
                nc.withClip(contentLeft + visFreezeW, contentTop, viewW, contentTop + visFreezeH) {
                    drawGridRegion(
                        canvas = nc,
                        sheet = sheet,
                        rowStart = 0,
                        rowEnd = freezeRows - 1,
                        colStart = findFirstVisibleIndex(sheet.colLeft, max(0f, bodyStartXPt + visFreezeW / ptToPx))
                            .coerceAtLeast(freezeCols),
                        colEnd = findFirstVisibleIndex(sheet.colLeft, bodyEndXPt)
                            .coerceAtLeast(freezeCols),
                        freezeRows = freezeRows,
                        freezeCols = freezeCols,
                        ptToPx = ptToPx,
                        scrollXPx = scrollXPx,
                        scrollYPx = scrollYPx,
                        rowHeaderW = contentLeft,
                        colHeaderH = contentTop,
                        adaptiveDark = adaptiveDark,
                        palette = palette,
                        searchMatchesSet = searchMatchesSet,
                        activeSearchMatch = activeSearchMatch,
                        imageCache = imageCache,
                        bgPaint = bgPaint,
                        strokePaint = strokePaint,
                        textPaint = textPaint,
                        bmpPaint = bmpPaint
                    )
                }
            }

            // 3. Frozen left columns (scroll vertically with body, pinned horizontally)
            if (freezeCols > 0 && sheet.rowCount > freezeRows) {
                nc.withClip(contentLeft, contentTop + visFreezeH, contentLeft + visFreezeW, viewH) {
                    drawGridRegion(
                        canvas = nc,
                        sheet = sheet,
                        rowStart = findFirstVisibleIndex(sheet.rowTop, max(0f, bodyStartYPt + visFreezeH / ptToPx))
                            .coerceAtLeast(freezeRows),
                        rowEnd = findFirstVisibleIndex(sheet.rowTop, bodyEndYPt)
                            .coerceAtLeast(freezeRows),
                        colStart = 0,
                        colEnd = freezeCols - 1,
                        freezeRows = freezeRows,
                        freezeCols = freezeCols,
                        ptToPx = ptToPx,
                        scrollXPx = scrollXPx,
                        scrollYPx = scrollYPx,
                        rowHeaderW = contentLeft,
                        colHeaderH = contentTop,
                        adaptiveDark = adaptiveDark,
                        palette = palette,
                        searchMatchesSet = searchMatchesSet,
                        activeSearchMatch = activeSearchMatch,
                        imageCache = imageCache,
                        bgPaint = bgPaint,
                        strokePaint = strokePaint,
                        textPaint = textPaint,
                        bmpPaint = bmpPaint
                    )
                }
            }

            // 4. Frozen top-left corner quadrant
            if (freezeRows > 0 && freezeCols > 0) {
                nc.withClip(contentLeft, contentTop, contentLeft + visFreezeW, contentTop + visFreezeH) {
                    drawGridRegion(
                        canvas = nc,
                        sheet = sheet,
                        rowStart = 0,
                        rowEnd = freezeRows - 1,
                        colStart = 0,
                        colEnd = freezeCols - 1,
                        freezeRows = freezeRows,
                        freezeCols = freezeCols,
                        ptToPx = ptToPx,
                        scrollXPx = scrollXPx,
                        scrollYPx = scrollYPx,
                        rowHeaderW = contentLeft,
                        colHeaderH = contentTop,
                        adaptiveDark = adaptiveDark,
                        palette = palette,
                        searchMatchesSet = searchMatchesSet,
                        activeSearchMatch = activeSearchMatch,
                        imageCache = imageCache,
                        bgPaint = bgPaint,
                        strokePaint = strokePaint,
                        textPaint = textPaint,
                        bmpPaint = bmpPaint
                    )
                }
            }

            // Subtle freeze pane divider lines
            if (freezeRows > 0 && scrollYPt > 1f) {
                strokePaint.color = palette.freezeDivider
                strokePaint.strokeWidth = max(1.5f, basePtToPx * 0.9f)
                val y = contentTop + visFreezeH
                nc.drawLine(contentLeft, y, viewW, y, strokePaint)
            }
            if (freezeCols > 0 && scrollXPt > 1f) {
                strokePaint.color = palette.freezeDivider
                strokePaint.strokeWidth = max(1.5f, basePtToPx * 0.9f)
                val x = contentLeft + visFreezeW
                nc.drawLine(x, contentTop, x, viewH, strokePaint)
            }
        }

        // Layer 6: Selected cell / merged span highlight using the EXACT SAME computeCellScreenRect helper
        if (selectedCell != null &&
            selectedCell.row in 0 until sheet.rowCount &&
            selectedCell.col in 0 until sheet.colCount
        ) {
            val selectedMerge = sheet.mergeAt(selectedCell.row, selectedCell.col)
            val sr = (selectedMerge?.startRow ?: selectedCell.row).coerceIn(0, sheet.rowCount - 1)
            val er = (selectedMerge?.endRow ?: selectedCell.row).coerceIn(sr, sheet.rowCount - 1)
            val sc = (selectedMerge?.startCol ?: selectedCell.col).coerceIn(0, sheet.colCount - 1)
            val ec = (selectedMerge?.endCol ?: selectedCell.col).coerceIn(sc, sheet.colCount - 1)

            val selRect = computeCellScreenRect(
                startRow = sr,
                startCol = sc,
                endRow = er,
                endCol = ec,
                colLeft = sheet.colLeft,
                rowTop = sheet.rowTop,
                freezeRows = freezeRows,
                freezeCols = freezeCols,
                zoom = ptToPx,
                scrollX = scrollXPx,
                scrollY = scrollYPx,
                rowHeaderW = contentLeft,
                colHeaderH = contentTop
            )

            if (selRect.right > selRect.left && selRect.bottom > selRect.top) {
                val isFrozenRow = sr < freezeRows
                val isFrozenCol = sc < freezeCols
                val clipLeft = if (isFrozenCol) contentLeft else contentLeft + visFreezeW
                val clipTop = if (isFrozenRow) contentTop else contentTop + visFreezeH
                val clipRight = if (isFrozenCol && ec < freezeCols) contentLeft + visFreezeW else viewW
                val clipBottom = if (isFrozenRow && er < freezeRows) contentTop + visFreezeH else viewH

                if (clipRight > clipLeft && clipBottom > clipTop) {
                    clipRect(
                        left = clipLeft,
                        top = clipTop,
                        right = clipRight,
                        bottom = clipBottom
                    ) {
                        val topLeft = Offset(selRect.left, selRect.top)
                        val rectSize = Size(selRect.width(), selRect.height())
                        drawRect(
                            color = ComposeColor(palette.selectionFill),
                            topLeft = topLeft,
                            size = rectSize
                        )
                        drawRect(
                            color = ComposeColor(palette.selectionStroke),
                            topLeft = topLeft,
                            size = rectSize,
                            style = Stroke(width = max(2f, ptToPx * 1.6f))
                        )
                    }
                }
            }
        }

        // 5. Sticky Column & Row Headers drawn last so borders never bleed over headers
        if (showHeadings) {
            drawIntoCanvas { composeCanvas ->
                drawStickyHeaders(
                    canvas = composeCanvas.nativeCanvas,
                    sheet = sheet,
                    contentLeft = contentLeft,
                    contentTop = contentTop,
                    viewW = viewW,
                    viewH = viewH,
                    scrollXPt = scrollXPt,
                    scrollYPt = scrollYPt,
                    visFreezeW = visFreezeW,
                    visFreezeH = visFreezeH,
                    ptToPx = ptToPx,
                    headerTextSizePx = (9.5f * basePtToPx * zoomScale.coerceIn(0.8f, 1.35f)),
                    selectedCell = selectedCell,
                    palette = palette,
                    bgPaint = bgPaint,
                    strokePaint = strokePaint,
                    headerTextPaint = headerTextPaint
                )
            }
        }
    }
}

private data class GridRenderPalette(
    val sheetBg: Int,
    val gridline: Int,
    val headerBg: Int,
    val headerBorder: Int,
    val headerText: Int,
    val headerSelectedBg: Int,
    val headerSelectedText: Int,
    val selectionFill: Int,
    val selectionStroke: Int,
    val matchFill: Int,
    val activeMatchFill: Int,
    val freezeDivider: Int
)

private fun drawGridRegion(
    canvas: Canvas,
    sheet: PreparedGridSheet,
    rowStart: Int,
    rowEnd: Int,
    colStart: Int,
    colEnd: Int,
    freezeRows: Int,
    freezeCols: Int,
    ptToPx: Float,
    scrollXPx: Float,
    scrollYPx: Float,
    rowHeaderW: Float,
    colHeaderH: Float,
    adaptiveDark: Boolean,
    palette: GridRenderPalette,
    searchMatchesSet: Set<SheetCellCoord>,
    activeSearchMatch: SheetCellCoord?,
    imageCache: Map<String, Bitmap>,
    bgPaint: Paint,
    strokePaint: Paint,
    textPaint: TextPaint,
    bmpPaint: Paint
) {
    if (sheet.rowCount == 0 || sheet.colCount == 0) return
    val r0 = rowStart.coerceIn(0, sheet.rowCount - 1)
    val r1 = rowEnd.coerceIn(r0, sheet.rowCount - 1)
    val c0 = colStart.coerceIn(0, sheet.colCount - 1)
    val c1 = colEnd.coerceIn(c0, sheet.colCount - 1)

    val regionRect = computeCellScreenRect(
        startRow = r0,
        startCol = c0,
        endRow = r1,
        endCol = c1,
        colLeft = sheet.colLeft,
        rowTop = sheet.rowTop,
        freezeRows = freezeRows,
        freezeCols = freezeCols,
        zoom = ptToPx,
        scrollX = scrollXPx,
        scrollY = scrollYPx,
        rowHeaderW = rowHeaderW,
        colHeaderH = colHeaderH
    )
    val regionLeftPx = regionRect.left
    val regionRightPx = regionRect.right
    val regionTopPx = regionRect.top
    val regionBottomPx = regionRect.bottom

    val xShift = rowHeaderW - if (c0 < freezeCols) 0f else scrollXPx
    val yShift = colHeaderH - if (r0 < freezeRows) 0f else scrollYPx

    // Fill region background
    bgPaint.color = palette.sheetBg
    canvas.drawRect(regionLeftPx, regionTopPx, regionRightPx, regionBottomPx, bgPaint)

    // Layer 1: Subtle gridlines (if enabled)
    if (sheet.model.showGridlines) {
        strokePaint.color = palette.gridline
        strokePaint.strokeWidth = max(1f, ptToPx * 0.45f)
        for (r in r0..r1 + 1) {
            val y = yShift + sheet.rowTop[r] * ptToPx
            canvas.drawLine(regionLeftPx, y, regionRightPx, y, strokePaint)
        }
        for (c in c0..c1 + 1) {
            val x = xShift + sheet.colLeft[c] * ptToPx
            canvas.drawLine(x, regionTopPx, x, regionBottomPx, strokePaint)
        }
    }

    // Track drawn merges so each multi-cell merge is painted exactly once
    val drawnMerges = HashSet<Long>()

    // Layer 2: Cell background fills (skip covered merge slaves)
    for (r in r0..r1) {
        if (sheet.rowHeightPt(r) <= 0f) continue
        for (c in c0..c1) {
            if (sheet.colWidthPt(c) <= 0f) continue
            val merge = sheet.mergeAt(r, c)
            val anchorR = merge?.startRow ?: r
            val anchorC = merge?.startCol ?: c
            if (merge != null && !drawnMerges.add(cellKey(anchorR, anchorC))) continue

            val cell = sheet.cellAt(anchorR, anchorC)
            val style = sheet.styleFor(cell)
            val fill = resolveCellBackgroundColor(style, adaptiveDark)
            val cellRect = computeCellScreenRect(
                startRow = anchorR,
                startCol = anchorC,
                endRow = merge?.endRow ?: anchorR,
                endCol = merge?.endCol ?: anchorC,
                colLeft = sheet.colLeft,
                rowTop = sheet.rowTop,
                freezeRows = freezeRows,
                freezeCols = freezeCols,
                zoom = ptToPx,
                scrollX = scrollXPx,
                scrollY = scrollYPx,
                rowHeaderW = rowHeaderW,
                colHeaderH = colHeaderH
            )

            if (fill != null) {
                bgPaint.color = fill
                canvas.drawRect(cellRect, bgPaint)
            } else if (merge != null && sheet.model.showGridlines) {
                // Wipe internal gridlines inside merged cell with clean sheet background
                bgPaint.color = palette.sheetBg
                canvas.drawRect(
                    cellRect.left + 0.5f,
                    cellRect.top + 0.5f,
                    cellRect.right - 0.5f,
                    cellRect.bottom - 0.5f,
                    bgPaint
                )
            }

            // Search match highlights
            val coord = SheetCellCoord(anchorR, anchorC)
            if (activeSearchMatch == coord) {
                bgPaint.color = palette.activeMatchFill
                canvas.drawRect(cellRect, bgPaint)
            } else if (coord in searchMatchesSet) {
                bgPaint.color = palette.matchFill
                canvas.drawRect(cellRect, bgPaint)
            }
        }
    }

    // Layer 3: Explicit cell borders
    drawnMerges.clear()
    for (r in r0..r1) {
        if (sheet.rowHeightPt(r) <= 0f) continue
        for (c in c0..c1) {
            if (sheet.colWidthPt(c) <= 0f) continue
            val merge = sheet.mergeAt(r, c)
            val anchorR = merge?.startRow ?: r
            val anchorC = merge?.startCol ?: c
            if (merge != null && !drawnMerges.add(cellKey(anchorR, anchorC))) continue

            val cell = sheet.cellAt(anchorR, anchorC) ?: continue
            val style = sheet.styleFor(cell)
            if (style.borderTop == null && style.borderBottom == null &&
                style.borderLeft == null && style.borderRight == null
            ) continue

            val cellRect = computeCellScreenRect(
                startRow = anchorR,
                startCol = anchorC,
                endRow = merge?.endRow ?: anchorR,
                endCol = merge?.endCol ?: anchorC,
                colLeft = sheet.colLeft,
                rowTop = sheet.rowTop,
                freezeRows = freezeRows,
                freezeCols = freezeCols,
                zoom = ptToPx,
                scrollX = scrollXPx,
                scrollY = scrollYPx,
                rowHeaderW = rowHeaderW,
                colHeaderH = colHeaderH
            )

            style.borderTop?.let { b ->
                strokePaint.color = resolveBorderColor(b.colorHex, adaptiveDark)
                strokePaint.strokeWidth = (b.widthPt * ptToPx).coerceIn(1f, 8f)
                canvas.drawLine(cellRect.left, cellRect.top, cellRect.right, cellRect.top, strokePaint)
            }
            style.borderBottom?.let { b ->
                strokePaint.color = resolveBorderColor(b.colorHex, adaptiveDark)
                strokePaint.strokeWidth = (b.widthPt * ptToPx).coerceIn(1f, 8f)
                canvas.drawLine(cellRect.left, cellRect.bottom, cellRect.right, cellRect.bottom, strokePaint)
            }
            style.borderLeft?.let { b ->
                strokePaint.color = resolveBorderColor(b.colorHex, adaptiveDark)
                strokePaint.strokeWidth = (b.widthPt * ptToPx).coerceIn(1f, 8f)
                canvas.drawLine(cellRect.left, cellRect.top, cellRect.left, cellRect.bottom, strokePaint)
            }
            style.borderRight?.let { b ->
                strokePaint.color = resolveBorderColor(b.colorHex, adaptiveDark)
                strokePaint.strokeWidth = (b.widthPt * ptToPx).coerceIn(1f, 8f)
                canvas.drawLine(cellRect.right, cellRect.top, cellRect.right, cellRect.bottom, strokePaint)
            }
        }
    }

    // Layer 4: Cell text via StaticLayout (with rightward overflow when unwrapped & left-aligned)
    drawnMerges.clear()
    val hPadPx = 4f * ptToPx
    val vPadPx = 2.5f * ptToPx
    for (r in r0..r1) {
        if (sheet.rowHeightPt(r) <= 0f) continue
        // Expand col scan slightly leftward so unwrapped text from just off-screen left overflows in cleanly
        val scanC0 = max(if (c0 < freezeCols) 0 else freezeCols, c0 - 2)
        for (c in scanC0..c1) {
            if (sheet.colWidthPt(c) <= 0f) continue
            val merge = sheet.mergeAt(r, c)
            val anchorR = merge?.startRow ?: r
            val anchorC = merge?.startCol ?: c
            if (merge != null && !drawnMerges.add(cellKey(anchorR, anchorC))) continue

            val cell = sheet.cellAt(anchorR, anchorC) ?: continue
            if (cell.text.isEmpty()) continue
            val style = sheet.styleFor(cell)

            var endColForText = merge?.endCol ?: anchorC
            val effectiveHAlign = when (style.hAlign) {
                "l", "c", "r", "j" -> style.hAlign
                else -> if (cell.isNumeric) "r" else "l"
            }

            // Excel-like rightward overflow for unwrapped left-aligned text into empty unstyled neighbors
            val canOverflow = !style.wrap && effectiveHAlign == "l" && cell.text.indexOf('\n') < 0 && merge == null
            if (canOverflow) {
                var overflowCol = anchorC + 1
                var maxOverflow = 6
                while (overflowCol < sheet.colCount && maxOverflow > 0 && sheet.isCellTrulyEmpty(anchorR, overflowCol)) {
                    endColForText = overflowCol
                    overflowCol++
                    maxOverflow--
                }
            }

            val cellRect = computeCellScreenRect(
                startRow = anchorR,
                startCol = anchorC,
                endRow = merge?.endRow ?: anchorR,
                endCol = endColForText,
                colLeft = sheet.colLeft,
                rowTop = sheet.rowTop,
                freezeRows = freezeRows,
                freezeCols = freezeCols,
                zoom = ptToPx,
                scrollX = scrollXPx,
                scrollY = scrollYPx,
                rowHeaderW = rowHeaderW,
                colHeaderH = colHeaderH
            )
            val cellLeft = cellRect.left
            val cellTop = cellRect.top
            val cellRight = cellRect.right
            val cellBottom = cellRect.bottom

            val boxW = max(1f, cellRight - cellLeft - hPadPx * 2f)
            val boxH = max(1f, cellBottom - cellTop - vPadPx * 2f)
            val effBg = resolveCellBackgroundColor(style, adaptiveDark) ?: palette.sheetBg
            val hasLink = cell.hyperlink != null

            textPaint.textSize = (style.fontSizePt.coerceIn(7f, 40f) * ptToPx)
            textPaint.typeface = typefaceForStyle(style)
            textPaint.color = resolveCellTextColor(style, cell.fgOverrideHex, hasLink, effBg, adaptiveDark)
            textPaint.isUnderlineText = style.underline || hasLink
            textPaint.isStrikeThruText = style.strike

            val layoutAlign = when (effectiveHAlign) {
                "c" -> Layout.Alignment.ALIGN_CENTER
                "r" -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }

            val shouldWrap = style.wrap || cell.text.indexOf('\n') >= 0
            val layoutWidth = if (shouldWrap) max(1, boxW.roundToInt()) else max(1, max(boxW, textPaint.measureText(cell.text) + 4f).roundToInt())

            val layout = StaticLayout.Builder
                .obtain(cell.text, 0, cell.text.length, textPaint, layoutWidth)
                .setAlignment(layoutAlign)
                .setIncludePad(false)
                .build()

            val drawX = when (effectiveHAlign) {
                "r" -> cellRight - hPadPx - layout.width
                "c" -> cellLeft + hPadPx + (boxW - layout.width) / 2f
                else -> cellLeft + hPadPx
            }
            val drawY = when (style.vAlign) {
                "t" -> cellTop + vPadPx
                "c" -> cellTop + vPadPx + max(0f, (boxH - layout.height) / 2f)
                else -> if (shouldWrap && layout.height > boxH) cellTop + vPadPx else cellBottom - vPadPx - layout.height
            }

            canvas.withClip(cellLeft, cellTop, cellRight, cellBottom) {
                canvas.withTranslation(drawX, drawY) {
                    layout.draw(canvas)
                }
            }
        }
    }

    // Layer 5: Embedded images strictly fit & clipped inside their anchor cell / merge span
    // GridImageOverlay has no toCol/toRow (oneCellAnchor), so fit neatly within the anchor cell
    // with ~2dp inner padding, preserve aspect ratio, and clip to both anchor and quadrant bounds.
    val padBasePx = 2f * ptToPx
    for (img in sheet.model.images) {
        if (img.row !in 0 until sheet.rowCount || img.col !in 0 until sheet.colCount) continue
        val merge = sheet.mergeAt(img.row, img.col)
        val anchorStartRow = merge?.startRow ?: img.row
        val anchorEndRow = merge?.endRow ?: img.row
        val anchorStartCol = merge?.startCol ?: img.col
        val anchorEndCol = merge?.endCol ?: img.col

        // Skip images that do not overlap this quadrant pane
        if (anchorEndRow < r0 || anchorStartRow > r1 || anchorEndCol < c0 || anchorStartCol > c1) {
            continue
        }

        val bmp = imageCache[img.imagePath] ?: continue
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) continue

        val anchorRect = computeCellScreenRect(
            startRow = anchorStartRow,
            startCol = anchorStartCol,
            endRow = anchorEndRow,
            endCol = anchorEndCol,
            colLeft = sheet.colLeft,
            rowTop = sheet.rowTop,
            freezeRows = freezeRows,
            freezeCols = freezeCols,
            zoom = ptToPx,
            scrollX = scrollXPx,
            scrollY = scrollYPx,
            rowHeaderW = rowHeaderW,
            colHeaderH = colHeaderH
        )
        val anchorW = anchorRect.width()
        val anchorH = anchorRect.height()
        if (anchorW <= 1f || anchorH <= 1f) continue

        val clipLeft = max(regionLeftPx, anchorRect.left)
        val clipTop = max(regionTopPx, anchorRect.top)
        val clipRight = min(regionRightPx, anchorRect.right)
        val clipBottom = min(regionBottomPx, anchorRect.bottom)
        if (clipRight <= clipLeft || clipBottom <= clipTop) continue

        // Clamp raw anchor offsets inside 0..95% of cell dimensions and fit cleanly inside padded box
        val padPx = min(padBasePx, min(anchorW, anchorH) * 0.12f)
        val anchorWidthPt = (sheet.colLeft[anchorEndCol + 1] - sheet.colLeft[anchorStartCol]).coerceAtLeast(0f)
        val anchorHeightPt = (sheet.rowTop[anchorEndRow + 1] - sheet.rowTop[anchorStartRow]).coerceAtLeast(0f)
        val clampedDxPx = img.dxPt.coerceIn(0f, anchorWidthPt * 0.95f) * ptToPx
        val clampedDyPx = img.dyPt.coerceIn(0f, anchorHeightPt * 0.95f) * ptToPx

        val innerLeft = anchorRect.left + padPx
        val innerTop = anchorRect.top + padPx
        val innerRight = anchorRect.right - padPx
        val innerBottom = anchorRect.bottom - padPx
        val innerW = innerRight - innerLeft
        val innerH = innerBottom - innerTop
        if (innerW <= 1f || innerH <= 1f) continue

        // Respect small in-cell offsets when space remains, otherwise center neatly inside the full cell
        val availLeft = (anchorRect.left + clampedDxPx).coerceIn(innerLeft, innerRight)
        val availTop = (anchorRect.top + clampedDyPx).coerceIn(innerTop, innerBottom)
        val availW = innerRight - availLeft
        val availH = innerBottom - availTop
        val useBoxLeft: Float
        val useBoxTop: Float
        val useBoxW: Float
        val useBoxH: Float
        if (availW >= innerW * 0.45f && availH >= innerH * 0.45f) {
            useBoxLeft = availLeft
            useBoxTop = availTop
            useBoxW = availW
            useBoxH = availH
        } else {
            useBoxLeft = innerLeft
            useBoxTop = innerTop
            useBoxW = innerW
            useBoxH = innerH
        }

        val fitScale = min(useBoxW / bmp.width.toFloat(), useBoxH / bmp.height.toFloat())
        val drawW = (bmp.width * fitScale).coerceAtLeast(1f)
        val drawH = (bmp.height * fitScale).coerceAtLeast(1f)
        val drawLeft = useBoxLeft + (useBoxW - drawW) / 2f
        val drawTop = useBoxTop + (useBoxH - drawH) / 2f
        val dst = RectF(drawLeft, drawTop, drawLeft + drawW, drawTop + drawH)

        canvas.withClip(clipLeft, clipTop, clipRight, clipBottom) {
            canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), dst, bmpPaint)
        }
    }
}

private fun drawStickyHeaders(
    canvas: Canvas,
    sheet: PreparedGridSheet,
    contentLeft: Float,
    contentTop: Float,
    viewW: Float,
    viewH: Float,
    scrollXPt: Float,
    scrollYPt: Float,
    visFreezeW: Float,
    visFreezeH: Float,
    ptToPx: Float,
    headerTextSizePx: Float,
    selectedCell: SheetCellCoord?,
    palette: GridRenderPalette,
    bgPaint: Paint,
    strokePaint: Paint,
    headerTextPaint: TextPaint
) {
    headerTextPaint.textSize = headerTextSizePx
    val fm = headerTextPaint.fontMetrics
    val textBaselineOffset = -(fm.ascent + fm.descent) / 2f
    val freezeCols = sheet.model.freezeCols.coerceIn(0, sheet.colCount)
    val freezeRows = sheet.model.freezeRows.coerceIn(0, sheet.rowCount)

    // Column headers background
    bgPaint.color = palette.headerBg
    canvas.drawRect(0f, 0f, viewW, contentTop, bgPaint)
    // Row headers background
    canvas.drawRect(0f, contentTop, contentLeft, viewH, bgPaint)

    strokePaint.color = palette.headerBorder
    strokePaint.strokeWidth = max(1f, ptToPx * 0.55f)

    // Helper for drawing a column header range
    fun drawColHeaders(startCol: Int, endCol: Int, offsetX: Float) {
        if (sheet.colCount == 0 || startCol > endCol) return
        for (c in startCol..endCol) {
            if (sheet.colWidthPt(c) <= 0f) continue
            val left = offsetX + sheet.colLeft[c] * ptToPx
            val right = offsetX + sheet.colLeft[c + 1] * ptToPx
            val isSel = selectedCell?.col == c
            if (isSel) {
                bgPaint.color = palette.headerSelectedBg
                canvas.drawRect(left, 0f, right, contentTop, bgPaint)
            }
            headerTextPaint.color = if (isSel) palette.headerSelectedText else palette.headerText
            canvas.drawText(
                excelColumnLabel(c),
                (left + right) / 2f,
                contentTop / 2f + textBaselineOffset,
                headerTextPaint
            )
            canvas.drawLine(right, 0f, right, contentTop, strokePaint)
        }
    }

    // Helper for drawing a row header range
    fun drawRowHeaders(startRow: Int, endRow: Int, offsetY: Float) {
        if (sheet.rowCount == 0 || startRow > endRow) return
        for (r in startRow..endRow) {
            if (sheet.rowHeightPt(r) <= 0f) continue
            val top = offsetY + sheet.rowTop[r] * ptToPx
            val bottom = offsetY + sheet.rowTop[r + 1] * ptToPx
            val isSel = selectedCell?.row == r
            if (isSel) {
                bgPaint.color = palette.headerSelectedBg
                canvas.drawRect(0f, top, contentLeft, bottom, bgPaint)
            }
            headerTextPaint.color = if (isSel) palette.headerSelectedText else palette.headerText
            canvas.drawText(
                (r + 1).toString(),
                contentLeft / 2f,
                (top + bottom) / 2f + textBaselineOffset,
                headerTextPaint
            )
            canvas.drawLine(0f, bottom, contentLeft, bottom, strokePaint)
        }
    }

    val endXPt = scrollXPt + (viewW - contentLeft) / ptToPx
    val endYPt = scrollYPt + (viewH - contentTop) / ptToPx

    // Scrollable col headers
    canvas.withClip(contentLeft + visFreezeW, 0f, viewW, contentTop) {
        drawColHeaders(
            findFirstVisibleIndex(sheet.colLeft, max(0f, scrollXPt + visFreezeW / ptToPx)),
            findFirstVisibleIndex(sheet.colLeft, endXPt),
            contentLeft - scrollXPt * ptToPx
        )
    }
    // Frozen col headers
    if (freezeCols > 0) {
        canvas.withClip(contentLeft, 0f, contentLeft + visFreezeW, contentTop) {
            drawColHeaders(0, freezeCols - 1, contentLeft)
        }
    }

    // Scrollable row headers
    canvas.withClip(0f, contentTop + visFreezeH, contentLeft, viewH) {
        drawRowHeaders(
            findFirstVisibleIndex(sheet.rowTop, max(0f, scrollYPt + visFreezeH / ptToPx)),
            findFirstVisibleIndex(sheet.rowTop, endYPt),
            contentTop - scrollYPt * ptToPx
        )
    }
    // Frozen row headers
    if (freezeRows > 0) {
        canvas.withClip(0f, contentTop, contentLeft, contentTop + visFreezeH) {
            drawRowHeaders(0, freezeRows - 1, contentTop)
        }
    }

    // Corner cell
    bgPaint.color = palette.headerBg
    canvas.drawRect(0f, 0f, contentLeft, contentTop, bgPaint)
    canvas.drawLine(0f, contentTop, viewW, contentTop, strokePaint)
    canvas.drawLine(contentLeft, 0f, contentLeft, viewH, strokePaint)
}

private fun resolveBorderColor(hex: String, adaptiveDark: Boolean): Int {
    val parsed = parseHexColorOrNull(hex) ?: return if (adaptiveDark) Color.rgb(110, 125, 142) else Color.rgb(85, 85, 85)
    if (adaptiveDark && colorLuminance(parsed) < 0.2f) {
        return Color.rgb(132, 146, 162)
    }
    return parsed
}
