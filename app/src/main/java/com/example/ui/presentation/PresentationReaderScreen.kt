package com.example.ui.presentation

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.pptx.PptxAlign
import com.example.data.pptx.PptxLinkTarget
import com.example.data.pptx.PptxParagraph
import com.example.data.pptx.PptxPresentation
import com.example.data.pptx.PptxSlide
import com.example.data.pptx.PptxSlideElement
import com.example.data.pptx.PptxSlideParser
import com.example.domain.model.DocumentType
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.leafpress.app.engine.DeckLinkTarget
import com.leafpress.app.engine.DeckNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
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
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var isPresenting by rememberSaveable { mutableStateOf(false) }
    var presentationStartIndex by rememberSaveable { mutableIntStateOf(0) }
    var isExportingPdf by remember { mutableStateOf(false) }

    // Ensure native deck handle and temp file are always released on exit or reload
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
                val tempFile = copyPresentationUriToTempFile(context, uriString, displayName, documentType)
                    .getOrElse { return@withContext Result.failure<DeckRenderController>(it) }
                val fontDir = ensureSharedWordFontsDir(context)
                val metaRes = DeckNativeBridge.openDeck(tempFile, fontDir)
                metaRes.fold(
                    onSuccess = { meta ->
                        Result.success(
                            DeckRenderController(
                                context = context.applicationContext,
                                inputFile = tempFile,
                                fontDir = fontDir,
                                uriString = uriString,
                                metadata = meta
                            )
                        )
                    },
                    onFailure = { err ->
                        runCatching { tempFile.delete() }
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

    val currentSlideIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex.coerceIn(0, (slideCount - 1).coerceAtLeast(0)) }
    }

    // Prefetch adjacent slides (current - 1, current + 1) when scrolling native decks
    LaunchedEffect(activeController, currentSlideIndex, isPresenting) {
        val dc = activeController ?: return@LaunchedEffect
        if (isPresenting) return@LaunchedEffect
        listOf(currentSlideIndex, currentSlideIndex + 1, currentSlideIndex - 1)
            .filter { it in 0 until slideCount }
            .forEach { idx ->
                launch { dc.getOrRenderSlide(idx, DECK_CARD_RENDER_WIDTH_PX) }
            }
    }

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { targetUri ->
        if (targetUri == null || slideCount <= 0) return@rememberLauncherForActivityResult
        scope.launch {
            isExportingPdf = true
            val result = if (activeController != null) {
                activeController.exportToPdf(context, targetUri, DECK_CARD_RENDER_WIDTH_PX)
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

    BackHandler(enabled = !isPresenting) { onBack() }

    val colorScheme = MaterialTheme.colorScheme

    if (isPresenting && slideCount > 0) {
        FullscreenPresentationOverlay(
            totalSlideCount = slideCount,
            aspectRatio = deckAspectRatio,
            initialSlideIndex = presentationStartIndex,
            deckController = activeController,
            fallbackItems = fallbackItems,
            onExit = { lastSlideIdx ->
                isPresenting = false
                scope.launch {
                    listState.scrollToItem(lastSlideIdx.coerceIn(0, (slideCount - 1).coerceAtLeast(0)))
                }
            },
            onExternalLinkClick = { url -> pendingExternalUrl = url }
        )
    } else {
        Scaffold(
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.surfaceContainerLow)
                        .statusBarsPadding()
                ) {
                    DocumentTopBar(
                        title = displayName,
                        onBack = onBack,
                        actions = extraTopBarActions
                    )
                }
            },
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState)
            },
            bottomBar = {
                if (!isLoading && slideCount > 0) {
                    Surface(
                        color = colorScheme.surfaceContainerLow,
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (slideCount > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = colorScheme.primaryContainer,
                                        modifier = Modifier.testTag("pptx_slide_counter_pill")
                                    ) {
                                        Text(
                                            text = "${currentSlideIndex + 1} / $slideCount",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                    Slider(
                                        value = currentSlideIndex.toFloat(),
                                        onValueChange = { v ->
                                            val idx = v.roundToInt().coerceIn(0, slideCount - 1)
                                            scope.launch { listState.scrollToItem(idx) }
                                        },
                                        valueRange = 0f..(slideCount - 1).toFloat(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("pptx_slide_slider")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        presentationStartIndex = currentSlideIndex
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
                                        createPdfLauncher.launch(suggestedPdfExportName(displayName))
                                    },
                                    enabled = !isExportingPdf,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("pptx_export_pdf_button")
                                ) {
                                    if (isExportingPdf) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Exporting...",
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Filled.PictureAsPdf,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Export as PDF",
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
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
                        val transformState = rememberTransformableState { zoomChange, _, _ ->
                            zoomScale = (zoomScale * zoomChange).coerceIn(1f, 3f)
                        }
                        val horizontalScroll = rememberScrollState()

                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            zoomScale = if (zoomScale > 1.2f) 1f else 2f
                                        }
                                    )
                                }
                                .transformable(state = transformState)
                        ) {
                            val baseWidth = (maxWidth - 24.dp).coerceAtLeast(240.dp)
                            val scaledWidth = baseWidth * zoomScale
                            val scaledHeight = scaledWidth / deckAspectRatio

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (zoomScale > 1.01f) Modifier.horizontalScroll(horizontalScroll)
                                        else Modifier
                                    )
                            ) {
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(
                                        horizontal = 12.dp,
                                        vertical = 12.dp
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier
                                        .width(scaledWidth + 24.dp)
                                        .testTag("pptx_slides_list")
                                ) {
                                    if (activeController != null) {
                                        items(
                                            count = slideCount,
                                            key = { idx -> "native_$idx" }
                                        ) { slideIdx ->
                                            val isHidden = activeController.metadata.hiddenSlides.getOrNull(slideIdx) == true
                                            NativeDeckSlideCard(
                                                slideIndex = slideIdx,
                                                isHidden = isHidden,
                                                controller = activeController,
                                                slideWidth = scaledWidth,
                                                slideHeight = scaledHeight,
                                                onLinkClick = { target -> handleDeckLink(target, slideIdx) },
                                                onDoubleTap = {
                                                    zoomScale = if (zoomScale > 1.2f) 1f else 2f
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
                                                slideWidth = scaledWidth,
                                                slideHeight = scaledHeight,
                                                scaleFactor = zoomScale,
                                                onLinkClick = { target -> handlePptxLink(target, item.index) }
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
    controller: DeckRenderController,
    slideWidth: Dp,
    slideHeight: Dp,
    onLinkClick: (DeckLinkTarget) -> Unit,
    onDoubleTap: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var slideData by remember(controller, slideIndex) {
        mutableStateOf(controller.peekCached(slideIndex, DECK_CARD_RENDER_WIDTH_PX))
    }
    var renderError by remember(controller, slideIndex) { mutableStateOf<String?>(null) }

    LaunchedEffect(controller, slideIndex) {
        if (slideData == null) {
            val res = controller.getOrRenderSlide(slideIndex, DECK_CARD_RENDER_WIDTH_PX)
            res.fold(
                onSuccess = { slideData = it },
                onFailure = { renderError = it.message ?: "Slide render failed" }
            )
        }
    }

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
                            .pointerInput(rendered.links) {
                                detectTapGestures(
                                    onDoubleTap = { onDoubleTap() },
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
