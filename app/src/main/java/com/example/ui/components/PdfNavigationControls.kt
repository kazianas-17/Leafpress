package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val ForestBubbleDark = Color(0xFF0E3A26)
private val ForestBubbleLight = Color(0xFF145338)
private val ForestAccentDark = Color(0xFF7CE0A6)
private val ForestAccentLight = Color(0xFF146C3E)
private val ForestBorderDark = Color(0xFF2B6248)
private val ForestBorderLight = Color(0xFFBFD7CA)

/**
 * Right-edge drag-only vertical fast-scrub capsule handle for PDFs and PowerPoint decks.
 *
 * STRICT ANTI-ACCIDENTAL DESIGN:
 * - Auto-fades to subtle opacity (~0.22f) after ~2.5s of idle reading, waking to 1.0f while
 *   scrolling or dragging.
 * - Tapping or bumping anywhere else along the right edge track MUST NOT jump pages.
 *   Scrubbing engages ONLY when the initial touch lands directly on the capsule handle
 *   (within a ~44.dp touch target centered on the thumb's live Y position) and drags vertically.
 * - Displays a dark forest-green preview bubble (`"Page 42 / 84"` or `"Slide 11 / 18"`) beside
 *   the thumb while actively dragging.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LeafpressFastScrubHandle(
    currentIndex: Int,
    totalCount: Int,
    active: Boolean,
    isDragging: Boolean,
    onDraggingChange: (Boolean) -> Unit,
    onScrubToIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    unitLabel: String = "Page"
) {
    if (totalCount <= 1) return

    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val thumbHeightDp = 52.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
    val hitHalfHeightPx = with(density) { max(thumbHeightDp.value / 2f + 4f, 26f).dp.toPx() }

    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var lastHapticIndex by remember { mutableIntStateOf(currentIndex) }

    val latestTotalCount by rememberUpdatedState(totalCount)
    val latestCurrentIndex by rememberUpdatedState(currentIndex)
    val latestOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val latestOnScrubToIndex by rememberUpdatedState(onScrubToIndex)

    val safeIndex = currentIndex.coerceIn(0, totalCount - 1)
    val indexFraction = safeIndex.toFloat() / (totalCount - 1).coerceAtLeast(1).toFloat()
    val activeFraction = if (isDragging) dragFraction else indexFraction
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val thumbOffsetYPx = (activeFraction * usableTrackPx).roundToInt()

    val activeDisplay = if (isDragging) {
        (dragFraction * (totalCount - 1)).roundToInt().coerceIn(0, totalCount - 1) + 1
    } else {
        safeIndex + 1
    }

    val isVisible = active || isDragging
    val handleAlpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(durationMillis = if (isVisible) 160 else 280),
        label = "fast_scrub_alpha"
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 12.dp else 7.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "fast_scrub_width"
    )

    val bubbleBg = if (isDark) ForestBubbleDark else ForestBubbleLight
    val bubbleBorder = if (isDark) ForestBorderDark else ForestBubbleLight
    val thumbColor = when {
        isDragging -> if (isDark) ForestAccentDark else ForestAccentLight
        isDark -> Color(0xFFB7D6C5)
        else -> Color(0xFF285943)
    }

    val cdHandle = stringResource(R.string.cd_fast_scroll_handle)

    Box(
        modifier = modifier.fillMaxHeight(),
        contentAlignment = Alignment.TopEnd
    ) {
        // Floating dark forest-green preview bubble shown to the left of the thumb during drag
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
                color = bubbleBg,
                contentColor = Color.White,
                border = BorderStroke(1.dp, bubbleBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.testTag("leafpress_fast_scrub_bubble")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "$unitLabel $activeDisplay",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = "/ $totalCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }
        }

        // Right-edge capsule handle + non-blocking gesture detector (disabled when fully hidden)
        val interactionModifier = if (isVisible) {
            Modifier
                .semantics { contentDescription = cdHandle }
                .testTag("leafpress_fast_scrub_track")
                .pointerInput(thumbHeightPx, hitHalfHeightPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val trackH = size.height.toFloat()
                        val usable = (trackH - thumbHeightPx).coerceAtLeast(1f)
                        val curTotal = latestTotalCount
                        val curFraction = if (curTotal > 1) {
                            latestCurrentIndex.coerceIn(0, curTotal - 1).toFloat() / (curTotal - 1).toFloat()
                        } else {
                            0f
                        }
                        val thumbCenterY = curFraction * usable + thumbHeightPx / 2f

                        // STRICT ANTI-ACCIDENTAL RULE: Ignore any touch outside the thumb capsule hit box
                        if (abs(down.position.y - thumbCenterY) > hitHalfHeightPx) {
                            return@awaitEachGesture
                        }

                        var startedDrag = false
                        val startY = down.position.y
                        val slop = viewConfiguration.touchSlop * 0.35f

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break

                            if (!startedDrag && abs(change.position.y - startY) >= slop) {
                                startedDrag = true
                                dragFraction = curFraction
                                lastHapticIndex = latestCurrentIndex
                                latestOnDraggingChange(true)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            if (startedDrag) {
                                if (change.positionChanged()) change.consume()
                                val fraction = ((change.position.y - thumbHeightPx / 2f) / usable).coerceIn(0f, 1f)
                                dragFraction = fraction
                                val total = latestTotalCount
                                if (total > 1) {
                                    val target = (fraction * (total - 1)).roundToInt().coerceIn(0, total - 1)
                                    if (target != lastHapticIndex) {
                                        lastHapticIndex = target
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    latestOnScrubToIndex(target)
                                }
                            }
                        }

                        if (startedDrag) {
                            latestOnDraggingChange(false)
                        }
                    }
                }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .width(44.dp)
                .fillMaxHeight()
                .onSizeChanged { size -> trackHeightPx = size.height.toFloat() }
                .then(interactionModifier)
        ) {
            // Slim vertical capsule thumb anchored cleanly at the right edge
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
                    .padding(end = 3.dp)
                    .width(thumbWidth)
                    .height(thumbHeightDp)
                    .graphicsLayer { alpha = handleAlpha }
                    .testTag("leafpress_fast_scrub_thumb")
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
                                        if (isDragging) Color.Black.copy(alpha = 0.55f)
                                        else Color.White.copy(alpha = 0.72f)
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact elevated floating page/slide pill (`"12 / 84"`).
 * Completely ignores accidental edge touches or stray swipes; tapping opens the intentional
 * [LeafpressScrubberPopover].
 */
@Composable
fun LeafpressPagePill(
    currentNumber: Int,
    totalCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    unitLabel: String = "Page",
    testTag: String = "leafpress_page_pill"
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val borderColor = if (isDark) ForestBorderDark.copy(alpha = 0.75f) else colorScheme.outlineVariant.copy(alpha = 0.8f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics {
                contentDescription = "$unitLabel $currentNumber of $totalCount. Tap to navigate."
            }
            .testTag(testTag)
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(24.dp),
            color = colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            contentColor = colorScheme.onSurface,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 4.dp,
            shadowElevation = 4.dp
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isDark) ForestAccentDark else ForestAccentLight)
                )
                Text(
                    text = "$currentNumber / $totalCount",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Compact floating scrubber card revealed deliberately when the user taps [LeafpressPagePill].
 * Contains a custom forest-green scrubber bar, single-page `-` / `+` step buttons, a `"Go to"`
 * exact-number dialog trigger, and a collapse `×` button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LeafpressScrubberPopover(
    visible: Boolean,
    currentIndex: Int,
    totalCount: Int,
    unitLabel: String = "Page",
    onScrubToIndex: (Int) -> Unit,
    onOpenGoToDialog: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (totalCount <= 0) return

    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val accentColor = if (isDark) ForestAccentDark else ForestAccentLight
    val trackBgColor = if (isDark) Color(0xFF28352E) else Color(0xFFD5E1DA)
    val borderColor = if (isDark) ForestBorderDark else ForestBorderLight
    val thumbRingColor = if (isDark) Color(0xFF0E1F17) else Color.White

    var isScrubbingBar by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val safeIndex = currentIndex.coerceIn(0, totalCount - 1)
    val displayedIndex = if (isScrubbingBar && totalCount > 1) {
        (scrubFraction * (totalCount - 1)).roundToInt().coerceIn(0, totalCount - 1)
    } else {
        safeIndex
    }
    val barFraction = if (totalCount <= 1) {
        1f
    } else if (isScrubbingBar) {
        scrubFraction.coerceIn(0f, 1f)
    } else {
        safeIndex.toFloat() / (totalCount - 1).toFloat()
    }

    val latestTotal by rememberUpdatedState(totalCount)
    val latestOnScrub by rememberUpdatedState(onScrubToIndex)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
            scaleIn(
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                initialScale = 0.94f
            ) +
            slideInVertically(
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                initialOffsetY = { it / 2 }
            ),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
            scaleOut(
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                targetScale = 0.94f
            ) +
            slideOutVertically(
                animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                targetOffsetY = { it / 2 }
            ),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .testTag("leafpress_scrubber_popover")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Header row: active position label, Go to button, and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "$unitLabel ${displayedIndex + 1} of $totalCount",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Surface(
                            onClick = onOpenGoToDialog,
                            shape = RoundedCornerShape(999.dp),
                            color = if (isDark) ForestBubbleDark else Color(0xFFD8EBE0),
                            border = BorderStroke(1.dp, borderColor),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("leafpress_scrubber_goto_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Go to",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isDark) Color(0xFFD9F7E6) else Color(0xFF0E452B)
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("leafpress_scrubber_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close navigator",
                                tint = colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Scrubber row: `-` step button, custom forest-green track/thumb, `+` step button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            onScrubToIndex((safeIndex - 1).coerceAtLeast(0))
                        },
                        enabled = safeIndex > 0,
                        modifier = Modifier.testTag("leafpress_scrubber_prev")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Remove,
                            contentDescription = "Previous $unitLabel",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Deliberate custom-styled forest-green scrubber bar
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("leafpress_scrubber_bar")
                            .pointerInput(Unit) {
                                if (latestTotal <= 1) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val padPx = 12.dp.toPx()
                                    val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)

                                    fun seekTo(xPx: Float) {
                                        val frac = ((xPx - padPx) / usableW).coerceIn(0f, 1f)
                                        scrubFraction = frac
                                        val total = latestTotal
                                        if (total > 1) {
                                            val target = (frac * (total - 1)).roundToInt().coerceIn(0, total - 1)
                                            latestOnScrub(target)
                                        }
                                    }

                                    isScrubbingBar = true
                                    down.consume()
                                    seekTo(down.position.x)

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        if (change.positionChanged()) {
                                            change.consume()
                                            seekTo(change.position.x)
                                        }
                                    }
                                    isScrubbingBar = false
                                }
                            }
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                        ) {
                            val padPx = 12.dp.toPx()
                            val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
                            val trackH = 8.dp.toPx()
                            val centerY = size.height / 2f
                            val trackTop = centerY - trackH / 2f
                            val corner = CornerRadius(trackH / 2f, trackH / 2f)

                            // Background track
                            drawRoundRect(
                                color = trackBgColor,
                                topLeft = Offset(padPx, trackTop),
                                size = Size(usableW, trackH),
                                cornerRadius = corner
                            )

                            // Active forest-green filled bar
                            val thumbX = padPx + usableW * barFraction
                            drawRoundRect(
                                color = accentColor,
                                topLeft = Offset(padPx, trackTop),
                                size = Size((thumbX - padPx).coerceAtLeast(trackH), trackH),
                                cornerRadius = corner
                            )

                            // Clean circular thumb with contrast ring
                            val outerRadius = if (isScrubbingBar) 12.dp.toPx() else 10.dp.toPx()
                            drawCircle(
                                color = thumbRingColor,
                                radius = outerRadius,
                                center = Offset(thumbX, centerY)
                            )
                            drawCircle(
                                color = accentColor,
                                radius = outerRadius - 2.5.dp.toPx(),
                                center = Offset(thumbX, centerY)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            onScrubToIndex((safeIndex + 1).coerceAtMost(totalCount - 1))
                        },
                        enabled = safeIndex < totalCount - 1,
                        modifier = Modifier.testTag("leafpress_scrubber_next")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Next $unitLabel",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Material 3 Jump-to-Page / Jump-to-Slide dialog triggered from the scrubber popover's "Go to" button.
 */
@Composable
fun JumpToPageDialog(
    currentPageNumber: Int,
    totalPages: Int,
    onJumpToPage: (pageIndexZeroBased: Int) -> Unit,
    onDismiss: () -> Unit,
    unitLabel: String = "Page"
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

    val isSlide = unitLabel.equals("Slide", ignoreCase = true)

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
            Text(text = if (isSlide) "Go to slide" else stringResource(R.string.dialog_jump_page_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw ->
                        inputText = raw.filter { it.isDigit() }.take(6)
                    },
                    label = {
                        Text(if (isSlide) "Slide number" else stringResource(R.string.dialog_jump_page_label))
                    },
                    placeholder = { Text(currentPageNumber.toString()) },
                    supportingText = {
                        Text(
                            text = if (showError) {
                                if (isSlide) "Enter a slide between 1 and $totalPages"
                                else stringResource(R.string.dialog_jump_page_invalid, totalPages)
                            } else {
                                if (isSlide) "Enter 1 – $totalPages"
                                else stringResource(R.string.dialog_jump_page_range, totalPages)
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
