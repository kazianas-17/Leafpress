package com.example

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FolioContainer
import com.example.data.docx.DocxThemeTokens
import com.example.data.pdf.PdfHighDpiTile
import com.example.data.pdf.PdfPageMetadata
import com.example.domain.model.DocumentType
import com.example.ui.theme.FolioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Lightweight, zoomable, scrollable Quick Preview Activity launched directly from external apps
 * (WhatsApp, Files, Gmail, Downloads) via ACTION_VIEW for PDF, EPUB, HTML, TXT, Markdown, and DOCX.
 *
 * Minimal chrome: Close (×), filename, and 3-dot overflow menu with "Open in Folio" & "Share".
 */
class QuickPreviewActivity : ComponentActivity() {

    private lateinit var container: FolioContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = FolioContainer(applicationContext)

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }

        val mimeType = intent?.type ?: contentResolver.getType(uri)
        val displayName = resolveDisplayName(uri)
        val documentType = container.documentRepository.detectDocumentType(uri, displayName, mimeType)

        setContent {
            val themeSettings by container.themePreferencesRepository.settings.collectAsStateWithLifecycle()
            FolioTheme(themeSettings = themeSettings) {
                QuickPreviewScreen(
                    uri = uri,
                    displayName = displayName,
                    mimeType = mimeType,
                    documentType = documentType,
                    container = container,
                    onClose = { finish() },
                    onShare = { shareIncomingDocument(uri, mimeType, displayName) },
                    onOpenedInFolio = { doc ->
                        val launchIntent = Intent(this@QuickPreviewActivity, MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_OPEN_DOC_URI, doc.uriString)
                            putExtra(MainActivity.EXTRA_OPEN_DOC_NAME, doc.displayName)
                            putExtra(MainActivity.EXTRA_OPEN_DOC_TYPE, doc.type.name)
                            putExtra(MainActivity.EXTRA_OPEN_DOC_PAGE, doc.lastPageIndex)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        startActivity(launchIntent)
                        finish()
                    }
                )
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        if (uri.scheme == "file") {
            return File(uri.path ?: "").name.ifBlank { "Document" }
        }
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
        }
    }

    private fun shareIncomingDocument(uri: Uri, mimeType: String?, displayName: String) {
        try {
            val shareUri = if (uri.scheme == "file" && uri.path != null) {
                FileProvider.getUriForFile(
                    this,
                    "${packageName}.fileprovider",
                    File(uri.path!!)
                )
            } else {
                uri
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType ?: "*/*"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                putExtra(Intent.EXTRA_SUBJECT, displayName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.quick_preview_share)))
        } catch (_: Exception) {
            // Gracefully ignore if no share target is available
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QuickPreviewScreen(
    uri: Uri,
    displayName: String,
    mimeType: String?,
    documentType: DocumentType,
    container: FolioContainer,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onOpenedInFolio: (com.example.domain.model.RecentDocument) -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var menuExpanded by remember { mutableStateOf(false) }
    var isImportingToFolio by remember { mutableStateOf(false) }
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(autoHideTrigger, menuExpanded) {
        if (isTopBarVisible && !menuExpanded) {
            delay(2500L)
            if (!menuExpanded) {
                isTopBarVisible = false
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
        ) {
            if (documentType == DocumentType.PDF) {
                QuickPreviewPdfBody(
                    uriString = uri.toString(),
                    container = container,
                    isTopBarVisible = isTopBarVisible,
                    onTopBarVisibilityChange = { visible ->
                        isTopBarVisible = visible
                        if (visible) autoHideTrigger++
                    }
                )
            } else {
                QuickPreviewRichDocBody(
                    uriString = uri.toString(),
                    displayName = displayName,
                    documentType = documentType,
                    container = container,
                    isTopBarVisible = isTopBarVisible,
                    onTopBarVisibilityChange = { visible ->
                        isTopBarVisible = visible
                        if (visible) autoHideTrigger++
                    }
                )
            }

            // Minimal Chrome Top Bar: Close (×), filename, 3-dot overflow menu
            AnimatedVisibility(
                visible = isTopBarVisible || menuExpanded || isImportingToFolio,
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
                Column {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = onClose,
                                modifier = Modifier.testTag("quick_preview_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_close)
                                )
                            }
                        },
                        title = {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        actions = {
                            Box {
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.testTag("quick_preview_more_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.cd_more_options)
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.quick_preview_open_in_folio)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !isImportingToFolio,
                                        modifier = Modifier.testTag("quick_preview_open_in_folio"),
                                        onClick = {
                                            menuExpanded = false
                                            isImportingToFolio = true
                                            scope.launch {
                                                try {
                                                    val imported = container.documentRepository
                                                        .importExternalUriToInternalStorage(
                                                            uri = uri,
                                                            mimeTypeHint = mimeType
                                                        )
                                                    onOpenedInFolio(imported)
                                                } catch (e: Exception) {
                                                    isImportingToFolio = false
                                                    snackbarHostState.showSnackbar(
                                                        "Could not import into Folio: ${e.message ?: "Error"}"
                                                    )
                                                }
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.quick_preview_share)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Filled.Share,
                                                contentDescription = null
                                            )
                                        },
                                        modifier = Modifier.testTag("quick_preview_share"),
                                        onClick = {
                                            menuExpanded = false
                                            onShare()
                                        }
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f)
                        )
                    )
                    if (isImportingToFolio) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPreviewPdfBody(
    uriString: String,
    container: FolioContainer,
    isTopBarVisible: Boolean,
    onTopBarVisibilityChange: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    var pages by remember { mutableStateOf<List<PdfPageMetadata>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    val highDpiTiles = remember { mutableStateMapOf<Int, PdfHighDpiTile>() }

    LaunchedEffect(uriString) {
        isLoading = true
        errorMessage = null
        try {
            pages = container.renderEngine.loadDocumentMetadata(uriString)
            isLoading = false
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not preview PDF: ${e.message ?: "Unsupported file"}"
        }
    }

    val currentPageIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }

    // Track scroll direction at 1x zoom to auto-hide/show top bar
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (zoomScale <= 1.02f) {
                    if (available.y < -14f && isTopBarVisible) {
                        onTopBarVisibilityChange(false)
                    } else if (available.y > 14f && !isTopBarVisible) {
                        onTopBarVisibilityChange(true)
                    }
                }
                return Offset.Zero
            }
        }
    }

    when {
        isLoading -> {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
        errorMessage != null -> {
            Box(modifier = Modifier.fillMaxSize()) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
        }
        else -> {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                val viewportWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val viewportHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val horizontalMarginDp = 12.dp
                val basePageWidthDp = (maxWidth - horizontalMarginDp * 2).coerceAtLeast(120.dp)
                val basePageWidthPx = with(density) { basePageWidthDp.toPx() }
                val baseRenderWidthPx = (viewportWidthPx * 1.5f).roundToInt().coerceIn(720, 2200)
                val pageSpacingPx = with(density) { 12.dp.toPx() }

                fun clampPanX(rawX: Float, scale: Float): Float {
                    val maxPan = ((basePageWidthPx * scale) - viewportWidthPx).coerceAtLeast(0f) / 2f
                    return rawX.coerceIn(-maxPan, maxPan)
                }

                // Debounced 150ms high-DPI viewport tile rendering when zoomed in
                LaunchedEffect(
                    uriString,
                    zoomScale,
                    panOffsetX,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                    pages
                ) {
                    if (zoomScale <= 1.2f) {
                        highDpiTiles.clear()
                        return@LaunchedEffect
                    }
                    delay(150L)

                    val visibleItems = listState.layoutInfo.visibleItemsInfo
                    val viewportStartY = listState.layoutInfo.viewportStartOffset.toFloat()
                    val viewportEndY = listState.layoutInfo.viewportEndOffset.toFloat()
                    val activeIndices = visibleItems.map { it.index }.toSet()
                    highDpiTiles.keys.retainAll(activeIndices)

                    for (itemInfo in visibleItems) {
                        val pageIndex = itemInfo.index
                        val meta = pages.getOrNull(pageIndex) ?: continue
                        val scaledPageW = basePageWidthPx * zoomScale
                        val scaledPageH = (basePageWidthPx / meta.aspectRatio) * zoomScale
                        if (scaledPageW <= 1f || scaledPageH <= 1f) continue

                        val pageLeftInViewport = (viewportWidthPx - scaledPageW) / 2f + panOffsetX
                        val pageTopInViewport = itemInfo.offset.toFloat()

                        val visLeft = (0f - pageLeftInViewport).coerceIn(0f, scaledPageW)
                        val visRight = (viewportWidthPx - pageLeftInViewport).coerceIn(0f, scaledPageW)
                        val visTop = (viewportStartY - pageTopInViewport).coerceIn(0f, scaledPageH)
                        val visBottom = (viewportEndY - pageTopInViewport).coerceIn(0f, scaledPageH)

                        val visW = visRight - visLeft
                        val visH = visBottom - visTop
                        if (visW < 8f || visH < 8f) continue

                        val tile = container.renderEngine.renderZoomedTile(
                            uriString = uriString,
                            pageIndex = pageIndex,
                            regionLeft = visLeft / scaledPageW,
                            regionTop = visTop / scaledPageH,
                            regionRight = visRight / scaledPageW,
                            regionBottom = visBottom / scaledPageH,
                            targetWidthPx = visW.roundToInt(),
                            targetHeightPx = visH.roundToInt()
                        )
                        if (tile != null) {
                            highDpiTiles[pageIndex] = tile
                        }
                    }
                }

                // Unified 2D pinch-to-zoom, double-tap, and single-finger pan/scroll gesture layer
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(nestedScrollConnection)
                        .pointerInput(basePageWidthPx, viewportWidthPx, viewportHeightPx) {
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
                                            val cxFromCenter = centroid.x - (viewportWidthPx / 2f)
                                            val nextPanX = cxFromCenter * (1f - ratio) + panOffsetX * ratio + panDelta.x
                                            zoomScale = newScale
                                            panOffsetX = if (newScale <= 1.01f) 0f else clampPanX(nextPanX, newScale)

                                            val yZoomShift = (centroid.y - viewportHeightPx * 0.25f) * (ratio - 1f)
                                            val verticalScrollDelta = yZoomShift - panDelta.y
                                            if (abs(verticalScrollDelta) > 0.5f) {
                                                scope.launch { listState.scrollBy(verticalScrollDelta) }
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
                                                    onTopBarVisibilityChange(false)
                                                } else if (delta.y > 14f && !isTopBarVisible) {
                                                    onTopBarVisibilityChange(true)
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
                                val movedDistance = hypot(totalDrag.x, totalDrag.y)
                                if (!multiTouchUsed && upDuration < 260L && movedDistance < 24f) {
                                    val sinceLastTap = downTime - lastTapTimeMs
                                    val tapDist = hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y)
                                    if (sinceLastTap in 1..300L && tapDist < 90f) {
                                        // Double-tap toggles 1.0f <-> 2.5f centered on tap point
                                        if (zoomScale > 1.15f) {
                                            zoomScale = 1f
                                            panOffsetX = 0f
                                        } else {
                                            val targetScale = 2.5f
                                            val ratio = targetScale / zoomScale
                                            val tx = downPos.x - (viewportWidthPx / 2f)
                                            zoomScale = targetScale
                                            panOffsetX = clampPanX(tx * (1f - ratio), targetScale)
                                            val yShift = (downPos.y - viewportHeightPx * 0.25f) * (ratio - 1f)
                                            if (abs(yShift) > 1f) {
                                                scope.launch { listState.scrollBy(yShift) }
                                            }
                                        }
                                        lastTapTimeMs = 0L
                                    } else {
                                        lastTapTimeMs = downTime
                                        lastTapPos = downPos
                                        onTopBarVisibilityChange(!isTopBarVisible)
                                    }
                                }
                            }
                        }
                ) {
                    val dynamicBottomPadDp = with(density) {
                        (88.dp.toPx() + (viewportHeightPx * 0.15f * (zoomScale - 1f))).toDp()
                    }
                    val topContentPadDp = with(density) {
                        (72.dp.toPx() + pageSpacingPx).toDp()
                    }

                    LazyColumn(
                        state = listState,
                        userScrollEnabled = zoomScale <= 1.02f,
                        contentPadding = PaddingValues(
                            top = topContentPadDp,
                            bottom = dynamicBottomPadDp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("quick_preview_pdf_list")
                    ) {
                        items(count = pages.size, key = { it }) { pageIndex ->
                            val meta = pages[pageIndex]
                            val scaledHeightDp = (basePageWidthDp / meta.aspectRatio) * zoomScale
                            var baseBitmap by remember(uriString, pageIndex, baseRenderWidthPx) {
                                mutableStateOf<Bitmap?>(null)
                            }
                            LaunchedEffect(uriString, pageIndex, baseRenderWidthPx) {
                                baseBitmap = container.renderEngine.renderPage(
                                    uriString = uriString,
                                    docKey = uriString,
                                    docVersion = 1,
                                    pageIndex = pageIndex,
                                    targetWidthPx = baseRenderWidthPx
                                )
                            }

                            val tile = highDpiTiles[pageIndex]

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
                                            contentDescription = "Page ${pageIndex + 1}",
                                            contentScale = ContentScale.FillBounds,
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

                                    // Razor-sharp high-DPI tile overlay when zoomed in
                                    if (zoomScale > 1.2f && tile != null && !tile.bitmap.isRecycled) {
                                        val scaledW = basePageWidthPx * zoomScale
                                        val scaledH = (basePageWidthPx / meta.aspectRatio) * zoomScale
                                        val tileLeftPx = (tile.regionLeft * scaledW).roundToInt()
                                        val tileTopPx = (tile.regionTop * scaledH).roundToInt()
                                        val tileWidthPx = ((tile.regionRight - tile.regionLeft) * scaledW).roundToInt()
                                        val tileHeightPx = ((tile.regionBottom - tile.regionTop) * scaledH).roundToInt()
                                        if (tileWidthPx > 0 && tileHeightPx > 0) {
                                            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                                                drawImage(
                                                    image = tile.bitmap.asImageBitmap(),
                                                    dstOffset = IntOffset(tileLeftPx, tileTopPx),
                                                    dstSize = IntSize(tileWidthPx, tileHeightPx)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Floating page indicator pill cleanly below statusBars
                    if (pages.isNotEmpty()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.84f),
                            shadowElevation = 3.dp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .statusBarsPadding()
                                .padding(
                                    top = if (isTopBarVisible) 68.dp else 10.dp,
                                    end = 14.dp
                                )
                                .testTag("quick_preview_page_pill")
                        ) {
                            Text(
                                text = "${currentPageIndex + 1} / ${pages.size}",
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
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun QuickPreviewRichDocBody(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    container: FolioContainer,
    isTopBarVisible: Boolean,
    onTopBarVisibilityChange: (Boolean) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    var styledHtml by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val tokens = remember(colorScheme) {
        DocxThemeTokens(
            surfaceHex = colorScheme.surface.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            surfaceContainerHex = colorScheme.surfaceContainerLow.toCssHex(),
            outlineVariantHex = colorScheme.outlineVariant.toCssHex()
        )
    }

    LaunchedEffect(uriString, documentType, tokens) {
        isLoading = true
        errorMessage = null
        try {
            val content = container.universalHtmlConverter.convertToHtml(
                uriString = uriString,
                displayName = displayName,
                type = documentType,
                tokens = tokens
            )
            styledHtml = content.styledDocumentHtml
            isLoading = false
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not preview document: ${e.message ?: "Unsupported format"}"
        }
    }

    when {
        isLoading -> {
            Box(modifier = Modifier.fillMaxSize()) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
        }
        errorMessage != null -> {
            Box(modifier = Modifier.fillMaxSize()) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                )
            }
        }
        else -> {
            val html = styledHtml.orEmpty()
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .testTag("quick_preview_webview"),
                factory = { ctx ->
                    val tapDetector = GestureDetector(
                        ctx,
                        object : GestureDetector.SimpleOnGestureListener() {
                            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                onTopBarVisibilityChange(!isTopBarVisible)
                                return false
                            }
                        }
                    )
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = false
                        settings.blockNetworkLoads = true
                        settings.blockNetworkImage = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.useWideViewPort = false
                        settings.loadWithOverviewMode = true
                        setBackgroundColor(colorScheme.surface.toArgb())
                        setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                            val delta = scrollY - oldScrollY
                            if (delta > 16 && isTopBarVisible) {
                                onTopBarVisibilityChange(false)
                            } else if (delta < -16 && !isTopBarVisible) {
                                onTopBarVisibilityChange(true)
                            } else if (scrollY <= 8 && !isTopBarVisible) {
                                onTopBarVisibilityChange(true)
                            }
                        }
                        setOnTouchListener { _, event ->
                            tapDetector.onTouchEvent(event)
                            false
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = true
                        }
                    }
                },
                update = { webView ->
                    webView.setBackgroundColor(colorScheme.surface.toArgb())
                    if (webView.tag != html) {
                        webView.tag = html
                        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                    }
                }
            )
        }
    }
}

private fun Color.toCssHex(): String {
    val argb = this.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return String.format("#%02X%02X%02X", r, g, b)
}
