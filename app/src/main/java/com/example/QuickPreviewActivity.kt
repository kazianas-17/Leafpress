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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FolioContainer
import com.example.data.docx.DocxThemeTokens
import com.example.data.pdf.PdfPageMetadata
import com.example.domain.model.DocumentType
import com.example.ui.components.ZoomablePdfViewer
import com.example.ui.theme.FolioTheme
import kotlinx.coroutines.launch
import java.io.File

/**
 * Lightweight, zoomable, scrollable Quick Preview Activity launched directly from external apps
 * (WhatsApp, Files, Gmail, Downloads) via ACTION_VIEW for PDF, EPUB, HTML, TXT, Markdown, and DOCX.
 *
 * Pinned minimal Top App Bar (Close, filename, overflow menu with "Open in Folio" & "Share")
 * remains always reachable above the document regardless of zoom or scroll state.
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
                    container = container
                )
            } else {
                QuickPreviewRichDocBody(
                    uriString = uri.toString(),
                    displayName = displayName,
                    documentType = documentType,
                    container = container
                )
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
                                    text = { Text(stringResource(R.string.quick_preview_open_in_leafpress)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null
                                        )
                                    },
                                    enabled = !isImportingToFolio,
                                    modifier = Modifier.testTag("quick_preview_open_in_leafpress"),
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
                                                    "Could not import into Leafpress: ${e.message ?: "Error"}"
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

@Composable
private fun QuickPreviewPdfBody(
    uriString: String,
    container: FolioContainer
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
            val prefetchScope = rememberCoroutineScope()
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
                renderViewportTile = { pageIndex, pageBaseW, zoom, cropX, cropY, tileW, tileH, screenL, screenT, maxW, maxH ->
                    container.renderEngine.renderViewportTile(
                        uriString = uriString,
                        pageIndex = pageIndex,
                        pageBaseWidthPx = pageBaseW,
                        zoomScale = zoom,
                        cropOffsetXPx = cropX,
                        cropOffsetYPx = cropY,
                        tileWidthPx = tileW,
                        tileHeightPx = tileH,
                        screenLeftPx = screenL,
                        screenTopPx = screenT,
                        maxViewportWidthPx = maxW,
                        maxViewportHeightPx = maxH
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
                topContentPadding = statusTop + 72.dp,
                bottomContentPadding = 64.dp,
                bottomPillPadding = 16.dp,
                listTestTag = "quick_preview_pdf_list",
                pagePillTestTag = "quick_preview_page_pill",
                onSingleTap = null,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuickPreviewRichDocBody(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    container: FolioContainer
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
                    .padding(top = 64.dp)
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
