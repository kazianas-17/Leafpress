package com.example.ui.books

import android.annotation.SuppressLint
import android.content.res.Configuration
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.example.R
import com.example.data.epub.EpubChapter
import com.example.data.epub.EpubParser
import com.example.data.epub.ParsedEpubBook
import com.example.data.repository.DocumentRepository
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.BookBookmark
import com.example.domain.model.BookNoteHighlight
import com.example.domain.model.ReaderComfortSettings
import com.example.domain.model.ReaderPaperTheme
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class EpubReaderUiState(
    val book: ParsedEpubBook? = null,
    val currentChapterIndex: Int = 0,
    val initialScrollFraction: Float = 0f,
    val chapterHtml: String = "",
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

class EpubBookReaderViewModel(
    private val uriString: String,
    private val displayName: String,
    private val initialChapterIndex: Int,
    private val epubParser: EpubParser,
    private val repository: DocumentRepository,
    val readerPreferences: ReaderPreferencesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EpubReaderUiState(currentChapterIndex = initialChapterIndex.coerceAtLeast(0))
    )
    val uiState: StateFlow<EpubReaderUiState> = _uiState.asStateFlow()

    val bookmarks: StateFlow<List<BookBookmark>> = repository.observeBookmarks(uriString)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val notes: StateFlow<List<BookNoteHighlight>> = repository.observeNotes(uriString)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var lastLoadedComfort: ReaderComfortSettings? = null

    init {
        loadBook()
    }

    private fun loadBook() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val savedDoc = repository.getDocumentByUri(uriString)
                val parsed = epubParser.parseBook(uriString, displayName.substringBeforeLast('.'))
                val startChapter = (savedDoc?.lastPageIndex ?: initialChapterIndex)
                    .coerceIn(0, (parsed.chapters.size - 1).coerceAtLeast(0))
                val startScroll = savedDoc?.scrollFraction ?: 0f

                repository.updateBookMetadata(
                    uriString = uriString,
                    pageCount = parsed.contentChapterCount,
                    author = parsed.author,
                    coverImagePath = parsed.coverImagePath
                )

                val comfort = readerPreferences.settings.value
                lastLoadedComfort = comfort
                val startSection = parsed.chapters.getOrNull(startChapter)
                val html = when {
                    startSection == null -> "<p><em>No chapters found in this EPUB.</em></p>"
                    startSection.isCover -> "" // Rendered natively in Compose via EpubCoverPage
                    else -> epubParser.renderChapterHtml(startSection, comfort)
                }

                _uiState.update {
                    it.copy(
                        book = parsed,
                        currentChapterIndex = startChapter,
                        initialScrollFraction = startScroll,
                        chapterHtml = html,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Could not open EPUB: ${e.message ?: "Invalid archive"}"
                    )
                }
            }
        }
    }

    fun applyComfortTheme(comfort: ReaderComfortSettings) {
        val prev = lastLoadedComfort
        if (prev != null &&
            prev.paperTheme == comfort.paperTheme &&
            prev.fontSizeSp == comfort.fontSizeSp &&
            prev.lineHeightMultiplier == comfort.lineHeightMultiplier &&
            prev.epubFontFamily == comfort.epubFontFamily
        ) {
            return
        }
        lastLoadedComfort = comfort
        val book = _uiState.value.book ?: return
        val chapter = book.chapters.getOrNull(_uiState.value.currentChapterIndex) ?: return
        if (chapter.isCover) return
        viewModelScope.launch {
            val html = epubParser.renderChapterHtml(chapter, comfort)
            _uiState.update { it.copy(chapterHtml = html) }
        }
    }

    fun openChapter(chapterIndex: Int) {
        val book = _uiState.value.book ?: return
        val clamped = chapterIndex.coerceIn(0, (book.chapters.size - 1).coerceAtLeast(0))
        val chapter = book.chapters.getOrNull(clamped) ?: return
        viewModelScope.launch {
            val comfort = readerPreferences.settings.value
            val html = if (chapter.isCover) "" else epubParser.renderChapterHtml(chapter, comfort)
            _uiState.update {
                it.copy(
                    currentChapterIndex = clamped,
                    initialScrollFraction = 0f,
                    chapterHtml = html
                )
            }
            repository.updateReadingProgress(
                uriString = uriString,
                pageIndex = clamped,
                scrollFraction = 0f,
                chapterTitle = chapter.title
            )
        }
    }

    fun openChapterByHref(rawHref: String, currentChapterHref: String?) {
        val book = _uiState.value.book ?: return
        val fragment = rawHref.substringAfter('#', missingDelimiterValue = "")
        val pathPart = rawHref.substringBefore('#').trim()
        if (pathPart.isEmpty() && fragment.isNotEmpty()) {
            // Same-chapter fragment anchor — WebView handles scrolling
            return
        }
        val baseDir = currentChapterHref?.substringBeforeLast('/', missingDelimiterValue = "") ?: ""
        val resolved = normalizeEpubPath(
            if (pathPart.startsWith("/")) pathPart.trimStart('/')
            else if (baseDir.isNotEmpty()) "$baseDir/$pathPart"
            else pathPart
        )
        val matched = book.chapters.firstOrNull { ch ->
            val chNorm = normalizeEpubPath(ch.href)
            chNorm.equals(resolved, ignoreCase = true) ||
                chNorm.endsWith("/$resolved", ignoreCase = true) ||
                chNorm.substringAfterLast('/').equals(pathPart.substringAfterLast('/'), ignoreCase = true)
        }
        if (matched != null) {
            openChapter(matched.index)
        }
    }

    private fun normalizeEpubPath(path: String): String {
        val parts = path.replace('\\', '/').split('/')
        val stack = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "", "." -> continue
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(p)
            }
        }
        return stack.joinToString("/")
    }

    fun saveScrollProgress(scrollFraction: Float) {
        val state = _uiState.value
        val chapter = state.book?.chapters?.getOrNull(state.currentChapterIndex)
        viewModelScope.launch {
            repository.updateReadingProgress(
                uriString = uriString,
                pageIndex = state.currentChapterIndex,
                scrollFraction = scrollFraction.coerceIn(0f, 1f),
                chapterTitle = chapter?.title
            )
        }
    }

    fun toggleCurrentChapterBookmark(scrollFraction: Float) {
        val state = _uiState.value
        val book = state.book
        val chapter = book?.chapters?.getOrNull(state.currentChapterIndex)
        val currentlyBookmarked = bookmarks.value.any { it.unitIndex == state.currentChapterIndex }
        val fallbackLabel = if (chapter?.isCover == true) {
            "Cover"
        } else {
            val chapterNum = book?.chapters
                ?.take(state.currentChapterIndex + 1)
                ?.count { !it.isCover }
                ?.coerceAtLeast(1) ?: (state.currentChapterIndex + 1)
            "Chapter $chapterNum"
        }
        viewModelScope.launch {
            repository.toggleBookmark(
                documentUri = uriString,
                unitIndex = state.currentChapterIndex,
                scrollFraction = scrollFraction,
                label = chapter?.title ?: fallbackLabel,
                currentlyBookmarked = currentlyBookmarked
            )
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch { repository.deleteBookmark(id) }
    }

    fun addNoteHighlight(quotedText: String, noteText: String, colorArgb: Long) {
        viewModelScope.launch {
            repository.addNoteHighlight(
                documentUri = uriString,
                unitIndex = _uiState.value.currentChapterIndex,
                quotedText = quotedText,
                noteText = noteText,
                colorArgb = colorArgb
            )
        }
    }

    fun deleteNoteHighlight(id: String) {
        viewModelScope.launch { repository.deleteNoteHighlight(id) }
    }

    companion object {
        fun factory(
            uriString: String,
            displayName: String,
            initialChapterIndex: Int,
            epubParser: EpubParser,
            repository: DocumentRepository,
            readerPreferences: ReaderPreferencesRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return EpubBookReaderViewModel(
                    uriString = uriString,
                    displayName = displayName,
                    initialChapterIndex = initialChapterIndex,
                    epubParser = epubParser,
                    repository = repository,
                    readerPreferences = readerPreferences
                ) as T
            }
        }
    }
}

/**
 * Distraction-free EPUB Book Reader with Chapter Navigation Drawer (TOC),
 * saved chapter & scroll progress, Bookmarks, Highlights/Notes, and Reading Comfort Sheet.
 * Contains ZERO PDF studio utility tools.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun EpubBookReaderScreen(
    viewModel: EpubBookReaderViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val comfort by viewModel.readerPreferences.settings.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var isChromeVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }
    var showComfortSheet by remember { mutableStateOf(false) }
    var showAnnotationsSheet by remember { mutableStateOf(false) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    var latestScrollFraction by remember { mutableFloatStateOf(0f) }
    val currentInitialScrollFraction by rememberUpdatedState(uiState.initialScrollFraction)

    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isImmersiveFullScreen = isLandscape || (!isChromeVisible && !drawerState.isOpen && !showComfortSheet && !showAnnotationsSheet)

    ApplyReadingBrightnessEffect(comfort.brightness)
    ApplyReaderImmersiveAndOrientationEffect(
        paperTheme = comfort.paperTheme,
        isImmersiveFullScreen = isImmersiveFullScreen
    )

    LaunchedEffect(uiState.currentChapterIndex, uiState.initialScrollFraction) {
        latestScrollFraction = uiState.initialScrollFraction
    }

    LaunchedEffect(
        comfort.paperTheme,
        comfort.fontSizeSp,
        comfort.lineHeightMultiplier,
        comfort.epubFontFamily
    ) {
        viewModel.applyComfortTheme(comfort)
    }

    LaunchedEffect(uiState.isLoading, autoHideTrigger, showComfortSheet, showAnnotationsSheet) {
        if (!uiState.isLoading && uiState.errorMessage == null && isChromeVisible &&
            !showComfortSheet && !showAnnotationsSheet && !drawerState.isOpen
        ) {
            delay(2500L)
            if (!showComfortSheet && !showAnnotationsSheet && !drawerState.isOpen) {
                isChromeVisible = false
            }
        }
    }

    // Debounced scroll-fraction persistence
    LaunchedEffect(latestScrollFraction, uiState.currentChapterIndex) {
        if (!uiState.isLoading && uiState.book != null) {
            delay(650L)
            viewModel.saveScrollProgress(latestScrollFraction)
        }
    }

    BackHandler(enabled = true) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            onBack()
        }
    }

    val (paperBg, paperOnBg, chromeBg) = when (comfort.paperTheme) {
        ReaderPaperTheme.LIGHT -> Triple(Color(0xFFFCFBF8), Color(0xFF1A1E21), Color(0xFFF5F3EE))
        ReaderPaperTheme.SEPIA -> Triple(Color(0xFFF5ECD9), Color(0xFF3B2F21), Color(0xFFECE0C8))
        ReaderPaperTheme.DARK -> Triple(Color(0xFF16191D), Color(0xFFE4E7EB), Color(0xFF1E2228))
        ReaderPaperTheme.PURE_BLACK -> Triple(Color(0xFF000000), Color(0xFFEAECEF), Color(0xFF0B0C0E))
    }

    val isCurrentBookmarked = bookmarks.any { it.unitIndex == uiState.currentChapterIndex }
    val chapters = uiState.book?.chapters.orEmpty()
    val currentSection = chapters.getOrNull(uiState.currentChapterIndex)
    val isOnCover = currentSection?.isCover == true
    val contentChapterCount = uiState.book?.contentChapterCount ?: chapters.count { !it.isCover }.coerceAtLeast(1)
    val contentChapterNumber = if (isOnCover) {
        0
    } else {
        chapters.take(uiState.currentChapterIndex + 1).count { !it.isCover }.coerceAtLeast(1)
    }
    val bookProgress = if (isOnCover) {
        0f
    } else {
        (((contentChapterNumber - 1) + latestScrollFraction.coerceIn(0f, 1f)) / contentChapterCount.toFloat())
            .coerceIn(0.02f, 1f)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.testTag("epub_toc_drawer")
            ) {
                val book = uiState.book
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (book?.coverImagePath != null) {
                            AsyncImage(
                                model = File(book.coverImagePath),
                                contentDescription = "Book cover",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(52.dp)
                                    .height(74.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = book?.title ?: "Contents",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!book?.author.isNullOrBlank()) {
                                Text(
                                    text = book?.author.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Text(
                        text = "$contentChapterCount ${if (contentChapterCount == 1) "Chapter" else "Chapters"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                HorizontalDivider()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
                ) {
                    items(chapters, key = { it.index }) { chapter ->
                        NavigationDrawerItem(
                            label = {
                                Text(
                                    text = chapter.title,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            selected = chapter.index == uiState.currentChapterIndex,
                            onClick = {
                                viewModel.openChapter(chapter.index)
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .testTag("epub_toc_chapter_${chapter.index}")
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(paperBg)
                    .padding(innerPadding)
            ) {
                when {
                    uiState.isLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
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
                    isOnCover -> {
                        EpubCoverPage(
                            coverFilePath = currentSection?.coverFilePath ?: uiState.book?.coverImagePath,
                            title = uiState.book?.title ?: "Book Cover",
                            author = uiState.book?.author,
                            paperTheme = comfort.paperTheme,
                            paperBg = paperBg,
                            paperOnBg = paperOnBg,
                            onSingleTap = {
                                isChromeVisible = !isChromeVisible
                                if (isChromeVisible) autoHideTrigger++
                            }
                        )
                    }
                    else -> {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .testTag("epub_chapter_webview"),
                            factory = { ctx ->
                                val tapDetector = GestureDetector(
                                    ctx,
                                    object : GestureDetector.SimpleOnGestureListener() {
                                        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                            isChromeVisible = !isChromeVisible
                                            if (isChromeVisible) autoHideTrigger++
                                            return false
                                        }
                                    }
                                )
                                WebView(ctx).apply {
                                    // Strictly offline WebView: allow extracted local chapter assets from private cache, block all network & JS
                                    settings.allowFileAccess = true
                                    settings.allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    settings.allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    settings.allowUniversalAccessFromFileURLs = false
                                    settings.javaScriptEnabled = false
                                    settings.blockNetworkLoads = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.useWideViewPort = false
                                    settings.loadWithOverviewMode = true
                                    setBackgroundColor(paperBg.toArgb())
                                    setOnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
                                        val delta = scrollY - oldScrollY
                                        if (delta > 16 && isChromeVisible) {
                                            isChromeVisible = false
                                        } else if (delta < -16 && !isChromeVisible) {
                                            isChromeVisible = true
                                            autoHideTrigger++
                                        }
                                        val contentPx = (v as WebView).contentHeight * v.scale
                                        val scrollable = (contentPx - v.height).coerceAtLeast(1f)
                                        latestScrollFraction = (scrollY / scrollable).coerceIn(0f, 1f)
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
                                            if (urlStr.isEmpty()) return true
                                            if (LinkLauncher.isSafeExternalUrl(urlStr)) {
                                                pendingExternalUrl = urlStr
                                                return true
                                            }
                                            if (urlStr.startsWith("file://", ignoreCase = true)) {
                                                val bookDir = uiState.book?.cacheDirPath.orEmpty()
                                                val stripped = urlStr.removePrefix("file://")
                                                    .removePrefix(bookDir)
                                                    .trimStart('/')
                                                val currentHref = currentSection?.href
                                                if (stripped.substringBefore('#').isNotEmpty() &&
                                                    !stripped.substringBefore('#').equals(currentHref, ignoreCase = true)
                                                ) {
                                                    viewModel.openChapterByHref(stripped, currentHref)
                                                    return true
                                                }
                                                return false // Allow in-page #anchor scroll
                                            }
                                            if (urlStr.startsWith("#")) {
                                                return false
                                            }
                                            viewModel.openChapterByHref(urlStr, currentSection?.href)
                                            return true
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            val targetFrac = currentInitialScrollFraction
                                            if (view != null && targetFrac > 0.02f) {
                                                view.postDelayed({
                                                    val contentPx = view.contentHeight * view.scale
                                                    val scrollable = (contentPx - view.height).coerceAtLeast(0f)
                                                    view.scrollTo(0, (scrollable * targetFrac).toInt())
                                                }, 120L)
                                            } else {
                                                view?.scrollTo(0, 0)
                                            }
                                        }
                                    }
                                }
                            },
                            update = { webView ->
                                webView.setBackgroundColor(paperBg.toArgb())
                                val chapterDir = currentSection?.localFilePath
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let { File(it).parentFile }
                                val baseUrl = chapterDir?.let { "file://${it.absolutePath}/" }
                                    ?: uiState.book?.cacheDirPath?.let { "file://$it/" }
                                val loadKey = "${uiState.currentChapterIndex}_${baseUrl}_${uiState.chapterHtml.hashCode()}"
                                if (webView.tag != loadKey && uiState.chapterHtml.isNotEmpty()) {
                                    webView.tag = loadKey
                                    webView.loadDataWithBaseURL(
                                        baseUrl,
                                        uiState.chapterHtml,
                                        "text/html",
                                        "UTF-8",
                                        null
                                    )
                                }
                            }
                        )
                    }
                }

                // Auto-hiding Book Reader Top Bar (NO studio tools)
                AnimatedVisibility(
                    visible = isChromeVisible || uiState.isLoading || uiState.errorMessage != null,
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
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("epub_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = paperOnBg
                                )
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = uiState.book?.title ?: "Reading",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = paperOnBg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                currentSection?.let { ch ->
                                    Text(
                                        text = if (ch.isCover) "Cover" else ch.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = paperOnBg.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("epub_toc_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.List,
                                    contentDescription = "Table of Contents",
                                    tint = paperOnBg
                                )
                            }
                            IconButton(
                                onClick = {
                                    viewModel.toggleCurrentChapterBookmark(latestScrollFraction)
                                    autoHideTrigger++
                                },
                                modifier = Modifier.testTag("epub_bookmark_button")
                            ) {
                                Icon(
                                    imageVector = if (isCurrentBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = if (isCurrentBookmarked) "Remove bookmark" else "Bookmark chapter",
                                    tint = if (isCurrentBookmarked) MaterialTheme.colorScheme.primary else paperOnBg
                                )
                            }
                            IconButton(
                                onClick = { showAnnotationsSheet = true },
                                modifier = Modifier.testTag("epub_notes_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.EditNote,
                                    contentDescription = "Bookmarks and notes",
                                    tint = paperOnBg
                                )
                            }
                            IconButton(
                                onClick = {
                                    toggleReaderScreenOrientation(
                                        activity = context.findActivity(),
                                        isCurrentlyLandscape = isLandscape
                                    )
                                },
                                modifier = Modifier.testTag("epub_rotate_screen_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenRotation,
                                    contentDescription = stringResource(R.string.cd_rotate_screen),
                                    tint = paperOnBg
                                )
                            }
                            IconButton(
                                onClick = { showComfortSheet = true },
                                modifier = Modifier.testTag("epub_comfort_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = "Reading Comfort settings",
                                    tint = paperOnBg
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = chromeBg.copy(alpha = 0.96f)
                        )
                    )
                }

                // Auto-hiding Chapter Navigation & Reading Progress Footer
                AnimatedVisibility(
                    visible = isChromeVisible && !uiState.isLoading && uiState.errorMessage == null && chapters.isNotEmpty(),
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
                        .fillMaxWidth()
                ) {
                    Surface(
                        color = chromeBg.copy(alpha = 0.96f),
                        tonalElevation = 3.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LinearProgressIndicator(
                                progress = { bookProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { viewModel.openChapter(uiState.currentChapterIndex - 1) },
                                    enabled = uiState.currentChapterIndex > 0,
                                    modifier = Modifier.testTag("epub_prev_chapter_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Previous chapter",
                                        tint = paperOnBg
                                    )
                                }
                                Text(
                                    text = if (isOnCover) {
                                        "Cover"
                                    } else {
                                        "Chapter $contentChapterNumber of $contentChapterCount • ${(bookProgress * 100).toInt()}%"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = paperOnBg.copy(alpha = 0.85f),
                                    modifier = Modifier.testTag("epub_bottom_progress_label")
                                )
                                IconButton(
                                    onClick = { viewModel.openChapter(uiState.currentChapterIndex + 1) },
                                    enabled = uiState.currentChapterIndex < chapters.lastIndex,
                                    modifier = Modifier.testTag("epub_next_chapter_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = "Next chapter",
                                        tint = paperOnBg
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showComfortSheet) {
        ReadingComfortSheet(
            comfort = comfort,
            showEpubTypography = true,
            onSelectPaperTheme = { viewModel.readerPreferences.setPaperTheme(it) },
            onBrightnessChange = { viewModel.readerPreferences.setBrightness(it) },
            onFontSizeChange = { viewModel.readerPreferences.setEpubFontSize(it) },
            onLineHeightChange = { viewModel.readerPreferences.setEpubLineHeight(it) },
            onFontFamilyChange = { viewModel.readerPreferences.setEpubFontFamily(it) },
            onDismiss = { showComfortSheet = false }
        )
    }

    if (showAnnotationsSheet) {
        BookAnnotationsSheet(
            bookmarks = bookmarks,
            notes = notes,
            unitLabelPrefix = "Chapter",
            currentUnitIndex = uiState.currentChapterIndex,
            onJumpToUnit = { viewModel.openChapter(it) },
            onDeleteBookmark = { viewModel.deleteBookmark(it) },
            onAddNoteHighlight = { quote, note, color ->
                viewModel.addNoteHighlight(quote, note, color)
            },
            onDeleteNoteHighlight = { viewModel.deleteNoteHighlight(it) },
            onDismiss = { showAnnotationsSheet = false },
            formatUnitLabel = { idx ->
                val sec = chapters.getOrNull(idx)
                when {
                    sec?.isCover == true -> "Cover"
                    else -> {
                        val num = chapters.take(idx + 1).count { !it.isCover }.coerceAtLeast(1)
                        "Chapter $num"
                    }
                }
            }
        )
    }

    ExternalLinkConfirmSheet(
        url = pendingExternalUrl,
        onDismiss = { pendingExternalUrl = null }
    )
}
