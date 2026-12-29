package com.example.ui.books

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.rounded.ScreenRotation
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.pdf.PdfLinkCache
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.AnnotationTool
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.ReaderPaperTheme
import com.example.domain.model.TextNoteAnnotation
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.PdfPasswordPromptDialog
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog
import com.example.ui.components.ZoomablePdfViewer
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
import kotlinx.coroutines.launch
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
 * Distraction-free PDF Book Reader opened exclusively from Leafpress's Books tab.
 *
 * Allows reading, 2D aspect-ratio-locked zooming, bookmarking pages, adding passage notes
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
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    // Top bar toggles reliably on single tap at any zoom level and never hides merely because zoomScale > 1f
    var isTopBarVisible by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val linkCache = remember(context) { PdfLinkCache(context.applicationContext) }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isImmersiveFullScreen = !uiState.isEditMode &&
        !showComfortSheet &&
        !showAnnotationsSheet &&
        (isLandscape || !isTopBarVisible)

    ApplyReadingBrightnessEffect(comfort.brightness)
    ApplyReaderImmersiveAndOrientationEffect(
        paperTheme = comfort.paperTheme,
        isImmersiveFullScreen = isImmersiveFullScreen
    )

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

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(uiState.isEditMode) {
        if (uiState.isEditMode) {
            isTopBarVisible = true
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
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isDrawingActive = uiState.isEditMode &&
        (uiState.activeTool == AnnotationTool.INK || uiState.activeTool == AnnotationTool.HIGHLIGHT)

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
                uiState.requiresPassword && uiState.pages.isEmpty() -> {
                    Text(
                        text = "This PDF is password protected.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = chromeFg.copy(alpha = 0.72f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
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
                    ZoomablePdfViewer(
                        docKey = uiState.docKey,
                        documentVersion = uiState.documentVersion,
                        pages = uiState.pages,
                        showControls = isTopBarVisible || uiState.isEditMode,
                        renderPage = { pageIndex, targetWidthPx ->
                            viewModel.renderPage(pageIndex, targetWidthPx)
                        },
                        renderPyramidTile = { pageIndex, fullW, fullH, tileX, tileY, tileW, tileH ->
                            viewModel.renderPyramidTile(pageIndex, fullW, fullH, tileX, tileY, tileW, tileH)
                        },
                        renderViewportTile = { pageIndex, tilePageRect, tileScale, bitmapW, bitmapH ->
                            viewModel.renderViewportTile(
                                pageIndex = pageIndex,
                                tilePageRect = tilePageRect,
                                tileScale = tileScale,
                                bitmapWidthPx = bitmapW,
                                bitmapHeightPx = bitmapH
                            )
                        },
                        onReleaseTileBitmap = { bmp -> viewModel.releaseTileBitmap(bmp) },
                        onPrefetchAdjacent = { pageIdx, targetW ->
                            viewModel.prefetchAdjacentPages(pageIdx, targetW)
                        },
                        suppressTileForPage = { pageIdx ->
                            uiState.hasUnsavedChanges && (
                                uiState.annotations.strokes.any { it.pageIndex == pageIdx } ||
                                    uiState.annotations.textNotes.any { it.pageIndex == pageIdx }
                                )
                        },
                        enableFastScroller = !uiState.isEditMode,
                        listState = listState,
                        topContentPadding = statusTop + 72.dp,
                        bottomContentPadding = if (uiState.isEditMode) 160.dp else 72.dp,
                        bottomPillPadding = if (uiState.isEditMode) 128.dp else 16.dp,
                        pageColorFilter = pageColorFilter,
                        pagePlaceholderBackground = Color.White,
                        gesturesDisabled = isDrawingActive,
                        disableTapGestures = uiState.isEditMode && uiState.activeTool == AnnotationTool.TEXT,
                        listTestTag = "pdf_book_reader_list",
                        pagePillTestTag = "pdf_book_page_pill",
                        onCurrentPageChanged = { viewModel.updateCurrentPage(it) },
                        onLoadPageLinks = if (!uiState.isEditMode) {
                            { pageIdx -> linkCache.getPageLinks(uiState.effectiveRenderUriString, pageIdx) }
                        } else null,
                        onExternalLinkClick = { url -> pendingExternalUrl = url },
                        onInternalPageJump = { targetPage, prevPage ->
                            scope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = "Jumped to page ${targetPage + 1}",
                                    actionLabel = "Back",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    listState.animateScrollToItem(
                                        prevPage.coerceIn(0, (uiState.pages.size - 1).coerceAtLeast(0))
                                    )
                                }
                            }
                        },
                        onSingleTap = {
                            if (!uiState.isEditMode) {
                                isTopBarVisible = !isTopBarVisible
                            }
                        },
                        pageOverlay = { pageMeta, scaledWidthPx, scaledHeightPx ->
                            val pageIndex = pageMeta.pageIndex
                            val pageStrokes = remember(uiState.annotations.strokes, pageIndex) {
                                uiState.annotations.strokes.filter { it.pageIndex == pageIndex }
                            }
                            val pageNotes = remember(uiState.annotations.textNotes, pageIndex) {
                                uiState.annotations.textNotes.filter { it.pageIndex == pageIndex }
                            }
                            val activeStrokePoints = remember(pageIndex) { mutableStateListOf<NormalizedPoint>() }
                            val isHighlightTool = uiState.activeTool == AnnotationTool.HIGHLIGHT
                            val currentStrokeColorArgb = if (isHighlightTool) uiState.highlightColorArgb else uiState.inkColorArgb
                            val currentStrokeWidthFrac = if (isHighlightTool) uiState.highlightWidthFraction else uiState.inkWidthFraction

                            // Reading Highlighter & Ink Stroke Overlay
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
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
                                        color = if (isHighlight) baseColor.copy(alpha = 0.38f) else baseColor,
                                        style = Stroke(
                                            width = (widthFrac * size.width).coerceAtLeast(3f),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        ),
                                        blendMode = BlendMode.SrcOver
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

                            // Draggable Margin Text Notes locked 1:1 with the scaled PDF page
                            pageNotes.forEach { note ->
                                BookPageTextNote(
                                    note = note,
                                    pageWidthPx = scaledWidthPx,
                                    pageHeightPx = scaledHeightPx,
                                    editable = uiState.isEditMode,
                                    onMoved = { nx, ny -> viewModel.moveTextNote(note.id, nx, ny, recordUndo = true) },
                                    onRemove = { viewModel.deleteTextNote(note.id) }
                                )
                            }
                        }
                    )
                }
            }

            // Book Reader Top Bar placed directly in outer root Box with zIndex(10f)
            // STRICTLY ZERO PDF Studio Tools (No Merge/Split/Organize/Crop/Combine)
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
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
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
                            onClick = {
                                toggleReaderScreenOrientation(
                                    activity = context.findActivity(),
                                    isCurrentlyLandscape = isLandscape
                                )
                            },
                            modifier = Modifier.testTag("pdf_book_rotate_screen_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ScreenRotation,
                                contentDescription = stringResource(R.string.cd_rotate_screen),
                                tint = chromeFg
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
                        .zIndex(9f)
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

    if (uiState.requiresPassword) {
        PdfPasswordPromptDialog(
            documentName = uiState.displayName,
            isUnlocking = uiState.isUnlocking,
            errorMessage = uiState.passwordError,
            onUnlock = { pwd -> viewModel.submitPassword(pwd) },
            onCancel = onBack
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

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )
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
