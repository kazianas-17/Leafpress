package com.example.ui.books

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.pdf.PdfHighDpiTile
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.AnnotationTool
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.ReaderPaperTheme
import com.example.domain.model.StrokeAnnotation
import com.example.domain.model.TextNoteAnnotation
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog
import com.example.ui.pdf.PdfViewerViewModel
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

private val SepiaPaperColorMatrix = ColorMatrix(
    floatArrayOf(
        0.96f, 0f, 0f, 0f, 0f,
        0f, 0.91f, 0f, 0f, 0f,
        0f, 0f, 0.80f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )
)

private val DarkPaperColorMatrix = ColorMatrix(
    floatArrayOf(
        -0.88f, 0f, 0f, 0f, 236f,
        0f, -0.88f, 0f, 0f, 238f,
        0f, 0f, -0.88f, 0f, 242f,
        0f, 0f, 0f, 1f, 0f
    )
)

private val PureBlackColorMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f
    )
)

/**
 * Distraction-free PDF Book Reader opened exclusively from Folio's Books tab.
 *
 * Allows reading, 2D zooming with high-DPI viewport tiles, bookmarking pages, adding passage notes
 * or ink/highlight annotations, and customizing 4 Paper Themes + Brightness via Reading Comfort.
 * Strictly EXCLUDES all PDF studio utility tools (no Merge, Split, Organize, Crop, or Combine).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PdfBookReaderScreen(
    viewModel: PdfViewerViewModel,
    repository: DocumentRepository,
    readerPreferencesRepository: ReaderPreferencesRepository,
    initialPageIndex: Int = 0,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val comfort by readerPreferencesRepository.settings.collectAsStateWithLifecycle()
    val bookmarks by repository.observeBookmarks(uiState.uriString)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val notes by repository.observeNotes(uiState.uriString)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPageIndex.coerceAtLeast(0))
    val scope = rememberCoroutineScope()

    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showComfortSheet by remember { mutableStateOf(false) }
    var showAnnotationsSheet by remember { mutableStateOf(false) }
    var pendingTextTap by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }

    val highDpiTiles = remember { mutableStateMapOf<Int, PdfHighDpiTile>() }

    ApplyReadingBrightnessEffect(comfort.brightness)
    ApplyReaderSystemBarsEffect(comfort.paperTheme)

    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.saveToDeviceUri(uri)
    }

    val handleBackNavigation: () -> Unit = {
        if (uiState.hasUnsavedChanges) {
            showUnsavedDialog = true
        } else {
            onBack()
        }
    }
    BackHandler(enabled = true, onBack = handleBackNavigation)

    val visiblePageIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }
    LaunchedEffect(visiblePageIndex) {
        viewModel.updateCurrentPage(visiblePageIndex)
    }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(uiState.isLoading, uiState.isEditMode, autoHideTrigger, showComfortSheet, showAnnotationsSheet) {
        if (uiState.isEditMode) {
            isTopBarVisible = true
            return@LaunchedEffect
        }
        if (!uiState.isLoading && isTopBarVisible && !showComfortSheet && !showAnnotationsSheet) {
            delay(2500L)
            if (!uiState.isEditMode && !showComfortSheet && !showAnnotationsSheet) {
                isTopBarVisible = false
            }
        }
    }

    val nestedScrollConnection = remember(uiState.isEditMode) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!uiState.isEditMode && zoomScale <= 1.02f) {
                    if (available.y < -14f && isTopBarVisible) {
                        isTopBarVisible = false
                    } else if (available.y > 14f && !isTopBarVisible) {
                        isTopBarVisible = true
                        autoHideTrigger++
                    }
                }
                return Offset.Zero
            }
        }
    }

    val (canvasBg, chromeBg, chromeFg, pageColorFilter) = when (comfort.paperTheme) {
        ReaderPaperTheme.LIGHT -> Quad(
            Color(0xFFF1EFEA),
            Color(0xFFF8F6F1),
            Color(0xFF1A1E21),
            null
        )
        ReaderPaperTheme.SEPIA -> Quad(
            Color(0xFFE7DBC3),
            Color(0xFFEDE1C8),
            Color(0xFF3B2F21),
            ColorFilter.colorMatrix(SepiaPaperColorMatrix)
        )
        ReaderPaperTheme.DARK -> Quad(
            Color(0xFF121519),
            Color(0xFF1B2026),
            Color(0xFFE4E7EB),
            ColorFilter.colorMatrix(DarkPaperColorMatrix)
        )
        ReaderPaperTheme.PURE_BLACK -> Quad(
            Color(0xFF000000),
            Color(0xFF0A0B0D),
            Color(0xFFECEFF3),
            ColorFilter.colorMatrix(PureBlackColorMatrix)
        )
    }

    val isCurrentPageBookmarked = bookmarks.any { it.unitIndex == uiState.currentPageIndex }

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = if (uiState.isEditMode) 96.dp else 16.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(canvasBg)
                .padding(innerPadding)
        ) {
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.errorMessage != null -> {
                    Text(
                        text = uiState.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                else -> {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val density = LocalDensity.current
                        val viewportWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                        val viewportHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                        val basePageWidthDp = (maxWidth - 24.dp).coerceAtLeast(120.dp)
                        val basePageWidthPx = with(density) { basePageWidthDp.toPx() }
                        val baseRenderWidthPx = (viewportWidthPx * 1.5f).roundToInt().coerceIn(720, 2200)

                        fun clampPanX(rawX: Float, scale: Float): Float {
                            val maxPan = ((basePageWidthPx * scale) - viewportWidthPx).coerceAtLeast(0f) / 2f
                            return rawX.coerceIn(-maxPan, maxPan)
                        }

                        // Debounced 150ms high-DPI viewport tile rendering when zoomed in
                        LaunchedEffect(
                            uiState.uriString,
                            uiState.documentVersion,
                            zoomScale,
                            panOffsetX,
                            listState.firstVisibleItemIndex,
                            listState.firstVisibleItemScrollOffset,
                            uiState.pages
                        ) {
                            if (zoomScale <= 1.2f) {
                                highDpiTiles.clear()
                                return@LaunchedEffect
                            }
                            delay(150L)

                            val visibleItems = listState.layoutInfo.visibleItemsInfo
                            val viewportStartY = listState.layoutInfo.viewportStartOffset.toFloat()
                            val viewportEndY = listState.layoutInfo.viewportEndOffset.toFloat()
                            highDpiTiles.keys.retainAll(visibleItems.map { it.index }.toSet())

                            for (itemInfo in visibleItems) {
                                val pageIndex = itemInfo.index
                                val meta = uiState.pages.getOrNull(pageIndex) ?: continue
                                val scaledW = basePageWidthPx * zoomScale
                                val scaledH = (basePageWidthPx / meta.aspectRatio) * zoomScale
                                if (scaledW <= 1f || scaledH <= 1f) continue

                                val pageLeft = (viewportWidthPx - scaledW) / 2f + panOffsetX
                                val pageTop = itemInfo.offset.toFloat()

                                val visLeft = (0f - pageLeft).coerceIn(0f, scaledW)
                                val visRight = (viewportWidthPx - pageLeft).coerceIn(0f, scaledW)
                                val visTop = (viewportStartY - pageTop).coerceIn(0f, scaledH)
                                val visBottom = (viewportEndY - pageTop).coerceIn(0f, scaledH)

                                val visW = visRight - visLeft
                                val visH = visBottom - visTop
                                if (visW < 8f || visH < 8f) continue

                                val tile = viewModel.renderZoomedTile(
                                    pageIndex = pageIndex,
                                    regionLeft = visLeft / scaledW,
                                    regionTop = visTop / scaledH,
                                    regionRight = visRight / scaledW,
                                    regionBottom = visBottom / scaledH,
                                    targetWidthPx = visW.roundToInt(),
                                    targetHeightPx = visH.roundToInt()
                                )
                                if (tile != null) {
                                    highDpiTiles[pageIndex] = tile
                                }
                            }
                        }

                        val isDrawingActive = uiState.isEditMode && uiState.activeTool != AnnotationTool.NONE

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .nestedScroll(nestedScrollConnection)
                                .pointerInput(isDrawingActive, basePageWidthPx, viewportWidthPx, viewportHeightPx) {
                                    if (isDrawingActive) return@pointerInput
                                    awaitEachGesture {
                                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                                        val downTime = System.currentTimeMillis()
                                        val downPos = firstDown.position
                                        var totalDrag = Offset.Zero
                                        var multiTouchUsed = false

                                        do {
                                            val event = awaitPointerEvent()
                                            val pressedCount = event.changes.count { it.pressed }

                                            if (pressedCount >= 2) {
                                                multiTouchUsed = true
                                                val zoomDelta = event.calculateZoom()
                                                val panDelta = event.calculatePan()
                                                val centroid = event.calculateCentroid(useCurrent = true)
                                                if (zoomDelta != 1f || panDelta != Offset.Zero) {
                                                    val oldScale = zoomScale
                                                    val newScale = (oldScale * zoomDelta).coerceIn(1f, 5f)
                                                    val ratio = if (oldScale > 0f) newScale / oldScale else 1f
                                                    val cx = centroid.x - (viewportWidthPx / 2f)
                                                    val nextPanX = cx * (1f - ratio) + panOffsetX * ratio + panDelta.x
                                                    zoomScale = newScale
                                                    panOffsetX = if (newScale <= 1.01f) 0f else clampPanX(nextPanX, newScale)

                                                    val yShift = (centroid.y - viewportHeightPx * 0.25f) * (ratio - 1f)
                                                    val scrollDy = yShift - panDelta.y
                                                    if (abs(scrollDy) > 0.5f) {
                                                        scope.launch { listState.scrollBy(scrollDy) }
                                                    }
                                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                                }
                                            } else if (pressedCount == 1 && zoomScale > 1.02f) {
                                                val change = event.changes.firstOrNull { it.pressed }
                                                if (change != null && change.positionChanged()) {
                                                    val delta = change.position - change.previousPosition
                                                    totalDrag += delta
                                                    panOffsetX = clampPanX(panOffsetX + delta.x, zoomScale)
                                                    if (abs(delta.y) > 0.5f) {
                                                        scope.launch { listState.scrollBy(-delta.y) }
                                                        if (delta.y < -14f && isTopBarVisible) {
                                                            isTopBarVisible = false
                                                        } else if (delta.y > 14f && !isTopBarVisible) {
                                                            isTopBarVisible = true
                                                            autoHideTrigger++
                                                        }
                                                    }
                                                    change.consume()
                                                }
                                            } else if (pressedCount == 1) {
                                                val change = event.changes.firstOrNull { it.pressed }
                                                if (change != null) {
                                                    totalDrag += (change.position - change.previousPosition)
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })

                                        val upDuration = System.currentTimeMillis() - downTime
                                        val moved = hypot(totalDrag.x, totalDrag.y)
                                        if (!multiTouchUsed && upDuration < 260L && moved < 24f) {
                                            val sinceLast = downTime - lastTapTimeMs
                                            val tapDist = hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y)
                                            if (sinceLast in 1..300L && tapDist < 90f) {
                                                if (zoomScale > 1.15f) {
                                                    zoomScale = 1f
                                                    panOffsetX = 0f
                                                } else {
                                                    val target = 2.5f
                                                    val ratio = target / zoomScale
                                                    val tx = downPos.x - (viewportWidthPx / 2f)
                                                    zoomScale = target
                                                    panOffsetX = clampPanX(tx * (1f - ratio), target)
                                                    val yShift = (downPos.y - viewportHeightPx * 0.25f) * (ratio - 1f)
                                                    if (abs(yShift) > 1f) {
                                                        scope.launch { listState.scrollBy(yShift) }
                                                    }
                                                }
                                                lastTapTimeMs = 0L
                                            } else {
                                                lastTapTimeMs = downTime
                                                lastTapPos = downPos
                                                isTopBarVisible = !isTopBarVisible
                                                if (isTopBarVisible) autoHideTrigger++
                                            }
                                        }
                                    }
                                }
                        ) {
                            val bottomPadDp = with(density) {
                                ((if (uiState.isEditMode) 140.dp else 72.dp).toPx() +
                                    viewportHeightPx * 0.15f * (zoomScale - 1f)).toDp()
                            }

                            LazyColumn(
                                state = listState,
                                userScrollEnabled = !isDrawingActive && zoomScale <= 1.02f,
                                contentPadding = PaddingValues(top = 76.dp, bottom = bottomPadDp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("pdf_book_reader_list")
                            ) {
                                items(count = uiState.pages.size, key = { it }) { pageIndex ->
                                    val meta = uiState.pages[pageIndex]
                                    val scaledHeightDp = (basePageWidthDp / meta.aspectRatio) * zoomScale
                                    var baseBitmap by remember(uiState.uriString, uiState.documentVersion, pageIndex, baseRenderWidthPx) {
                                        mutableStateOf<Bitmap?>(null)
                                    }
                                    LaunchedEffect(uiState.uriString, uiState.documentVersion, pageIndex, baseRenderWidthPx) {
                                        baseBitmap = viewModel.renderPage(pageIndex, baseRenderWidthPx)
                                    }

                                    val pageStrokes = remember(uiState.annotations.strokes, pageIndex) {
                                        uiState.annotations.strokes.filter { it.pageIndex == pageIndex }
                                    }
                                    val pageNotes = remember(uiState.annotations.textNotes, pageIndex) {
                                        uiState.annotations.textNotes.filter { it.pageIndex == pageIndex }
                                    }
                                    val activeStrokePoints = remember(pageIndex) { mutableStateListOf<NormalizedPoint>() }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(scaledHeightDp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(basePageWidthDp * zoomScale)
                                                .height(scaledHeightDp)
                                                .graphicsLayer { translationX = panOffsetX }
                                                .shadow(4.dp, RoundedCornerShape(6.dp))
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color.White)
                                        ) {
                                            val bmp = baseBitmap
                                            if (bmp != null && !bmp.isRecycled) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "Book page ${pageIndex + 1}",
                                                    contentScale = ContentScale.FillBounds,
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

                                            // High-DPI zoomed viewport tile overlay
                                            val tile = highDpiTiles[pageIndex]
                                            if (zoomScale > 1.2f && tile != null && !tile.bitmap.isRecycled) {
                                                val scaledW = basePageWidthPx * zoomScale
                                                val scaledH = (basePageWidthPx / meta.aspectRatio) * zoomScale
                                                val tLeft = (tile.regionLeft * scaledW).roundToInt()
                                                val tTop = (tile.regionTop * scaledH).roundToInt()
                                                val tW = ((tile.regionRight - tile.regionLeft) * scaledW).roundToInt()
                                                val tH = ((tile.regionBottom - tile.regionTop) * scaledH).roundToInt()
                                                if (tW > 0 && tH > 0) {
                                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                                        drawImage(
                                                            image = tile.bitmap.asImageBitmap(),
                                                            dstOffset = IntOffset(tLeft, tTop),
                                                            dstSize = IntSize(tW, tH),
                                                            colorFilter = pageColorFilter
                                                        )
                                                    }
                                                }
                                            }

                                            // Reading Highlighter & Ink Stroke Overlay
                                            val isHighlightTool = uiState.activeTool == AnnotationTool.HIGHLIGHT
                                            val currentStrokeColorArgb = if (isHighlightTool) uiState.highlightColorArgb else uiState.inkColorArgb
                                            val currentStrokeWidthFrac = if (isHighlightTool) uiState.highlightWidthFraction else uiState.inkWidthFraction
                                            Canvas(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                                    .pointerInput(
                                                        uiState.isEditMode,
                                                        uiState.activeTool,
                                                        currentStrokeColorArgb,
                                                        currentStrokeWidthFrac
                                                    ) {
                                                        if (!uiState.isEditMode) return@pointerInput
                                                        when (uiState.activeTool) {
                                                            AnnotationTool.INK, AnnotationTool.HIGHLIGHT -> {
                                                                detectDragGestures(
                                                                    onDragStart = { offset ->
                                                                        activeStrokePoints.clear()
                                                                        activeStrokePoints.add(
                                                                            NormalizedPoint(
                                                                                (offset.x / size.width).coerceIn(0f, 1f),
                                                                                (offset.y / size.height).coerceIn(0f, 1f)
                                                                            )
                                                                        )
                                                                    },
                                                                    onDrag = { change, _ ->
                                                                        change.consume()
                                                                        activeStrokePoints.add(
                                                                            NormalizedPoint(
                                                                                (change.position.x / size.width).coerceIn(0f, 1f),
                                                                                (change.position.y / size.height).coerceIn(0f, 1f)
                                                                            )
                                                                        )
                                                                    },
                                                                    onDragEnd = {
                                                                        if (activeStrokePoints.size >= 2) {
                                                                            viewModel.addStroke(
                                                                                pageIndex = pageIndex,
                                                                                points = activeStrokePoints.toList(),
                                                                                isHighlighter = uiState.activeTool == AnnotationTool.HIGHLIGHT
                                                                            )
                                                                        }
                                                                        activeStrokePoints.clear()
                                                                    },
                                                                    onDragCancel = { activeStrokePoints.clear() }
                                                                )
                                                            }
                                                            AnnotationTool.TEXT -> {
                                                                detectTapGestures { tap ->
                                                                    pendingTextTap = Triple(
                                                                        pageIndex,
                                                                        (tap.x / size.width).coerceIn(0.05f, 0.85f),
                                                                        (tap.y / size.height).coerceAtMost(0.90f).coerceAtLeast(0.05f)
                                                                    )
                                                                }
                                                            }
                                                            AnnotationTool.NONE -> Unit
                                                        }
                                                    }
                                            ) {
                                                fun drawBookStroke(
                                                    pts: List<NormalizedPoint>,
                                                    colorArgb: Long,
                                                    widthFrac: Float,
                                                    isHighlight: Boolean
                                                ) {
                                                    if (pts.size < 2) return
                                                    val path = Path().apply {
                                                        moveTo(pts.first().x * size.width, pts.first().y * size.height)
                                                        for (i in 1 until pts.size) {
                                                            lineTo(pts[i].x * size.width, pts[i].y * size.height)
                                                        }
                                                    }
                                                    val baseColor = Color(colorArgb.toInt())
                                                    drawPath(
                                                        path = path,
                                                        color = if (isHighlight) baseColor.copy(alpha = 0.42f) else baseColor,
                                                        style = Stroke(
                                                            width = (widthFrac * size.width).coerceAtLeast(3f),
                                                            cap = StrokeCap.Round,
                                                            join = StrokeJoin.Round
                                                        ),
                                                        blendMode = if (isHighlight) BlendMode.Multiply else BlendMode.SrcOver
                                                    )
                                                }
                                                pageStrokes.forEach { s ->
                                                    drawBookStroke(s.points, s.colorArgb, s.strokeWidthFraction, s.isHighlighter)
                                                }
                                                if (activeStrokePoints.size >= 2) {
                                                    drawBookStroke(
                                                        activeStrokePoints,
                                                        currentStrokeColorArgb,
                                                        currentStrokeWidthFrac,
                                                        isHighlightTool
                                                    )
                                                }
                                            }

                                            // Draggable Margin Text Notes
                                            val pageWpx = basePageWidthPx * zoomScale
                                            val pageHpx = (basePageWidthPx / meta.aspectRatio) * zoomScale
                                            pageNotes.forEach { note ->
                                                BookPageTextNote(
                                                    note = note,
                                                    pageWidthPx = pageWpx,
                                                    pageHeightPx = pageHpx,
                                                    editable = uiState.isEditMode,
                                                    onMoved = { nx, ny -> viewModel.moveTextNote(note.id, nx, ny, recordUndo = true) },
                                                    onRemove = { viewModel.deleteTextNote(note.id) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Floating Page Indicator Pill cleanly below statusBars
                            if (uiState.pages.isNotEmpty()) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.84f),
                                    shadowElevation = 3.dp,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .statusBarsPadding()
                                        .padding(
                                            top = if (isTopBarVisible || uiState.isEditMode) 68.dp else 10.dp,
                                            end = 14.dp
                                        )
                                        .testTag("pdf_book_page_pill")
                                ) {
                                    Text(
                                        text = "${uiState.currentPageIndex + 1} / ${uiState.pages.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Auto-hiding Book Reader Top Bar — STRICTLY ZERO PDF Studio Tools (No Merge/Split/Organize/Crop/Combine)
            AnimatedVisibility(
                visible = isTopBarVisible || uiState.isEditMode || uiState.isLoading,
                enter = slideInVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { -it } + fadeIn(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                exit = slideOutVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { -it } + fadeOut(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(
                            onClick = handleBackNavigation,
                            modifier = Modifier.testTag("pdf_book_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = chromeFg
                            )
                        }
                    },
                    title = {
                        Text(
                            text = uiState.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = chromeFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    repository.toggleBookmark(
                                        documentUri = uiState.uriString,
                                        unitIndex = uiState.currentPageIndex,
                                        label = "Page ${uiState.currentPageIndex + 1}",
                                        currentlyBookmarked = isCurrentPageBookmarked
                                    )
                                }
                                autoHideTrigger++
                            },
                            modifier = Modifier.testTag("pdf_book_bookmark_button")
                        ) {
                            Icon(
                                imageVector = if (isCurrentPageBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = if (isCurrentPageBookmarked) "Remove bookmark" else "Bookmark page",
                                tint = if (isCurrentPageBookmarked) MaterialTheme.colorScheme.primary else chromeFg
                            )
                        }
                        IconButton(
                            onClick = { showAnnotationsSheet = true },
                            modifier = Modifier.testTag("pdf_book_notes_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EditNote,
                                contentDescription = "Bookmarks and notes",
                                tint = chromeFg
                            )
                        }
                        IconButton(
                            onClick = { viewModel.setEditMode(!uiState.isEditMode) },
                            modifier = Modifier.testTag("pdf_book_annotate_toggle")
                        ) {
                            Icon(
                                imageVector = if (uiState.isEditMode) Icons.Filled.Check else Icons.Filled.Edit,
                                contentDescription = "Highlight and annotate",
                                tint = if (uiState.isEditMode) MaterialTheme.colorScheme.primary else chromeFg
                            )
                        }
                        IconButton(
                            onClick = { showComfortSheet = true },
                            modifier = Modifier.testTag("pdf_book_comfort_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Reading Comfort settings",
                                tint = chromeFg
                            )
                        }
                        if (uiState.hasUnsavedChanges) {
                            SaveSplitButton(
                                hasUnsavedChanges = uiState.hasUnsavedChanges,
                                isSaving = uiState.isSaving,
                                onSave = { viewModel.saveDocument() },
                                onSaveToDevice = {
                                    val stem = uiState.displayName.removeSuffix(".pdf")
                                    saveToDeviceLauncher.launch("${stem}_annotated.pdf")
                                },
                                onSaveAsCopy = { viewModel.saveAsCopy() },
                                modifier = Modifier.padding(end = 6.dp)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = chromeBg.copy(alpha = 0.96f)
                    )
                )
            }

            // Compact Reading Annotation Toolbar (only when Highlight/Annotate mode is active)
            if (uiState.isEditMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isHighlight = uiState.activeTool == AnnotationTool.HIGHLIGHT
                    val activeArgb = if (isHighlight) uiState.highlightColorArgb else uiState.inkColorArgb
                    val palette = if (isHighlight) {
                        listOf(HighlightYellow, HighlightCoral, HighlightMint, HighlightSky, HighlightLavender)
                    } else {
                        listOf(InkBlack, InkCobalt, InkCrimson, InkForest, InkPlum)
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            palette.forEach { color ->
                                val argb = color.toArgb().toLong() and 0xFFFFFFFFL
                                val sel = (activeArgb and 0xFFFFFFFFL) == argb
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                        .border(
                                            width = if (sel) 2.5.dp else 1.dp,
                                            color = if (sel) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            shape = CircleShape
                                        )
                                        .clickable {
                                            if (isHighlight) {
                                                viewModel.setHighlightColor(argb)
                                            } else {
                                                viewModel.setInkColor(argb)
                                            }
                                        }
                                )
                            }
                        }
                    }

                    HorizontalFloatingToolbar(
                        expanded = true,
                        modifier = Modifier.testTag("pdf_book_annotation_toolbar")
                    ) {
                        IconButton(
                            onClick = { viewModel.selectTool(AnnotationTool.HIGHLIGHT) },
                            modifier = Modifier.testTag("book_tool_highlight")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Brush,
                                contentDescription = "Highlighter",
                                tint = if (uiState.activeTool == AnnotationTool.HIGHLIGHT) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = { viewModel.selectTool(AnnotationTool.INK) },
                            modifier = Modifier.testTag("book_tool_ink")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Draw,
                                contentDescription = "Ink",
                                tint = if (uiState.activeTool == AnnotationTool.INK) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = { viewModel.selectTool(AnnotationTool.TEXT) },
                            modifier = Modifier.testTag("book_tool_text")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.TextFields,
                                contentDescription = "Margin Note",
                                tint = if (uiState.activeTool == AnnotationTool.TEXT) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        IconButton(
                            onClick = { viewModel.undo() },
                            enabled = uiState.canUndo
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.cd_undo))
                        }
                        IconButton(
                            onClick = { viewModel.redo() },
                            enabled = uiState.canRedo
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.cd_redo))
                        }
                    }
                }
            }
        }
    }

    if (showComfortSheet) {
        ReadingComfortSheet(
            comfort = comfort,
            showEpubTypography = false,
            onSelectPaperTheme = { readerPreferencesRepository.setPaperTheme(it) },
            onBrightnessChange = { readerPreferencesRepository.setBrightness(it) },
            onDismiss = { showComfortSheet = false }
        )
    }

    if (showAnnotationsSheet) {
        BookAnnotationsSheet(
            bookmarks = bookmarks,
            notes = notes,
            unitLabelPrefix = "Page",
            currentUnitIndex = uiState.currentPageIndex,
            onJumpToUnit = { targetPage ->
                scope.launch {
                    listState.animateScrollToItem(targetPage.coerceIn(0, (uiState.pages.size - 1).coerceAtLeast(0)))
                }
            },
            onDeleteBookmark = { id -> scope.launch { repository.deleteBookmark(id) } },
            onAddNoteHighlight = { quote, note, colorArgb ->
                scope.launch {
                    repository.addNoteHighlight(
                        documentUri = uiState.uriString,
                        unitIndex = uiState.currentPageIndex,
                        quotedText = quote,
                        noteText = note,
                        colorArgb = colorArgb
                    )
                }
            },
            onDeleteNoteHighlight = { id -> scope.launch { repository.deleteNoteHighlight(id) } },
            onDismiss = { showAnnotationsSheet = false }
        )
    }

    pendingTextTap?.let { (pageIdx, nx, ny) ->
        var noteText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingTextTap = null },
            title = { Text(stringResource(R.string.dialog_add_text_title)) },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { Text(stringResource(R.string.dialog_add_text_hint)) },
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addTextNote(pageIdx, nx, ny, noteText)
                        pendingTextTap = null
                    },
                    enabled = noteText.isNotBlank()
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
                viewModel.saveDocument(onComplete = onBack)
            }
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun BookPageTextNote(
    note: TextNoteAnnotation,
    pageWidthPx: Float,
    pageHeightPx: Float,
    editable: Boolean,
    onMoved: (Float, Float) -> Unit,
    onRemove: () -> Unit
) {
    var dragX by remember(note.id, note.x) { mutableFloatStateOf(note.x) }
    var dragY by remember(note.id, note.y) { mutableFloatStateOf(note.y) }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFFFFF8DC).copy(alpha = 0.94f),
        shadowElevation = 2.dp,
        modifier = Modifier
            .offset {
                IntOffset(
                    x = (dragX * pageWidthPx).roundToInt(),
                    y = (dragY * pageHeightPx).roundToInt()
                )
            }
            .pointerInput(editable, note.id, pageWidthPx, pageHeightPx) {
                if (!editable) return@pointerInput
                detectDragGestures(
                    onDragEnd = { onMoved(dragX, dragY) }
                ) { change, dragAmount ->
                    change.consume()
                    dragX = (dragX + dragAmount.x / pageWidthPx.coerceAtLeast(1f)).coerceIn(0f, 0.85f)
                    dragY = (dragY + dragAmount.y / pageHeightPx.coerceAtLeast(1f)).coerceIn(0f, 0.90f)
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = note.text,
                style = MaterialTheme.typography.bodySmall,
                color = Color(note.colorArgb.toInt())
            )
            if (editable) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Remove note",
                    tint = Color.DarkGray,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable(onClick = onRemove)
                )
            }
        }
    }
}
