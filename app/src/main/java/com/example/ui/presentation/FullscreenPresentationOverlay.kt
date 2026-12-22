package com.example.ui.presentation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.data.pptx.PptxLinkTarget
import com.leafpress.app.engine.DeckLinkTarget
import kotlinx.coroutines.launch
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
    onExit: (lastSlideIndex: Int) -> Unit,
    onExternalLinkClick: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val safeInitial = initialSlideIndex.coerceIn(0, (totalSlideCount - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { totalSlideCount }

    var hudVisible by remember { mutableStateOf(true) }
    var isLandscape by rememberSaveable {
        mutableStateOf(configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    // Immersive mode + keep screen on, restored cleanly on exit/dispose
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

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
            activity?.requestedOrientation = prevOrientation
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
            var nativeSlide by remember(pageIdx, deckController) {
                mutableStateOf(deckController?.peekCached(pageIdx, DECK_PRESENT_RENDER_WIDTH_PX))
            }
            var nativeError by remember(pageIdx, deckController) { mutableStateOf<String?>(null) }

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
                    .background(Color.Black)
                    .pointerInput(pageIdx, totalSlideCount) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.15f) {
                                    scale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    scale = 2f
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
                    },
                contentAlignment = Alignment.Center
            ) {
                val maxW = maxWidth
                val maxH = maxHeight
                val fitWidth = min(maxW.value, maxH.value * safeAspect).dp.coerceAtLeast(120.dp)
                val fitHeight = (fitWidth.value / safeAspect).dp.coerceAtLeast(80.dp)

                val fitWidthPx = with(density) { fitWidth.toPx() }
                val fitHeightPx = with(density) { fitHeight.toPx() }

                val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                    val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                    if (newScale > 1.01f) {
                        val maxPanX = (fitWidthPx * (newScale - 1f)) * 0.5f
                        val maxPanY = (fitHeightPx * (newScale - 1f)) * 0.5f
                        panOffset = Offset(
                            x = (panOffset.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                            y = (panOffset.y + panChange.y).coerceIn(-maxPanY, maxPanY)
                        )
                    } else {
                        panOffset = Offset.Zero
                    }
                    scale = newScale
                }

                Box(
                    modifier = Modifier
                        .requiredSize(width = fitWidth, height = fitHeight)
                        .clipToBounds()
                        .transformable(
                            state = transformState,
                            canPan = { scale > 1.05f }
                        )
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = panOffset.x
                            translationY = panOffset.y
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
                                    .pointerInput(pageIdx, rendered.links, totalSlideCount) {
                                        detectTapGestures(
                                            onDoubleTap = {
                                                if (scale > 1.15f) {
                                                    scale = 1f
                                                    panOffset = Offset.Zero
                                                } else {
                                                    scale = 2f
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
                        onClick = {
                            val nextLandscape = !isLandscape
                            isLandscape = nextLandscape
                            activity?.requestedOrientation = if (nextLandscape) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                            }
                        },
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
