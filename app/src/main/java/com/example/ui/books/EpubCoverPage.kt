package com.example.ui.books

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.ReaderPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Native Jetpack Compose EPUB Cover Page rendered directly in the active Reading Comfort
 * paper theme (Light, Warm Sepia, Dark, or Pure Black).
 *
 * - Decodes the extracted cover file on Dispatchers.IO downsampled safely to <= 1600px on the longest edge.
 * - Falls back to a refined typographic cover card (never blank) if no decodable bitmap exists.
 * - Supports ripple-free single-tap chrome toggling.
 */
@Composable
fun EpubCoverPage(
    coverFilePath: String?,
    title: String,
    author: String?,
    paperTheme: ReaderPaperTheme,
    paperBg: Color,
    paperOnBg: Color,
    onSingleTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    var coverBitmap by remember(coverFilePath) { mutableStateOf<ImageBitmap?>(null) }
    var isDecoding by remember(coverFilePath) { mutableStateOf(!coverFilePath.isNullOrBlank()) }

    LaunchedEffect(coverFilePath) {
        if (coverFilePath.isNullOrBlank()) {
            coverBitmap = null
            isDecoding = false
            return@LaunchedEffect
        }
        isDecoding = true
        coverBitmap = decodeSampledCoverBitmap(coverFilePath, maxEdgePx = 1600)
        isDecoding = false
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(paperBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onSingleTap() })
            }
            .padding(24.dp)
            .testTag("epub_native_cover_page"),
        contentAlignment = Alignment.Center
    ) {
        val decoded = coverBitmap
        when {
            decoded != null -> {
                val naturalAspect = (decoded.width.toFloat() / decoded.height.toFloat())
                    .coerceIn(0.45f, 1.85f)
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                    val fitWidth: Dp
                    val fitHeight: Dp
                    if (containerAspect > naturalAspect) {
                        fitHeight = maxHeight
                        fitWidth = maxHeight * naturalAspect
                    } else {
                        fitWidth = maxWidth
                        fitHeight = maxWidth / naturalAspect
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        shadowElevation = 12.dp,
                        color = Color.Transparent,
                        modifier = Modifier
                            .width(fitWidth)
                            .height(fitHeight)
                    ) {
                        Image(
                            bitmap = decoded,
                            contentDescription = "Book Cover",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .testTag("epub_cover_image")
                        )
                    }
                }
            }

            isDecoding -> {
                CircularProgressIndicator(
                    color = paperOnBg.copy(alpha = 0.6f),
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(32.dp)
                )
            }

            else -> {
                TypographicCoverCard(
                    title = title,
                    author = author,
                    paperTheme = paperTheme,
                    modifier = Modifier.testTag("epub_typographic_cover_fallback")
                )
            }
        }
    }
}

@Composable
private fun TypographicCoverCard(
    title: String,
    author: String?,
    paperTheme: ReaderPaperTheme,
    modifier: Modifier = Modifier
) {
    val (cardBg, spineBg, accentColor, textColor, mutedColor, borderColor) = when (paperTheme) {
        ReaderPaperTheme.LIGHT -> CoverPalette(
            cardBg = Color(0xFFF6F2E9),
            spineBg = Color(0xFF1A4B5C),
            accentColor = Color(0xFF145369),
            textColor = Color(0xFF1A1E21),
            mutedColor = Color(0xFF535D63),
            borderColor = Color(0xFFD8D0C1)
        )
        ReaderPaperTheme.SEPIA -> CoverPalette(
            cardBg = Color(0xFFEDE0C8),
            spineBg = Color(0xFF7B4121),
            accentColor = Color(0xFF8C4A27),
            textColor = Color(0xFF332619),
            mutedColor = Color(0xFF6B5642),
            borderColor = Color(0xFFCBB694)
        )
        ReaderPaperTheme.DARK -> CoverPalette(
            cardBg = Color(0xFF20252C),
            spineBg = Color(0xFF132F3B),
            accentColor = Color(0xFF7CD0E6),
            textColor = Color(0xFFE8ECEF),
            mutedColor = Color(0xFFA7B3BE),
            borderColor = Color(0xFF343D47)
        )
        ReaderPaperTheme.PURE_BLACK -> CoverPalette(
            cardBg = Color(0xFF0E1013),
            spineBg = Color(0xFF1A2A32),
            accentColor = Color(0xFF7CD0E6),
            textColor = Color(0xFFF0F2F5),
            mutedColor = Color(0xFF9EA8B3),
            borderColor = Color(0xFF262B32)
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cardBg,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .widthIn(max = 340.dp)
            .fillMaxWidth(0.84f)
            .aspectRatio(0.68f)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Subtle book spine edge
            Box(
                modifier = Modifier
                    .width(18.dp)
                    .fillMaxHeight()
                    .background(spineBg)
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(borderColor.copy(alpha = 0.7f))
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = "EPUB",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = title.ifBlank { "Untitled Book" },
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 34.sp,
                        color = textColor,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                    HorizontalDivider(
                        modifier = Modifier.width(56.dp),
                        thickness = 2.dp,
                        color = accentColor.copy(alpha = 0.75f)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!author.isNullOrBlank()) {
                        Text(
                            text = author,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            color = mutedColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        text = "FOLIO READING SANCTUARY",
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.2.sp,
                        color = mutedColor.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }
}

private data class CoverPalette(
    val cardBg: Color,
    val spineBg: Color,
    val accentColor: Color,
    val textColor: Color,
    val mutedColor: Color,
    val borderColor: Color
)

/**
 * Decodes an image file safely on Dispatchers.IO, downsampling with power-of-2 inSampleSize
 * so the longest edge never exceeds [maxEdgePx] (preventing OOM on large cover scans).
 */
internal suspend fun decodeSampledCoverBitmap(
    filePath: String,
    maxEdgePx: Int = 1600
): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val file = File(filePath)
        if (!file.exists() || !file.isFile || file.length() == 0L) return@runCatching null

        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return@runCatching null

        var sampleSize = 1
        var longest = max(rawW, rawH)
        while (longest > maxEdgePx) {
            sampleSize *= 2
            longest /= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }
        BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
    }.getOrNull()
}
