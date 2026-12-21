package com.example.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.docx.DocxThemeTokens
import com.example.data.docx.UniversalDocumentHtmlConverter
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.DocumentType
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import kotlinx.coroutines.delay

/**
 * Offline reader for Markdown (.md) and HTML (.html / .htm) files.
 * - Markdown uses [MarkdownNativeLinkViewer] (native Compose AnnotatedString + LinkAnnotation)
 *   for crisp clickable `[label](url)` links, bare URLs, and internal `#heading` anchor scrolling.
 * - HTML uses a strictly sandboxed offline WebView intercepting external links via [LinkLauncher].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun RichTextReaderScreen(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    universalConverter: UniversalDocumentHtmlConverter,
    readerPreferencesRepository: ReaderPreferencesRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val comfort by readerPreferencesRepository.settings.collectAsStateWithLifecycle()

    var rawMarkdown by remember { mutableStateOf("") }
    var styledHtml by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = true) { onBack() }

    val tokens = remember(colorScheme) {
        DocxThemeTokens(
            surfaceHex = colorScheme.surface.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            surfaceContainerHex = colorScheme.surfaceContainerLow.toCssHex(),
            outlineVariantHex = colorScheme.outlineVariant.toCssHex()
        )
    }

    LaunchedEffect(uriString, documentType, tokens, comfort.htmlApplyLeafpressTheme) {
        isLoading = if (documentType == DocumentType.MARKDOWN) rawMarkdown.isEmpty() else styledHtml.isEmpty()
        errorMessage = null
        try {
            if (documentType == DocumentType.MARKDOWN) {
                rawMarkdown = universalConverter.readRawText(uriString)
            }
            val content = universalConverter.convertToHtml(
                uriString = uriString,
                displayName = displayName,
                type = documentType,
                tokens = tokens,
                applyAdaptiveThemeForHtml = comfort.htmlApplyLeafpressTheme
            )
            styledHtml = content.styledDocumentHtml
            isLoading = false
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not render ${documentType.name}: ${e.message ?: "Unknown error"}"
        }
    }

    LaunchedEffect(isLoading, autoHideTrigger) {
        if (!isLoading && errorMessage == null && isTopBarVisible) {
            delay(2500L)
            isTopBarVisible = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                errorMessage != null -> {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                documentType == DocumentType.MARKDOWN -> {
                    MarkdownNativeLinkViewer(
                        rawMarkdown = rawMarkdown,
                        onExternalUrlClick = { url -> pendingExternalUrl = url },
                        onToggleChrome = {
                            isTopBarVisible = !isTopBarVisible
                            if (isTopBarVisible) autoHideTrigger++
                        }
                    )
                }
                else -> {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .testTag("rich_text_webview"),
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
                                // Strictly sandboxed offline WebView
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
                                        if (LinkLauncher.isSafeExternalUrl(urlStr)) {
                                            pendingExternalUrl = urlStr
                                            return true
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
                            if (webView.tag != styledHtml) {
                                webView.tag = styledHtml
                                webView.loadDataWithBaseURL(
                                    null,
                                    styledHtml,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    )
                }
            }

            AnimatedVisibility(
                visible = isTopBarVisible || isLoading || errorMessage != null,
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
                    title = displayName,
                    onBack = onBack,
                    actions = {
                        if (documentType == DocumentType.HTML) {
                            FilterChip(
                                selected = comfort.htmlApplyLeafpressTheme,
                                onClick = {
                                    readerPreferencesRepository.setHtmlApplyLeafpressTheme(!comfort.htmlApplyLeafpressTheme)
                                    autoHideTrigger++
                                },
                                label = { Text("Theme") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Palette,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .testTag("html_adaptive_theme_toggle")
                            )
                            IconButton(
                                onClick = {
                                    val wv = webViewRef ?: return@IconButton
                                    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                                    val jobName = displayName.substringBeforeLast('.') + "_Leafpress"
                                    val adapter = wv.createPrintDocumentAdapter(jobName)
                                    printManager?.print(jobName, adapter, PrintAttributes.Builder().build())
                                },
                                enabled = !isLoading && webViewRef != null,
                                modifier = Modifier.testTag("rich_text_print_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Print,
                                    contentDescription = "Print or Save PDF"
                                )
                            }
                        }
                    }
                )
            }
        }
    }

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )
}

private fun Color.toCssHex(): String {
    val argb = this.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return String.format("#%02X%02X%02X", r, g, b)
}
