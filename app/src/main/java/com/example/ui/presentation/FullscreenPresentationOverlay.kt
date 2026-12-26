package com.example.ui.presentation

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.data.pptx.PptxLinkTarget
import com.example.ui.books.findActivity
import com.leafpress.app.engine.DeckLinkTarget
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/**
 * Fullscreen view-only Presentation Mode overlay.
 * Supports both native [DeckRenderController] (1920px PNGs with prefetch + normalized link hit-testing)
 * and fallback [SlideDisplayItem] lists when the native library is absent.
 */
@Composable
internal fun FullscreenPresentationOverlay(
    totalSlideCount: Int,
    aspectRatio: Float,
    initialSlideIndex: Int,
    deckController: DeckRenderController?,
    fallbackItems: List<SlideDisplayItem>,
    isLandscape: Boolean,
    onToggleRotate: () -> Unit,
    onExit: (lastSlideIndex: Int) -> Unit,
    onExternalLinkClick: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()

    val safeInitial = initialSlideIndex.coerceIn(0, (totalSlideCount - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { totalSlideCount }

    var hudVisible by remember { mutableStateOf(true) }

    // Immersive mode + keep screen on only; orientation lifecycle is owned by PresentationReaderScreen
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }

        if (window != null && controller != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }

        onDispose {
            if (window != null && controller != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Prefetch adjacent slides at 1920px when native Deck engine is active
    LaunchedEffect(deckController, pagerState.currentPage) {
        val dc = deckController ?: return@LaunchedEffect
        val cur = pagerState.currentPage
        listOf(cur, cur + 1, cur - 1)
            .filter { it in 0 until totalSlideCount }
            .forEach { idx ->
                launch { dc.getOrRenderSlide(idx, DECK_PRESENT_RENDER_WIDTH_PX) }
            }
    }

    BackHandler(enabled = true) {
        onExit(pagerState.currentPage)
    }

    val safeAspect = aspectRatio.takeIf { it.isFinite() && it > 0.2f && it < 5f } ?: (16f / 9f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("pptx_presentation_mode_overlay")
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { pageIdx ->
            var scale by remember(pageIdx) { mutableFloatStateOf(1f) }
            var panOffset by remember(pageIdx) { mutableStateOf(Offset.Zero) }
            var viewportSize by remember(pageIdx) { mutableStateOf(IntSize.Zero) }
            var viewportCoords by remember(pageIdx) { mutableStateOf<LayoutCoordinates?>(null) }
            var imageCoords by remember(pageIdx) { mutableStateOf<LayoutCoordinates?>(null) }
            var nativeSlide by remember(pageIdx, deckController) {
                mutableStateOf(deckController?.peekCached(pageIdx, DECK_PRESENT_RENDER_WIDTH_PX))
            }
            var nativeError by remember(pageIdx, deckController) { mutableStateOf<String?>(null) }

            val applySlideZoom: (Float, Offset, Offset) -> Unit = { targetZoom, centroid, panChange ->
                val oldZoom = scale
                val newZoom = targetZoom.coerceIn(1f, 4f)
                if (newZoom <= 1.01f) {
                    scale = 1f
                    panOffset = Offset.Zero
                } else if (viewportSize.width <= 0 || viewportSize.height <= 0) {
                    scale = newZoom
                } else {
                    val zoomRatio = newZoom / oldZoom
                    val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                    val focal = centroid - center
                    val rawX = panOffset.x * zoomRatio + focal.x * (1f - zoomRatio) + panChange.x
                    val rawY = panOffset.y * zoomRatio + focal.y * (1f - zoomRatio) + panChange.y
                    val maxX = (viewportSize.width * (newZoom - 1f)) / 2f
                    val maxY = (viewportSize.height * (newZoom - 1f)) / 2f
                    scale = newZoom
                    panOffset = Offset(
                        x = rawX.coerceIn(-maxX, maxX),
                        y = rawY.coerceIn(-maxY, maxY)
                    )
                }
            }

            LaunchedEffect(pageIdx, deckController) {
                val dc = deckController ?: return@LaunchedEffect
                if (nativeSlide == null) {
                    val res = dc.getOrRenderSlide(pageIdx, DECK_PRESENT_RENDER_WIDTH_PX)
                    res.fold(
                        onSuccess = { nativeSlide = it },
                        onFailure = { nativeError = it.message }
                    )
                }
            }

            // Reset zoom when user leaves a slide
            LaunchedEffect(pagerState.currentPage) {
                if (pagerState.currentPage != pageIdx && (scale != 1f || panOffset != Offset.Zero)) {
                    scale = 1f
                    panOffset = Offset.Zero
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .background(Color.Black)
                    .onSizeChanged { viewportSize = it }
                    .onGloballyPositioned { viewportCoords = it }
                    .pointerInput(pageIdx, totalSlideCount) {
                        detectTapGestures(
                            onDoubleTap = { tapOffset ->
                                if (scale > 1.25f) {
                                    scale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    applySlideZoom(2.2f, tapOffset, Offset.Zero)
                                }
                            },
                            onTap = { tapOffset ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                when {
                                    tapOffset.x < width / 3f -> {
                                        if (pagerState.currentPage > 0) {
                                            scope.launch {
                                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                            }
                                        }
                                    }
                                    tapOffset.x > width * (2f / 3f) -> {
                                        if (pagerState.currentPage < totalSlideCount - 1) {
                                            scope.launch {
                                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                            }
                                        }
                                    }
                                    else -> {
                                        hudVisible = !hudVisible
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(pageIdx) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2 || scale > 1.01f) {
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val hasZoom = abs(zoomChange - 1f) > 0.002f
                                    val hasPan = panChange != Offset.Zero
                                    if (centroid != Offset.Unspecified && (hasZoom || hasPan)) {
                                        applySlideZoom(scale * zoomChange, centroid, panChange)
                                        event.changes.forEach { ch ->
                                            if (ch.positionChanged()) ch.consume()
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val maxW = maxWidth
                val maxH = maxHeight
                val fitWidth = min(maxW.value, maxH.value * safeAspect).dp.coerceAtLeast(120.dp)
                val fitHeight = (fitWidth.value / safeAspect).dp.coerceAtLeast(80.dp)

                Box(
                    modifier = Modifier
                        .requiredSize(width = fitWidth, height = fitHeight)
                        .graphicsLayer {
                            translationX = panOffset.x
                            translationY = panOffset.y
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin.Center
                        }
                ) {
                    if (deckController != null) {
                        val rendered = nativeSlide
                        if (rendered != null) {
                            Image(
                                bitmap = rendered.imageBitmap,
                                contentDescription = "Slide ${pageIdx + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { imageCoords = it }
                                    .pointerInput(pageIdx, rendered.links, totalSlideCount) {
                                        detectTapGestures(
                                            onDoubleTap = { localTap ->
                                                val vp = viewportCoords
                                                val ic = imageCoords
                                                val tapInViewport = if (vp != null && vp.isAttached && ic != null && ic.isAttached) {
                                                    vp.localPositionOf(ic, localTap)
                                                } else {
                                                    Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                                                }
                                                if (scale > 1.25f) {
                                                    scale = 1f
                                                    panOffset = Offset.Zero
                                                } else {
                                                    applySlideZoom(2.2f, tapInViewport, Offset.Zero)
                                                }
                                            },
                                            onTap = { localTap ->
                                                val w = size.width.toFloat().coerceAtLeast(1f)
                                                val h = size.height.toFloat().coerceAtLeast(1f)
                                                val hit = findDeckLinkAt(
                                                    links = rendered.links,
                                                    tapX = localTap.x / w,
                                                    tapY = localTap.y / h,
                                                    touchMargin = 0.012f
                                                )
                                                if (hit != null) {
                                                    when (val target = hit.target) {
                                                        is DeckLinkTarget.Uri -> onExternalLinkClick(target.url)
                                                        is DeckLinkTarget.GoToSlide -> {
                                                            val dest = target.slideIndex.coerceIn(0, (totalSlideCount - 1).coerceAtLeast(0))
                                                            scope.launch { pagerState.animateScrollToPage(dest) }
                                                        }
                                                    }
                                                } else {
                                                    when {
                                                        localTap.x < w / 3f && pagerState.currentPage > 0 -> {
                                                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                                        }
                                                        localTap.x > w * (2f / 3f) && pagerState.currentPage < totalSlideCount - 1 -> {
                                                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                                                        }
                                                        else -> hudVisible = !hudVisible
                                                    }
                                                }
                                            }
                                        )
                                    }
                            )
                        } else if (nativeError != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF1A1C1E)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = nativeError.orEmpty(),
                                    color = Color.White.copy(alpha = 0.8f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            SlideShimmerPlaceholder(darkMode = true, modifier = Modifier.fillMaxSize())
                        }
                    } else {
                        val item = fallbackItems.getOrNull(pageIdx)
                        if (item != null) {
                            SlideDisplaySurface(
                                item = item,
                                slideWidth = fitWidth,
                                slideHeight = fitHeight,
                                scaleFactor = 1f,
                                showBorder = false,
                                elevation = 0.dp,
                                onLinkClick = { target ->
                                    when (target) {
                                        is PptxLinkTarget.External -> onExternalLinkClick(target.url)
                                        is PptxLinkTarget.Slide -> {
                                            val dest = target.slideIndex.coerceIn(0, (totalSlideCount - 1).coerceAtLeast(0))
                                            scope.launch { pagerState.animateScrollToPage(dest) }
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Minimal translucent overlay HUD (Exit, slide counter, Rotate toggle)
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f)
                ) {
                    IconButton(
                        onClick = { onExit(pagerState.currentPage) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pptx_present_exit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Exit presentation mode",
                            tint = Color.White
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.58f),
                    modifier = Modifier.testTag("pptx_present_counter_pill")
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / $totalSlideCount",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.58f)
                ) {
                    IconButton(
                        onClick = onToggleRotate,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("pptx_present_rotate_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = if (isLandscape) "Rotate to portrait" else "Rotate to landscape",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SlideShimmerPlaceholder(
    darkMode: Boolean = false,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "slide_shimmer")
    val shift by transition.animateFloat(
        initialValue = -400f,
        targetValue = 1200f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "slide_shimmer_shift"
    )
    val base = if (darkMode) Color(0xFF1F2226) else MaterialTheme.colorScheme.surfaceContainerHigh
    val highlight = if (darkMode) Color(0xFF2E333A) else MaterialTheme.colorScheme.surfaceContainerHighest
    val brush = Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(shift, 0f),
        end = Offset(shift + 380f, 220f)
    )
    Box(modifier = modifier.background(brush))
}
