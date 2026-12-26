package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Subject
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private enum class DocIconFamily {
    PDF,
    EPUB,
    WORD,
    SPREADSHEET,
    PRESENTATION,
    HTML,
    MARKDOWN,
    TEXT
}

private fun classifyExtension(extension: String): DocIconFamily {
    return when (extension.trim().trimStart('.').lowercase(Locale.US)) {
        "pdf" -> DocIconFamily.PDF
        "epub" -> DocIconFamily.EPUB
        "doc", "docx", "rtf", "odt" -> DocIconFamily.WORD
        "xlsx", "xls", "xlsb", "ods", "csv", "tsv" -> DocIconFamily.SPREADSHEET
        "pptx", "ppt", "potx", "ppsx", "pot", "pps" -> DocIconFamily.PRESENTATION
        "html", "htm" -> DocIconFamily.HTML
        "md", "markdown" -> DocIconFamily.MARKDOWN
        else -> DocIconFamily.TEXT
    }
}

data class DocumentBadgeColors(
    val container: Color,
    val content: Color
)

@Composable
fun documentBadgeColorsFor(extension: String): DocumentBadgeColors {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.45f || isSystemInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    return when (classifyExtension(extension)) {
        DocIconFamily.PDF -> DocumentBadgeColors(
            container = scheme.secondaryContainer,
            content = scheme.onSecondaryContainer
        )
        DocIconFamily.EPUB -> DocumentBadgeColors(
            container = scheme.tertiaryContainer,
            content = scheme.onTertiaryContainer
        )
        DocIconFamily.WORD -> if (isDark) {
            DocumentBadgeColors(Color(0xFF193757), Color(0xFF90CAF9))
        } else {
            DocumentBadgeColors(Color(0xFFDBEAFE), Color(0xFF1E40AF))
        }
        DocIconFamily.SPREADSHEET -> if (isDark) {
            DocumentBadgeColors(Color(0xFF124D2E), Color(0xFF81C784))
        } else {
            DocumentBadgeColors(Color(0xFFDCFCE7), Color(0xFF166534))
        }
        DocIconFamily.PRESENTATION -> if (isDark) {
            DocumentBadgeColors(Color(0xFF5B2B17), Color(0xFFFFAB91))
        } else {
            DocumentBadgeColors(Color(0xFFFFEDD5), Color(0xFFC2410C))
        }
        DocIconFamily.HTML -> if (isDark) {
            DocumentBadgeColors(Color(0xFF1B434A), Color(0xFF80DEEA))
        } else {
            DocumentBadgeColors(Color(0xFFCFFAFE), Color(0xFF0E7490))
        }
        DocIconFamily.MARKDOWN -> if (isDark) {
            DocumentBadgeColors(Color(0xFF312854), Color(0xFFB39DDB))
        } else {
            DocumentBadgeColors(Color(0xFFEDE9FE), Color(0xFF5B21B6))
        }
        DocIconFamily.TEXT -> if (isDark) {
            DocumentBadgeColors(Color(0xFF2E3436), Color(0xFFCFD8DC))
        } else {
            DocumentBadgeColors(Color(0xFFE2E8F0), Color(0xFF334155))
        }
    }
}

/**
 * Distinct rounded badge icon identifying every supported Leafpress document format
 * in both light and dark themes.
 */
@Composable
fun DocumentTypeIcon(
    extension: String,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 46.dp,
    cornerRadius: Dp = 14.dp,
    iconSize: Dp = 24.dp
) {
    val colors = documentBadgeColorsFor(extension)
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(RoundedCornerShape(cornerRadius))
            .background(colors.container),
        contentAlignment = Alignment.Center
    ) {
        DocumentTypeGlyph(
            extension = extension,
            tint = colors.content,
            size = iconSize
        )
    }
}

/**
 * Compact vector/monogram glyph without the badge container (used inside FAB menu items,
 * chips, and large cover fallbacks).
 */
@Composable
fun DocumentTypeGlyph(
    extension: String,
    modifier: Modifier = Modifier,
    tint: Color = documentBadgeColorsFor(extension).content,
    size: Dp = 24.dp
) {
    val family = classifyExtension(extension)
    when (family) {
        DocIconFamily.PDF -> Icon(
            imageVector = Icons.Filled.PictureAsPdf,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
        DocIconFamily.EPUB -> Icon(
            imageVector = Icons.AutoMirrored.Filled.MenuBook,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
        DocIconFamily.WORD -> {
            // Crisp "W" monogram paired with subtle document lines
            Row(
                modifier = modifier.size(size),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "W",
                    color = tint,
                    fontSize = (size.value * 0.56f).sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = (size.value * 0.6f).sp,
                    maxLines = 1
                )
                Column(
                    modifier = Modifier
                        .padding(start = 1.dp)
                        .width(size * 0.24f),
                    verticalArrangement = Arrangement.spacedBy((size.value * 0.1f).dp)
                ) {
                    repeat(3) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((size.value * 0.07f).coerceAtLeast(1.3f).dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(tint.copy(alpha = 0.78f))
                        )
                    }
                }
            }
        }
        DocIconFamily.SPREADSHEET -> Icon(
            imageVector = Icons.Rounded.GridOn,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
        DocIconFamily.PRESENTATION -> Icon(
            imageVector = Icons.Rounded.Slideshow,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
        DocIconFamily.HTML -> Icon(
            imageVector = Icons.Rounded.Code,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
        DocIconFamily.MARKDOWN -> Box(
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "MD",
                color = tint,
                fontSize = (size.value * 0.48f).sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = (-0.5).sp,
                maxLines = 1,
                softWrap = false
            )
        }
        DocIconFamily.TEXT -> Icon(
            imageVector = Icons.AutoMirrored.Rounded.Subject,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size)
        )
    }
}
