package com.example

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.LeafpressContainer
import com.example.data.docx.DocxThemeTokens
import com.example.data.pdf.PdfLinkCache
import com.example.data.pdf.PdfPageMetadata
import com.example.data.pdf.SavedPdfResult
import com.example.domain.model.DocumentType
import com.example.domain.model.isPresentationFamily
import com.example.domain.model.isSpreadsheetFamily
import com.example.domain.model.isWordFamily
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import com.example.ui.components.ZoomablePdfViewer
import com.example.ui.presentation.PresentationReaderScreen
import com.example.ui.spreadsheet.SpreadsheetReaderScreen
import com.example.ui.theme.LeafpressTheme
import com.leafpress.app.engine.WordDocumentConverter
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Lightweight, zoomable, scrollable Quick Preview Activity launched directly from external apps
 * (WhatsApp, Files, Gmail, Downloads) via ACTION_VIEW for PDF, EPUB, HTML, TXT, Markdown,
 * DOC, DOCX, RTF, and ODT.
 *
 * Pinned minimal Top App Bar (Close, filename, overflow menu with "Open in Leafpress",
 * "Export as PDF" when cached Word PDF is ready, and "Share") remains always reachable above
 * the document regardless of zoom or scroll state.
 */
class QuickPreviewActivity : ComponentActivity() {

    private lateinit var container: LeafpressContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = LeafpressContainer(applicationContext)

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
            LeafpressTheme(themeSettings = themeSettings) {
                QuickPreviewScreen(
                    uri = uri,
                    displayName = displayName,
                    mimeType = mimeType,
                    documentType = documentType,
                    container = container,
                    onClose = { finish() },
                    onShare = { cachedPdf ->
                        if (cachedPdf != null && cachedPdf.exists()) {
                            shareIncomingDocument(
                                uri = Uri.fromFile(cachedPdf),
                                mimeType = "application/pdf",
                                displayName = displayName.substringBeforeLast('.') + ".pdf"
                            )
                        } else {
                            shareIncomingDocument(uri, mimeType, displayName)
                        }
                    },
                    onOpenedInLeafpress = { doc ->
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
    container: LeafpressContainer,
    onClose: () -> Unit,
    onShare: (File?) -> Unit,
    onOpenedInLeafpress: (com.example.domain.model.RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var menuExpanded by remember { mutableStateOf(false) }
    var isImportingToLeafpress by remember { mutableStateOf(false) }
    var isExportingPdf by remember { mutableStateOf(false) }
    var cachedWordPdf by remember { mutableStateOf<File?>(null) }

    val overflowMenuAction: @Composable RowScope.() -> Unit = {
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
                    text = { Text(stringResource(R.string.quick_preview_open_in_leafpress)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null
                        )
                    },
                    enabled = !isImportingToLeafpress,
                    modifier = Modifier.testTag("quick_preview_open_in_leafpress"),
                    onClick = {
                        menuExpanded = false
                        isImportingToLeafpress = true
                        scope.launch {
                            try {
                                val imported = container.documentRepository
                                    .importExternalUriToInternalStorage(
                                        uri = uri,
                                        mimeTypeHint = mimeType
                                    )
                                onOpenedInLeafpress(imported)
                            } catch (e: Exception) {
                                isImportingToLeafpress = false
                                snackbarHostState.showSnackbar(
                                    "Could not import into Leafpress: ${e.message ?: "Error"}"
                                )
                            }
                        }
                    }
                )
                val readyPdf = cachedWordPdf
                if (readyPdf != null && readyPdf.exists()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.quick_preview_export_pdf)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.PictureAsPdf,
                                contentDescription = null
                            )
                        },
                        enabled = !isExportingPdf,
                        modifier = Modifier.testTag("quick_preview_export_pdf"),
                        onClick = {
                            menuExpanded = false
                            isExportingPdf = true
                            scope.launch {
                                try {
                                    val saved = withContext(Dispatchers.IO) {
                                        val stem = displayName
                                            .substringBeforeLast('.')
                                            .replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
                                            .trim()
                                            .ifBlank { "Document" }
                                        val exportsDir = File(context.filesDir, "folio_exports").apply { mkdirs() }
                                        val outFile = if (File(exportsDir, "$stem.pdf").exists()) {
                                            File(exportsDir, "${stem}_${System.currentTimeMillis() % 10000}.pdf")
                                        } else {
                                            File(exportsDir, "$stem.pdf")
                                        }
                                        FileInputStream(readyPdf).use { input ->
                                            FileOutputStream(outFile).use { out ->
                                                input.copyTo(out)
                                                out.flush()
                                            }
                                        }
                                        val outUri = Uri.fromFile(outFile).toString()
                                        val pageCount = container.renderEngine.getPageCount(outUri).coerceAtLeast(1)
                                        SavedPdfResult(
                                            uriString = outUri,
                                            localFilePath = outFile.absolutePath,
                                            displayName = outFile.name,
                                            pageCount = pageCount,
                                            sizeBytes = outFile.length()
                                        )
                                    }
                                    container.documentRepository.recordSavedPdf(saved)
                                    isExportingPdf = false
                                    snackbarHostState.showSnackbar("Exported ${saved.displayName}")
                                } catch (e: Exception) {
                                    isExportingPdf = false
                                    snackbarHostState.showSnackbar(
                                        "PDF export failed: ${e.message ?: "Error"}"
                                    )
                                }
                            }
                        }
                    )
                }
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
                        onShare(cachedWordPdf)
                    }
                )
            }
        }
    }

    if (documentType.isSpreadsheetFamily || documentType.isPresentationFamily) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (documentType.isSpreadsheetFamily) {
                SpreadsheetReaderScreen(
                    uriString = uri.toString(),
                    displayName = displayName,
                    documentType = documentType,
                    onBack = onClose,
                    extraTopBarActions = overflowMenuAction
                )
            } else {
                PresentationReaderScreen(
                    uriString = uri.toString(),
                    displayName = displayName,
                    documentType = documentType,
                    onBack = onClose,
                    extraTopBarActions = overflowMenuAction
                )
            }
            if (isImportingToLeafpress) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
            ) {
                SnackbarHost(snackbarHostState)
            }
        }
        return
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
            when {
                documentType == DocumentType.PDF -> {
                    QuickPreviewPdfBody(
                        uriString = uri.toString(),
                        container = container
                    )
                }
                documentType.isWordFamily -> {
                    QuickPreviewWordBody(
                        uri = uri,
                        displayName = displayName,
                        documentType = documentType,
                        container = container,
                        onCachedPdfReady = { pdfFile -> cachedWordPdf = pdfFile },
                        onErrorSnackbar = { err ->
                            scope.launch {
                                snackbarHostState.showSnackbar(err)
                            }
                        }
                    )
                }
                else -> {
                    QuickPreviewRichDocBody(
                        uriString = uri.toString(),
                        displayName = displayName,
                        documentType = documentType,
                        container = container
                    )
                }
            }

            // Pinned, Always-Visible Top App Bar outside the zoomable/scrollable document viewport
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
            ) {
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
                    actions = overflowMenuAction,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f)
                    )
                )
                if (isImportingToLeafpress || isExportingPdf) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun QuickPreviewWordBody(
    uri: Uri,
    displayName: String,
    documentType: DocumentType,
    container: LeafpressContainer,
    onCachedPdfReady: (File) -> Unit,
    onErrorSnackbar: (String) -> Unit
) {
    val context = LocalContext.current
    var retryToken by remember { mutableIntStateOf(0) }
    var isConverting by remember { mutableStateOf(true) }
    var cachedPdfFile by remember { mutableStateOf<File?>(null) }
    var nativeError by remember { mutableStateOf<String?>(null) }
    var bannerDismissed by remember { mutableStateOf(false) }

    LaunchedEffect(uri, retryToken) {
        isConverting = true
        cachedPdfFile = null
        nativeError = null
        bannerDismissed = false

        if (!WordNativeBridge.isAvailable) {
            val msg = "Native Word engine is not bundled in this build."
            nativeError = msg
            isConverting = false
            onErrorSnackbar(msg)
            return@LaunchedEffect
        }

        val result = WordDocumentConverter.convertToCachedPdf(
            context = context,
            uri = uri,
            displayName = displayName
        )
        val pdfFile = result.getOrNull()
        if (pdfFile != null && pdfFile.exists() && pdfFile.length() > 0L) {
            cachedPdfFile = pdfFile
            isConverting = false
            onCachedPdfReady(pdfFile)
        } else {
            val msg = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                ?: "WordCraft PDF conversion failed."
            nativeError = msg
            isConverting = false
            onErrorSnackbar(msg)
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    when {
        isConverting -> {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = stringResource(R.string.word_rendering_layout),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        cachedPdfFile != null -> {
            QuickPreviewPdfBody(
                uriString = Uri.fromFile(cachedPdfFile!!).toString(),
                container = container
            )
        }
        documentType == DocumentType.DOCX -> {
            Box(modifier = Modifier.fillMaxSize()) {
                QuickPreviewRichDocBody(
                    uriString = uri.toString(),
                    displayName = displayName,
                    documentType = documentType,
                    container = container,
                    extraTopPadding = if (!bannerDismissed && nativeError != null) 60.dp else 0.dp
                )
                if (!bannerDismissed && nativeError != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = statusTop + 68.dp, start = 12.dp, end = 12.dp)
                            .zIndex(5f)
                            .testTag("quick_preview_native_error_banner"),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = nativeError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { bannerDismissed = true }) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_close),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        else -> {
            Box(modifier = Modifier.fillMaxSize()) {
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
                            text = "Unable to render ${documentType.name}",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = nativeError.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { retryToken++ },
                            modifier = Modifier.testTag("quick_preview_retry_button")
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
        }
    }
}

@Composable
private fun QuickPreviewPdfBody(
    uriString: String,
    container: LeafpressContainer
) {
    var pages by remember { mutableStateOf<List<PdfPageMetadata>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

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

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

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
            val context = LocalContext.current
            val prefetchScope = rememberCoroutineScope()
            val linkCache = remember(context) { PdfLinkCache(context.applicationContext) }
            val pdfListState = rememberLazyListState()
            val snackbarHostState = remember { SnackbarHostState() }
            var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

            Box(modifier = Modifier.fillMaxSize()) {
                ZoomablePdfViewer(
                    docKey = uriString,
                    documentVersion = 1,
                    pages = pages,
                    renderPage = { pageIndex, targetWidthPx ->
                        container.renderEngine.renderPage(
                            uriString = uriString,
                            docKey = uriString,
                            docVersion = 1,
                            pageIndex = pageIndex,
                            targetWidthPx = targetWidthPx
                        )
                    },
                    renderPyramidTile = { pageIndex, fullW, fullH, tileX, tileY, tileW, tileH ->
                        container.renderEngine.renderPyramidTile(
                            uriString = uriString,
                            pageIndex = pageIndex,
                            fullW = fullW,
                            fullH = fullH,
                            tileX = tileX,
                            tileY = tileY,
                            tileW = tileW,
                            tileH = tileH
                        )
                    },
                    renderViewportTile = { pageIndex, tilePageRect, tileScale, bitmapW, bitmapH ->
                        container.renderEngine.renderViewportTile(
                            uriString = uriString,
                            pageIndex = pageIndex,
                            tilePageRect = tilePageRect,
                            tileScale = tileScale,
                            bitmapWidthPx = bitmapW,
                            bitmapHeightPx = bitmapH
                        )
                    },
                    onReleaseTileBitmap = { bmp -> container.renderEngine.releaseTileBitmap(bmp) },
                    onPrefetchAdjacent = { currentPage, targetWidthPx ->
                        container.renderEngine.prefetchAdjacentPages(
                            scope = prefetchScope,
                            uriString = uriString,
                            docKey = uriString,
                            docVersion = 1,
                            currentPage = currentPage,
                            pageCount = pages.size,
                            targetWidthPx = targetWidthPx
                        )
                    },
                    enableFastScroller = pages.size > 1,
                    listState = pdfListState,
                    topContentPadding = statusTop + 72.dp,
                    bottomContentPadding = 64.dp,
                    bottomPillPadding = 16.dp,
                    listTestTag = "quick_preview_pdf_list",
                    pagePillTestTag = "quick_preview_page_pill",
                    onLoadPageLinks = { pageIdx -> linkCache.getPageLinks(uriString, pageIdx) },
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
                                    prevPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                )
                            }
                        }
                    },
                    onSingleTap = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                )
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 64.dp)
                )
                ExternalLinkConfirmSheet(
                    url = pendingExternalUrl,
                    onDismiss = { pendingExternalUrl = null }
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuickPreviewRichDocBody(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    container: LeafpressContainer,
    extraTopPadding: androidx.compose.ui.unit.Dp = 0.dp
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
            var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(top = 64.dp + extraTopPadding)
                        .testTag("quick_preview_webview"),
                    factory = { ctx ->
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
                ExternalLinkConfirmSheet(
                    url = pendingExternalUrl,
                    onDismiss = { pendingExternalUrl = null }
                )
            }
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
