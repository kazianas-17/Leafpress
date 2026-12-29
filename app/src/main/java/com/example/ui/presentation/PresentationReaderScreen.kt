package com.example.ui.presentation

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.pptx.PptxAlign
import com.example.data.pptx.PptxLinkTarget
import com.example.data.pptx.PptxParagraph
import com.example.data.pptx.PptxPresentation
import com.example.data.pptx.PptxSlide
import com.example.data.pptx.PptxSlideElement
import com.example.data.pptx.PptxSlideParser
import com.example.domain.model.DocumentType
import com.example.ui.books.findActivity
import com.example.ui.books.toggleReaderScreenOrientation
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.JumpToPageDialog
import com.example.ui.components.LeafpressFastScrubHandle
import com.example.ui.components.LeafpressPagePill
import com.example.ui.components.LeafpressScrubberPopover
import com.leafpress.app.engine.DeckLinkTarget
import com.leafpress.app.engine.DeckNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PresentationReaderScreen(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    onBack: () -> Unit,
    extraTopBarActions: @Composable RowScope.() -> Unit = {},
    preRenderedSlides: List<SlideDisplayItem>? = null,
    preRenderedAspectRatio: Float = 16f / 9f
) {
    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val usesPreRendered = preRenderedSlides != null
    val useNativeEngine = !usesPreRendered && DeckNativeBridge.isAvailable
    val isLegacyPptWithoutNative = !usesPreRendered && !useNativeEngine && documentType == DocumentType.PPT

    var isLoading by remember { mutableStateOf(!usesPreRendered && !isLegacyPptWithoutNative) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var deckController by remember { mutableStateOf<DeckRenderController?>(null) }
    var presentation by remember { mutableStateOf<PptxPresentation?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var viewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val applyViewportZoom: (Float, Offset, Offset) -> Unit = { targetZoom, centroid, panChange ->
        val oldZoom = zoomScale
        val newZoom = targetZoom.coerceIn(1f, 4f)
        if (newZoom <= 1.01f) {
            zoomScale = 1f
            offsetX = 0f
            offsetY = 0f
        } else if (viewportSize.width <= 0 || viewportSize.height <= 0) {
            zoomScale = newZoom
        } else {
            val zoomRatio = newZoom / oldZoom
            val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
            val focal = centroid - center
            val rawX = offsetX * zoomRatio + focal.x * (1f - zoomRatio) + panChange.x
            val rawY = offsetY * zoomRatio + focal.y * (1f - zoomRatio) + panChange.y
            val maxX = (viewportSize.width * (newZoom - 1f)) / 2f
            val maxY = (viewportSize.height * (newZoom - 1f)) / 2f
            zoomScale = newZoom
            offsetX = rawX.coerceIn(-maxX, maxX)
            offsetY = rawY.coerceIn(-maxY, maxY)
        }
    }

    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var isPresenting by rememberSaveable { mutableStateOf(false) }
    var presentationStartIndex by rememberSaveable { mutableIntStateOf(0) }
    var isExportingPdf by remember { mutableStateOf(false) }

    // Unified reading chrome + anti-accidental slide navigation state
    var showControls by remember { mutableStateOf(true) }
    var isScrollPeeking by remember { mutableStateOf(false) }
    var isScrubbingHandle by remember { mutableStateOf(false) }
    var isScrubberOpen by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }

    // FIX 2: Own orientation state across both normal viewer and fullscreen Presentation Mode
    var isLandscape by rememberSaveable {
        mutableStateOf(configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }
    LaunchedEffect(configuration.orientation) {
        isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    val onToggleRotate: () -> Unit = {
        toggleReaderScreenOrientation(activity, isLandscape)
        isLandscape = !isLandscape
    }

    // Restore orientation ONLY when genuinely leaving PresentationReaderScreen on Android 15+
    DisposableEffect(context, view) {
        onDispose {
            val host = context.findActivity()
            if (host != null && !host.isChangingConfigurations) {
                host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // Release native deck handle on exit/reload (persistent fingerprint cache stays intact on disk)
    DisposableEffect(deckController) {
        val active = deckController
        onDispose {
            active?.release()
        }
    }

    LaunchedEffect(uriString, displayName, documentType, reloadKey, usesPreRendered, useNativeEngine) {
        if (usesPreRendered || isLegacyPptWithoutNative) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMessage = null
        deckController = null
        presentation = null

        if (useNativeEngine) {
            val openRes = withContext(Dispatchers.IO) {
                val fingerprint = computeDeckFingerprint(context, uriString, displayName)
                val cachedDeckFile = getOrCopyDeckFileToCache(
                    context = context,
                    uriString = uriString,
                    displayName = displayName,
                    documentType = documentType,
                    fingerprint = fingerprint
                ).getOrElse { return@withContext Result.failure<DeckRenderController>(it) }
                val fontDir = ensureSharedWordFontsDir(context)
                val metaRes = DeckNativeBridge.openDeck(cachedDeckFile, fontDir)
                metaRes.fold(
                    onSuccess = { meta ->
                        Result.success(
                            DeckRenderController(
                                context = context.applicationContext,
                                inputFile = cachedDeckFile,
                                fontDir = fontDir,
                                fingerprint = fingerprint,
                                metadata = meta
                            )
                        )
                    },
                    onFailure = { err ->
                        Result.failure(err)
                    }
                )
            }
            openRes.fold(
                onSuccess = { deckController = it },
                onFailure = { err ->
                    errorMessage = err.message ?: "Unable to open presentation."
                }
            )
        } else {
            val res = loadPptxFromUri(context, uriString, displayName, documentType)
            res.fold(
                onSuccess = { presentation = it },
                onFailure = { err ->
                    errorMessage = err.message ?: "Unable to open PowerPoint presentation."
                }
            )
        }
        isLoading = false
    }

    val fallbackItems: List<SlideDisplayItem> = remember(preRenderedSlides, presentation) {
        preRenderedSlides ?: presentation?.slides?.map { SlideDisplayItem.ParsedSlide(it) }.orEmpty()
    }

    val activeController = deckController
    val slideCount = activeController?.metadata?.slideCount ?: fallbackItems.size
    val deckAspectRatio = when {
        activeController != null -> {
            (activeController.metadata.widthPt / activeController.metadata.heightPt)
                .takeIf { it.isFinite() && it > 0.2f && it < 5f } ?: (16f / 9f)
        }
        usesPreRendered -> preRenderedAspectRatio
        else -> presentation?.aspectRatio ?: (16f / 9f)
    }

    // FIX 1: Derive active slide index from the visible item closest to viewport center
    val visibleSlideIndex by remember(slideCount) {
        derivedStateOf {
            val maxIdx = (slideCount - 1).coerceAtLeast(0)
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) {
                listState.firstVisibleItemIndex.coerceIn(0, maxIdx)
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visible.minByOrNull { item ->
                    val itemCenter = item.offset + item.size / 2
                    abs(itemCenter - viewportCenter)
                }?.index?.coerceIn(0, maxIdx) ?: listState.firstVisibleItemIndex.coerceIn(0, maxIdx)
            }
        }
    }
    val isScrolling by remember {
        derivedStateOf { listState.isScrollInProgress }
    }
    // Brief 1.5s scroll peek for bottom slide pill and right-edge scrub handle during reading
    LaunchedEffect(isScrolling, isScrubberOpen, isScrubbingHandle) {
        if (isScrolling || isScrubberOpen || isScrubbingHandle) {
            isScrollPeeking = true
        } else if (isScrollPeeking) {
            delay(1500L)
            isScrollPeeking = false
        }
    }
    // Dismiss expanded scrubber card immediately whenever controls hide
    LaunchedEffect(showControls) {
        if (!showControls) {
            isScrubberOpen = false
        }
    }

    // FIX 8: Right-sized widths + centralized visible-first priority render scheduler
    val targetCardWidthPx = if (zoomScale > 1.3f) DECK_ZOOM_RENDER_WIDTH_PX else DECK_CARD_RENDER_WIDTH_PX
    val renderedSlides = remember(activeController) { mutableStateMapOf<Int, CachedDeckSlide>() }
    val renderedSlideWidths = remember(activeController) { mutableStateMapOf<Int, Int>() }
    val slideRenderErrors = remember(activeController) { mutableStateMapOf<Int, String>() }
    val visibleIndicesFlow = remember(activeController) { MutableStateFlow<List<Int>>(emptyList()) }

    LaunchedEffect(activeController, listState) {
        if (activeController == null) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.map { it.index }
        }.collect { indices ->
            visibleIndicesFlow.value = indices
        }
    }

    LaunchedEffect(activeController, isPresenting, targetCardWidthPx) {
        val dc = activeController ?: return@LaunchedEffect
        if (isPresenting || slideCount <= 0) return@LaunchedEffect

        // Reset errors when target width changes so retry is possible at new resolution
        slideRenderErrors.clear()

        fun needsRender(idx: Int): Boolean {
            if (idx !in 0 until slideCount) return false
            if (slideRenderErrors.containsKey(idx)) return false
            val curWidth = renderedSlideWidths[idx] ?: 0
            return curWidth < targetCardWidthPx
        }

        fun pickNextPrioritySlide(visible: List<Int>): Int? {
            // 1. Always render the first unrendered currently-visible slide first
            val visibleCandidate = visible.firstOrNull { needsRender(it) }
            if (visibleCandidate != null) return visibleCandidate

            // 2. Only once all visible slides are rendered, quietly prefetch adjacent slides
            if (visible.isNotEmpty()) {
                val firstVis = visible.minOrNull() ?: 0
                val lastVis = visible.maxOrNull() ?: 0
                val prefetchOrder = listOf(lastVis + 1, firstVis - 1, lastVis + 2)
                return prefetchOrder.firstOrNull { needsRender(it) }
            }

            // Fallback before first layout pass
            return if (needsRender(0)) 0 else null
        }

        while (true) {
            val nextIdx = pickNextPrioritySlide(visibleIndicesFlow.value)
            if (nextIdx == null) {
                // Suspend until the user scrolls to new unrendered slides
                visibleIndicesFlow.first { latest -> pickNextPrioritySlide(latest) != null }
                continue
            }

            // Fast-path memory cache hit avoids launching IO work
            val memHit = dc.peekCached(nextIdx, targetCardWidthPx)
            if (memHit != null) {
                renderedSlides[nextIdx] = memHit
                renderedSlideWidths[nextIdx] = targetCardWidthPx
                continue
            }

            val res = dc.getOrRenderSlide(nextIdx, targetCardWidthPx)
            res.fold(
                onSuccess = { slide ->
                    // Atomically swap in sharper bitmap without flashing blank placeholder
                    renderedSlides[nextIdx] = slide
                    renderedSlideWidths[nextIdx] = targetCardWidthPx
                    slideRenderErrors.remove(nextIdx)
                },
                onFailure = { err ->
                    slideRenderErrors[nextIdx] = err.message ?: "Slide render failed"
                }
            )
        }
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { targetUri ->
        if (targetUri == null || slideCount <= 0) return@rememberLauncherForActivityResult
        scope.launch {
            isExportingPdf = true
            val result = if (activeController != null) {
                activeController.exportToPdf(context, targetUri, DECK_ZOOM_RENDER_WIDTH_PX)
            } else {
                exportSlidesToPdfUri(
                    context = context,
                    outputUri = targetUri,
                    aspectRatio = deckAspectRatio,
                    slides = fallbackItems
                )
            }
            isExportingPdf = false
            result.fold(
                onSuccess = { count ->
                    snackbarHostState.showSnackbar(
                        message = "Exported $count ${if (count == 1) "slide" else "slides"} as PDF",
                        duration = SnackbarDuration.Short
                    )
                },
                onFailure = { err ->
                    snackbarHostState.showSnackbar(
                        message = err.message ?: "Could not export PDF.",
                        duration = SnackbarDuration.Long
                    )
                }
            )
        }
    }

    val jumpToSlideWithUndo: (Int, Int) -> Unit = { targetIdx, fromSlideIdx ->
        val dest = targetIdx.coerceIn(0, (slideCount - 1).coerceAtLeast(0))
        scope.launch {
            listState.animateScrollToItem(dest)
            val res = snackbarHostState.showSnackbar(
                message = "Jumped to slide ${dest + 1}",
                actionLabel = "Back",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                listState.animateScrollToItem(fromSlideIdx.coerceIn(0, (slideCount - 1).coerceAtLeast(0)))
            }
        }
    }

    val handlePptxLink: (PptxLinkTarget, Int) -> Unit = { target, fromSlideIdx ->
        when (target) {
            is PptxLinkTarget.External -> pendingExternalUrl = target.url
            is PptxLinkTarget.Slide -> jumpToSlideWithUndo(target.slideIndex, fromSlideIdx)
        }
    }

    val handleDeckLink: (DeckLinkTarget, Int) -> Unit = { target, fromSlideIdx ->
        when (target) {
            is DeckLinkTarget.Uri -> pendingExternalUrl = target.url
            is DeckLinkTarget.GoToSlide -> jumpToSlideWithUndo(target.slideIndex, fromSlideIdx)
        }
    }

    BackHandler(enabled = !isPresenting) {
        if (isScrubberOpen) {
            isScrubberOpen = false
        } else {
            onBack()
        }
    }

    val colorScheme = MaterialTheme.colorScheme

    if (isPresenting && slideCount > 0) {
        FullscreenPresentationOverlay(
            totalSlideCount = slideCount,
            aspectRatio = deckAspectRatio,
            initialSlideIndex = presentationStartIndex,
            deckController = activeController,
            fallbackItems = fallbackItems,
            isLandscape = isLandscape,
            onToggleRotate = onToggleRotate,
            onExit = { lastSlideIdx ->
                isPresenting = false
                scope.launch {
                    listState.scrollToItem(lastSlideIdx.coerceIn(0, (slideCount - 1).coerceAtLeast(0)))
                }
            },
            onExternalLinkClick = { url -> pendingExternalUrl = url }
        )
    } else {
        val statusTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val showChromeBars = isLoading || slideCount <= 0 || showControls
        val showPagePillOverlay = !showControls && (isScrollPeeking || isScrubberOpen) && !isScrubbingHandle

        Scaffold(
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(bottom = if (showControls) 84.dp else 16.dp)
                )
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(colorScheme.surfaceContainerHighest.copy(alpha = 0.55f))
            ) {
                when {
                    isLegacyPptWithoutNative -> {
                        Card(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                                .widthIn(max = 420.dp)
                                .testTag("ppt_legacy_notice_card"),
                            colors = CardDefaults.cardColors(
                                containerColor = colorScheme.surfaceContainerHigh
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(38.dp)
                                )
                                Text(
                                    text = "Native presentation engine unavailable",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Binary .ppt files require the native DeckCraft engine bundled in release builds. In preview builds, open a .pptx deck or install the release APK.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    isLoading -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = "Reading slides...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    errorMessage != null -> {
                        Card(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                                .widthIn(max = 420.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = colorScheme.surfaceContainerHigh
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = colorScheme.error,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = "Unable to open presentation",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colorScheme.onSurface
                                )
                                Text(
                                    text = errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = { reloadKey++ },
                                    modifier = Modifier.testTag("pptx_retry_button")
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }

                    slideCount <= 0 -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Slideshow,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = "No slides found in this presentation.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    else -> {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .onSizeChanged { viewportSize = it }
                                .onGloballyPositioned { viewportCoords = it }
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = { showControls = !showControls },
                                        onDoubleTap = { tapOffset ->
                                            if (zoomScale > 1.25f) {
                                                zoomScale = 1.0f
                                                offsetX = 0f
                                                offsetY = 0f
                                            } else {
                                                applyViewportZoom(2.2f, tapOffset, Offset.Zero)
                                            }
                                        }
                                    )
                                }
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        do {
                                            val event = awaitPointerEvent()
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2 || zoomScale > 1.01f) {
                                                val zoomChange = event.calculateZoom()
                                                val panChange = event.calculatePan()
                                                val centroid = event.calculateCentroid(useCurrent = true)
                                                val hasZoom = abs(zoomChange - 1f) > 0.002f
                                                val hasPan = panChange != Offset.Zero
                                                if (centroid != Offset.Unspecified && (hasZoom || hasPan)) {
                                                    val oldZoom = zoomScale
                                                    val newZoom = (oldZoom * zoomChange).coerceIn(1f, 4f)
                                                    val zoomRatio = newZoom / oldZoom
                                                    val center = Offset(
                                                        viewportSize.width / 2f,
                                                        viewportSize.height / 2f
                                                    )
                                                    val focal = centroid - center
                                                    val rawX = offsetX * zoomRatio + focal.x * (1f - zoomRatio) + panChange.x
                                                    val rawY = offsetY * zoomRatio + focal.y * (1f - zoomRatio) + panChange.y
                                                    val maxX = (viewportSize.width * (newZoom - 1f)) / 2f
                                                    val maxY = (viewportSize.height * (newZoom - 1f)) / 2f
                                                    val clampedY = rawY.coerceIn(-maxY, maxY)
                                                    val atVerticalEdge = pressedCount == 1 &&
                                                        !hasZoom &&
                                                        abs(panChange.y) > abs(panChange.x) * 1.2f &&
                                                        abs(clampedY - offsetY) < 0.5f

                                                    zoomScale = newZoom
                                                    if (newZoom <= 1.01f) {
                                                        offsetX = 0f
                                                        offsetY = 0f
                                                    } else {
                                                        offsetX = rawX.coerceIn(-maxX, maxX)
                                                        offsetY = clampedY
                                                    }

                                                    if (!atVerticalEdge) {
                                                        event.changes.forEach { ch ->
                                                            if (ch.positionChanged()) ch.consume()
                                                        }
                                                    }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                }
                        ) {
                            val baseWidth = (maxWidth - 24.dp).coerceAtLeast(240.dp)
                            val baseHeight = baseWidth / deckAspectRatio

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        translationX = offsetX
                                        translationY = offsetY
                                        scaleX = zoomScale
                                        scaleY = zoomScale
                                        transformOrigin = TransformOrigin.Center
                                    }
                            ) {
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(
                                        start = 12.dp,
                                        end = 12.dp,
                                        top = statusTopPadding + 112.dp,
                                        bottom = navBottomPadding + 84.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("pptx_slides_list")
                                ) {
                                    if (activeController != null) {
                                        items(
                                            count = slideCount,
                                            key = { idx -> "native_$idx" }
                                        ) { slideIdx ->
                                            val isHidden = activeController.metadata.hiddenSlides.getOrNull(slideIdx) == true
                                            val cached = renderedSlides[slideIdx]
                                                ?: activeController.peekCached(slideIdx, targetCardWidthPx)
                                                ?: activeController.peekCached(slideIdx, DECK_CARD_RENDER_WIDTH_PX)
                                            NativeDeckSlideCard(
                                                slideIndex = slideIdx,
                                                isHidden = isHidden,
                                                slideData = cached,
                                                renderError = slideRenderErrors[slideIdx],
                                                slideWidth = baseWidth,
                                                slideHeight = baseHeight,
                                                onLinkClick = { target -> handleDeckLink(target, slideIdx) },
                                                onToggleControls = { showControls = !showControls },
                                                onDoubleTap = { localTap, imageCoords ->
                                                    val vp = viewportCoords
                                                    val tapInViewport = if (vp != null && vp.isAttached && imageCoords != null && imageCoords.isAttached) {
                                                        vp.localPositionOf(imageCoords, localTap)
                                                    } else {
                                                        Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                                                    }
                                                    if (zoomScale > 1.25f) {
                                                        zoomScale = 1.0f
                                                        offsetX = 0f
                                                        offsetY = 0f
                                                    } else {
                                                        applyViewportZoom(2.2f, tapInViewport, Offset.Zero)
                                                    }
                                                }
                                            )
                                        }
                                    } else {
                                        items(
                                            items = fallbackItems,
                                            key = { it.index }
                                        ) { item ->
                                            SlideCard(
                                                item = item,
                                                slideWidth = baseWidth,
                                                slideHeight = baseHeight,
                                                scaleFactor = 1f,
                                                onLinkClick = { target -> handlePptxLink(target, item.index) }
                                            )
                                        }
                                    }
                                }
                            }

                            // Right-edge drag-only capsule handle: fully hidden (0f alpha, non-interactive)
                            // during calm reading when controls are hidden and not scrolling.
                            val showFastHandle = showControls || isScrollPeeking || isScrubbingHandle
                            if (slideCount > 1 && zoomScale <= 1.05f) {
                                LeafpressFastScrubHandle(
                                    currentIndex = visibleSlideIndex,
                                    totalCount = slideCount,
                                    unitLabel = "Slide",
                                    active = showFastHandle,
                                    isDragging = isScrubbingHandle,
                                    onDraggingChange = { dragging ->
                                        isScrubbingHandle = dragging
                                        if (dragging) {
                                            isScrubberOpen = false
                                            isScrollPeeking = true
                                        }
                                    },
                                    onScrubToIndex = { targetIdx ->
                                        scope.launch {
                                            listState.scrollToItem(targetIdx.coerceIn(0, slideCount - 1))
                                        }
                                    },
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(
                                            top = statusTopPadding + 112.dp,
                                            bottom = navBottomPadding + 88.dp
                                        )
                                )
                            }

                            // Outside-tap dismiss scrim when scrubber popover is expanded
                            if (isScrubberOpen && showControls) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .zIndex(7f)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = { isScrubberOpen = false }
                                        )
                                )
                            }

                            // Brief scroll-peek floating slide pill shown only while scrolling with controls hidden
                            AnimatedVisibility(
                                visible = showPagePillOverlay,
                                enter = fadeIn() + slideInVertically { it / 2 },
                                exit = fadeOut() + slideOutVertically { it / 2 },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(bottom = 18.dp)
                                    .zIndex(6f)
                            ) {
                                LeafpressPagePill(
                                    currentNumber = visibleSlideIndex + 1,
                                    totalCount = slideCount,
                                    unitLabel = "Slide",
                                    testTag = "pptx_slide_counter_pill",
                                    onClick = {
                                        showControls = true
                                        isScrubberOpen = true
                                        isScrollPeeking = true
                                    }
                                )
                            }

                            // Intentional floating scrubber popover expanded from the pill (hides with controls)
                            LeafpressScrubberPopover(
                                visible = isScrubberOpen && (showControls || isScrollPeeking),
                                currentIndex = visibleSlideIndex,
                                totalCount = slideCount,
                                unitLabel = "Slide",
                                onScrubToIndex = { targetIdx ->
                                    scope.launch {
                                        listState.scrollToItem(targetIdx.coerceIn(0, slideCount - 1))
                                    }
                                    isScrollPeeking = true
                                },
                                onOpenGoToDialog = {
                                    isScrubberOpen = false
                                    showJumpDialog = true
                                },
                                onDismiss = { isScrubberOpen = false },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(
                                        horizontal = 16.dp,
                                        vertical = if (showControls) 80.dp else 18.dp
                                    )
                                    .zIndex(8f)
                            )
                        }
                    }
                }

                // Overlaid Top Bar (smoothly hides/shows on tap with zero slide jump)
                AnimatedVisibility(
                    visible = showChromeBars,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(10f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colorScheme.surfaceContainerLow.copy(alpha = 0.97f))
                            .statusBarsPadding()
                    ) {
                        DocumentTopBar(
                            title = displayName,
                            onBack = onBack,
                            actions = {
                                extraTopBarActions()
                            }
                        )
                        if (!isLoading && slideCount > 0) {
                            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.6f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "$slideCount ${if (slideCount == 1) "slide" else "slides"} · View-only",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                                            applyViewportZoom(zoomScale - 0.25f, center, Offset.Zero)
                                        },
                                        enabled = zoomScale > 1.01f,
                                        modifier = Modifier.testTag("pptx_zoom_out")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Remove,
                                            contentDescription = "Zoom out"
                                        )
                                    }
                                    Surface(
                                        onClick = {
                                            zoomScale = 1.0f
                                            offsetX = 0f
                                            offsetY = 0f
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (zoomScale > 1.01f) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.testTag("pptx_zoom_reset_pill")
                                    ) {
                                        Text(
                                            text = "${(zoomScale * 100f).roundToInt()}%",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (zoomScale > 1.01f) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                                            applyViewportZoom(zoomScale + 0.25f, center, Offset.Zero)
                                        },
                                        enabled = zoomScale < 3.99f,
                                        modifier = Modifier.testTag("pptx_zoom_in")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = "Zoom in"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Overlaid Bottom Bar (hides cleanly together with the top bar)
                AnimatedVisibility(
                    visible = !isLoading && slideCount > 0 && showControls,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .zIndex(10f)
                ) {
                    Surface(
                        color = colorScheme.surfaceContainerLow.copy(alpha = 0.97f),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LeafpressPagePill(
                                currentNumber = visibleSlideIndex + 1,
                                totalCount = slideCount,
                                unitLabel = "Slide",
                                testTag = "pptx_slide_counter_pill",
                                onClick = {
                                    isScrubberOpen = !isScrubberOpen
                                    isScrollPeeking = true
                                }
                            )

                            Button(
                                onClick = {
                                    isScrubberOpen = false
                                    presentationStartIndex = visibleSlideIndex
                                    isPresenting = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("pptx_present_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Present",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            FilledTonalButton(
                                onClick = {
                                    isScrubberOpen = false
                                    createPdfLauncher.launch(suggestedPdfExportName(displayName))
                                },
                                enabled = !isExportingPdf,
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pptx_export_pdf_button")
                            ) {
                                if (isExportingPdf) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.PictureAsPdf,
                                        contentDescription = "Export as PDF",
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "PDF",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showJumpDialog && slideCount > 0) {
        JumpToPageDialog(
            currentPageNumber = visibleSlideIndex + 1,
            totalPages = slideCount,
            unitLabel = "Slide",
            onJumpToPage = { zeroBasedIdx ->
                showJumpDialog = false
                isScrollPeeking = true
                scope.launch {
                    listState.scrollToItem(zeroBasedIdx.coerceIn(0, slideCount - 1))
                }
            },
            onDismiss = { showJumpDialog = false }
        )
    }

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativeDeckSlideCard(
    slideIndex: Int,
    isHidden: Boolean,
    slideData: CachedDeckSlide?,
    renderError: String?,
    slideWidth: Dp,
    slideHeight: Dp,
    onLinkClick: (DeckLinkTarget) -> Unit,
    onToggleControls: () -> Unit,
    onDoubleTap: (Offset, LayoutCoordinates?) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var imageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Text(
                text = "Slide ${slideIndex + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = colorScheme.onSurfaceVariant
            )
            if (isHidden) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = "Hidden",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            shadowElevation = 3.dp,
            border = BorderStroke(0.5.dp, colorScheme.outlineVariant),
            color = Color.White,
            modifier = Modifier
                .requiredSize(width = slideWidth, height = slideHeight)
                .clipToBounds()
                .testTag("pptx_slide_card_$slideIndex")
        ) {
            val rendered = slideData
            when {
                rendered != null -> {
                    Image(
                        bitmap = rendered.imageBitmap,
                        contentDescription = "Slide ${slideIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { imageCoords = it }
                            .pointerInput(rendered.links) {
                                detectTapGestures(
                                    onDoubleTap = { localTap -> onDoubleTap(localTap, imageCoords) },
                                    onTap = { tapOffset ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        val hit = findDeckLinkAt(
                                            links = rendered.links,
                                            tapX = tapOffset.x / w,
                                            tapY = tapOffset.y / h,
                                            touchMargin = 0.012f
                                        )
                                        if (hit != null) {
                                            onLinkClick(hit.target)
                                        } else {
                                            onToggleControls()
                                        }
                                    }
                                )
                            }
                    )
                }
                renderError != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = renderError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
                else -> {
                    SlideShimmerPlaceholder(darkMode = false, modifier = Modifier.fillMaxSize())
                }
            }
        }

        val links = slideData?.links.orEmpty()
        if (links.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                links.take(6).forEach { link ->
                    val label = when (val t = link.target) {
                        is DeckLinkTarget.Uri -> t.url.removePrefix("https://").removePrefix("http://").take(36)
                        is DeckLinkTarget.GoToSlide -> "Slide ${t.slideIndex + 1}"
                    }
                    AssistChip(
                        onClick = { onLinkClick(link.target) },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when (link.target) {
                                    is DeckLinkTarget.Uri -> Icons.AutoMirrored.Filled.OpenInNew
                                    is DeckLinkTarget.GoToSlide -> Icons.Rounded.Link
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlideCard(
    item: SlideDisplayItem,
    slideWidth: Dp,
    slideHeight: Dp,
    scaleFactor: Float,
    onLinkClick: (PptxLinkTarget) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Slide ${item.index + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        SlideDisplaySurface(
            item = item,
            slideWidth = slideWidth,
            slideHeight = slideHeight,
            scaleFactor = scaleFactor,
            showBorder = true,
            elevation = 3.dp,
            onLinkClick = onLinkClick
        )

        if (item.links.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item.links.take(6).forEach { (label, target) ->
                    AssistChip(
                        onClick = { onLinkClick(target) },
                        label = {
                            Text(
                                text = label.take(36),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = when (target) {
                                    is PptxLinkTarget.External -> Icons.AutoMirrored.Filled.OpenInNew
                                    is PptxLinkTarget.Slide -> Icons.Rounded.Link
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun SlideDisplaySurface(
    item: SlideDisplayItem,
    slideWidth: Dp,
    slideHeight: Dp,
    scaleFactor: Float,
    showBorder: Boolean,
    elevation: Dp,
    onLinkClick: (PptxLinkTarget) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = if (showBorder) RoundedCornerShape(10.dp) else RoundedCornerShape(0.dp)
    val border = if (showBorder) BorderStroke(0.5.dp, colorScheme.outlineVariant) else null

    when (item) {
        is SlideDisplayItem.RenderedBitmap -> {
            Surface(
                shape = shape,
                shadowElevation = elevation,
                border = border,
                color = Color.White,
                modifier = Modifier
                    .requiredSize(width = slideWidth, height = slideHeight)
                    .clipToBounds()
                    .testTag("pptx_slide_card_${item.index}")
            ) {
                Image(
                    bitmap = item.bitmap.asImageBitmap(),
                    contentDescription = "Slide ${item.index + 1}",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        is SlideDisplayItem.ParsedSlide -> {
            val slide = item.slide
            val slideBg = slide.backgroundColorArgb?.let { Color(it) } ?: Color.White
            val defaultInk = if (isDarkColor(slideBg)) Color.White else Color(0xFF1A1C1E)
            val fontScale = (slideWidth.value / 720f).coerceIn(0.45f, 2.2f)

            Surface(
                shape = shape,
                shadowElevation = elevation,
                border = border,
                color = slideBg,
                modifier = Modifier
                    .requiredSize(width = slideWidth, height = slideHeight)
                    .clipToBounds()
                    .testTag("pptx_slide_card_${slide.index}")
            ) {
                ParsedSlideElements(
                    slide = slide,
                    slideWidth = slideWidth,
                    slideHeight = slideHeight,
                    scaleFactor = scaleFactor,
                    defaultInk = defaultInk,
                    fontScale = fontScale,
                    onLinkClick = onLinkClick
                )
            }
        }
    }
}

@Composable
private fun ParsedSlideElements(
    slide: PptxSlide,
    slideWidth: Dp,
    slideHeight: Dp,
    scaleFactor: Float,
    defaultInk: Color,
    fontScale: Float,
    onLinkClick: (PptxLinkTarget) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme

    Box(modifier = Modifier.fillMaxSize()) {
        for (element in slide.elements) {
            val elX = slideWidth * element.x
            val elY = slideHeight * element.y
            val elW = (slideWidth * element.width).coerceAtLeast(16.dp)
            val elH = (slideHeight * element.height).coerceAtLeast(16.dp)

            when (element) {
                is PptxSlideElement.ImageElement -> {
                    val bmp = element.bitmap
                    val imgMod = Modifier
                        .offset(x = elX, y = elY)
                        .requiredSize(width = elW, height = elH)
                        .then(
                            if (element.link != null) {
                                Modifier.clickable { onLinkClick(element.link) }
                            } else Modifier
                        )
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = element.contentDescription,
                            contentScale = ContentScale.Fit,
                            modifier = imgMod
                        )
                    } else {
                        Box(
                            modifier = imgMod
                                .background(colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                                .border(0.5.dp, colorScheme.outlineVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = element.contentDescription,
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(4.dp)
                            )
                        }
                    }
                }

                is PptxSlideElement.TextShape -> {
                    val fillColor = element.fillColorArgb?.let { Color(it) }
                    val boxInk = if (fillColor != null) {
                        if (isDarkColor(fillColor)) Color.White else Color(0xFF1A1C1E)
                    } else {
                        defaultInk
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = elX, y = elY)
                            .requiredSize(width = elW, height = elH)
                            .then(
                                if (fillColor != null) Modifier.background(fillColor) else Modifier
                            )
                            .then(
                                if (element.shapeLink != null) {
                                    Modifier.clickable { onLinkClick(element.shapeLink) }
                                } else Modifier
                            )
                            .padding((4f * scaleFactor).coerceAtMost(10f).dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            element.paragraphs.forEach { para ->
                                SlideParagraphText(
                                    paragraph = para,
                                    defaultColor = boxInk,
                                    linkColor = colorScheme.primary,
                                    fontScale = fontScale,
                                    onLinkClick = onLinkClick
                                )
                            }
                        }
                    }
                }

                is PptxSlideElement.TableElement -> {
                    val rowCount = element.rows.size.coerceAtLeast(1)
                    val rowHeight = elH / rowCount
                    Column(
                        modifier = Modifier
                            .offset(x = elX, y = elY)
                            .requiredSize(width = elW, height = elH)
                            .border(0.75.dp, colorScheme.outlineVariant)
                    ) {
                        element.rows.forEachIndexed { rIdx, row ->
                            val colCount = row.size.coerceAtLeast(1)
                            val colWidth = elW / colCount
                            Row(modifier = Modifier.height(rowHeight)) {
                                row.forEach { cell ->
                                    val cellBg = cell.fillColorArgb?.let { Color(it) }
                                        ?: if (rIdx == 0) colorScheme.primaryContainer.copy(alpha = 0.55f)
                                        else Color.Transparent
                                    Box(
                                        modifier = Modifier
                                            .width(colWidth)
                                            .height(rowHeight)
                                            .background(cellBg)
                                            .border(0.5.dp, colorScheme.outlineVariant)
                                            .then(
                                                if (cell.link != null) {
                                                    Modifier.clickable { onLinkClick(cell.link) }
                                                } else Modifier
                                            )
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(
                                            text = cell.text,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = (11f * fontScale).coerceIn(7f, 18f).sp,
                                                fontWeight = if (rIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                                textDecoration = if (cell.link != null) TextDecoration.Underline else TextDecoration.None
                                            ),
                                            color = if (cell.link != null) colorScheme.primary else defaultInk,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideParagraphText(
    paragraph: PptxParagraph,
    defaultColor: Color,
    linkColor: Color,
    fontScale: Float,
    onLinkClick: (PptxLinkTarget) -> Unit
) {
    val textAlign = when (paragraph.alignment) {
        PptxAlign.START -> TextAlign.Start
        PptxAlign.CENTER -> TextAlign.Center
        PptxAlign.END -> TextAlign.End
        PptxAlign.JUSTIFY -> TextAlign.Justify
    }
    val annotated = remember(paragraph, defaultColor, linkColor, fontScale) {
        buildAnnotatedString {
            if (paragraph.bulletPrefix.isNotEmpty()) {
                val baseSp = ((paragraph.runs.firstOrNull()?.fontSizeSp ?: 16f) * fontScale).coerceIn(7f, 44f).sp
                withStyle(SpanStyle(color = defaultColor, fontSize = baseSp)) {
                    append(paragraph.bulletPrefix)
                }
            }
            paragraph.runs.forEachIndexed { idx, run ->
                val scaledSp = (run.fontSizeSp * fontScale).coerceIn(7f, 44f).sp
                val style = SpanStyle(
                    fontSize = scaledSp,
                    fontWeight = if (run.isBold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (run.isItalic) FontStyle.Italic else FontStyle.Normal,
                    color = if (run.link != null) linkColor else (run.colorArgb?.let { Color(it) } ?: defaultColor),
                    textDecoration = if (run.link != null) TextDecoration.Underline else TextDecoration.None
                )
                val target = run.link
                if (target != null) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "slide_link_$idx",
                            styles = TextLinkStyles(style = style),
                            linkInteractionListener = { onLinkClick(target) }
                        )
                    ) {
                        append(run.text)
                    }
                } else {
                    withStyle(style) { append(run.text) }
                }
            }
        }
    }

    Text(
        text = annotated,
        textAlign = textAlign,
        modifier = Modifier.fillMaxWidth()
    )
}

private fun isDarkColor(color: Color): Boolean {
    val luma = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return luma < 0.45f
}

private suspend fun loadPptxFromUri(
    context: Context,
    uriString: String,
    displayName: String,
    documentType: DocumentType
): Result<PptxPresentation> = withContext(Dispatchers.IO) {
    val tempFile = copyPresentationUriToTempFile(context, uriString, displayName, documentType)
        .getOrElse { return@withContext Result.failure(it) }
    try {
        PptxSlideParser.parsePptx(tempFile)
    } catch (e: Exception) {
        Result.failure(e)
    } finally {
        runCatching { tempFile.delete() }
    }
}
