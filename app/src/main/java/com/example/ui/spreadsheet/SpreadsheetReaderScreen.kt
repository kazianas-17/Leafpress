package com.example.ui.spreadsheet

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.DocumentType
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.ExternalLinkConfirmSheet
import com.example.ui.components.LinkLauncher
import com.leafpress.app.engine.SpreadsheetNativeBridge
import com.leafpress.app.engine.SpreadsheetSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

private data class SheetCellCoord(val row: Int, val col: Int)

@Composable
fun SpreadsheetReaderScreen(
    uriString: String,
    displayName: String,
    documentType: DocumentType,
    onBack: () -> Unit,
    extraTopBarActions: @Composable RowScope.() -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var sheets by remember { mutableStateOf<List<SpreadsheetSheet>>(emptyList()) }
    var activeSheetIndex by remember { mutableIntStateOf(0) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var selectedCell by remember { mutableStateOf<SheetCellCoord?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIndex by remember { mutableIntStateOf(0) }
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }

    val horizontalScrollState = rememberScrollState()
    val verticalListState = rememberLazyListState()

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(uriString, reloadKey) {
        isLoading = true
        errorMessage = null
        val result = loadSpreadsheetFromUri(context, uriString, displayName, documentType)
        result.fold(
            onSuccess = { loadedSheets ->
                sheets = loadedSheets
                activeSheetIndex = 0
                selectedCell = if (loadedSheets.firstOrNull()?.rows?.isNotEmpty() == true) {
                    SheetCellCoord(0, 0)
                } else {
                    null
                }
            },
            onFailure = { err ->
                errorMessage = err.message ?: "Unable to read spreadsheet."
                sheets = emptyList()
            }
        )
        isLoading = false
    }

    val currentSheet = sheets.getOrNull(activeSheetIndex)

    val columnCount by remember(currentSheet) {
        derivedStateOf {
            val s = currentSheet ?: return@derivedStateOf 0
            maxOf(s.colCount, s.rows.maxOfOrNull { it.size } ?: 0)
        }
    }

    val columnWidthsDp = remember(currentSheet, columnCount) {
        if (currentSheet == null || columnCount <= 0) {
            emptyList()
        } else {
            val sampleRows = currentSheet.rows.take(120)
            List(columnCount) { col ->
                val headerLen = excelColumnLabel(col).length
                var maxLen = headerLen
                for (row in sampleRows) {
                    val cellLen = row.getOrNull(col)?.length ?: 0
                    if (cellLen > maxLen) maxLen = cellLen
                }
                (maxLen * 8.2f + 28f).coerceIn(84f, 240f).dp
            }
        }
    }

    val searchMatches by remember(currentSheet, searchQuery) {
        derivedStateOf {
            val q = searchQuery.trim()
            if (currentSheet == null || q.isEmpty()) return@derivedStateOf emptyList()
            val matches = mutableListOf<SheetCellCoord>()
            currentSheet.rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, cell ->
                    if (cell.contains(q, ignoreCase = true)) {
                        matches.add(SheetCellCoord(r, c))
                    }
                }
            }
            matches
        }
    }

    LaunchedEffect(searchMatches, activeSheetIndex) {
        activeMatchIndex = 0
    }

    fun jumpToMatch(index: Int) {
        if (searchMatches.isEmpty()) return
        val wrapped = ((index % searchMatches.size) + searchMatches.size) % searchMatches.size
        activeMatchIndex = wrapped
        val target = searchMatches[wrapped]
        selectedCell = target
        scope.launch {
            verticalListState.animateScrollToItem(target.row.coerceAtLeast(0))
        }
    }

    val selectedCellText = remember(currentSheet, selectedCell) {
        val coord = selectedCell ?: return@remember ""
        currentSheet?.rows?.getOrNull(coord.row)?.getOrNull(coord.col).orEmpty()
    }
    val selectedCellUrl = remember(selectedCellText) {
        LinkLauncher.extractFirstUrl(selectedCellText)
    }

    val colorScheme = MaterialTheme.colorScheme
    val rowNumberWidth = (48f * zoomScale).coerceIn(40f, 72f).dp
    val cellHeight = (38f * zoomScale).coerceIn(28f, 62f).dp
    val headerHeight = (34f * zoomScale).coerceIn(28f, 52f).dp
    val fontSizeSp = (13f * zoomScale).coerceIn(10f, 20f).sp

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
                                onClick = { zoomScale = (zoomScale - 0.15f).coerceAtLeast(0.7f) },
                                enabled = zoomScale > 0.71f,
                                modifier = Modifier.testTag("sheet_zoom_out")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Remove,
                                    contentDescription = "Zoom out"
                                )
                            }
                            IconButton(
                                onClick = { zoomScale = (zoomScale + 0.15f).coerceAtMost(1.8f) },
                                enabled = zoomScale < 1.79f,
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
            if (!isLoading && sheets.isNotEmpty()) {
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
                            selectedTabIndex = activeSheetIndex.coerceIn(0, sheets.lastIndex),
                            edgePadding = 12.dp,
                            containerColor = colorScheme.surfaceContainerLow,
                            contentColor = colorScheme.primary,
                            modifier = Modifier.testTag("sheet_tabs_row")
                        ) {
                            sheets.forEachIndexed { idx, sheet ->
                                Tab(
                                    selected = idx == activeSheetIndex,
                                    onClick = {
                                        activeSheetIndex = idx
                                        selectedCell = if (sheet.rows.isNotEmpty()) SheetCellCoord(0, 0) else null
                                        scope.launch { verticalListState.scrollToItem(0) }
                                    },
                                    text = {
                                        Text(
                                            text = sheet.name,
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

                currentSheet == null || (currentSheet.rows.isEmpty() && columnCount == 0) -> {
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
                        // Formula / selected cell preview bar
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
                                        "${excelColumnLabel(it.col)}${it.row + 1}"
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
                                    Text(
                                        text = selectedCellText.ifEmpty { "Select a cell to inspect" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (selectedCellText.isEmpty()) {
                                            colorScheme.onSurfaceVariant
                                        } else {
                                            colorScheme.onSurface
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (selectedCellUrl != null) {
                                        AssistChip(
                                            onClick = { pendingExternalUrl = selectedCellUrl },
                                            label = { Text("Open") },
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

                        if (currentSheet.truncated) {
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
                                        text = "Showing first 5,000 rows for fast mobile performance.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }

                        val matchSet = remember(searchMatches) { searchMatches.toHashSet() }
                        val activeMatch = searchMatches.getOrNull(activeMatchIndex)
                        val gridBorderColor = colorScheme.outlineVariant.copy(alpha = 0.65f)

                        // Sticky Column Header Row
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .width(rowNumberWidth)
                                    .height(headerHeight)
                                    .background(colorScheme.surfaceContainerHigh)
                                    .border(BorderStroke(0.5.dp, gridBorderColor)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "#",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(horizontalScrollState)
                            ) {
                                for (col in 0 until columnCount) {
                                    val w = (columnWidthsDp.getOrElse(col) { 100.dp } * zoomScale)
                                    Box(
                                        modifier = Modifier
                                            .width(w)
                                            .height(headerHeight)
                                            .background(colorScheme.surfaceContainerHigh)
                                            .border(BorderStroke(0.5.dp, gridBorderColor)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = excelColumnLabel(col),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = fontSizeSp
                                            ),
                                            color = if (selectedCell?.col == col) {
                                                colorScheme.primary
                                            } else {
                                                colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        // Grid Rows (synchronized horizontal scroll + sticky row numbers)
                        LazyColumn(
                            state = verticalListState,
                            contentPadding = PaddingValues(bottom = 16.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("sheet_grid_list")
                        ) {
                            itemsIndexed(
                                items = currentSheet.rows,
                                key = { rowIdx, _ -> "${activeSheetIndex}_$rowIdx" }
                            ) { rowIdx, rowData ->
                                val isStripe = rowIdx % 2 == 1
                                val rowBg = if (isStripe) {
                                    colorScheme.surfaceContainerLowest
                                } else {
                                    colorScheme.surface
                                }
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    // Sticky row index cell
                                    Box(
                                        modifier = Modifier
                                            .width(rowNumberWidth)
                                            .height(cellHeight)
                                            .background(colorScheme.surfaceContainerHigh.copy(alpha = 0.72f))
                                            .border(BorderStroke(0.5.dp, gridBorderColor)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = (rowIdx + 1).toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = (fontSizeSp.value * 0.85f).sp
                                            ),
                                            color = if (selectedCell?.row == rowIdx) {
                                                colorScheme.primary
                                            } else {
                                                colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }

                                    // Horizontally scrollable cells sharing horizontalScrollState
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(horizontalScrollState)
                                    ) {
                                        for (col in 0 until columnCount) {
                                            val coord = SheetCellCoord(rowIdx, col)
                                            val value = rowData.getOrNull(col).orEmpty()
                                            val isSelected = selectedCell == coord
                                            val isActiveMatch = activeMatch == coord
                                            val isMatch = coord in matchSet
                                            val cellHasLink = remember(value) {
                                                value.contains("http://", true) ||
                                                    value.contains("https://", true) ||
                                                    value.contains("mailto:", true) ||
                                                    value.contains("tel:", true)
                                            }
                                            val cellWidth: Dp = (columnWidthsDp.getOrElse(col) { 100.dp } * zoomScale)
                                            val bg = when {
                                                isActiveMatch -> colorScheme.tertiaryContainer
                                                isMatch -> colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                                                isSelected -> colorScheme.primaryContainer.copy(alpha = 0.65f)
                                                else -> rowBg
                                            }
                                            val borderColor = if (isSelected) colorScheme.primary else gridBorderColor
                                            val borderWidth = if (isSelected) 1.5.dp else 0.5.dp

                                            Box(
                                                modifier = Modifier
                                                    .width(cellWidth)
                                                    .height(cellHeight)
                                                    .background(bg)
                                                    .border(BorderStroke(borderWidth, borderColor))
                                                    .clickable {
                                                        selectedCell = coord
                                                    }
                                                    .padding(horizontal = 8.dp),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                Text(
                                                    text = value,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontSize = fontSizeSp,
                                                        fontWeight = if (rowIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                                        textDecoration = if (cellHasLink) TextDecoration.Underline else TextDecoration.None
                                                    ),
                                                    color = if (cellHasLink) {
                                                        colorScheme.primary
                                                    } else {
                                                        colorScheme.onSurface
                                                    },
                                                    maxLines = 1,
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

private suspend fun loadSpreadsheetFromUri(
    context: Context,
    uriString: String,
    displayName: String,
    documentType: DocumentType
): Result<List<SpreadsheetSheet>> = withContext(Dispatchers.IO) {
    if (!SpreadsheetNativeBridge.isAvailable) {
        return@withContext Result.failure(
            IllegalStateException("Native spreadsheet engine is not bundled in this build.")
        )
    }

    val ext = displayName.substringAfterLast('.', missingDelimiterValue = "")
        .lowercase(Locale.US)
        .takeIf { it in setOf("xlsx", "xls", "xlsb", "ods") }
        ?: when (documentType) {
            DocumentType.XLS -> "xls"
            DocumentType.XLSB -> "xlsb"
            DocumentType.ODS -> "ods"
            else -> "xlsx"
        }

    val tempDir = File(context.cacheDir, "sheet_tmp").apply { mkdirs() }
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
        SpreadsheetNativeBridge.readSpreadsheet(tempFile)
    } catch (e: Exception) {
        Result.failure(e)
    } finally {
        runCatching { tempFile.delete() }
    }
}
