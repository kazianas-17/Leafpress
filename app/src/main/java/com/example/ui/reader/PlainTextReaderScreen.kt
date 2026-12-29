package com.example.ui.reader

import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.docx.UniversalDocumentHtmlConverter
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.TxtFontFamily
import com.example.ui.components.DocumentTopBar
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.roundToInt

private const val TXT_LINES_PER_CHUNK = 60
private const val TXT_CHUNK_CACHE_SIZE = 48
private const val TXT_MAX_SEARCH_RESULTS = 200

/**
 * Memory-safe offline Plain Text (.txt) reader powered by the Rust indexed chunk engine
 * ([WordNativeBridge.indexTextFile], [WordNativeBridge.readTextChunk], [WordNativeBridge.searchTextFile]).
 *
 * Uses a streaming byte-offset fallback when the native `.so` is not bundled so large files
 * are never read entirely into RAM.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlainTextReaderScreen(
    uriString: String,
    displayName: String,
    universalConverter: UniversalDocumentHtmlConverter,
    readerPreferencesRepository: ReaderPreferencesRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val comfort by readerPreferencesRepository.settings.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val horizontalScrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    var tempFile by remember { mutableStateOf<File?>(null) }
    var fileIndex by remember { mutableStateOf<WordNativeBridge.TextFileIndex?>(null) }
    var usedNativeEngine by remember { mutableStateOf(false) }

    val chunkCache = remember(tempFile) { LruCache<Int, String>(TXT_CHUNK_CACHE_SIZE) }
    var chunkVersion by remember(tempFile) { mutableIntStateOf(0) }

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var wrapLines by remember { mutableStateOf(true) }

    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchMatches by remember { mutableStateOf<List<WordNativeBridge.TextSearchMatch>>(emptyList()) }
    var activeMatchCursor by remember { mutableIntStateOf(0) }

    BackHandler(enabled = true) {
        if (isSearchOpen) {
            isSearchOpen = false
            searchQuery = ""
            searchMatches = emptyList()
        } else {
            onBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            tempFile?.delete()
            tempFile = null
        }
    }

    LaunchedEffect(uriString) {
        isLoading = true
        errorMessage = null
        fileIndex = null
        searchMatches = emptyList()
        activeMatchCursor = 0
        try {
            val localFile = withContext(Dispatchers.IO) {
                tempFile?.delete()
                copyUriToPrivateTempFile(context, Uri.parse(uriString), "txt_tmp", ".txt")
            } ?: throw IllegalStateException("Could not open text file stream.")

            tempFile = localFile
            chunkCache.evictAll()

            val nativeResult = if (WordNativeBridge.isAvailable) {
                WordNativeBridge.indexTextFile(localFile, linesPerChunk = TXT_LINES_PER_CHUNK)
            } else {
                Result.failure(IllegalStateException("Native engine unavailable"))
            }

            val index = nativeResult.getOrNull()
            if (index != null) {
                usedNativeEngine = true
                fileIndex = index
            } else {
                usedNativeEngine = false
                fileIndex = withContext(Dispatchers.IO) {
                    buildStreamingTextIndex(localFile, TXT_LINES_PER_CHUNK)
                }
            }
            isLoading = false
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not open text file: ${e.message ?: "Unknown error"}"
        }
    }

    LaunchedEffect(tempFile, searchQuery, isSearchOpen, usedNativeEngine) {
        val file = tempFile
        val query = searchQuery.trim()
        if (!isSearchOpen || file == null || query.isEmpty()) {
            searchMatches = emptyList()
            activeMatchCursor = 0
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        delay(250L)
        val results = if (usedNativeEngine && WordNativeBridge.isAvailable) {
            WordNativeBridge.searchTextFile(
                inputFile = file,
                query = query,
                linesPerChunk = TXT_LINES_PER_CHUNK,
                maxResults = TXT_MAX_SEARCH_RESULTS
            )
        } else {
            withContext(Dispatchers.IO) {
                searchTextFileStreaming(file, query, TXT_LINES_PER_CHUNK, TXT_MAX_SEARCH_RESULTS)
            }
        }
        searchMatches = results
        activeMatchCursor = 0
        isSearching = false
        val firstMatch = results.firstOrNull()
        if (firstMatch != null) {
            listState.animateScrollToItem(firstMatch.chunkIndex.coerceAtLeast(0))
        }
    }

    LaunchedEffect(isLoading, autoHideTrigger, showTypographySheet, isSearchOpen) {
        if (!isLoading && errorMessage == null && isTopBarVisible && !showTypographySheet && !isSearchOpen) {
            delay(2500L)
            if (!showTypographySheet && !isSearchOpen) isTopBarVisible = false
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -14f && isTopBarVisible && !isSearchOpen) {
                    isTopBarVisible = false
                } else if (available.y > 14f && !isTopBarVisible) {
                    isTopBarVisible = true
                    autoHideTrigger++
                }
                return Offset.Zero
            }
        }
    }

    val activeFontFamily = when (comfort.txtFontFamily) {
        TxtFontFamily.SANS -> FontFamily.SansSerif
        TxtFontFamily.SERIF -> FontFamily.Serif
        TxtFontFamily.MONOSPACE -> FontFamily.Monospace
    }

    val highlightBg = if (isDark) Color(0xFF6B5313) else Color(0xFFFFE58F)
    val activeHighlightBg = if (isDark) Color(0xFFB57C0F) else Color(0xFFFFB74D)
    val highlightFg = if (isDark) Color(0xFFFFF8E1) else Color(0xFF1D1A0E)
    val activeQuery = if (isSearchOpen) searchQuery.trim() else ""
    val activeMatchChunk = searchMatches.getOrNull(activeMatchCursor)?.chunkIndex

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colorScheme.surface)
                .padding(innerPadding)
                .nestedScroll(nestedScrollConnection)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                errorMessage != null -> {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                else -> {
                    val index = fileIndex
                    val file = tempFile
                    if (index == null || index.chunkCount <= 0 || file == null) {
                        Text(
                            text = "(Empty file)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    } else {
                        val topPad = if (isSearchOpen) 168.dp else 98.dp
                        SelectionContainer {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .align(Alignment.TopCenter)
                                    .widthIn(max = if (wrapLines) 780.dp else 1400.dp)
                                    .statusBarsPadding()
                                    .pointerInput(isSearchOpen) {
                                        detectTapGestures(
                                            onTap = {
                                                if (!isSearchOpen) {
                                                    isTopBarVisible = !isTopBarVisible
                                                    if (isTopBarVisible) autoHideTrigger++
                                                }
                                            }
                                        )
                                    }
                                    .testTag("plain_text_reader_list"),
                                contentPadding = PaddingValues(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = topPad,
                                    bottom = 96.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                items(count = index.chunkCount, key = { it }) { chunkIdx ->
                                    val cached = remember(chunkIdx, chunkVersion, tempFile) {
                                        chunkCache.get(chunkIdx)
                                    }

                                    LaunchedEffect(chunkIdx, file, index, usedNativeEngine) {
                                        if (chunkCache.get(chunkIdx) == null &&
                                            chunkIdx + 1 < index.offsets.size
                                        ) {
                                            val start = index.offsets[chunkIdx]
                                            val end = index.offsets[chunkIdx + 1]
                                            val loaded = if (usedNativeEngine && WordNativeBridge.isAvailable) {
                                                WordNativeBridge.readTextChunk(file, start, end)
                                            } else {
                                                withContext(Dispatchers.IO) {
                                                    readChunkFromRandomAccessFile(file, start, end)
                                                }
                                            }
                                            val normalized = loaded.trimEnd('\r', '\n')
                                            chunkCache.put(chunkIdx, normalized)
                                            chunkVersion++
                                        }
                                    }

                                    val rawChunk = cached ?: ""
                                    val chunkHighlightBg = if (activeMatchChunk == chunkIdx) {
                                        activeHighlightBg
                                    } else {
                                        highlightBg
                                    }
                                    val displayText = remember(rawChunk, activeQuery, chunkHighlightBg, highlightFg) {
                                        highlightQueryOccurrences(
                                            text = rawChunk,
                                            query = activeQuery,
                                            highlightBg = chunkHighlightBg,
                                            highlightFg = highlightFg
                                        )
                                    }

                                    val textModifier = if (wrapLines) {
                                        Modifier.fillMaxWidth()
                                    } else {
                                        Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(horizontalScrollState)
                                    }

                                    Text(
                                        text = if (cached == null) AnnotatedString("…") else displayText,
                                        fontFamily = activeFontFamily,
                                        fontSize = comfort.txtFontSizeSp.sp,
                                        lineHeight = (comfort.txtFontSizeSp * comfort.txtLineHeightMultiplier).sp,
                                        softWrap = wrapLines,
                                        color = if (cached == null) colorScheme.outlineVariant else colorScheme.onSurface,
                                        modifier = textModifier
                                    )
                                }
                            }
                        }
                    }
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
                            IconButton(
                                onClick = {
                                    isSearchOpen = !isSearchOpen
                                    if (!isSearchOpen) {
                                        searchQuery = ""
                                        searchMatches = emptyList()
                                    }
                                    autoHideTrigger++
                                },
                                enabled = !isLoading && errorMessage == null,
                                modifier = Modifier.testTag("txt_search_toggle_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search text"
                                )
                            }
                            IconButton(
                                onClick = { showTypographySheet = true },
                                modifier = Modifier.testTag("txt_typography_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = "Text appearance"
                                )
                            }
                        }
                    )

                    val idxInfo = fileIndex
                    if (!isLoading && errorMessage == null && idxInfo != null) {
                        Surface(
                            color = colorScheme.surface.copy(alpha = 0.92f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatFileSize(idxInfo.fileSize)} • ${formatCount(idxInfo.totalLines)} lines",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("txt_file_stats")
                                )
                                Text(
                                    text = if (wrapLines) "Wrap on" else "Wrap off",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.primary
                                )
                            }
                        }
                    }

                    if (isSearchOpen) {
                        Surface(
                            tonalElevation = 3.dp,
                            color = colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .testTag("txt_search_bar")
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
                                    placeholder = { Text("Search file…") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("txt_search_input")
                                )
                                if (searchQuery.isNotBlank()) {
                                    Text(
                                        text = when {
                                            isSearching -> "…"
                                            searchMatches.isEmpty() -> "0 / 0"
                                            else -> "${activeMatchCursor + 1} / ${searchMatches.size}"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .testTag("txt_search_count")
                                    )
                                    IconButton(
                                        onClick = {
                                            if (searchMatches.isNotEmpty()) {
                                                val prev = (activeMatchCursor - 1 + searchMatches.size) % searchMatches.size
                                                activeMatchCursor = prev
                                                scope.launch {
                                                    listState.animateScrollToItem(searchMatches[prev].chunkIndex.coerceAtLeast(0))
                                                }
                                            }
                                        },
                                        enabled = searchMatches.isNotEmpty(),
                                        modifier = Modifier.testTag("txt_search_prev")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = "Previous match"
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (searchMatches.isNotEmpty()) {
                                                val next = (activeMatchCursor + 1) % searchMatches.size
                                                activeMatchCursor = next
                                                scope.launch {
                                                    listState.animateScrollToItem(searchMatches[next].chunkIndex.coerceAtLeast(0))
                                                }
                                            }
                                        },
                                        enabled = searchMatches.isNotEmpty(),
                                        modifier = Modifier.testTag("txt_search_next")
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
                                        searchMatches = emptyList()
                                    },
                                    modifier = Modifier.testTag("txt_search_close")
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

    if (showTypographySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTypographySheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Text Reading Settings",
                    style = MaterialTheme.typography.titleLarge
                )

                // Font Family Selector (Sans / Serif / Monospace)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Font Style",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        val families = TxtFontFamily.entries
                        families.forEachIndexed { idx, family ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                families.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = comfort.txtFontFamily == family,
                                onCheckedChange = { readerPreferencesRepository.setTxtFontFamily(family) },
                                shapes = shapes,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("txt_font_${family.name.lowercase()}")
                            ) {
                                Text(family.label)
                            }
                        }
                    }
                }

                // Font Size Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Font Size",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${comfort.txtFontSizeSp.roundToInt()} sp",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.txtFontSizeSp,
                        onValueChange = { readerPreferencesRepository.setTxtFontSize(it) },
                        valueRange = 12f..28f,
                        modifier = Modifier.testTag("txt_font_size_slider")
                    )
                }

                // Line Spacing Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Line Spacing",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fx", comfort.txtLineHeightMultiplier),
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.txtLineHeightMultiplier,
                        onValueChange = { readerPreferencesRepository.setTxtLineHeight(it) },
                        valueRange = 1.15f..2.2f,
                        modifier = Modifier.testTag("txt_line_spacing_slider")
                    )
                }

                // Line Wrap Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Wrap Long Lines",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "Turn off to scroll wide logs and code horizontally",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = wrapLines,
                        onCheckedChange = { wrapLines = it },
                        modifier = Modifier.testTag("txt_line_wrap_switch")
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private fun highlightQueryOccurrences(
    text: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color
): AnnotatedString {
    if (query.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var idx = 0
        while (idx < text.length) {
            val found = text.indexOf(query, startIndex = idx, ignoreCase = true)
            if (found < 0) break
            addStyle(
                style = SpanStyle(background = highlightBg, color = highlightFg),
                start = found,
                end = (found + query.length).coerceAtMost(text.length)
            )
            idx = found + query.length.coerceAtLeast(1)
        }
    }
}

private fun buildStreamingTextIndex(file: File, linesPerChunk: Int): WordNativeBridge.TextFileIndex {
    val fileSize = file.length()
    if (fileSize <= 0L) {
        return WordNativeBridge.TextFileIndex(
            fileSize = 0L,
            totalLines = 0L,
            chunkCount = 0,
            offsets = longArrayOf(0L)
        )
    }
    val offsets = mutableListOf(0L)
    var bytePos = 0L
    var lineCount = 0L
    var linesInCurrentChunk = 0
    BufferedInputStream(FileInputStream(file), 32 * 1024).use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            for (i in 0 until read) {
                bytePos++
                if (buffer[i] == '\n'.code.toByte()) {
                    lineCount++
                    linesInCurrentChunk++
                    if (linesInCurrentChunk >= linesPerChunk && bytePos < fileSize) {
                        offsets.add(bytePos)
                        linesInCurrentChunk = 0
                    }
                }
            }
        }
    }
    if (lineCount == 0L || linesInCurrentChunk > 0) {
        lineCount++
    }
    if (offsets.last() < fileSize) {
        offsets.add(fileSize)
    }
    val chunkCount = (offsets.size - 1).coerceAtLeast(0)
    return WordNativeBridge.TextFileIndex(
        fileSize = fileSize,
        totalLines = lineCount,
        chunkCount = chunkCount,
        offsets = offsets.toLongArray()
    )
}

private fun readChunkFromRandomAccessFile(file: File, start: Long, end: Long): String {
    val safeStart = start.coerceAtLeast(0L)
    val safeEnd = end.coerceAtLeast(safeStart)
    val lenLong = safeEnd - safeStart
    if (lenLong <= 0L) return ""
    val cappedLen = lenLong.coerceAtMost(2 * 1024 * 1024L).toInt()
    val bytes = ByteArray(cappedLen)
    return RandomAccessFile(file, "r").use { raf ->
        raf.seek(safeStart)
        var totalRead = 0
        while (totalRead < cappedLen) {
            val r = raf.read(bytes, totalRead, cappedLen - totalRead)
            if (r <= 0) break
            totalRead += r
        }
        String(bytes, 0, totalRead, Charsets.UTF_8)
    }
}

private fun searchTextFileStreaming(
    file: File,
    query: String,
    linesPerChunk: Int,
    maxResults: Int
): List<WordNativeBridge.TextSearchMatch> {
    val results = mutableListOf<WordNativeBridge.TextSearchMatch>()
    val needle = query.lowercase(Locale.US)
    var lineNumber = 0
    BufferedReader(InputStreamReader(BufferedInputStream(FileInputStream(file), 32 * 1024), Charsets.UTF_8)).use { reader ->
        while (results.size < maxResults) {
            val line = reader.readLine() ?: break
            lineNumber++
            if (line.lowercase(Locale.US).contains(needle)) {
                val chunkIdx = ((lineNumber - 1) / linesPerChunk).coerceAtLeast(0)
                results.add(
                    WordNativeBridge.TextSearchMatch(
                        chunkIndex = chunkIdx,
                        lineNumber = lineNumber,
                        preview = line.trim().take(120)
                    )
                )
            }
        }
    }
    return results
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

private fun formatCount(count: Long): String {
    return String.format(Locale.US, "%,d", count)
}
