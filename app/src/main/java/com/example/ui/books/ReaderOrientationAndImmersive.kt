package com.example.ui.books

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.domain.model.ReaderPaperTheme

/**
 * Safely unwraps any [ContextWrapper] chain to find the hosting [Activity].
 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Toggles the hosting Activity's orientation between full-screen sensor landscape and portrait.
 */
fun toggleReaderScreenOrientation(
    activity: Activity?,
    isCurrentlyLandscape: Boolean
) {
    if (activity == null) return
    activity.requestedOrientation = if (isCurrentlyLandscape) {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    } else {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
}

/**
 * Manages full-screen immersive system bar hiding (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`),
 * paper-surface contrast for status/navigation bar icons, and guaranteed orientation + system bar
 * restoration when leaving a Books Sanctuary reader (EPUB or PDF).
 */
@Composable
fun ApplyReaderImmersiveAndOrientationEffect(
    paperTheme: ReaderPaperTheme,
    isImmersiveFullScreen: Boolean
) {
    val view = LocalView.current
    val context = LocalContext.current
    val restoreLightBars by rememberUpdatedState(MaterialTheme.colorScheme.surface.luminance() > 0.5f)

    if (view.isInEditMode) return

    SideEffect {
        val window = context.findActivity()?.window ?: return@SideEffect
        val controller = WindowInsetsControllerCompat(window, view)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        val useLightBars = paperTheme == ReaderPaperTheme.LIGHT ||
            paperTheme == ReaderPaperTheme.SEPIA
        controller.isAppearanceLightStatusBars = useLightBars
        controller.isAppearanceLightNavigationBars = useLightBars

        if (isImmersiveFullScreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Restore Activity orientation and system bars ONLY when genuinely leaving the reader
    // (preserving requestedOrientation across any configuration change triggered by rotating).
    DisposableEffect(context, view) {
        onDispose {
            val activity = context.findActivity()
            if (activity != null && !activity.isChangingConfigurations) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val window = activity.window
                if (window != null) {
                    val controller = WindowInsetsControllerCompat(window, view)
                    controller.show(WindowInsetsCompat.Type.systemBars())
                    controller.isAppearanceLightStatusBars = restoreLightBars
                    controller.isAppearanceLightNavigationBars = restoreLightBars
                }
            }
        }
    }
}
