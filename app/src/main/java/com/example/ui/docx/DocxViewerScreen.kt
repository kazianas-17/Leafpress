package com.example.ui.docx

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.docx.DocxThemeTokens
import com.example.data.pdf.PdfLinkCache
import com.example.domain.model.RecentDocument
import com.example.domain.model.isWordFamily
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import com.example.ui.components.ZoomablePdfViewer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun DocxViewerScreen(
    viewModel: DocxViewerViewModel,
    onBack: () -> Unit,
    onOpenExportedPdf: (RecentDocument) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val colorScheme = MaterialTheme.colorScheme
    val prefetchScope = rememberCoroutineScope()
    val linkCache = remember(context) { PdfLinkCache(context.applicationContext) }
    val pdfListState = rememberLazyListState()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showBanglaEncodingDialog by remember { mutableStateOf(false) }

    // Auto-hiding reading chrome: starts visible, auto-hides after 2.5s, hides on scroll down,
    // shows on scroll up, and toggles on single tap.
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }

    val tokens = remember(colorScheme) {
        DocxThemeTokens(
            surfaceHex = colorScheme.surface.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            surfaceContainerHex = colorScheme.surfaceContainerLow.toCssHex(),
            outlineVariantHex = colorScheme.outlineVariant.toCssHex()
        )
    }

    LaunchedEffect(tokens) {
        viewModel.loadWithTheme(tokens)
    }

    LaunchedEffect(uiState.isLoading, autoHideTrigger, showOverflowMenu, showBanglaEncodingDialog) {
        if (!uiState.isLoading && uiState.errorMessage == null && isTopBarVisible && !showOverflowMenu && !showBanglaEncodingDialog) {
            delay(2500L)
            if (!showOverflowMenu && !showBanglaEncodingDialog) {
                isTopBarVisible = false
            }
        }
    }

    val savePdfToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            viewModel.exportToPdf(destinationSafUri = uri)
        }
    }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(uiState.statusMessage, uiState.exportedPdf) {
        val msg = uiState.statusMessage
        val exported = uiState.exportedPdf
        if (msg != null) {
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (exported != null) "Open PDF" else null,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed && exported != null) {
                onOpenExportedPdf(exported)
            }
            viewModel.clearStatus()
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 88.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
        ) {
            when {
                uiState.isLoading -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = uiState.loadingMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                uiState.isUsingPdfMode && uiState.pdfPages.isNotEmpty() -> {
                    ZoomablePdfViewer(
                        docKey = uiState.pdfDocKey,
                        documentVersion = uiState.conversionGeneration + 1,
                        pages = uiState.pdfPages,
                        showControls = isTopBarVisible,
                        renderPage = { pageIndex, targetWidthPx ->
                            viewModel.renderPdfPage(pageIndex, targetWidthPx)
                        },
                        renderPyramidTile = { pageIndex, fullW, fullH, tileX, tileY, tileW, tileH ->
                            viewModel.renderPdfPyramidTile(pageIndex, fullW, fullH, tileX, tileY, tileW, tileH)
                        },
                        renderViewportTile = { pageIndex, tilePageRect, tileScale, bitmapW, bitmapH ->
                            viewModel.renderPdfViewportTile(
                                pageIndex = pageIndex,
                                tilePageRect = tilePageRect,
                                tileScale = tileScale,
                                bitmapWidthPx = bitmapW,
                                bitmapHeightPx = bitmapH
                            )
                        },
                        onReleaseTileBitmap = { bmp -> viewModel.releaseTileBitmap(bmp) },
                        onPrefetchAdjacent = { currentPage, targetWidthPx ->
                            viewModel.prefetchAdjacentPages(prefetchScope, currentPage, targetWidthPx)
                        },
                        enableFastScroller = uiState.pdfPages.size > 1,
                        listState = pdfListState,
                        topContentPadding = statusTop + 72.dp,
                        bottomContentPadding = 96.dp,
                        bottomPillPadding = 88.dp,
                        listTestTag = "word_pdf_list",
                        pagePillTestTag = "word_pdf_page_pill",
                        onLoadPageLinks = uiState.cachedPdfUriString?.let { pdfUri ->
                            { pageIdx -> linkCache.getPageLinks(pdfUri, pageIdx) }
                        } ?: uiState.cachedPdfFile?.let { file ->
                            { pageIdx -> linkCache.getPageLinks(file.absolutePath, pageIdx) }
                        },
                        onExternalLinkClick = { url -> pendingExternalUrl = url },
                        onInternalPageJump = { targetPage, prevPage ->
                            prefetchScope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = "Jumped to page ${targetPage + 1}",
                                    actionLabel = "Back",
                                    duration = SnackbarDuration.Short
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    pdfListState.animateScrollToItem(
                                        prevPage.coerceIn(0, (uiState.pdfPages.size - 1).coerceAtLeast(0))
                                    )
                                }
                            }
                        },
                        onSingleTap = {
                            isTopBarVisible = !isTopBarVisible
                            if (isTopBarVisible) autoHideTrigger++
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    )
                }
                uiState.errorMessage != null -> {
                    Card(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                            .widthIn(max = 420.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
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
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "Unable to render ${uiState.documentType.name}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = uiState.errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = { viewModel.retryNativeConversion(tokens) },
                                modifier = Modifier.testTag("word_retry_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }
                }
                else -> {
                    val bannerTopPadding = if (uiState.isNativeErrorBannerVisible && uiState.nativeErrorMessage != null) {
                        statusTop + 124.dp
                    } else {
                        0.dp
                    }
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(top = bannerTopPadding)
                            .testTag("docx_webview"),
                        factory = { ctx ->
                            val tapDetector = GestureDetector(
                                ctx,
                                object : GestureDetector.SimpleOnGestureListener() {
                                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                        isTopBarVisible = !isTopBarVisible
                                        if (isTopBarVisible) autoHideTrigger++
                                        return false
                                    }
                                }
                            )
                            WebView(ctx).apply {
                                // Strictly sandboxed offline WebView: JS disabled, network disabled, file access disabled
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
                                        isTopBarVisible = false
                                    } else if (delta < -16 && !isTopBarVisible) {
                                        isTopBarVisible = true
                                        autoHideTrigger++
                                    } else if (scrollY <= 8 && !isTopBarVisible) {
                                        isTopBarVisible = true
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
                                    ): Boolean {
                                        val urlStr = request?.url?.toString().orEmpty()
                                        if (urlStr.startsWith("#")) return false
                                        if (LinkLauncher.isSafeExternalUrl(urlStr)) {
                                            pendingExternalUrl = urlStr
                                        }
                                        return true
                                    }
                                }
                                webViewRef = this
                            }
                        },
                        update = { webView ->
                            webViewRef = webView
                            webView.setBackgroundColor(colorScheme.surface.toArgb())
                            if (webView.tag != uiState.styledHtml) {
                                webView.tag = uiState.styledHtml
                                webView.loadDataWithBaseURL(
                                    null,
                                    uiState.styledHtml,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    )

                    if (uiState.isNativeErrorBannerVisible && uiState.nativeErrorMessage != null) {
                        NativeErrorDiagnosticBanner(
                            message = uiState.nativeErrorMessage.orEmpty(),
                            onDismiss = { viewModel.dismissNativeErrorBanner() },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 64.dp, start = 12.dp, end = 12.dp)
                        )
                    }
                }
            }

            // Auto-hiding expressive TopAppBar overlay
            AnimatedVisibility(
                visible = isTopBarVisible || uiState.isLoading || uiState.errorMessage != null,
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
                DocumentTopBar(
                    title = uiState.displayName,
                    onBack = onBack,
                    actions = {
                        val cachedPdf = uiState.cachedPdfFile
                        IconButton(
                            onClick = {
                                val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                                val jobName = uiState.displayName.substringBeforeLast('.') + "_Leafpress"
                                if (uiState.isUsingPdfMode && cachedPdf != null && cachedPdf.exists()) {
                                    printManager?.print(
                                        jobName,
                                        PdfFilePrintAdapter(cachedPdf, jobName),
                                        PrintAttributes.Builder().build()
                                    )
                                } else {
                                    val wv = webViewRef ?: return@IconButton
                                    val adapter = wv.createPrintDocumentAdapter(jobName)
                                    printManager?.print(jobName, adapter, PrintAttributes.Builder().build())
                                }
                            },
                            enabled = !uiState.isLoading && uiState.errorMessage == null &&
                                ((uiState.isUsingPdfMode && cachedPdf != null) || webViewRef != null),
                            modifier = Modifier.testTag("docx_print_pdf_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Print,
                                contentDescription = "Print or Save via System PDF"
                            )
                        }
                        if (uiState.documentType.isWordFamily) {
                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    enabled = !uiState.isLoading,
                                    modifier = Modifier.testTag("docx_more_options_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.cd_more_options)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text("Bangla Encoding")
                                                Text(
                                                    text = when (uiState.bijoyMode) {
                                                        "force" -> "Force Bijoy → Unicode"
                                                        "off" -> "Original (Off)"
                                                        else -> "Auto-detect"
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Translate,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showBanglaEncodingDialog = true
                                        },
                                        modifier = Modifier.testTag("docx_bangla_encoding_menu_item")
                                    )
                                }
                            }
                        }
                    }
                )
            }

            // Floating Export Toolbar above navigationBars (tracks reading chrome visibility)
            AnimatedVisibility(
                visible = !uiState.isLoading && uiState.errorMessage == null && isTopBarVisible,
                enter = slideInVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { it } + fadeIn(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                exit = slideOutVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { it } + fadeOut(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                HorizontalFloatingToolbar(
                    expanded = true,
                    modifier = Modifier.testTag("docx_floating_toolbar")
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.exportToPdf(destinationSafUri = null) },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.testTag("docx_export_pdf_button")
                    ) {
                        if (uiState.isExporting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_export_pdf))
                    }
                    val cachedPdf = uiState.cachedPdfFile
                    if (uiState.isUsingPdfMode && cachedPdf != null && cachedPdf.exists()) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = { shareCachedPdf(context, cachedPdf, uiState.displayName) },
                            enabled = !uiState.isExporting,
                            modifier = Modifier.testTag("docx_share_pdf_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Share,
                                contentDescription = stringResource(R.string.action_share)
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = {
                            val suggested = uiState.displayName.substringBeforeLast('.') + ".pdf"
                            savePdfToDeviceLauncher.launch(suggested)
                        },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.testTag("docx_save_pdf_device_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SaveAlt,
                            contentDescription = stringResource(R.string.action_save_to_device)
                        )
                    }
                }
            }
        }
    }

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )

    if (showBanglaEncodingDialog) {
        val options = listOf(
            Triple("auto", "Auto-detect (Default)", "Automatically detects Bijoy ANSI Bangla text"),
            Triple("force", "Force Bijoy → Unicode", "Always converts legacy Bijoy ANSI fonts"),
            Triple("off", "Original (Off)", "Keeps original document encoding unchanged")
        )
        AlertDialog(
            onDismissRequest = { showBanglaEncodingDialog = false },
            title = { Text("Fix Bijoy Bangla") },
            text = {
                Column(modifier = Modifier.selectableGroup()) {
                    options.forEach { (mode, title, subtitle) ->
                        val selected = uiState.bijoyMode == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selected,
                                    onClick = {
                                        showBanglaEncodingDialog = false
                                        viewModel.setBijoyMode(mode, tokens)
                                    },
                                    role = Role.RadioButton
                                )
                                .padding(vertical = 10.dp)
                                .testTag("docx_bijoy_mode_$mode"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showBanglaEncodingDialog = false },
                    modifier = Modifier.testTag("docx_bijoy_dialog_close")
                ) {
                    Text(stringResource(R.string.cd_close))
                }
            }
        )
    }
}

@Composable
private fun NativeErrorDiagnosticBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("word_native_error_banner"),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("word_dismiss_error_banner_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_close),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun shareCachedPdf(context: Context, cachedPdf: File, displayName: String) {
    runCatching {
        val shareUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cachedPdf
        )
        val subject = displayName.substringBeforeLast('.') + ".pdf"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, shareUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(sendIntent, context.getString(R.string.action_share))
        )
    }
}

private class PdfFilePrintAdapter(
    private val pdfFile: File,
    private val jobName: String
) : PrintDocumentAdapter() {
    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback?,
        extras: Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback?.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder("$jobName.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .build()
        callback?.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor?,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback?
    ) {
        if (destination == null) {
            callback?.onWriteFailed("Missing print destination.")
            return
        }
        try {
            FileInputStream(pdfFile).use { input ->
                FileOutputStream(destination.fileDescriptor).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback?.onWriteFailed(e.message ?: "Print failed.")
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
