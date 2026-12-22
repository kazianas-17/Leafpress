package com.example.ui.spreadsheet

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.DocumentType
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import com.leafpress.app.engine.GridNativeBridge
import com.leafpress.app.engine.GridSheetModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max

internal data class SheetCellCoord(val row: Int, val col: Int)

@Composable
fun SpreadsheetReaderScreen(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    onBack: () -> Unit,
    extraTopBarActions: @Composable RowScope.() -> Unit = {}
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val appLooksDark = colorScheme.surface.luminance() < 0.4f || isSystemInDarkTheme()

    val sessionId = remember(uriString) { UUID.randomUUID().toString() }
    val imageCacheDir = remember(sessionId) { File(context.cacheDir, "grid_images/$sessionId") }

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var rawSheets by remember { mutableStateOf<List<GridSheetModel>>(emptyList()) }
    var preparedSheets by remember { mutableStateOf<List<PreparedGridSheet>>(emptyList()) }
    var activeSheetIndex by remember { mutableIntStateOf(0) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var selectedCell by remember { mutableStateOf<SheetCellCoord?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var scrollXPt by remember { mutableFloatStateOf(0f) }
    var scrollYPt by remember { mutableFloatStateOf(0f) }
    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    var currentPtToPx by remember { mutableFloatStateOf(1f) }

    var adaptiveDark by rememberSaveable { mutableStateOf(appLooksDark) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    var imageCache by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }

    // Clean up extracted workbook images on leave
    DisposableEffect(imageCacheDir) {
        onDispose {
            imageCache.values.forEach { bmp ->
                if (!bmp.isRecycled) runCatching { bmp.recycle() }
            }
            imageCache = emptyMap()
            runCatching { imageCacheDir.deleteRecursively() }
        }
    }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(uriString, reloadKey) {
        isLoading = true
        errorMessage = null
        imageCache.values.forEach { bmp ->
            if (!bmp.isRecycled) runCatching { bmp.recycle() }
        }
        imageCache = emptyMap()

        val result = loadWorkbookFromUri(
            context = context,
            uriString = uriString,
            displayName = displayName,
            documentType = documentType,
            imageCacheDir = imageCacheDir
        )
        result.fold(
            onSuccess = { (loaded, prepared) ->
                rawSheets = loaded
                preparedSheets = prepared
                activeSheetIndex = 0
                scrollXPt = 0f
                scrollYPt = 0f
                val firstSheet = prepared.firstOrNull()
                selectedCell = if (firstSheet != null && firstSheet.rowCount > 0 && firstSheet.colCount > 0) {
                    val (ar, ac) = firstSheet.resolveAnchor(0, 0)
                    SheetCellCoord(ar, ac)
                } else {
                    null
                }
            },
            onFailure = { err ->
                errorMessage = err.message ?: "Unable to read spreadsheet."
                rawSheets = emptyList()
                preparedSheets = emptyList()
            }
        )
        isLoading = false
    }

    val currentSheet = preparedSheets.getOrNull(activeSheetIndex)

    // Decode embedded images for the active worksheet off the main thread
    LaunchedEffect(currentSheet) {
        val sheet = currentSheet ?: return@LaunchedEffect
        val missingPaths = sheet.model.images
            .map { it.imagePath }
            .distinct()
            .filter { it !in imageCache }
        if (missingPaths.isNotEmpty()) {
            val decoded = withContext(Dispatchers.IO) {
                buildMap<String, Bitmap> {
                    for (path in missingPaths) {
                        val bmp = decodeSampledImageSafe(path)
                        if (bmp != null) put(path, bmp)
                    }
                }
            }
            if (decoded.isNotEmpty()) {
                imageCache = imageCache + decoded
            }
        }
    }

    val searchMatches by remember(currentSheet, searchQuery) {
        derivedStateOf {
            val sheet = currentSheet ?: return@derivedStateOf emptyList()
            val q = searchQuery.trim()
            if (q.isEmpty()) return@derivedStateOf emptyList()
            sheet.searchOrderCells
                .filter { it.text.contains(q, ignoreCase = true) }
                .map { SheetCellCoord(it.row, it.col) }
        }
    }
    val searchMatchesSet = remember(searchMatches) { searchMatches.toHashSet() }
    val activeSearchMatch = searchMatches.getOrNull(activeMatchIndex)

    LaunchedEffect(searchMatches, activeSheetIndex) {
        activeMatchIndex = 0
    }

    fun scrollCellIntoView(sheet: PreparedGridSheet, row: Int, col: Int) {
        val r = row.coerceIn(0, (sheet.rowCount - 1).coerceAtLeast(0))
        val c = col.coerceIn(0, (sheet.colCount - 1).coerceAtLeast(0))
        if (sheet.rowCount == 0 || sheet.colCount == 0) return

        val availWPt = if (viewportWidthPx > 0f && currentPtToPx > 0f) viewportWidthPx / currentPtToPx else 320f
        val availHPt = if (viewportHeightPx > 0f && currentPtToPx > 0f) viewportHeightPx / currentPtToPx else 420f
        val maxScrollX = max(0f, sheet.totalWidthPt - availWPt)
        val maxScrollY = max(0f, sheet.totalHeightPt - availHPt)

        val cellLeftPt = sheet.colLeft[c]
        val cellTopPt = sheet.rowTop[r]
        val targetX = (cellLeftPt - sheet.freezeWidthPt - 24f).coerceIn(0f, maxScrollX)
        val targetY = (cellTopPt - sheet.freezeHeightPt - 24f).coerceIn(0f, maxScrollY)
        if (c >= sheet.model.freezeCols) scrollXPt = targetX
        if (r >= sheet.model.freezeRows) scrollYPt = targetY
    }

    fun jumpToMatch(index: Int) {
        val sheet = currentSheet ?: return
        if (searchMatches.isEmpty()) return
        val wrapped = ((index % searchMatches.size) + searchMatches.size) % searchMatches.size
        activeMatchIndex = wrapped
        val target = searchMatches[wrapped]
        val (ar, ac) = sheet.resolveAnchor(target.row, target.col)
        selectedCell = SheetCellCoord(ar, ac)
        scrollCellIntoView(sheet, ar, ac)
    }

    fun handleInternalJump(jump: InternalCellJump) {
        val targetSheet = preparedSheets.getOrNull(jump.sheetIndex) ?: return
        activeSheetIndex = jump.sheetIndex
        val (ar, ac) = targetSheet.resolveAnchor(jump.row, jump.col)
        selectedCell = SheetCellCoord(ar, ac)
        scrollCellIntoView(targetSheet, ar, ac)
    }

    val selectedCellData = remember(currentSheet, selectedCell) {
        val coord = selectedCell ?: return@remember null
        currentSheet?.cellAt(coord.row, coord.col)
    }
    val selectedCellText = selectedCellData?.text.orEmpty()
    val selectedInternalJump = remember(selectedCellData, activeSheetIndex, rawSheets) {
        val link = selectedCellData?.hyperlink ?: return@remember null
        if (selectedCellData.hyperlinkExternal) null
        else parseInternalCellJump(link, activeSheetIndex, rawSheets)
    }
    val selectedExternalUrl = remember(selectedCellData, selectedCellText) {
        when {
            selectedCellData?.hyperlink != null && selectedCellData.hyperlinkExternal -> {
                LinkLauncher.normalizeUrl(selectedCellData.hyperlink).takeIf { LinkLauncher.isSafeExternalUrl(it) }
            }
            selectedCellData?.hyperlink != null && LinkLauncher.isSafeExternalUrl(selectedCellData.hyperlink) -> {
                LinkLauncher.normalizeUrl(selectedCellData.hyperlink)
            }
            else -> LinkLauncher.extractFirstUrl(selectedCellText)
        }
    }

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
                    actions = {
                        if (!isLoading && currentSheet != null) {
                            IconButton(
                                onClick = { adaptiveDark = !adaptiveDark },
                                modifier = Modifier.testTag("sheet_theme_mode_toggle")
                            ) {
                                Icon(
                                    imageVector = if (adaptiveDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                    contentDescription = if (adaptiveDark) "Switch to Original Paper mode" else "Switch to Adaptive Dark mode"
                                )
                            }
                            IconButton(
                                onClick = {
                                    isSearchOpen = !isSearchOpen
                                    if (!isSearchOpen) searchQuery = ""
                                },
                                modifier = Modifier.testTag("sheet_search_toggle")
                            ) {
                                Icon(
                                    imageVector = if (isSearchOpen) Icons.Filled.Close else Icons.Filled.Search,
                                    contentDescription = if (isSearchOpen) "Close search" else "Search sheet"
                                )
                            }
                            IconButton(
                                onClick = { zoomScale = (zoomScale - 0.2f).coerceAtLeast(0.5f) },
                                enabled = zoomScale > 0.51f,
                                modifier = Modifier.testTag("sheet_zoom_out")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Remove,
                                    contentDescription = "Zoom out"
                                )
                            }
                            IconButton(
                                onClick = { zoomScale = (zoomScale + 0.2f).coerceAtMost(3.0f) },
                                enabled = zoomScale < 2.99f,
                                modifier = Modifier.testTag("sheet_zoom_in")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Zoom in"
                                )
                            }
                        }
                        extraTopBarActions()
                    }
                )

                AnimatedVisibility(visible = isSearchOpen && currentSheet != null) {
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
                            placeholder = { Text("Search cells in sheet") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sheet_search_input")
                        )
                        Text(
                            text = if (searchQuery.isBlank()) ""
                            else if (searchMatches.isEmpty()) "0"
                            else "${activeMatchIndex + 1}/${searchMatches.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(
                            onClick = { jumpToMatch(activeMatchIndex - 1) },
                            enabled = searchMatches.isNotEmpty(),
                            modifier = Modifier.testTag("sheet_search_prev")
                        ) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match")
                        }
                        IconButton(
                            onClick = { jumpToMatch(activeMatchIndex + 1) },
                            enabled = searchMatches.isNotEmpty(),
                            modifier = Modifier.testTag("sheet_search_next")
                        ) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match")
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (!isLoading && preparedSheets.isNotEmpty()) {
                Surface(
                    color = colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Column {
                        HorizontalDivider(color = colorScheme.outlineVariant)
                        ScrollableTabRow(
                            selectedTabIndex = activeSheetIndex.coerceIn(0, preparedSheets.lastIndex),
                            edgePadding = 12.dp,
                            containerColor = colorScheme.surfaceContainerLow,
                            contentColor = colorScheme.primary,
                            modifier = Modifier.testTag("sheet_tabs_row")
                        ) {
                            preparedSheets.forEachIndexed { idx, sheet ->
                                Tab(
                                    selected = idx == activeSheetIndex,
                                    onClick = {
                                        activeSheetIndex = idx
                                        scrollXPt = 0f
                                        scrollYPt = 0f
                                        selectedCell = if (sheet.rowCount > 0 && sheet.colCount > 0) {
                                            val (ar, ac) = sheet.resolveAnchor(0, 0)
                                            SheetCellCoord(ar, ac)
                                        } else null
                                    },
                                    text = {
                                        Text(
                                            text = sheet.model.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag("sheet_tab_$idx")
                                )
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
                .background(colorScheme.surface)
        ) {
            when {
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
                            text = "Loading spreadsheet...",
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
                                text = "Unable to open ${documentType.name}",
                                style = MaterialTheme.typography.titleMedium,
                                color = colorScheme.onSurface,
                                textAlign = TextAlign.Center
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
                                modifier = Modifier.testTag("sheet_retry_button")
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

                currentSheet == null || (currentSheet.rowCount == 0 && currentSheet.colCount == 0) -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TableChart,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "This worksheet is empty.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // View-only Cell Inspection Bar
                        Surface(
                            color = colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val cellRefLabel = selectedCell?.let {
                                        currentSheet.cellRangeLabel(it.row, it.col)
                                    } ?: "—"
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = colorScheme.primaryContainer,
                                        modifier = Modifier.widthIn(min = 44.dp)
                                    ) {
                                        Text(
                                            text = cellRefLabel,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = colorScheme.onPrimaryContainer,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(rememberScrollState())
                                    ) {
                                        Text(
                                            text = selectedCellText.replace('\n', ' ').ifEmpty { "Select a cell to inspect" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (selectedCellText.isEmpty()) {
                                                colorScheme.onSurfaceVariant
                                            } else {
                                                colorScheme.onSurface
                                            },
                                            maxLines = 1
                                        )
                                    }
                                    if (selectedInternalJump != null) {
                                        AssistChip(
                                            onClick = { handleInternalJump(selectedInternalJump) },
                                            label = { Text("Go") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.Link,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("sheet_jump_link_chip")
                                        )
                                    } else if (selectedExternalUrl != null) {
                                        AssistChip(
                                            onClick = { pendingExternalUrl = selectedExternalUrl },
                                            label = { Text("Open Link") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            modifier = Modifier.testTag("sheet_open_link_chip")
                                        )
                                    }
                                    if (selectedCellText.isNotEmpty()) {
                                        IconButton(
                                            onClick = {
                                                LinkLauncher.copyToClipboard(
                                                    context = context,
                                                    text = selectedCellText,
                                                    toastLabel = "Cell value copied"
                                                )
                                            },
                                            modifier = Modifier.testTag("sheet_copy_cell_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ContentCopy,
                                                contentDescription = "Copy cell value",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(color = colorScheme.outlineVariant)
                            }
                        }

                        if (currentSheet.model.truncated) {
                            Surface(
                                color = colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Showing ${currentSheet.rowCount} of ${currentSheet.model.totalRows} rows for fast mobile performance.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }

                        SpreadsheetCanvasView(
                            sheet = currentSheet,
                            scrollXPt = scrollXPt,
                            scrollYPt = scrollYPt,
                            zoomScale = zoomScale,
                            adaptiveDark = adaptiveDark,
                            selectedCell = selectedCell,
                            searchMatchesSet = searchMatchesSet,
                            activeSearchMatch = activeSearchMatch,
                            imageCache = imageCache,
                            onScrollAndZoomChange = { newX, newY, newZoom ->
                                scrollXPt = newX
                                scrollYPt = newY
                                zoomScale = newZoom
                            },
                            onViewportSizeChanged = { w, h, ptToPx ->
                                if (viewportWidthPx != w) viewportWidthPx = w
                                if (viewportHeightPx != h) viewportHeightPx = h
                                if (currentPtToPx != ptToPx) currentPtToPx = ptToPx
                            },
                            onCellTap = { row, col ->
                                val clicked = SheetCellCoord(row, col)
                                val alreadySelected = selectedCell == clicked
                                selectedCell = clicked
                                val cell = currentSheet.cellAt(row, col)
                                val link = cell?.hyperlink
                                if (link != null && alreadySelected) {
                                    if (cell.hyperlinkExternal || LinkLauncher.isSafeExternalUrl(link)) {
                                        val normalized = LinkLauncher.normalizeUrl(link)
                                        if (LinkLauncher.isSafeExternalUrl(normalized)) {
                                            pendingExternalUrl = normalized
                                        }
                                    } else {
                                        parseInternalCellJump(link, activeSheetIndex, rawSheets)?.let { jump ->
                                            handleInternalJump(jump)
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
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
}

internal fun excelColumnLabel(index: Int): String {
    var n = index
    val sb = StringBuilder()
    while (n >= 0) {
        sb.append(('A' + (n % 26)))
        n = (n / 26) - 1
    }
    return sb.reverse().toString()
}

private suspend fun loadWorkbookFromUri(
    context: Context,
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    imageCacheDir: File
): Result<Pair<List<GridSheetModel>, List<PreparedGridSheet>>> = withContext(Dispatchers.IO) {
    if (!GridNativeBridge.isAvailable) {
        return@withContext Result.failure(
            IllegalStateException("Native spreadsheet engine is not bundled in this build.")
        )
    }

    val ext = displayName.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase(Locale.US)
        .takeIf { it in setOf("xlsx", "xls", "xlsb", "ods", "csv", "tsv") }
        ?: when (documentType) {
            DocumentType.XLS -> "xls"
            DocumentType.XLSB -> "xlsb"
            DocumentType.ODS -> "ods"
            DocumentType.CSV -> "csv"
            DocumentType.TSV -> "tsv"
            else -> "xlsx"
        }

    val tempDir = File(context.cacheDir, "grid_tmp").apply { mkdirs() }
    val tempFile = File(tempDir, "sheet_${System.nanoTime()}.$ext")
    try {
        val uri = Uri.parse(uriString)
        val copied = if (uri.scheme == "file" || uri.scheme == null) {
            val src = File(uri.path ?: uriString)
            if (!src.exists()) return@withContext Result.failure(IllegalArgumentException("Spreadsheet file not found."))
            src.inputStream().use { input ->
                FileOutputStream(tempFile).use { out -> input.copyTo(out) }
            }
            true
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out -> input.copyTo(out) }
                true
            } ?: false
        }
        if (!copied || tempFile.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Could not read spreadsheet file."))
        }
        val readRes = GridNativeBridge.readWorkbook(
            inputFile = tempFile,
            imageCacheDir = imageCacheDir
        )
        readRes.map { raw ->
            val prepared = raw.map { prepareGridSheet(it) }
            raw to prepared
        }
    } catch (e: Exception) {
        Result.failure(e)
    } finally {
        runCatching { tempFile.delete() }
    }
}
