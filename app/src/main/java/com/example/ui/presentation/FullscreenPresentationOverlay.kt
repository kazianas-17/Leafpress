package com.example.ui.presentation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.data.pptx.PptxLinkTarget
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Fullscreen view-only Presentation Mode overlay.
 * - Pure black canvas with centered aspect-ratio-preserved slides in portrait & landscape.
 * - Immersive system bars hidden with BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE.
 * - Keeps screen awake via FLAG_KEEP_SCREEN_ON.
 * - Restores system bars, wake flag, and orientation cleanly on exit / dispose.
 * - Supports HorizontalPager swiping, tap left/right thirds for prev/next, tap center for HUD,
 *   pinch-to-zoom on active slide, double-tap zoom toggle, and quick rotate toggle in HUD.
 */
@Composable
internal fun FullscreenPresentationOverlay(
    items: List<SlideDisplayItem>,
    aspectRatio: Float,
    initialSlideIndex: Int,
    onExit: (lastSlideIndex: Int) -> Unit,
    onExternalLinkClick: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val safeInitial = initialSlideIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { items.size }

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
            val item = items[pageIdx]
            var scale by remember(pageIdx) { mutableFloatStateOf(1f) }
            var panOffset by remember(pageIdx) { mutableStateOf(Offset.Zero) }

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
                    .pointerInput(pageIdx, items.size) {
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
                                        if (pagerState.currentPage < items.size - 1) {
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
                                    val dest = target.slideIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
                                    scope.launch { pagerState.animateScrollToPage(dest) }
                                }
                            }
                        }
                    )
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
                        text = "${pagerState.currentPage + 1} / ${items.size}",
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
