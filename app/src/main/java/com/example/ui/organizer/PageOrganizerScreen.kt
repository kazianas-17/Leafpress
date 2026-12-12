package com.example.ui.organizer

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.OrganizerPageItem
import com.example.domain.model.RecentDocument
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PageOrganizerScreen(
    viewModel: PageOrganizerViewModel,
    onBack: () -> Unit,
    onOpenExtractedDocument: (RecentDocument) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val gridState = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    var showUnsavedDialog by remember { mutableStateOf(false) }

    // Drag-to-reorder state keyed by stable immutable page.id
    var draggingPageId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val latestPages by rememberUpdatedState(uiState.pages)

    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            viewModel.saveToDeviceUri(uri)
        }
    }

    val handleBackAttempt = {
        if (uiState.hasUnsavedChanges) {
            showUnsavedDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = true) {
        handleBackAttempt()
    }

    LaunchedEffect(uiState.statusMessage, uiState.extractedDocument) {
        val msg = uiState.statusMessage
        val extracted = uiState.extractedDocument
        if (msg != null) {
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (extracted != null) "Open" else null,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed && extracted != null) {
                onOpenExtractedDocument(extracted)
            }
            viewModel.clearStatus()
            viewModel.clearExtractedDocument()
        }
    }

    Scaffold(
        topBar = {
            DocumentTopBar(
                title = if (uiState.selectedCount > 0) {
                    "${uiState.selectedCount} selected"
                } else {
                    "${stringResource(R.string.organizer_title)} • ${uiState.displayName}"
                },
                hasUnsavedChanges = uiState.hasUnsavedChanges,
                onBack = handleBackAttempt,
                actions = {
                    if (uiState.selectedCount > 0) {
                        TextButton(onClick = { viewModel.clearSelection() }) {
                            Text("Clear")
                        }
                    }
                }
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 92.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val columns = if (maxWidth >= 600.dp) 4 else 2

            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Selection batch action bar or subtle drag hint
                    AnimatedVisibility(visible = uiState.selectedCount > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { viewModel.rotateSelected(-90) },
                                    modifier = Modifier.testTag("organizer_rotate_ccw")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = stringResource(R.string.action_rotate_ccw))
                                }
                                IconButton(
                                    onClick = { viewModel.rotateSelected(90) },
                                    modifier = Modifier.testTag("organizer_rotate_cw")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = stringResource(R.string.action_rotate_cw))
                                }
                                IconButton(
                                    onClick = { viewModel.duplicateSelected() },
                                    modifier = Modifier.testTag("organizer_duplicate")
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.action_duplicate))
                                }
                                IconButton(
                                    onClick = { viewModel.extractSelected() },
                                    modifier = Modifier.testTag("organizer_extract")
                                ) {
                                    Icon(Icons.Filled.OpenInNew, contentDescription = stringResource(R.string.action_extract))
                                }
                                IconButton(
                                    onClick = { viewModel.deleteSelected() },
                                    modifier = Modifier.testTag("organizer_delete")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
                                }
                            }
                        }
                    }

                    if (uiState.selectedCount == 0) {
                        Text(
                            text = stringResource(R.string.organizer_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }

                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = 8.dp,
                            bottom = 112.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { startOffset ->
                                        val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                            startOffset.x >= info.offset.x &&
                                                startOffset.x <= info.offset.x + info.size.width &&
                                                startOffset.y >= info.offset.y &&
                                                startOffset.y <= info.offset.y + info.size.height
                                        }
                                        if (hit != null) {
                                            draggingPageId = hit.key as? String
                                            dragDelta = Offset.Zero
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        val activeId = draggingPageId ?: return@detectDragGesturesAfterLongPress
                                        change.consume()
                                        dragDelta += dragAmount

                                        val currentInfo = gridState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == activeId } ?: return@detectDragGesturesAfterLongPress

                                        val draggedCenterX = currentInfo.offset.x + currentInfo.size.width / 2f + dragDelta.x
                                        val draggedCenterY = currentInfo.offset.y + currentInfo.size.height / 2f + dragDelta.y

                                        val targetInfo = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                            info.key != activeId &&
                                                draggedCenterX >= info.offset.x &&
                                                draggedCenterX <= info.offset.x + info.size.width &&
                                                draggedCenterY >= info.offset.y &&
                                                draggedCenterY <= info.offset.y + info.size.height
                                        }
                                        if (targetInfo != null) {
                                            val fromIdx = latestPages.indexOfFirst { it.id == activeId }
                                            val toIdx = latestPages.indexOfFirst { it.id == targetInfo.key }
                                            if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                                // Compensate drag delta by cell shift so card tracks finger cleanly
                                                dragDelta -= Offset(
                                                    x = (targetInfo.offset.x - currentInfo.offset.x).toFloat(),
                                                    y = (targetInfo.offset.y - currentInfo.offset.y).toFloat()
                                                )
                                                viewModel.movePage(fromIdx, toIdx)
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        draggingPageId = null
                                        dragDelta = Offset.Zero
                                    },
                                    onDragCancel = {
                                        draggingPageId = null
                                        dragDelta = Offset.Zero
                                    }
                                )
                            }
                    ) {
                        itemsIndexed(
                            items = uiState.pages,
                            key = { _, item -> item.id }
                        ) { index, item ->
                            val isDragging = draggingPageId == item.id
                            val itemModifier = if (isDragging) {
                                Modifier
                                    .zIndex(10f)
                                    .graphicsLayer {
                                        translationX = dragDelta.x
                                        translationY = dragDelta.y
                                        scaleX = 1.04f
                                        scaleY = 1.04f
                                    }
                            } else {
                                Modifier.animateItem()
                            }

                            OrganizerPageCard(
                                displayIndex = index + 1,
                                item = item,
                                thumbnail = uiState.thumbnailsById[item.id],
                                isDragging = isDragging,
                                onToggleSelect = { viewModel.toggleSelect(item.id) },
                                onRotateRight = { viewModel.rotateSinglePage(item.id, 90) },
                                modifier = itemModifier
                            )
                        }
                    }
                }
            }

            // Floating Save Toolbar above navigationBars
            HorizontalFloatingToolbar(
                expanded = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
                    .testTag("organizer_floating_toolbar")
            ) {
                IconButton(
                    onClick = { viewModel.rotateSelected(-90) },
                    modifier = Modifier.testTag("organizer_toolbar_rotate_left")
                ) {
                    Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = stringResource(R.string.action_rotate_ccw))
                }
                IconButton(
                    onClick = { viewModel.rotateSelected(90) },
                    modifier = Modifier.testTag("organizer_toolbar_rotate_right")
                ) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = stringResource(R.string.action_rotate_cw))
                }
                Spacer(Modifier.width(4.dp))
                SaveSplitButton(
                    hasUnsavedChanges = uiState.hasUnsavedChanges,
                    isSaving = uiState.isSaving,
                    onSave = { viewModel.saveChanges() },
                    onSaveToDevice = { saveToDeviceLauncher.launch(uiState.displayName) },
                    onSaveAsCopy = { viewModel.saveAsCopy() }
                )
            }
        }
    }

    if (showUnsavedDialog) {
        UnsavedChangesDialog(
            onDiscard = {
                showUnsavedDialog = false
                onBack()
            },
            onCancel = { showUnsavedDialog = false },
            onSaveAndExit = {
                showUnsavedDialog = false
                viewModel.saveChanges { onBack() }
            }
        )
    }
}

@Composable
private fun OrganizerPageCard(
    displayIndex: Int,
    item: OrganizerPageItem,
    thumbnail: Bitmap?,
    isDragging: Boolean,
    onToggleSelect: () -> Unit,
    onRotateRight: () -> Unit,
    modifier: Modifier = Modifier
) {
    val elevation by animateDpAsState(
        targetValue = if (isDragging) 14.dp else if (item.isSelected) 4.dp else 1.dp,
        label = "OrganizerCardElevation"
    )
    val animatedRotation by animateFloatAsState(
        targetValue = item.rotationDegrees.toFloat(),
        label = "PageRotation"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("organizer_page_card_${item.id}")
            .clickable(onClick = onToggleSelect),
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.cardElevation(defaultElevation = elevation),
        border = when {
            isDragging -> BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
            item.isSelected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (item.isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        )
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                if (thumbnail != null && !thumbnail.isRecycled) {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = "Page $displayIndex preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { rotationZ = animatedRotation }
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.FileCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Selection Checkbox (top-start)
                Checkbox(
                    checked = item.isSelected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .testTag("organizer_checkbox_$displayIndex")
                )

                // Drag grip badge (top-end)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.DragIndicator,
                        contentDescription = "Drag to reorder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(4.dp)
                            .size(16.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Page $displayIndex",
                    style = MaterialTheme.typography.labelLarge
                )
                IconButton(
                    onClick = onRotateRight,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.RotateRight,
                        contentDescription = "Rotate page $displayIndex clockwise",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
