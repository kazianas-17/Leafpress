package com.example.ui.home

import android.graphics.Bitmap
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.pdf.PdfRenderEngine
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import com.example.domain.model.RecentFilter
import com.example.ui.components.AboutLeafpressSheet
import com.example.ui.components.DocumentTypeGlyph
import com.example.ui.components.DocumentTypeIcon
import com.example.ui.components.LeafpressAboutFooter
import com.example.ui.components.documentBadgeColorsFor
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    renderEngine: PdfRenderEngine,
    onSelectFilter: (RecentFilter) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOpenDocument: (RecentDocument) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onNavigateMerge: () -> Unit,
    onNavigateSplit: () -> Unit,
    onNavigateCombine: () -> Unit,
    onQuickOrganize: () -> Unit,
    onQuickCrop: () -> Unit,
    onPickPdf: () -> Unit,
    onPickDocx: () -> Unit,
    onPickSpreadsheet: () -> Unit = {},
    onPickPresentation: () -> Unit = {},
    onPickMultiFormat: () -> Unit = onPickDocx,
    onOpenAppearanceSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var fabMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var showAboutSheet by rememberSaveable { mutableStateOf(false) }
    var hasEntered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasEntered = true }

    val entryAlpha by animateFloatAsState(
        targetValue = if (hasEntered) 1f else 0f,
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
        label = "home_entry_alpha"
    )
    val entryTranslationY by animateDpAsState(
        targetValue = if (hasEntered) 0.dp else 12.dp,
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
        label = "home_entry_slide"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = entryAlpha
                translationY = entryTranslationY.toPx()
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Clean M3 Expressive Header: Leafpress headlineMedium + Search + Appearance Settings
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium
                    )
                },
                actions = {
                    IconButton(
                        onClick = { onToggleSearch(!uiState.isSearchActive) },
                        modifier = Modifier.testTag("home_search_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.isSearchActive) Icons.Filled.Close else Icons.Rounded.Search,
                            contentDescription = "Search documents"
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onOpenAppearanceSettings,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag("home_appearance_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = stringResource(R.string.cd_open_appearance_settings)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                windowInsets = WindowInsets(0, 0, 0, 0)
            )

            // Expandable inline search field
            AnimatedVisibility(visible = uiState.isSearchActive) {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("Search recent documents…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("home_search_input")
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 760.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Sleek "Continue Reading" Card whenever recent files exist
                val resumeDoc = uiState.continueReading
                if (resumeDoc != null && !uiState.isSearchActive) {
                    item(key = "continue_reading") {
                        ContinueReadingCard(
                            document = resumeDoc,
                            renderEngine = renderEngine,
                            onResume = { onOpenDocument(resumeDoc) }
                        )
                    }
                }

                // Compact Horizontal Quick-Action Chips Row
                item(key = "quick_action_chips") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        item {
                            QuickToolChip(
                                label = "Merge",
                                icon = Icons.Filled.MergeType,
                                onClick = onNavigateMerge,
                                tag = "home_chip_merge"
                            )
                        }
                        item {
                            QuickToolChip(
                                label = "Split",
                                icon = Icons.AutoMirrored.Filled.CallSplit,
                                onClick = onNavigateSplit,
                                tag = "home_chip_split"
                            )
                        }
                        item {
                            QuickToolChip(
                                label = "Organize",
                                icon = Icons.Filled.GridView,
                                onClick = onQuickOrganize,
                                tag = "home_chip_organize"
                            )
                        }
                        item {
                            QuickToolChip(
                                label = "Crop",
                                icon = Icons.Filled.Crop,
                                onClick = onQuickCrop,
                                tag = "home_chip_crop"
                            )
                        }
                        item {
                            QuickToolChip(
                                label = "Combine",
                                icon = Icons.Filled.Collections,
                                onClick = onNavigateCombine,
                                tag = "home_chip_combine"
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onPickDocx,
                                label = { Text("Open Word", style = MaterialTheme.typography.labelLarge) },
                                leadingIcon = {
                                    DocumentTypeGlyph(
                                        extension = "docx",
                                        tint = documentBadgeColorsFor("docx").content,
                                        size = 18.dp
                                    )
                                },
                                modifier = Modifier.testTag("home_chip_docx")
                            )
                        }
                    }
                }

                // Spacious Recent Documents Header + M3 Connected ButtonGroup Filter
                item(key = "recent_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.section_recent_files),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        RecentFilterButtonGroup(
                            selected = uiState.filter,
                            onSelect = onSelectFilter
                        )
                    }
                }

                if (uiState.documents.isEmpty()) {
                    item(key = "empty_recent") {
                        EmptyRecentCard(
                            isSearching = uiState.searchQuery.isNotBlank(),
                            onOpenPdf = onPickPdf
                        )
                    }
                } else {
                    items(
                        items = uiState.documents,
                        key = { it.id }
                    ) { doc ->
                        RecentDocumentCard(
                            doc = doc,
                            onClick = { onOpenDocument(doc) },
                            onRemove = { onRemoveRecent(doc.id) }
                        )
                    }
                }

                item(key = "home_about_footer") {
                    LeafpressAboutFooter(
                        onClick = { showAboutSheet = true },
                        tag = "home_about_footer"
                    )
                }
            }
        }

        // Expandable M3 Expressive FloatingActionButtonMenu
        FloatingActionButtonMenu(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 12.dp),
            expanded = fabMenuExpanded,
            button = {
                ToggleFloatingActionButton(
                    modifier = Modifier
                        .testTag("home_fab_menu_toggle")
                        .semantics {
                            traversalIndex = -1f
                            stateDescription = if (fabMenuExpanded) "Expanded" else "Collapsed"
                            contentDescription = "Open file menu"
                        },
                    checked = fabMenuExpanded,
                    onCheckedChange = { fabMenuExpanded = !fabMenuExpanded }
                ) {
                    val imageVector by remember {
                        derivedStateOf {
                            if (checkedProgress > 0.5f) Icons.Filled.Close else Icons.Filled.Add
                        }
                    }
                    Icon(
                        imageVector = imageVector,
                        contentDescription = stringResource(R.string.fab_open_menu),
                        modifier = Modifier.animateIcon({ checkedProgress })
                    )
                }
            }
        ) {
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onPickPdf()
                },
                icon = { DocumentTypeGlyph(extension = "pdf", size = 22.dp) },
                text = { Text(stringResource(R.string.fab_open_pdf), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_open_pdf")
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onPickDocx()
                },
                icon = { DocumentTypeGlyph(extension = "docx", size = 22.dp) },
                text = { Text(stringResource(R.string.fab_open_docx), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_open_docx")
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onPickSpreadsheet()
                },
                icon = { DocumentTypeGlyph(extension = "xlsx", size = 22.dp) },
                text = { Text(stringResource(R.string.fab_open_sheets), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_open_sheets")
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onPickPresentation()
                },
                icon = { DocumentTypeGlyph(extension = "pptx", size = 22.dp) },
                text = { Text(stringResource(R.string.fab_open_slides), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_open_slides")
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onPickMultiFormat()
                },
                icon = { DocumentTypeGlyph(extension = "epub", size = 22.dp) },
                text = { Text("Open EPUB / MD / HTML / TXT", maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_open_multi")
            )
            FloatingActionButtonMenuItem(
                onClick = {
                    fabMenuExpanded = false
                    onNavigateCombine()
                },
                icon = { Icon(Icons.Filled.Collections, contentDescription = null) },
                text = { Text(stringResource(R.string.fab_combine_images), maxLines = 1, softWrap = false) },
                modifier = Modifier.testTag("fab_menu_combine")
            )
        }
    }

    AboutLeafpressSheet(
        visible = showAboutSheet,
        onDismiss = { showAboutSheet = false }
    )
}

@Composable
private fun ContinueReadingCard(
    document: RecentDocument,
    renderEngine: PdfRenderEngine,
    onResume: () -> Unit
) {
    var thumbnail by remember(document.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(document.uriString, document.lastPageIndex) {
        if (document.type == DocumentType.PDF) {
            thumbnail = renderEngine.renderPage(
                uriString = document.uriString,
                docKey = "thumb_${document.id}",
                docVersion = 1,
                pageIndex = document.lastPageIndex.coerceIn(0, (document.pageCount - 1).coerceAtLeast(0)),
                targetWidthPx = 220
            )
        } else {
            thumbnail = null
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("continue_reading_card"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        onClick = onResume
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Document Thumbnail Preview
            val fallbackColors = documentBadgeColorsFor(document.type.toIconExtension(document.displayName))
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(100.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (thumbnail != null) Color.White
                        else fallbackColors.container
                    ),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail
                val epubCover = remember(document.coverImagePath) {
                    document.coverImagePath?.let { File(it) }?.takeIf { it.exists() }
                }
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "${document.displayName} thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (epubCover != null) {
                    AsyncImage(
                        model = epubCover,
                        contentDescription = "${document.displayName} cover",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    DocumentTypeGlyph(
                        extension = document.type.toIconExtension(document.displayName),
                        tint = fallbackColors.content,
                        size = 36.dp
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CONTINUE READING",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = document.type.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = document.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val progressText = if (document.type == DocumentType.PDF && document.pageCount > 1) {
                    "Page ${document.lastPageIndex + 1} of ${document.pageCount}"
                } else {
                    "Ready to resume"
                }
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LinearProgressIndicator(
                    progress = { document.readingProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                )

                Spacer(Modifier.height(2.dp))
                FilledTonalButton(
                    onClick = onResume,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("continue_reading_resume_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Resume")
                }
            }
        }
    }
}

@Composable
private fun QuickToolChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    tag: String
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        },
        modifier = Modifier.testTag(tag)
    )
}

@Composable
private fun RecentFilterButtonGroup(
    selected: RecentFilter,
    onSelect: (RecentFilter) -> Unit
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(RecentFilter.entries) { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                },
                modifier = Modifier
                    .testTag("filter_${filter.name.lowercase()}")
                    .semantics { role = Role.RadioButton }
            )
        }
    }
}

@Composable
private fun RecentDocumentCard(
    doc: RecentDocument,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    val isPdf = doc.type == DocumentType.PDF

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recent_doc_card_${doc.id}"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DocumentTypeIcon(
                extension = doc.type.toIconExtension(doc.displayName),
                badgeSize = 46.dp,
                cornerRadius = 14.dp,
                iconSize = 24.dp
            )

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = doc.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (doc.isDemo) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "SAMPLE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                val sizeLabel = if (doc.sizeBytes > 0L) {
                    Formatter.formatShortFileSize(context, doc.sizeBytes)
                } else {
                    "Local file"
                }
                val meta = if (isPdf) {
                    "PDF • ${doc.pageCount} ${if (doc.pageCount == 1) "page" else "pages"} • $sizeLabel"
                } else {
                    "${doc.type.name} • $sizeLabel"
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("remove_recent_${doc.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Remove ${doc.displayName} from recents",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyRecentCard(
    isSearching: Boolean,
    onOpenPdf: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        onClick = onOpenPdf
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = if (isSearching) "No matching documents" else stringResource(R.string.empty_recent_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = if (isSearching) "Try a different filename keyword." else stringResource(R.string.empty_recent_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun DocumentType.toIconExtension(displayName: String): String {
    val fromName = displayName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    if (fromName.isNotEmpty() && fromName != displayName.lowercase()) {
        return fromName
    }
    return when (this) {
        DocumentType.PDF -> "pdf"
        DocumentType.EPUB -> "epub"
        DocumentType.DOC -> "doc"
        DocumentType.DOCX -> "docx"
        DocumentType.RTF -> "rtf"
        DocumentType.ODT -> "odt"
        DocumentType.XLSX -> "xlsx"
        DocumentType.XLS -> "xls"
        DocumentType.XLSB -> "xlsb"
        DocumentType.ODS -> "ods"
        DocumentType.CSV -> "csv"
        DocumentType.TSV -> "tsv"
        DocumentType.PPTX -> "pptx"
        DocumentType.PPT -> "ppt"
        DocumentType.POTX -> "potx"
        DocumentType.PPSX -> "ppsx"
        DocumentType.MARKDOWN -> "md"
        DocumentType.HTML -> "html"
        DocumentType.TEXT -> "txt"
    }
}
