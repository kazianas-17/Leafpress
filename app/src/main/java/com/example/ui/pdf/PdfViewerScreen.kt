package com.example.ui.pdf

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
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.pdf.PdfLinkCache
import com.example.domain.model.AnnotationTool
import com.example.domain.model.NormalizedPoint
import com.example.domain.model.StrokeAnnotation
import com.example.domain.model.TextNoteAnnotation
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.PdfPasswordPromptDialog
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog
import com.example.ui.components.ZoomablePdfViewer
import kotlinx.coroutines.launch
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
import kotlin.math.abs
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
    onOpenCrop: (uriString: String, displayName: String, pageIndex: Int) -> Unit,
    onOpenFillAndSign: (uriString: String, displayName: String) -> Unit = { _, _ -> },
    onOpenRedactPdf: (uriString: String, displayName: String) -> Unit = { _, _ -> },
    onOpenOcr: (uriString: String, displayName: String, pageIndex: Int) -> Unit = { _, _, _ -> }
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showToolsOverflow by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPageIndex.coerceAtLeast(0))

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val linkCache = remember(context) { PdfLinkCache(context.applicationContext) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    var showUnsavedDialog by remember { mutableStateOf(false) }
    var pendingTextTap by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }

    // Top bar starts visible, stays visible in edit mode, and toggles reliably on single-tap at any zoom level
    var isTopBarVisible by remember { mutableStateOf(true) }
    LaunchedEffect(uiState.isEditMode) {
        if (uiState.isEditMode) {
            isTopBarVisible = true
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

    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        val msg = uiState.statusMessage ?: uiState.errorMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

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
                .padding(innerPadding)
                .background(
                    if (uiState.isDarkReadingMode) Color(0xFF0E1214)
                    else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)
                )
        ) {
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.requiresPassword && uiState.pages.isEmpty() -> {
                    Text(
                        text = "This PDF is password protected.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                uiState.pages.isEmpty() -> {
                    Text(
                        text = uiState.errorMessage ?: "Could not render PDF pages.",
                        style = MaterialTheme.typography.bodyLarge,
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
                        bottomContentPadding = if (uiState.isEditMode) 180.dp else 72.dp,
                        bottomPillPadding = if (uiState.isEditMode) 144.dp else 16.dp,
                        pageColorFilter = if (uiState.isDarkReadingMode) {
                            ColorFilter.colorMatrix(InvertReadingColorMatrix)
                        } else {
                            null
                        },
                        pagePlaceholderBackground = if (uiState.isDarkReadingMode) {
                            Color(0xFF15191C)
                        } else {
                            Color.White
                        },
                        gesturesDisabled = isDrawingActive,
                        disableTapGestures = uiState.isEditMode && uiState.activeTool == AnnotationTool.TEXT,
                        listTestTag = "pdf_viewer_list",
                        pagePillTestTag = "pdf_page_indicator_pill",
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
                                    listState.animateScrollToItem(prevPage.coerceIn(0, uiState.pages.lastIndex))
                                }
                            }
                        },
                        onSingleTap = {
                            if (!uiState.isEditMode) {
                                isTopBarVisible = !isTopBarVisible
                            }
                        },
                        pageOverlay = { pageMeta, scaledWidthPx, scaledHeightPx ->
                            val pageStrokes = remember(uiState.annotations.strokes, pageMeta.pageIndex) {
                                uiState.annotations.strokes.filter { it.pageIndex == pageMeta.pageIndex }
                            }
                            val pageNotes = remember(uiState.annotations.textNotes, pageMeta.pageIndex) {
                                uiState.annotations.textNotes.filter { it.pageIndex == pageMeta.pageIndex }
                            }
                            PdfPageAnnotationOverlay(
                                pageWidthPx = scaledWidthPx,
                                pageHeightPx = scaledHeightPx,
                                activeTool = if (uiState.isEditMode) uiState.activeTool else AnnotationTool.NONE,
                                activeInkColor = Color(uiState.inkColorArgb),
                                activeInkWidth = uiState.inkWidthFraction,
                                activeHighlightColor = Color(uiState.highlightColorArgb),
                                activeHighlightWidth = uiState.highlightWidthFraction,
                                committedStrokes = pageStrokes,
                                textNotes = pageNotes,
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
                    )
                }
            }

            // Document Top Bar placed directly in outer root Box with zIndex(10f)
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
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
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
                            Box {
                                IconButton(
                                    onClick = { showToolsOverflow = true },
                                    modifier = Modifier.testTag("viewer_more_tools_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.cd_more_options)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showToolsOverflow,
                                    onDismissRequest = { showToolsOverflow = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_fill_sign)) },
                                        leadingIcon = {
                                            Icon(Icons.Filled.Draw, contentDescription = null)
                                        },
                                        onClick = {
                                            showToolsOverflow = false
                                            if (uiState.hasUnsavedChanges) {
                                                showUnsavedDialog = true
                                            } else {
                                                onOpenFillAndSign(uiState.uriString, uiState.displayName)
                                            }
                                        },
                                        modifier = Modifier.testTag("viewer_menu_fill_sign")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_redact_pdf)) },
                                        leadingIcon = {
                                            Icon(Icons.Filled.Security, contentDescription = null)
                                        },
                                        onClick = {
                                            showToolsOverflow = false
                                            if (uiState.hasUnsavedChanges) {
                                                showUnsavedDialog = true
                                            } else {
                                                onOpenRedactPdf(uiState.uriString, uiState.displayName)
                                            }
                                        },
                                        modifier = Modifier.testTag("viewer_menu_redact_pdf")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_ocr_menu)) },
                                        leadingIcon = {
                                            Icon(Icons.Filled.DocumentScanner, contentDescription = null)
                                        },
                                        onClick = {
                                            showToolsOverflow = false
                                            if (uiState.hasUnsavedChanges) {
                                                showUnsavedDialog = true
                                            } else {
                                                onOpenOcr(
                                                    uiState.uriString,
                                                    uiState.displayName,
                                                    uiState.currentPageIndex
                                                )
                                            }
                                        },
                                        modifier = Modifier.testTag("viewer_menu_ocr")
                                    )
                                }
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
                        .zIndex(9f)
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
                            onSave = { viewModel.saveDocument() },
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

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )

    if (uiState.requiresPassword) {
        PdfPasswordPromptDialog(
            documentName = uiState.displayName,
            isUnlocking = uiState.isUnlocking,
            errorMessage = uiState.passwordError,
            onUnlock = { pwd -> viewModel.submitPassword(pwd) },
            onCancel = onBack
        )
    }
}

@Composable
private fun PdfPageAnnotationOverlay(
    pageWidthPx: Float,
    pageHeightPx: Float,
    activeTool: AnnotationTool,
    activeInkColor: Color,
    activeInkWidth: Float,
    activeHighlightColor: Color,
    activeHighlightWidth: Float,
    committedStrokes: List<StrokeAnnotation>,
    textNotes: List<TextNoteAnnotation>,
    onStrokeFinished: (List<NormalizedPoint>, Boolean) -> Unit,
    onTapAddText: (Float, Float) -> Unit,
    onMoveTextNote: (String, Float, Float, Boolean) -> Unit,
    onDeleteTextNote: (String) -> Unit
) {
    val livePoints = remember { mutableStateListOf<NormalizedPoint>() }
    var isLiveHighlighter by remember { mutableStateOf(false) }

    val safeW = pageWidthPx.coerceAtLeast(1f)
    val safeH = pageHeightPx.coerceAtLeast(1f)

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(activeTool, safeW, safeH) {
                    when (activeTool) {
                        AnnotationTool.INK, AnnotationTool.HIGHLIGHT -> {
                            val isHl = activeTool == AnnotationTool.HIGHLIGHT
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    isLiveHighlighter = isHl
                                    livePoints.clear()
                                    livePoints.add(
                                        NormalizedPoint(
                                            x = (startOffset.x / safeW).coerceIn(0f, 1f),
                                            y = (startOffset.y / safeH).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pos = change.position
                                    val next = NormalizedPoint(
                                        x = (pos.x / safeW).coerceIn(0f, 1f),
                                        y = (pos.y / safeH).coerceIn(0f, 1f)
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
                                    (tapOffset.x / safeW).coerceIn(0.04f, 0.88f),
                                    (tapOffset.y / safeH).coerceIn(0.04f, 0.92f)
                                )
                            }
                        }
                        AnnotationTool.NONE -> Unit
                    }
                }
        ) {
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
                    alpha = if (isHighlighter) 0.36f else 1f,
                    style = Stroke(
                        width = strokePx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    ),
                    blendMode = BlendMode.SrcOver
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
            val noteX = (note.x * safeW + dragOffset.x).roundToInt()
            val noteY = (note.y * safeH + dragOffset.y).roundToInt()

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color(0xD9FFFDF7),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .offset { IntOffset(noteX, noteY) }
                    .pointerInput(note.id, safeW, safeH) {
                        detectDragGestures(
                            onDragStart = { onMoveTextNote(note.id, note.x, note.y, true) },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffset += dragAmount
                            },
                            onDragEnd = {
                                val finalX = (note.x + dragOffset.x / safeW).coerceIn(0.02f, 0.90f)
                                val finalY = (note.y + dragOffset.y / safeH).coerceIn(0.02f, 0.94f)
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
