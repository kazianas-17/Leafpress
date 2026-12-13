package com.example.ui.books

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsControllerCompat
import com.example.domain.model.ReaderComfortSettings
import com.example.domain.model.ReaderFontFamily
import com.example.domain.model.ReaderPaperTheme
import kotlin.math.roundToInt

/**
 * Applies the user's chosen reading brightness directly to the host Activity window while
 * the Book Reader is active, restoring system brightness cleanly on exit.
 */
@Composable
fun ApplyReadingBrightnessEffect(brightness: Float) {
    val context = LocalContext.current
    DisposableEffect(context, brightness) {
        val activity = context.findActivity()
        val window = activity?.window
        if (window != null) {
            val params = window.attributes
            params.screenBrightness = if (brightness < 0f) {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            } else {
                brightness.coerceIn(0.05f, 1f)
            }
            window.attributes = params
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                val params = w.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = params
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Synchronizes status bar and navigation bar icon contrast with the Book Reader's active
 * paper surface: dark icons for Light and Warm Sepia, light icons for Dark and Pure Black.
 * Restores the app's main Material theme contrast when leaving the Book Reader.
 */
@Composable
fun ApplyReaderSystemBarsEffect(paperTheme: ReaderPaperTheme) {
    val view = LocalView.current
    val context = LocalContext.current
    val restoreLightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f

    if (!view.isInEditMode) {
        DisposableEffect(view, context, paperTheme, restoreLightBars) {
            val window = context.findActivity()?.window
            if (window != null) {
                val controller = WindowInsetsControllerCompat(window, view)
                val useLightBars = paperTheme == ReaderPaperTheme.LIGHT ||
                    paperTheme == ReaderPaperTheme.SEPIA
                controller.isAppearanceLightStatusBars = useLightBars
                controller.isAppearanceLightNavigationBars = useLightBars
            }
            onDispose {
                val w = context.findActivity()?.window
                if (w != null) {
                    val controller = WindowInsetsControllerCompat(w, view)
                    controller.isAppearanceLightStatusBars = restoreLightBars
                    controller.isAppearanceLightNavigationBars = restoreLightBars
                }
            }
        }
    }
}

/**
 * Compact Reading Comfort bottom sheet shared by Folio's PDF and EPUB Book Readers:
 * - 4 paper themes (Light, Warm Sepia, Dark, Pure Black AMOLED)
 * - Brightness slider with Auto reset
 * - For EPUBs: font size slider, line height slider, and Serif/Sans toggle
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReadingComfortSheet(
    comfort: ReaderComfortSettings,
    showEpubTypography: Boolean,
    onSelectPaperTheme: (ReaderPaperTheme) -> Unit,
    onBrightnessChange: (Float) -> Unit,
    onFontSizeChange: (Float) -> Unit = {},
    onLineHeightChange: (Float) -> Unit = {},
    onFontFamilyChange: (ReaderFontFamily) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("reading_comfort_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Reading Comfort",
                style = MaterialTheme.typography.titleLarge
            )

            // 4 Paper Themes
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paper Surface",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PaperThemeCard(
                        theme = ReaderPaperTheme.LIGHT,
                        bgColor = Color(0xFFFCFBF8),
                        fgColor = Color(0xFF1A1E21),
                        selected = comfort.paperTheme == ReaderPaperTheme.LIGHT,
                        onClick = { onSelectPaperTheme(ReaderPaperTheme.LIGHT) },
                        modifier = Modifier.weight(1f)
                    )
                    PaperThemeCard(
                        theme = ReaderPaperTheme.SEPIA,
                        bgColor = Color(0xFFF5ECD9),
                        fgColor = Color(0xFF3B2F21),
                        selected = comfort.paperTheme == ReaderPaperTheme.SEPIA,
                        onClick = { onSelectPaperTheme(ReaderPaperTheme.SEPIA) },
                        modifier = Modifier.weight(1f)
                    )
                    PaperThemeCard(
                        theme = ReaderPaperTheme.DARK,
                        bgColor = Color(0xFF181C21),
                        fgColor = Color(0xFFE4E7EB),
                        selected = comfort.paperTheme == ReaderPaperTheme.DARK,
                        onClick = { onSelectPaperTheme(ReaderPaperTheme.DARK) },
                        modifier = Modifier.weight(1f)
                    )
                    PaperThemeCard(
                        theme = ReaderPaperTheme.PURE_BLACK,
                        bgColor = Color(0xFF000000),
                        fgColor = Color(0xFFECEFF3),
                        selected = comfort.paperTheme == ReaderPaperTheme.PURE_BLACK,
                        onClick = { onSelectPaperTheme(ReaderPaperTheme.PURE_BLACK) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Brightness Control
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Brightness",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AssistChip(
                        onClick = { onBrightnessChange(-1f) },
                        label = {
                            Text(
                                if (comfort.brightness < 0f) "Auto"
                                else "${(comfort.brightness * 100f).roundToInt()}% • Reset"
                            )
                        },
                        modifier = Modifier.testTag("comfort_brightness_auto")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.BrightnessLow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Slider(
                        value = if (comfort.brightness < 0f) 0.65f else comfort.brightness,
                        onValueChange = { onBrightnessChange(it) },
                        valueRange = 0.05f..1f,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("comfort_brightness_slider")
                    )
                    Icon(
                        imageVector = Icons.Filled.BrightnessHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (showEpubTypography) {
                // Serif / Sans Font Toggle
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Typeface",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        val families = ReaderFontFamily.entries
                        families.forEachIndexed { idx, family ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                else -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            }
                            ToggleButton(
                                checked = comfort.epubFontFamily == family,
                                onCheckedChange = { onFontFamilyChange(family) },
                                shapes = shapes,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("comfort_font_${family.name.lowercase()}")
                            ) {
                                Text(
                                    text = family.label,
                                    fontFamily = if (family == ReaderFontFamily.SERIF) {
                                        FontFamily.Serif
                                    } else {
                                        FontFamily.SansSerif
                                    }
                                )
                            }
                        }
                    }
                }

                // Font Size Slider
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Font Size",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${comfort.fontSizeSp.roundToInt()} pt",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.fontSizeSp,
                        onValueChange = onFontSizeChange,
                        valueRange = 14f..28f,
                        modifier = Modifier.testTag("comfort_font_size_slider")
                    )
                }

                // Line Height Slider
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Line Height",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format("%.2fx", comfort.lineHeightMultiplier),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.lineHeightMultiplier,
                        onValueChange = onLineHeightChange,
                        valueRange = 1.2f..2.2f,
                        modifier = Modifier.testTag("comfort_line_height_slider")
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun PaperThemeCard(
    theme: ReaderPaperTheme,
    bgColor: Color,
    fgColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(
            width = if (selected) 2.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("paper_theme_${theme.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "Aa",
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    color = fgColor
                )
            }
            Text(
                text = when (theme) {
                    ReaderPaperTheme.LIGHT -> "Light"
                    ReaderPaperTheme.SEPIA -> "Sepia"
                    ReaderPaperTheme.DARK -> "Dark"
                    ReaderPaperTheme.PURE_BLACK -> "AMOLED"
                },
                style = MaterialTheme.typography.labelSmall,
                color = fgColor.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp)
                    )
                }
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
