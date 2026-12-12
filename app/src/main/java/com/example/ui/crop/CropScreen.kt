package com.example.ui.crop

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.CropPreset
import com.example.domain.model.CropScope
import com.example.domain.model.NormalizedCropRect
import com.example.ui.components.DocumentTopBar
import com.example.ui.components.SaveSplitButton
import com.example.ui.components.UnsavedChangesDialog
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class CropHandle {
    TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT,
    TOP, BOTTOM, LEFT, RIGHT, MOVE, NONE
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun CropScreen(
    viewModel: CropViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showUnsavedDialog by remember { mutableStateOf(false) }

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

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatus()
        }
    }

    Scaffold(
        topBar = {
            DocumentTopBar(
                title = "${stringResource(R.string.crop_title)} • ${uiState.displayName}",
                hasUnsavedChanges = uiState.hasUnsavedChanges,
                onBack = handleBackAttempt
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 88.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.isLoading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .align(Alignment.TopCenter)
                        .widthIn(max = 680.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Page stepper bar
                    if (uiState.pages.size > 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            IconButton(
                                onClick = { viewModel.goToPage(uiState.currentPageIndex - 1) },
                                enabled = uiState.currentPageIndex > 0
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous page")
                            }
                            Text(
                                text = "Page ${uiState.currentPageIndex + 1} of ${uiState.pages.size}",
                                style = MaterialTheme.typography.labelLarge
                            )
                            IconButton(
                                onClick = { viewModel.goToPage(uiState.currentPageIndex + 1) },
                                enabled = uiState.currentPageIndex < uiState.pages.lastIndex
                            ) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next page")
                            }
                        }
                    }

                    // Interactive 8-Handle Crop Preview
                    val pageAspect = uiState.pages.getOrNull(uiState.currentPageIndex)?.aspectRatio ?: 0.707f
                    InteractiveCropPreview(
                        bitmap = uiState.previewBitmap,
                        pageAspectRatio = pageAspect,
                        cropRect = uiState.cropRect,
                        onCropRectChange = { viewModel.updateCropRect(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                    )

                    // Presets & Apply Scope Controls Panel
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                text = "Crop Presets",
                                style = MaterialTheme.typography.titleSmall
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val presets = listOf(
                                    CropPreset.AUTO_TRIM to stringResource(R.string.crop_preset_auto),
                                    CropPreset.FULL_PAGE to stringResource(R.string.crop_preset_full),
                                    CropPreset.TRIM_6_PERCENT to stringResource(R.string.crop_preset_trim6),
                                    CropPreset.RATIO_4_3 to stringResource(R.string.crop_preset_4_3),
                                    CropPreset.RATIO_16_9 to stringResource(R.string.crop_preset_16_9)
                                )
                                presets.forEach { (preset, label) ->
                                    FilterChip(
                                        selected = uiState.selectedPreset == preset,
                                        onClick = { viewModel.applyPreset(preset) },
                                        label = { Text(label) },
                                        leadingIcon = if (preset == CropPreset.AUTO_TRIM) {
                                            { Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        modifier = Modifier.testTag("crop_preset_${preset.name.lowercase()}")
                                    )
                                }
                            }

                            Text(
                                text = "Apply Scope",
                                style = MaterialTheme.typography.titleSmall
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val scopes = listOf(
                                    CropScope.CURRENT_PAGE to stringResource(R.string.crop_scope_current),
                                    CropScope.ALL_PAGES to stringResource(R.string.crop_scope_all),
                                    CropScope.ODD_PAGES to stringResource(R.string.crop_scope_odd),
                                    CropScope.EVEN_PAGES to stringResource(R.string.crop_scope_even)
                                )
                                scopes.forEach { (scope, label) ->
                                    FilterChip(
                                        selected = uiState.scope == scope,
                                        onClick = { viewModel.selectScope(scope) },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag("crop_scope_${scope.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Strict Mobile-First Crop HorizontalFloatingToolbar: ONLY Reset + Save Split Button
            HorizontalFloatingToolbar(
                expanded = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
                    .testTag("crop_floating_toolbar")
            ) {
                TextButton(
                    onClick = { viewModel.resetCrop() },
                    enabled = uiState.hasUnsavedChanges && !uiState.isSaving,
                    modifier = Modifier.testTag("crop_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_reset))
                }
                Spacer(Modifier.width(6.dp))
                SaveSplitButton(
                    hasUnsavedChanges = uiState.hasUnsavedChanges,
                    isSaving = uiState.isSaving,
                    onSave = { viewModel.saveCrop() },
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
                viewModel.saveCrop { onBack() }
            }
        )
    }
}

@Composable
private fun InteractiveCropPreview(
    bitmap: Bitmap?,
    pageAspectRatio: Float,
    cropRect: NormalizedCropRect,
    onCropRectChange: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestCrop by rememberUpdatedState(cropRect)
    val latestOnChange by rememberUpdatedState(onCropRectChange)
    val primaryColor = MaterialTheme.colorScheme.primary
    val accentColor = MaterialTheme.colorScheme.secondary

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(pageAspectRatio.coerceIn(0.45f, 1.8f))
                .shadow(4.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White)
        ) {
            var activeHandle by remember { mutableStateOf(CropHandle.NONE) }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { start ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val r = latestCrop
                                val leftPx = r.left * w
                                val topPx = r.top * h
                                val rightPx = r.right * w
                                val bottomPx = r.bottom * h
                                val midX = (leftPx + rightPx) / 2f
                                val midY = (topPx + bottomPx) / 2f
                                val hitRadius = 44f

                                activeHandle = when {
                                    hypot(start.x - leftPx, start.y - topPx) <= hitRadius -> CropHandle.TOP_LEFT
                                    hypot(start.x - rightPx, start.y - topPx) <= hitRadius -> CropHandle.TOP_RIGHT
                                    hypot(start.x - leftPx, start.y - bottomPx) <= hitRadius -> CropHandle.BOTTOM_LEFT
                                    hypot(start.x - rightPx, start.y - bottomPx) <= hitRadius -> CropHandle.BOTTOM_RIGHT
                                    hypot(start.x - midX, start.y - topPx) <= hitRadius -> CropHandle.TOP
                                    hypot(start.x - midX, start.y - bottomPx) <= hitRadius -> CropHandle.BOTTOM
                                    hypot(start.x - leftPx, start.y - midY) <= hitRadius -> CropHandle.LEFT
                                    hypot(start.x - rightPx, start.y - midY) <= hitRadius -> CropHandle.RIGHT
                                    start.x in leftPx..rightPx && start.y in topPx..bottomPx -> CropHandle.MOVE
                                    else -> CropHandle.NONE
                                }
                            },
                            onDrag = { change, drag ->
                                if (activeHandle == CropHandle.NONE) return@detectDragGestures
                                change.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val dx = drag.x / w
                                val dy = drag.y / h
                                val r = latestCrop
                                val minSpan = 0.10f

                                val updated = when (activeHandle) {
                                    CropHandle.TOP_LEFT -> r.copy(
                                        left = (r.left + dx).coerceIn(0f, r.right - minSpan),
                                        top = (r.top + dy).coerceIn(0f, r.bottom - minSpan)
                                    )
                                    CropHandle.TOP_RIGHT -> r.copy(
                                        right = (r.right + dx).coerceIn(r.left + minSpan, 1f),
                                        top = (r.top + dy).coerceIn(0f, r.bottom - minSpan)
                                    )
                                    CropHandle.BOTTOM_LEFT -> r.copy(
                                        left = (r.left + dx).coerceIn(0f, r.right - minSpan),
                                        bottom = (r.bottom + dy).coerceIn(r.top + minSpan, 1f)
                                    )
                                    CropHandle.BOTTOM_RIGHT -> r.copy(
                                        right = (r.right + dx).coerceIn(r.left + minSpan, 1f),
                                        bottom = (r.bottom + dy).coerceIn(r.top + minSpan, 1f)
                                    )
                                    CropHandle.TOP -> r.copy(
                                        top = (r.top + dy).coerceIn(0f, r.bottom - minSpan)
                                    )
                                    CropHandle.BOTTOM -> r.copy(
                                        bottom = (r.bottom + dy).coerceIn(r.top + minSpan, 1f)
                                    )
                                    CropHandle.LEFT -> r.copy(
                                        left = (r.left + dx).coerceIn(0f, r.right - minSpan)
                                    )
                                    CropHandle.RIGHT -> r.copy(
                                        right = (r.right + dx).coerceIn(r.left + minSpan, 1f)
                                    )
                                    CropHandle.MOVE -> {
                                        val spanX = r.right - r.left
                                        val spanY = r.bottom - r.top
                                        val newLeft = (r.left + dx).coerceIn(0f, 1f - spanX)
                                        val newTop = (r.top + dy).coerceIn(0f, 1f - spanY)
                                        NormalizedCropRect(newLeft, newTop, newLeft + spanX, newTop + spanY)
                                    }
                                    CropHandle.NONE -> r
                                }
                                latestOnChange(updated)
                            },
                            onDragEnd = { activeHandle = CropHandle.NONE },
                            onDragCancel = { activeHandle = CropHandle.NONE }
                        )
                    }
            ) {
                if (bitmap != null && !bitmap.isRecycled) {
                    drawImage(
                        image = bitmap.asImageBitmap(),
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    )
                }

                val left = cropRect.left * size.width
                val top = cropRect.top * size.height
                val right = cropRect.right * size.width
                val bottom = cropRect.bottom * size.height
                val scrim = Color.Black.copy(alpha = 0.48f)

                // Darkened exterior scrim (4 regions)
                drawRect(scrim, topLeft = Offset.Zero, size = Size(size.width, top))
                drawRect(scrim, topLeft = Offset(0f, bottom), size = Size(size.width, size.height - bottom))
                drawRect(scrim, topLeft = Offset(0f, top), size = Size(left, bottom - top))
                drawRect(scrim, topLeft = Offset(right, top), size = Size(size.width - right, bottom - top))

                // Rule of thirds interior guide lines
                val cropW = right - left
                val cropH = bottom - top
                val gridColor = Color.White.copy(alpha = 0.55f)
                for (i in 1..2) {
                    drawLine(
                        color = gridColor,
                        start = Offset(left + cropW * i / 3f, top),
                        end = Offset(left + cropW * i / 3f, bottom),
                        strokeWidth = 1.dp.toPx()
                    )
                    drawLine(
                        color = gridColor,
                        start = Offset(left, top + cropH * i / 3f),
                        end = Offset(right, top + cropH * i / 3f),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // Crisp outer crop border
                drawRect(
                    color = primaryColor,
                    topLeft = Offset(left, top),
                    size = Size(cropW, cropH),
                    style = Stroke(width = 2.5.dp.toPx())
                )

                // 8 draggable handles (4 corners + 4 edge midpoints)
                val midX = (left + right) / 2f
                val midY = (top + bottom) / 2f
                val handles = listOf(
                    Offset(left, top),
                    Offset(right, top),
                    Offset(left, bottom),
                    Offset(right, bottom),
                    Offset(midX, top),
                    Offset(midX, bottom),
                    Offset(left, midY),
                    Offset(right, midY)
                )
                val handleRadius = 8.dp.toPx()
                handles.forEachIndexed { idx, center ->
                    val fill = if (idx < 4) accentColor else primaryColor
                    drawCircle(color = Color.White, radius = handleRadius + 2.dp.toPx(), center = center)
                    drawCircle(color = fill, radius = handleRadius, center = center)
                }
            }
        }
    }
}
