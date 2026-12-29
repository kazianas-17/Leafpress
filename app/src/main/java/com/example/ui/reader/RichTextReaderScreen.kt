package com.example.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * Offline reader for Markdown (.md) and HTML (.html / .htm) files.
 * - Markdown prefers the Rust `pulldown-cmark` AST engine via [WordNativeBridge.parseMarkdownFile]
 *   rendered with [RustMarkdownViewer], supporting live search, prev/next jump, and font scaling.
 *   Falls back cleanly to [MarkdownNativeLinkViewer] if the native library is unavailable or fails.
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
    val mdListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var rustBlocks by remember { mutableStateOf<List<WordNativeBridge.MdBlock>?>(null) }
    var rawMarkdown by remember { mutableStateOf("") }
    var styledHtml by remember { mutableStateOf("") }
    var tempMdFile by remember { mutableStateOf<File?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchCursor by remember { mutableIntStateOf(0) }
    var fontScale by remember { mutableFloatStateOf(1f) }
    var showFontMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = true) {
        if (isSearchOpen) {
            isSearchOpen = false
            searchQuery = ""
        } else {
            onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            tempMdFile?.delete()
            tempMdFile = null
        }
    }

    val tokens = remember(colorScheme) {
        DocxThemeTokens(
            surfaceHex = colorScheme.surface.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            surfaceContainerHex = colorScheme.surfaceContainerLow.toCssHex(),
            outlineVariantHex = colorScheme.outlineVariant.toCssHex()
        )
    }

    val matchBlockIndices = remember(rustBlocks, searchQuery) {
        val blocks = rustBlocks ?: return@remember emptyList()
        findRustMarkdownMatchBlockIndices(blocks, searchQuery)
    }

    LaunchedEffect(matchBlockIndices) {
        activeMatchCursor = 0
        val firstBlock = matchBlockIndices.firstOrNull()
        if (firstBlock != null) {
            mdListState.animateScrollToItem(firstBlock)
        }
    }

    LaunchedEffect(uriString, documentType, tokens, comfort.htmlApplyLeafpressTheme) {
        isLoading = if (documentType == DocumentType.MARKDOWN) {
            rustBlocks == null && rawMarkdown.isEmpty()
        } else {
            styledHtml.isEmpty()
        }
        errorMessage = null
        try {
            if (documentType == DocumentType.MARKDOWN) {
                val mdFile = withContext(Dispatchers.IO) {
                    tempMdFile?.delete()
                    copyUriToPrivateTempFile(context, Uri.parse(uriString), "md_tmp", ".md")
                }
                tempMdFile = mdFile

                val nativeParsed = if (mdFile != null && WordNativeBridge.isAvailable) {
                    WordNativeBridge.parseMarkdownFile(mdFile).getOrNull()
                } else {
                    null
                }

                if (nativeParsed != null) {
                    rustBlocks = nativeParsed
                    rawMarkdown = ""
                } else {
                    rustBlocks = null
                    rawMarkdown = universalConverter.readRawText(uriString)
                }
                isLoading = false
            } else {
                val content = universalConverter.convertToHtml(
                    uriString = uriString,
                    displayName = displayName,
                    type = documentType,
                    tokens = tokens,
                    applyAdaptiveThemeForHtml = comfort.htmlApplyLeafpressTheme
                )
                styledHtml = content.styledDocumentHtml
                isLoading = false
            }
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not render ${documentType.name}: ${e.message ?: "Unknown error"}"
        }
    }

    LaunchedEffect(isLoading, autoHideTrigger, isSearchOpen, showFontMenu) {
        if (!isLoading && errorMessage == null && isTopBarVisible && !isSearchOpen && !showFontMenu) {
            delay(2500L)
            if (!isSearchOpen && !showFontMenu) {
                isTopBarVisible = false
            }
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
                documentType == DocumentType.MARKDOWN && rustBlocks != null -> {
                    val activeBlockIndex = matchBlockIndices.getOrNull(activeMatchCursor)
                    RustMarkdownViewer(
                        blocks = rustBlocks.orEmpty(),
                        listState = mdListState,
                        fontScale = fontScale,
                        searchQuery = if (isSearchOpen) searchQuery else "",
                        activeMatchBlockIndex = if (isSearchOpen) activeBlockIndex else null,
                        topContentPadding = if (isSearchOpen) 144.dp else 76.dp,
                        onExternalUrlClick = { url -> pendingExternalUrl = url },
                        onToggleChrome = {
                            if (!isSearchOpen) {
                                isTopBarVisible = !isTopBarVisible
                                if (isTopBarVisible) autoHideTrigger++
                            }
                        }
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
                visible = isTopBarVisible || isLoading || errorMessage != null || isSearchOpen,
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
                Column(modifier = Modifier.fillMaxWidth()) {
                    DocumentTopBar(
                        title = displayName,
                        onBack = onBack,
                        actions = {
                            if (documentType == DocumentType.MARKDOWN && rustBlocks != null) {
                                IconButton(
                                    onClick = {
                                        isSearchOpen = !isSearchOpen
                                        if (!isSearchOpen) searchQuery = ""
                                        autoHideTrigger++
                                    },
                                    modifier = Modifier.testTag("md_search_toggle_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = "Search Markdown"
                                    )
                                }
                                Box {
                                    IconButton(
                                        onClick = {
                                            showFontMenu = true
                                            autoHideTrigger++
                                        },
                                        modifier = Modifier.testTag("md_font_size_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FormatSize,
                                            contentDescription = "Adjust font size"
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showFontMenu,
                                        onDismissRequest = { showFontMenu = false }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            IconButton(
                                                onClick = { fontScale = (fontScale - 0.1f).coerceAtLeast(0.8f) },
                                                enabled = fontScale > 0.8f,
                                                modifier = Modifier.testTag("md_font_decrease")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.TextDecrease,
                                                    contentDescription = "Decrease font size"
                                                )
                                            }
                                            TextButton(
                                                onClick = { fontScale = 1f },
                                                modifier = Modifier.testTag("md_font_reset")
                                            ) {
                                                Text("${(fontScale * 100f).roundToInt()}%")
                                            }
                                            IconButton(
                                                onClick = { fontScale = (fontScale + 0.1f).coerceAtMost(1.8f) },
                                                enabled = fontScale < 1.8f,
                                                modifier = Modifier.testTag("md_font_increase")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.TextIncrease,
                                                    contentDescription = "Increase font size"
                                                )
                                            }
                                        }
                                    }
                                }
                            }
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

                    if (documentType == DocumentType.MARKDOWN && isSearchOpen && rustBlocks != null) {
                        Surface(
                            tonalElevation = 3.dp,
                            color = colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .testTag("md_search_bar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    placeholder = { Text("Find in Markdown…") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("md_search_input")
                                )
                                if (searchQuery.isNotBlank()) {
                                    Text(
                                        text = if (matchBlockIndices.isEmpty()) "0 / 0"
                                        else "${activeMatchCursor + 1} / ${matchBlockIndices.size}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                    IconButton(
                                        onClick = {
                                            if (matchBlockIndices.isNotEmpty()) {
                                                val prev = (activeMatchCursor - 1 + matchBlockIndices.size) % matchBlockIndices.size
                                                activeMatchCursor = prev
                                                scope.launch { mdListState.animateScrollToItem(matchBlockIndices[prev]) }
                                            }
                                        },
                                        enabled = matchBlockIndices.isNotEmpty(),
                                        modifier = Modifier.testTag("md_search_prev")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = "Previous match"
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (matchBlockIndices.isNotEmpty()) {
                                                val next = (activeMatchCursor + 1) % matchBlockIndices.size
                                                activeMatchCursor = next
                                                scope.launch { mdListState.animateScrollToItem(matchBlockIndices[next]) }
                                            }
                                        },
                                        enabled = matchBlockIndices.isNotEmpty(),
                                        modifier = Modifier.testTag("md_search_next")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = "Next match"
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        isSearchOpen = false
                                        searchQuery = ""
                                    },
                                    modifier = Modifier.testTag("md_search_close")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Close search"
                                    )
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

internal fun copyUriToPrivateTempFile(
    context: Context,
    uri: Uri,
    dirName: String,
    suffix: String
): File? {
    return runCatching {
        val dir = File(context.cacheDir, dirName).apply { mkdirs() }
        val tmpFile = File.createTempFile("leaf_", suffix, dir)
        val copied = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val src = File(uri.path!!)
            if (!src.exists() || !src.isFile) {
                tmpFile.delete()
                return@runCatching null
            }
            FileInputStream(src).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }
            true
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
                true
            } ?: false
        }
        if (copied) tmpFile else {
            tmpFile.delete()
            null
        }
    }.getOrNull()
}

private fun Color.toCssHex(): String {
    val argb = this.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return String.format("#%02X%02X%02X", r, g, b)
}
