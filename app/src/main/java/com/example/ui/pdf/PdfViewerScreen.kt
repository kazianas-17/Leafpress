package com.example.ui.pdf

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.pdf.PdfHighDpiTile
import com.example.data.pdf.PdfPageMetadata
import com.example.domain.model.AnnotationTool
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.StrokeAnnotation
import com.example.domain.model.TextNoteAnnotation
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog
import com.example.ui.theme.HighlightCoral
import com.example.ui.theme.HighlightLavender
import com.example.ui.theme.HighlightMint
import com.example.ui.theme.HighlightSky
import com.example.ui.theme.HighlightYellow
import com.example.ui.theme.InkBlack
import com.example.ui.theme.InkCobalt
import com.example.ui.theme.InkCrimson
import com.example.ui.theme.InkForest
import com.example.ui.theme.InkPlum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val InvertReadingColorMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PdfViewerScreen(
    viewModel: PdfViewerViewModel,
    initialPageIndex: Int = 0,
    onBack: () -> Unit,
    onOpenOrganize: (uriString: String, displayName: String) -> Unit,
    onOpenCrop: (uriString: String, displayName: String, pageIndex: Int) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPageIndex.coerceAtLeast(0))
    val scope = rememberCoroutineScope()

    var showUnsavedDialog by remember { mutableStateOf(false) }
    var pendingTextTap by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }

    // Unified 2D Zoom & Pan State (1.0f..5.0f)
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var showZoomPill by remember { mutableStateOf(false) }

    // Debounced High-DPI tiles keyed by pageIndex
    val highDpiTiles = remember { mutableStateMapOf<Int, PdfHighDpiTile>() }
    var tileRenderSignal by remember { mutableIntStateOf(0) }

    // Auto-hiding top bar state (always visible while editing, auto-hides 2.5s after opening)
    var isTopBarVisible by remember { mutableStateOf(true) }
    LaunchedEffect(uiState.isEditMode) {
        if (uiState.isEditMode) {
            isTopBarVisible = true
        } else {
            delay(2500)
            isTopBarVisible = false
        }
    }

    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.saveToDeviceUri(uri)
    }

    val handleBackAttempt = {
        if (uiState.hasUnsavedChanges) {
            showUnsavedDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) { handleBackAttempt() }

    // Scroll direction listener for 1x scrolling (hides top bar scrolling down, shows scrolling up)
    val nestedScrollConnection = remember(uiState.isEditMode) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!uiState.isEditMode) {
                    if (available.y < -8f && isTopBarVisible) {
                        isTopBarVisible = false
                    } else if (available.y > 12f && !isTopBarVisible) {
                        isTopBarVisible = true
                    }
                }
                return Offset.Zero
            }
        }
    }

    // Track current visible page index + scroll signal for high-DPI tile updates
    val firstVisiblePage by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }
    val scrollTick by remember {
        derivedStateOf { listState.firstVisibleItemIndex * 100_000 + listState.firstVisibleItemScrollOffset }
    }
    LaunchedEffect(firstVisiblePage) {
        viewModel.updateCurrentPage(firstVisiblePage)
    }

    // Auto-hide zoom pill after 1.8s
    LaunchedEffect(zoomScale) {
        if (zoomScale > 1.02f) {
            showZoomPill = true
            delay(1800)
            showZoomPill = false
        } else {
            offsetX = 0f
            highDpiTiles.clear()
            showZoomPill = false
        }
    }

    // Clear stale high-DPI tiles when document version updates (e.g. after Save)
    LaunchedEffect(uiState.documentVersion) {
        highDpiTiles.clear()
        tileRenderSignal++
    }

    // Show Snackbar status or errors
    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        val msg = uiState.statusMessage ?: uiState.errorMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (uiState.isEditMode) 88.dp else 16.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    if (uiState.isDarkReadingMode) Color(0xFF0E1214)
                    else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                )
        ) {
            val density = LocalDensity.current
            val viewportWidthDp = maxWidth
            val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            val horizontalGutterDp = 12.dp
            val basePageWidthDp = (viewportWidthDp - horizontalGutterDp * 2).coerceAtLeast(240.dp)
            val basePageWidthPx = with(density) { basePageWidthDp.toPx() }.coerceAtLeast(1f)

            // Base bitmap rendered at 1.5x screen width for crisp fast scrolling
            val baseRenderWidthPx = (viewportWidthPx * 1.5f).roundToInt().coerceIn(720, 2000)

            val isDrawingActive = uiState.isEditMode &&
                (uiState.activeTool == AnnotationTool.INK || uiState.activeTool == AnnotationTool.HIGHLIGHT)

            val latestZoom by rememberUpdatedState(zoomScale)
            val latestOffsetX by rememberUpdatedState(offsetX)
            val latestIsEditMode by rememberUpdatedState(uiState.isEditMode)
            val latestActiveTool by rememberUpdatedState(uiState.activeTool)

            // Debounced (150ms) High-DPI viewport tile rendering when zoomScale > 1.2f
            LaunchedEffect(zoomScale, offsetX, scrollTick, tileRenderSignal, uiState.pages) {
                if (zoomScale <= 1.2f || uiState.pages.isEmpty()) {
                    highDpiTiles.clear()
                    return@LaunchedEffect
                }
                delay(150)

                val visibleInfos = listState.layoutInfo.visibleItemsInfo
                val visibleIndices = visibleInfos.map { it.index }.toSet()
                highDpiTiles.keys.retainAll(visibleIndices)

                val scaledPageW = basePageWidthPx * zoomScale
                val pageLeftInViewport = (viewportWidthPx - scaledPageW) / 2f + offsetX

                for (info in visibleInfos) {
                    val pageIdx = info.index
                    if (pageIdx !in uiState.pages.indices) continue
                    val itemTop = info.offset.toFloat()
                    val itemH = info.size.toFloat().coerceAtLeast(1f)

                    // Calculate exact visible crop bounds with subtle 5% overscan buffer
                    val overscan = 0.05f
                    val visLeft = (((0f - pageLeftInViewport) / scaledPageW) - overscan).coerceIn(0f, 0.94f)
                    val visRight = (((viewportWidthPx - pageLeftInViewport) / scaledPageW) + overscan).coerceIn(visLeft + 0.05f, 1f)
                    val visTop = (((0f - itemTop) / itemH) - overscan).coerceIn(0f, 0.94f)
                    val visBottom = (((viewportHeightPx - itemTop) / itemH) + overscan).coerceIn(visTop + 0.05f, 1f)

                    val tileTargetW = ((visRight - visLeft) * scaledPageW * 1.15f).roundToInt().coerceIn(256, 2400)
                    val tileTargetH = ((visBottom - visTop) * itemH * 1.15f).roundToInt().coerceIn(256, 2400)

                    val tile = viewModel.renderZoomedTile(
                        pageIndex = pageIdx,
                        regionLeft = visLeft,
                        regionTop = visTop,
                        regionRight = visRight,
                        regionBottom = visBottom,
                        targetWidthPx = tileTargetW,
                        targetHeightPx = tileTargetH
                    )
                    if (tile != null) {
                        highDpiTiles[pageIdx] = tile
                    }
                }
            }

            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (uiState.pages.isEmpty()) {
                Text(
                    text = uiState.errorMessage ?: "Could not render PDF pages.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            } else {
                // Unified container-level gesture detector (pinch-to-zoom, 2D pan/scroll, single/double tap)
                var lastTapTimeMs by remember { mutableLongStateOf(0L) }
                var lastTapPos by remember { mutableStateOf(Offset.Zero) }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(nestedScrollConnection)
                        .pointerInput(isDrawingActive, viewportWidthPx, basePageWidthPx) {
                            if (isDrawingActive) return@pointerInput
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
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = true)

                                        val oldScale = latestZoom
                                        val newScale = (oldScale * zoomChange).coerceIn(1f, 5f)
                                        val scaleFactor = if (oldScale > 0f) newScale / oldScale else 1f
                                        val maxOffX = ((basePageWidthPx * newScale - viewportWidthPx) / 2f).coerceAtLeast(0f)

                                        val cx = centroid.x - viewportWidthPx / 2f
                                        val nextOffX = ((latestOffsetX - cx) * scaleFactor + cx + panChange.x)
                                            .coerceIn(-maxOffX, maxOffX)

                                        zoomScale = newScale
                                        offsetX = nextOffX

                                        // Anchor Y centroid zoom & pan directly into LazyColumn scroll
                                        val verticalShift = centroid.y * (scaleFactor - 1f) - panChange.y
                                        if (abs(verticalShift) > 0.25f) {
                                            scope.launch { listState.scrollBy(verticalShift) }
                                        }

                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    } else if (!isMultiTouch && latestZoom > 1.02f) {
                                        // Single-finger 2D pan + vertical scroll while zoomed in
                                        val change = pressed.first()
                                        val dragDelta = change.position - change.previousPosition
                                        totalDragDistance += hypot(dragDelta.x, dragDelta.y)

                                        if (totalDragDistance > 4f) {
                                            val maxOffX = ((basePageWidthPx * latestZoom - viewportWidthPx) / 2f).coerceAtLeast(0f)
                                            offsetX = (latestOffsetX + dragDelta.x).coerceIn(-maxOffX, maxOffX)

                                            if (abs(dragDelta.y) > 0.2f) {
                                                scope.launch { listState.scrollBy(-dragDelta.y) }
                                                if (!latestIsEditMode) {
                                                    if (dragDelta.y < -6f && isTopBarVisible) {
                                                        isTopBarVisible = false
                                                    } else if (dragDelta.y > 10f && !isTopBarVisible) {
                                                        isTopBarVisible = true
                                                    }
                                                }
                                            }
                                            change.consume()
                                        }
                                    } else {
                                        // Track movement at 1x to distinguish clean taps from scroll drags
                                        val change = pressed.first()
                                        val dragDelta = change.position - change.previousPosition
                                        totalDragDistance += hypot(dragDelta.x, dragDelta.y)
                                    }
                                }

                                // Handle tap / double-tap when finger lifted without dragging or pinching
                                if (!isMultiTouch && totalDragDistance < 14f && latestActiveTool != AnnotationTool.TEXT) {
                                    val now = System.currentTimeMillis()
                                    val isDoubleTap = (now - lastTapTimeMs) <= 280L &&
                                        hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y) <= 72f

                                    if (isDoubleTap) {
                                        lastTapTimeMs = 0L
                                        val oldScale = latestZoom
                                        val targetScale = if (oldScale > 1.25f) 1f else 2.5f
                                        val factor = targetScale / oldScale
                                        val maxOffX = ((basePageWidthPx * targetScale - viewportWidthPx) / 2f).coerceAtLeast(0f)
                                        val tapFromCenterX = downPos.x - viewportWidthPx / 2f
                                        val targetOffX = if (targetScale <= 1.02f) 0f else {
                                            ((latestOffsetX - tapFromCenterX) * factor).coerceIn(-maxOffX, maxOffX)
                                        }
                                        zoomScale = targetScale
                                        offsetX = targetOffX
                                        val scrollDeltaY = downPos.y * (factor - 1f)
                                        if (abs(scrollDeltaY) > 1f) {
                                            scope.launch { listState.scrollBy(scrollDeltaY) }
                                        }
                                    } else {
                                        lastTapTimeMs = now
                                        lastTapPos = downPos
                                        if (!latestIsEditMode) {
                                            isTopBarVisible = !isTopBarVisible
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    val dynamicBottomPadding = if (uiState.isEditMode) {
                        180.dp
                    } else {
                        56.dp + ((zoomScale - 1f) * 44f).dp
                    }

                    LazyColumn(
                        state = listState,
                        // Disable LazyColumn's own vertical scroll ONLY when zoomed in or drawing
                        userScrollEnabled = !isDrawingActive && zoomScale <= 1.02f,
                        contentPadding = PaddingValues(
                            top = 76.dp,
                            bottom = dynamicBottomPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy((14f * zoomScale.coerceAtMost(2f)).dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(
                            items = uiState.pages,
                            key = { _, meta -> "${uiState.docKey}_${meta.pageIndex}" }
                        ) { _, pageMeta ->
                            val aspect = pageMeta.aspectRatio.coerceIn(0.45f, 1.9f)
                            val scaledWidthDp: Dp = basePageWidthDp * zoomScale
                            val scaledHeightDp: Dp = (basePageWidthDp / aspect) * zoomScale

                            val pageStrokes = remember(uiState.annotations.strokes, pageMeta.pageIndex) {
                                uiState.annotations.strokes.filter { it.pageIndex == pageMeta.pageIndex }
                            }
                            val pageNotes = remember(uiState.annotations.textNotes, pageMeta.pageIndex) {
                                uiState.annotations.textNotes.filter { it.pageIndex == pageMeta.pageIndex }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(scaledHeightDp),
                                contentAlignment = Alignment.Center
                            ) {
                                PdfAnnotatedPageCard(
                                    pageMeta = pageMeta,
                                    scaledWidthDp = scaledWidthDp,
                                    scaledHeightDp = scaledHeightDp,
                                    horizontalPanOffsetPx = offsetX,
                                    documentVersion = uiState.documentVersion,
                                    baseRenderWidthPx = baseRenderWidthPx,
                                    highDpiTile = highDpiTiles[pageMeta.pageIndex],
                                    isDarkReadingMode = uiState.isDarkReadingMode,
                                    activeTool = if (uiState.isEditMode) uiState.activeTool else AnnotationTool.NONE,
                                    activeInkColor = Color(uiState.inkColorArgb),
                                    activeInkWidth = uiState.inkWidthFraction,
                                    activeHighlightColor = Color(uiState.highlightColorArgb),
                                    activeHighlightWidth = uiState.highlightWidthFraction,
                                    committedStrokes = pageStrokes,
                                    textNotes = pageNotes,
                                    renderPage = { idx, width -> viewModel.renderPage(idx, width) },
                                    onStrokeFinished = { pts, isHighlighter ->
                                        viewModel.addStroke(pageMeta.pageIndex, pts, isHighlighter)
                                    },
                                    onTapAddText = { nx, ny ->
                                        pendingTextTap = Triple(pageMeta.pageIndex, nx, ny)
                                    },
                                    onMoveTextNote = { noteId, nx, ny, recordUndo ->
                                        viewModel.moveTextNote(noteId, nx, ny, recordUndo)
                                    },
                                    onDeleteTextNote = { noteId ->
                                        viewModel.deleteTextNote(noteId)
                                    }
                                )
                            }
                        }
                    }
                }

                // Floating Page Indicator Pill cleanly positioned below WindowInsets.statusBars
                // Shifts smoothly down below TopAppBar when visible so it never collides with text or top bar
                val pillTopOffset by animateDpAsState(
                    targetValue = if (isTopBarVisible) 72.dp else 10.dp,
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                    label = "PagePillTopOffset"
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.84f),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 14.dp, top = pillTopOffset)
                        .testTag("pdf_page_indicator_pill")
                ) {
                    Text(
                        text = "${uiState.currentPageIndex + 1} / ${uiState.pages.size}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Auto-Hiding Zoom Pill (top-end below statusBars)
                AnimatedVisibility(
                    visible = showZoomPill,
                    enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(end = 14.dp, top = pillTopOffset)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        onClick = {
                            zoomScale = 1f
                            offsetX = 0f
                        }
                    ) {
                        Text(
                            text = "${(zoomScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Auto-Hiding Document Top Bar with Expressive slide + fade animation
            AnimatedVisibility(
                visible = isTopBarVisible || uiState.isEditMode,
                enter = slideInVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                    initialOffsetY = { -it }
                ) + fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                exit = slideOutVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                    targetOffsetY = { -it }
                ) + fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                DocumentTopBar(
                    title = uiState.displayName,
                    hasUnsavedChanges = uiState.hasUnsavedChanges,
                    onBack = handleBackAttempt,
                    actions = {
                        if (uiState.isEditMode) {
                            IconButton(
                                onClick = { viewModel.undo() },
                                enabled = uiState.canUndo,
                                modifier = Modifier.testTag("editor_undo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Undo,
                                    contentDescription = stringResource(R.string.cd_undo)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.redo() },
                                enabled = uiState.canRedo,
                                modifier = Modifier.testTag("editor_redo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Redo,
                                    contentDescription = stringResource(R.string.cd_redo)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.setEditMode(false) },
                                modifier = Modifier.testTag("editor_done_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Exit edit mode"
                                )
                            }
                        } else {
                            IconButton(
                                onClick = { viewModel.toggleDarkReadingMode() },
                                modifier = Modifier.testTag("viewer_dark_mode_button")
                            ) {
                                Icon(
                                    imageVector = if (uiState.isDarkReadingMode) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                    contentDescription = stringResource(R.string.cd_toggle_dark_reading)
                                )
                            }
                            IconButton(
                                onClick = { viewModel.setEditMode(true) },
                                modifier = Modifier.testTag("viewer_edit_mode_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.cd_edit_mode)
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (uiState.hasUnsavedChanges) {
                                        showUnsavedDialog = true
                                    } else {
                                        onOpenOrganize(uiState.uriString, uiState.displayName)
                                    }
                                },
                                modifier = Modifier.testTag("viewer_organize_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GridView,
                                    contentDescription = stringResource(R.string.cd_organize_pages)
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (uiState.hasUnsavedChanges) {
                                        showUnsavedDialog = true
                                    } else {
                                        onOpenCrop(uiState.uriString, uiState.displayName, uiState.currentPageIndex)
                                    }
                                },
                                modifier = Modifier.testTag("viewer_crop_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Crop,
                                    contentDescription = stringResource(R.string.cd_crop_pages)
                                )
                            }
                        }
                    }
                )
            }

            // Bottom Edit Controls: Style Swatches/Width Bar + Mobile-First HorizontalFloatingToolbar
            if (uiState.isEditMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnimatedVisibility(
                        visible = uiState.activeTool == AnnotationTool.INK ||
                            uiState.activeTool == AnnotationTool.HIGHLIGHT
                    ) {
                        val isHl = uiState.activeTool == AnnotationTool.HIGHLIGHT
                        AnnotationStylePill(
                            isHighlighter = isHl,
                            selectedColorArgb = if (isHl) uiState.highlightColorArgb else uiState.inkColorArgb,
                            widthFraction = if (isHl) uiState.highlightWidthFraction else uiState.inkWidthFraction,
                            onSelectColor = { argb ->
                                if (isHl) viewModel.setHighlightColor(argb) else viewModel.setInkColor(argb)
                            },
                            onWidthChange = { w ->
                                if (isHl) viewModel.setHighlightWidth(w) else viewModel.setInkWidth(w)
                            }
                        )
                    }

                    HorizontalFloatingToolbar(
                        expanded = true,
                        modifier = Modifier.testTag("editor_floating_toolbar")
                    ) {
                        FilledTonalIconToggleButton(
                            checked = uiState.activeTool == AnnotationTool.INK,
                            onCheckedChange = { viewModel.selectTool(AnnotationTool.INK) },
                            modifier = Modifier.testTag("tool_ink_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Draw,
                                contentDescription = stringResource(R.string.tool_ink)
                            )
                        }
                        FilledTonalIconToggleButton(
                            checked = uiState.activeTool == AnnotationTool.HIGHLIGHT,
                            onCheckedChange = { viewModel.selectTool(AnnotationTool.HIGHLIGHT) },
                            modifier = Modifier.testTag("tool_highlight_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BorderColor,
                                contentDescription = stringResource(R.string.tool_highlight)
                            )
                        }
                        FilledTonalIconToggleButton(
                            checked = uiState.activeTool == AnnotationTool.TEXT,
                            onCheckedChange = { viewModel.selectTool(AnnotationTool.TEXT) },
                            modifier = Modifier.testTag("tool_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.TextFields,
                                contentDescription = stringResource(R.string.tool_text)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        SaveSplitButton(
                            hasUnsavedChanges = uiState.hasUnsavedChanges,
                            isSaving = uiState.isSaving,
                            onSave = { viewModel.saveDocument(visibleRenderWidthPx = baseRenderWidthPx) },
                            onSaveToDevice = { saveToDeviceLauncher.launch(uiState.displayName) },
                            onSaveAsCopy = { viewModel.saveAsCopy() }
                        )
                    }
                }
            }
        }
    }

    // Add Text Note Dialog
    val tapTarget = pendingTextTap
    if (tapTarget != null) {
        var noteText by remember(tapTarget) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingTextTap = null },
            title = { Text(stringResource(R.string.dialog_add_text_title)) },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { Text(stringResource(R.string.dialog_add_text_hint)) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("text_note_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addTextNote(tapTarget.first, tapTarget.second, tapTarget.third, noteText)
                        pendingTextTap = null
                    },
                    enabled = noteText.isNotBlank(),
                    modifier = Modifier.testTag("text_note_confirm_button")
                ) {
                    Text(stringResource(R.string.dialog_add_text_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTextTap = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showUnsavedDialog) {
        UnsavedChangesDialog(
            onDiscard = {
                showUnsavedDialog = false
                onBack()
            },
            onCancel = { showUnsavedDialog = false },
            onSaveAndExit = {
                showUnsavedDialog = false
                viewModel.saveDocument { onBack() }
            }
        )
    }
}

@Composable
private fun PdfAnnotatedPageCard(
    pageMeta: PdfPageMetadata,
    scaledWidthDp: Dp,
    scaledHeightDp: Dp,
    horizontalPanOffsetPx: Float,
    documentVersion: Int,
    baseRenderWidthPx: Int,
    highDpiTile: PdfHighDpiTile?,
    isDarkReadingMode: Boolean,
    activeTool: AnnotationTool,
    activeInkColor: Color,
    activeInkWidth: Float,
    activeHighlightColor: Color,
    activeHighlightWidth: Float,
    committedStrokes: List<StrokeAnnotation>,
    textNotes: List<TextNoteAnnotation>,
    renderPage: suspend (Int, Int) -> Bitmap?,
    onStrokeFinished: (List<NormalizedPoint>, Boolean) -> Unit,
    onTapAddText: (Float, Float) -> Unit,
    onMoveTextNote: (String, Float, Float, Boolean) -> Unit,
    onDeleteTextNote: (String) -> Unit
) {
    var baseBitmap by remember(pageMeta.pageIndex) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(pageMeta.pageIndex, documentVersion, baseRenderWidthPx) {
        val rendered = renderPage(pageMeta.pageIndex, baseRenderWidthPx)
        if (rendered != null) {
            baseBitmap = rendered
        }
    }

    val livePoints = remember { mutableStateListOf<NormalizedPoint>() }
    var isLiveHighlighter by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val boxWidthPx = with(density) { scaledWidthDp.toPx() }.coerceAtLeast(1f)
    val boxHeightPx = with(density) { scaledHeightDp.toPx() }.coerceAtLeast(1f)

    Box(
        modifier = Modifier
            .requiredWidth(scaledWidthDp)
            .height(scaledHeightDp)
            .graphicsLayer { translationX = horizontalPanOffsetPx }
            .shadow(elevation = 4.dp, shape = RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(if (isDarkReadingMode) Color(0xFF15191C) else Color.White)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .pointerInput(activeTool, boxWidthPx, boxHeightPx) {
                    when (activeTool) {
                        AnnotationTool.INK, AnnotationTool.HIGHLIGHT -> {
                            val isHl = activeTool == AnnotationTool.HIGHLIGHT
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    isLiveHighlighter = isHl
                                    livePoints.clear()
                                    livePoints.add(
                                        NormalizedPoint(
                                            x = (startOffset.x / boxWidthPx).coerceIn(0f, 1f),
                                            y = (startOffset.y / boxHeightPx).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pos = change.position
                                    val next = NormalizedPoint(
                                        x = (pos.x / boxWidthPx).coerceIn(0f, 1f),
                                        y = (pos.y / boxHeightPx).coerceIn(0f, 1f)
                                    )
                                    val prev = livePoints.lastOrNull()
                                    if (prev == null ||
                                        abs(prev.x - next.x) > 0.002f ||
                                        abs(prev.y - next.y) > 0.002f
                                    ) {
                                        livePoints.add(next)
                                    }
                                },
                                onDragEnd = {
                                    if (livePoints.isNotEmpty()) {
                                        onStrokeFinished(livePoints.toList(), isHl)
                                        livePoints.clear()
                                    }
                                },
                                onDragCancel = { livePoints.clear() }
                            )
                        }
                        AnnotationTool.TEXT -> {
                            detectTapGestures { tapOffset ->
                                onTapAddText(
                                    (tapOffset.x / boxWidthPx).coerceIn(0.04f, 0.88f),
                                    (tapOffset.y / boxHeightPx).coerceIn(0.04f, 0.92f)
                                )
                            }
                        }
                        AnnotationTool.NONE -> Unit
                    }
                }
        ) {
            val darkFilter = if (isDarkReadingMode) ColorFilter.colorMatrix(InvertReadingColorMatrix) else null

            // 1. Base 1.5x page bitmap
            val currentBase = baseBitmap
            if (currentBase != null && !currentBase.isRecycled) {
                drawImage(
                    image = currentBase.asImageBitmap(),
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    colorFilter = darkFilter
                )
            }

            // 2. Razor-sharp debounced High-DPI viewport tile overlaid accurately over zoomed crop region
            if (highDpiTile != null && !highDpiTile.bitmap.isRecycled) {
                val dstLeft = (highDpiTile.regionLeft * size.width).roundToInt()
                val dstTop = (highDpiTile.regionTop * size.height).roundToInt()
                val dstW = ((highDpiTile.regionRight - highDpiTile.regionLeft) * size.width).roundToInt().coerceAtLeast(1)
                val dstH = ((highDpiTile.regionBottom - highDpiTile.regionTop) * size.height).roundToInt().coerceAtLeast(1)
                drawImage(
                    image = highDpiTile.bitmap.asImageBitmap(),
                    dstOffset = IntOffset(dstLeft, dstTop),
                    dstSize = IntSize(dstW, dstH),
                    colorFilter = darkFilter
                )
            }

            fun drawContinuousStroke(
                points: List<NormalizedPoint>,
                color: Color,
                widthFraction: Float,
                isHighlighter: Boolean
            ) {
                if (points.isEmpty()) return
                val strokePx = (widthFraction * size.width).coerceAtLeast(if (isHighlighter) 10f else 2.5f)
                val path = Path().apply {
                    val first = points.first()
                    moveTo(first.x * size.width, first.y * size.height)
                    if (points.size == 1) {
                        lineTo(first.x * size.width + 0.5f, first.y * size.height + 0.5f)
                    } else {
                        for (i in 1 until points.size) {
                            val pt = points[i]
                            lineTo(pt.x * size.width, pt.y * size.height)
                        }
                    }
                }
                drawPath(
                    path = path,
                    color = color,
                    alpha = if (isHighlighter) 0.35f else 1f,
                    style = Stroke(
                        width = strokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    ),
                    blendMode = if (isHighlighter && !isDarkReadingMode) BlendMode.Multiply else BlendMode.SrcOver
                )
            }

            for (stroke in committedStrokes) {
                if (stroke.isHighlighter) {
                    drawContinuousStroke(stroke.points, Color(stroke.colorArgb), stroke.strokeWidthFraction, true)
                }
            }
            if (livePoints.isNotEmpty() && isLiveHighlighter) {
                drawContinuousStroke(livePoints, activeHighlightColor, activeHighlightWidth, true)
            }
            for (stroke in committedStrokes) {
                if (!stroke.isHighlighter) {
                    drawContinuousStroke(stroke.points, Color(stroke.colorArgb), stroke.strokeWidthFraction, false)
                }
            }
            if (livePoints.isNotEmpty() && !isLiveHighlighter) {
                drawContinuousStroke(livePoints, activeInkColor, activeInkWidth, false)
            }
        }

        // Draggable Text Notes Overlay
        textNotes.forEach { note ->
            var dragOffset by remember(note.id, note.x, note.y) { mutableStateOf(Offset.Zero) }
            val noteX = (note.x * boxWidthPx + dragOffset.x).roundToInt()
            val noteY = (note.y * boxHeightPx + dragOffset.y).roundToInt()

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xD9FFFDF7),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .offset { IntOffset(noteX, noteY) }
                    .pointerInput(note.id, boxWidthPx, boxHeightPx) {
                        detectDragGestures(
                            onDragStart = { onMoveTextNote(note.id, note.x, note.y, true) },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffset += dragAmount
                            },
                            onDragEnd = {
                                val finalX = (note.x + dragOffset.x / boxWidthPx).coerceIn(0.02f, 0.90f)
                                val finalY = (note.y + dragOffset.y / boxHeightPx).coerceIn(0.02f, 0.94f)
                                dragOffset = Offset.Zero
                                onMoveTextNote(note.id, finalX, finalY, false)
                            }
                        )
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = note.text,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(note.colorArgb)
                    )
                    if (activeTool == AnnotationTool.TEXT) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Delete text note",
                            tint = Color(note.colorArgb),
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { onDeleteTextNote(note.id) }
                        )
                    }
                }
            }
        }

        if (baseBitmap == null) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
            )
        }
    }
}

@Composable
private fun AnnotationStylePill(
    isHighlighter: Boolean,
    selectedColorArgb: Long,
    widthFraction: Float,
    onSelectColor: (Long) -> Unit,
    onWidthChange: (Float) -> Unit
) {
    val palette = if (isHighlighter) {
        listOf(HighlightYellow, HighlightMint, HighlightSky, HighlightCoral, HighlightLavender)
    } else {
        listOf(InkBlack, InkCrimson, InkCobalt, InkForest, InkPlum)
    }
    val range = if (isHighlighter) 0.016f..0.056f else 0.003f..0.018f

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            palette.forEach { swatch ->
                val argb = swatch.toArgb().toLong() and 0xFFFFFFFFL
                val isSelected = argb == selectedColorArgb
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(swatch)
                        .then(
                            if (isSelected) {
                                Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                            } else {
                                Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            }
                        )
                        .clickable { onSelectColor(argb) }
                )
            }
            Slider(
                value = widthFraction.coerceIn(range.start, range.endInclusive),
                onValueChange = onWidthChange,
                valueRange = range,
                modifier = Modifier.width(88.dp)
            )
        }
    }
}
