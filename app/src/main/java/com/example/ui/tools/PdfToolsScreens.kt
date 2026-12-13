package com.example.ui.tools

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.domain.model.CombinePageSize
import com.example.domain.model.RecentDocument
import com.example.domain.model.SplitMode
import com.example.ui.components.DocumentTopBar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MergeScreen(
    uiState: ToolsUiState,
    recentPdfs: List<RecentDocument>,
    viewModel: ToolsViewModel,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = true) { onBack() }

    val pickPdfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addMergeUris(uris)
    }

    val createMergedLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.executeMerge(destinationSafUri = uri)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            DocumentTopBar(
                title = stringResource(R.string.merge_title),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        text = "Queue 2 or more PDFs, arrange their order, and join them cleanly offline.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = { pickPdfsLauncher.launch(arrayOf("application/pdf")) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("merge_add_pdfs_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.merge_add_files))
                    }
                }
            }

            if (recentPdfs.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Quick Add from Recent PDFs",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            recentPdfs.take(4).forEach { doc ->
                                AssistChip(
                                    onClick = { viewModel.addRecentToMerge(doc) },
                                    label = {
                                        Text(
                                            text = "+ ${doc.displayName}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag("merge_quick_add_${doc.id}")
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.mergeQueue.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MergeType,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text("No PDFs queued yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Pick PDFs from your device or tap a recent file chip above twice to test merging.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(uiState.mergeQueue, key = { _, item -> item.id }) { idx, item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(24.dp)
                            )
                            Icon(
                                imageVector = Icons.Filled.PictureAsPdf,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.pageCount} pages",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.moveMergeItem(idx, -1) },
                                enabled = idx > 0
                            ) {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up")
                            }
                            IconButton(
                                onClick = { viewModel.moveMergeItem(idx, 1) },
                                enabled = idx < uiState.mergeQueue.lastIndex
                            ) {
                                Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down")
                            }
                            IconButton(onClick = { viewModel.removeMergeItem(item.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove")
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = uiState.mergeOutputName,
                        onValueChange = { viewModel.setMergeOutputName(it) },
                        label = { Text("Output filename") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.executeMerge() },
                            enabled = uiState.mergeQueue.size >= 2 && !uiState.isProcessing,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("merge_execute_button")
                        ) {
                            if (uiState.isProcessing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.MergeType, contentDescription = null)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.merge_action))
                        }
                        OutlinedButton(
                            onClick = { createMergedLauncher.launch(uiState.mergeOutputName) },
                            enabled = uiState.mergeQueue.size >= 2 && !uiState.isProcessing
                        ) {
                            Text("Save to…")
                        }
                    }
                }
            }

            uiState.mergeResult?.let { doc ->
                item {
                    ResultSuccessCard(
                        title = "Merged PDF Ready",
                        document = doc,
                        onOpen = { onOpenDocument(doc) }
                    )
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SplitScreen(
    uiState: ToolsUiState,
    recentPdfs: List<RecentDocument>,
    viewModel: ToolsViewModel,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = true) { onBack() }

    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.selectSplitUri(uri)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            DocumentTopBar(
                title = stringResource(R.string.split_title),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        text = "Extract custom page ranges, split every N pages, or burst into individual pages.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

            item {
                FilledTonalButton(
                    onClick = { pickPdfLauncher.launch(arrayOf("application/pdf")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("split_pick_pdf_button")
                ) {
                    Icon(Icons.Filled.PictureAsPdf, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.split_pick_pdf))
                }
            }

            if (recentPdfs.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Or Choose a Recent PDF",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            recentPdfs.take(4).forEach { doc ->
                                FilterChip(
                                    selected = uiState.splitSource?.id == doc.id,
                                    onClick = { viewModel.selectSplitDocument(doc) },
                                    label = {
                                        Text(
                                            text = "${doc.displayName} (${doc.pageCount}p)",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag("split_recent_${doc.id}")
                                )
                            }
                        }
                    }
                }
            }

            val source = uiState.splitSource
            if (source != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Selected: ${source.displayName} (${source.pageCount} pages)",
                                style = MaterialTheme.typography.titleSmall
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = uiState.splitMode == SplitMode.CUSTOM_RANGES,
                                    onClick = { viewModel.setSplitMode(SplitMode.CUSTOM_RANGES) },
                                    label = { Text("Custom Ranges") }
                                )
                                FilterChip(
                                    selected = uiState.splitMode == SplitMode.EVERY_N_PAGES,
                                    onClick = { viewModel.setSplitMode(SplitMode.EVERY_N_PAGES) },
                                    label = { Text("Every N Pages") }
                                )
                                FilterChip(
                                    selected = uiState.splitMode == SplitMode.INDIVIDUAL_PAGES,
                                    onClick = { viewModel.setSplitMode(SplitMode.INDIVIDUAL_PAGES) },
                                    label = { Text("Individual Pages") }
                                )
                            }

                            when (uiState.splitMode) {
                                SplitMode.CUSTOM_RANGES -> {
                                    OutlinedTextField(
                                        value = uiState.splitCustomRanges,
                                        onValueChange = { viewModel.setSplitCustomRanges(it) },
                                        label = { Text("Page ranges (e.g. 1-2, 4)") },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("split_ranges_input")
                                    )
                                }
                                SplitMode.EVERY_N_PAGES -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text("Pages per file:", style = MaterialTheme.typography.bodyMedium)
                                        IconButton(
                                            onClick = { viewModel.setSplitEveryN(uiState.splitEveryN - 1) },
                                            enabled = uiState.splitEveryN > 1
                                        ) {
                                            Icon(Icons.Filled.Remove, contentDescription = "Decrease")
                                        }
                                        Text(
                                            text = "${uiState.splitEveryN}",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                        IconButton(
                                            onClick = { viewModel.setSplitEveryN(uiState.splitEveryN + 1) },
                                            enabled = uiState.splitEveryN < source.pageCount.coerceAtLeast(1)
                                        ) {
                                            Icon(Icons.Filled.Add, contentDescription = "Increase")
                                        }
                                    }
                                }
                                SplitMode.INDIVIDUAL_PAGES -> {
                                    Text(
                                        text = "Will export ${source.pageCount} separate 1-page PDF files.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Button(
                                onClick = { viewModel.executeSplit() },
                                enabled = !uiState.isProcessing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("split_execute_button")
                            ) {
                                if (uiState.isProcessing) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.split_action))
                            }
                        }
                    }
                }
            }

            if (uiState.splitResults.isNotEmpty()) {
                item {
                    Text(
                        text = "Generated Files (${uiState.splitResults.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                itemsIndexed(uiState.splitResults, key = { _, doc -> doc.id }) { _, doc ->
                    ResultSuccessCard(
                        title = "${doc.pageCount} ${if (doc.pageCount == 1) "page" else "pages"}",
                        document = doc,
                        onOpen = { onOpenDocument(doc) }
                    )
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CombineScreen(
    uiState: ToolsUiState,
    recentPdfs: List<RecentDocument>,
    viewModel: ToolsViewModel,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = true) { onBack() }

    // Zero-permission Android Photo Picker for images (Play Policy compliant)
    val pickImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addCombineImages(uris)
    }

    val pickPdfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.addCombinePdfs(uris)
    }

    val createCombinedLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) viewModel.executeCombine(destinationSafUri = uri)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            DocumentTopBar(
                title = stringResource(R.string.combine_title),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        text = "Mix photos (JPG/PNG/WebP) and PDFs into a single unified PDF with custom page sizing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            pickImagesLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("combine_add_images_button")
                    ) {
                        Icon(Icons.Filled.Image, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.combine_add_images))
                    }
                    OutlinedButton(
                        onClick = { pickPdfsLauncher.launch(arrayOf("application/pdf")) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("combine_add_pdfs_button")
                    ) {
                        Icon(Icons.Filled.PictureAsPdf, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.combine_add_pdfs))
                    }
                }
            }

            if (recentPdfs.isNotEmpty()) {
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        recentPdfs.take(3).forEach { doc ->
                            AssistChip(
                                onClick = { viewModel.addRecentPdfToCombine(doc) },
                                label = { Text("+ ${doc.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
            }

            // Page Size Selector
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Page Sizing for Images", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val sizes = listOf(
                            CombinePageSize.FIT_TO_IMAGE to "Fit to Image",
                            CombinePageSize.A4 to "A4",
                            CombinePageSize.LETTER to "Letter"
                        )
                        sizes.forEach { (size, label) ->
                            FilterChip(
                                selected = uiState.combinePageSize == size,
                                onClick = { viewModel.setCombinePageSize(size) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("combine_size_${size.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            if (uiState.combineQueue.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Collections,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text("Add images or PDFs to begin", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            } else {
                itemsIndexed(uiState.combineQueue, key = { _, item -> item.id }) { idx, item ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (item.isPdf) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PictureAsPdf,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            } else {
                                AsyncImage(
                                    model = item.uriString,
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (item.isPdf) "PDF • ${item.pageCount} pages" else "Image",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.moveCombineItem(idx, -1) },
                                enabled = idx > 0
                            ) {
                                Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up")
                            }
                            IconButton(
                                onClick = { viewModel.moveCombineItem(idx, 1) },
                                enabled = idx < uiState.combineQueue.lastIndex
                            ) {
                                Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down")
                            }
                            IconButton(onClick = { viewModel.removeCombineItem(item.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = "Remove")
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = uiState.combineOutputName,
                        onValueChange = { viewModel.setCombineOutputName(it) },
                        label = { Text("Combined PDF filename") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.executeCombine() },
                            enabled = uiState.combineQueue.isNotEmpty() && !uiState.isProcessing,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("combine_execute_button")
                        ) {
                            if (uiState.isProcessing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Collections, contentDescription = null)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.combine_action))
                        }
                        OutlinedButton(
                            onClick = { createCombinedLauncher.launch(uiState.combineOutputName) },
                            enabled = uiState.combineQueue.isNotEmpty() && !uiState.isProcessing
                        ) {
                            Text("Save to…")
                        }
                    }
                }
            }

            uiState.combineResult?.let { doc ->
                item {
                    ResultSuccessCard(
                        title = "Combined PDF Ready",
                        document = doc,
                        onOpen = { onOpenDocument(doc) }
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun ResultSuccessCard(
    title: String,
    document: RecentDocument,
    onOpen: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        onClick = onOpen
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = document.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onOpen) {
                Text("Open")
            }
        }
    }
}
