package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import kotlin.math.roundToInt

/**
 * Sleek, right-edge vertical fast-scroll slider (scrubber) for long PDFs.
 *
 * - Always keeps a comfortable 48.dp touch strip active along the right edge so touching it
 *   re-summons the scrubber even after it auto-hides.
 * - Dragging immediately jumps to the mapped page index, displays a floating active page chip
 *   right next to the thumb, and provides subtle tactile ticks on page change.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PdfFastScrollbar(
    currentPageIndex: Int,
    pageCount: Int,
    visible: Boolean,
    isDragging: Boolean,
    onDraggingChange: (Boolean) -> Unit,
    onTouchEdge: () -> Unit,
    onScrubToPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (pageCount <= 1) return

    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val thumbHeightDp = 52.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }

    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var lastHapticPage by remember { mutableIntStateOf(currentPageIndex) }

    val latestPageCount by rememberUpdatedState(pageCount)
    val latestOnTouchEdge by rememberUpdatedState(onTouchEdge)
    val latestOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val latestOnScrubToPage by rememberUpdatedState(onScrubToPage)

    val pageFraction = if (pageCount > 1) {
        (currentPageIndex.toFloat() / (pageCount - 1).toFloat()).coerceIn(0f, 1f)
    } else 0f

    val activeFraction = if (isDragging) dragFraction else pageFraction
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val thumbOffsetYPx = (activeFraction * usableTrackPx).roundToInt()

    val activePageDisplay = if (isDragging) {
        (dragFraction * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1) + 1
    } else {
        (currentPageIndex + 1).coerceIn(1, pageCount)
    }

    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 12.dp else 7.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "fast_scroll_thumb_width"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        },
        label = "fast_scroll_thumb_color"
    )

    val cdHandle = stringResource(R.string.cd_fast_scroll_handle)

    Box(
        modifier = modifier.fillMaxHeight(),
        contentAlignment = Alignment.TopEnd
    ) {
        // Floating active page indicator bubble beside the thumb while actively scrubbing
        AnimatedVisibility(
            visible = isDragging,
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideInHorizontally(
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    initialOffsetX = { it / 2 }
                ),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideOutHorizontally(
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    targetOffsetX = { it / 2 }
                ),
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = 0,
                        y = (thumbOffsetYPx + (thumbHeightPx / 2f).roundToInt() - with(density) { 20.dp.roundToPx() })
                            .coerceAtLeast(0)
                    )
                }
                .padding(end = 36.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 20.dp,
                    bottomStart = 20.dp,
                    topEnd = 20.dp,
                    bottomEnd = 6.dp
                ),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.testTag("pdf_fast_scroll_bubble")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$activePageDisplay",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "/ $pageCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.76f)
                    )
                }
            }
        }

        // Right-edge 48.dp touch strip (always listening so edge touch re-summons scrubber)
        Box(
            modifier = Modifier
                .width(48.dp)
                .fillMaxHeight()
                .onSizeChanged { size -> trackHeightPx = size.height.toFloat() }
                .semantics { contentDescription = cdHandle }
                .testTag("pdf_fast_scroll_track")
                .pointerInput(thumbHeightPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        latestOnTouchEdge()

                        val trackH = size.height.toFloat()
                        val usable = (trackH - thumbHeightPx).coerceAtLeast(1f)

                        fun updateFromY(yPx: Float) {
                            val fraction = ((yPx - thumbHeightPx / 2f) / usable).coerceIn(0f, 1f)
                            dragFraction = fraction
                            val total = latestPageCount
                            if (total > 1) {
                                val target = (fraction * (total - 1)).roundToInt().coerceIn(0, total - 1)
                                if (target != lastHapticPage) {
                                    lastHapticPage = target
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                latestOnScrubToPage(target)
                            }
                        }

                        var startedDrag = false
                        val startY = down.position.y
                        val slop = viewConfiguration.touchSlop * 0.4f

                        // If thumb is already visible and touched near the rail, engage immediately on move
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                break
                            }
                            if (!startedDrag && kotlin.math.abs(change.position.y - startY) >= slop) {
                                startedDrag = true
                                latestOnDraggingChange(true)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            if (startedDrag) {
                                change.consume()
                                updateFromY(change.position.y)
                            }
                        }

                        if (startedDrag) {
                            latestOnDraggingChange(false)
                        }
                    }
                }
        ) {
            AnimatedVisibility(
                visible = visible || isDragging,
                enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                    slideInHorizontally(
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        initialOffsetX = { it }
                    ),
                exit = fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                    slideOutHorizontally(
                        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        targetOffsetX = { it }
                    ),
                modifier = Modifier.fillMaxHeight()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(48.dp)
                ) {
                    // Subtle right-edge track rail
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 8.dp)
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
                    )

                    // Draggable thumb handle
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 12.dp,
                            bottomStart = 12.dp,
                            topEnd = 4.dp,
                            bottomEnd = 4.dp
                        ),
                        color = thumbColor,
                        shadowElevation = if (isDragging) 6.dp else 2.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset { IntOffset(x = 0, y = thumbOffsetYPx) }
                            .padding(end = 4.dp)
                            .width(thumbWidth)
                            .height(thumbHeightDp)
                            .testTag("pdf_fast_scroll_thumb")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                repeat(3) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 3.dp, height = 1.5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isDragging) {
                                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                                } else {
                                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.75f)
                                                }
                                            )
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

/**
 * Interactive floating page number chip (e.g., "42 / 300") that auto-hides when reading quietly
 * and opens the Jump-to-Page dialog when long-pressed (held) or tapped.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun InteractivePageChip(
    currentPageNumber: Int,
    totalPages: Int,
    visible: Boolean,
    testTag: String,
    onOpenJumpDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val accessibilityLabel = stringResource(R.string.cd_page_chip_jump, currentPageNumber, totalPages)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.dialog_jump_page_title),
                    onLongClickLabel = stringResource(R.string.dialog_jump_page_title),
                    onClick = onOpenJumpDialog,
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onOpenJumpDialog()
                    }
                )
                .semantics { contentDescription = accessibilityLabel }
                .testTag(testTag)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp
            ) {
                Text(
                    text = "$currentPageNumber / $totalPages",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

/**
 * Material 3 Jump-to-Page dialog triggered by holding or tapping the floating page chip.
 */
@Composable
fun JumpToPageDialog(
    currentPageNumber: Int,
    totalPages: Int,
    onJumpToPage: (pageIndexZeroBased: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember(currentPageNumber) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    val parsedPage = inputText.toIntOrNull()
    val isValid = parsedPage != null && parsedPage in 1..totalPages
    val showError = inputText.isNotEmpty() && !isValid

    fun submit() {
        val target = parsedPage ?: return
        if (target in 1..totalPages) {
            onJumpToPage(target - 1)
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(text = stringResource(R.string.dialog_jump_page_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw ->
                        inputText = raw.filter { it.isDigit() }.take(6)
                    },
                    label = { Text(stringResource(R.string.dialog_jump_page_label)) },
                    placeholder = { Text(currentPageNumber.toString()) },
                    supportingText = {
                        Text(
                            text = if (showError) {
                                stringResource(R.string.dialog_jump_page_invalid, totalPages)
                            } else {
                                stringResource(R.string.dialog_jump_page_range, totalPages)
                            }
                        )
                    },
                    isError = showError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { submit() }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("jump_to_page_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = isValid,
                modifier = Modifier.testTag("jump_to_page_go_button")
            ) {
                Text(stringResource(R.string.dialog_jump_page_go))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("jump_to_page_cancel_button")
            ) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )
}
