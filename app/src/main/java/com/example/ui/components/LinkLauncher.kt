package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.leafpress.app.engine.PdfPageLink
import java.util.Locale

/**
 * Shared safe hyperlink helper across PDF, Word, EPUB, Markdown, Spreadsheet, and PowerPoint readers.
 * Only permits `http://`, `https://`, `mailto:`, and `tel:` destinations, confirming with a Material 3
 * bottom sheet before leaving Leafpress so accidental scroll taps never launch the browser.
 */
object LinkLauncher {

    private val ALLOWED_SCHEMES = setOf("http", "https", "mailto", "tel")

    val URL_REGEX = Regex(
        pattern = "(https?://[^\\s<>\"'()\\]]+|mailto:[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}|tel:\\+?[0-9\\-(). ]{6,})",
        option = RegexOption.IGNORE_CASE
    )

    fun isSafeExternalUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase(Locale.US)
        return scheme in ALLOWED_SCHEMES
    }

    fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        return if (trimmed.startsWith("www.", ignoreCase = true)) "https://$trimmed" else trimmed
    }

    fun extractFirstUrl(text: String): String? {
        val match = URL_REGEX.find(text) ?: return null
        val url = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')')
        return url.takeIf { isSafeExternalUrl(it) }
    }

    fun openExternal(context: Context, rawUrl: String): Boolean {
        val normalized = normalizeUrl(rawUrl)
        if (!isSafeExternalUrl(normalized)) return false
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            Toast.makeText(context, "No app found to open this link.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun copyToClipboard(context: Context, text: String, toastLabel: String = "Link copied") {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Leafpress Link", text))
        Toast.makeText(context, toastLabel, Toast.LENGTH_SHORT).show()
    }

    /**
     * Maps a normalized tap point `(tapX, tapY)` on a displayed page (0f..1f) into unrotated page
     * coordinates accounting for `rotationDegrees` (0, 90, 180, 270), then checks link rects with
     * a finger-friendly touch forgiveness margin.
     */
    fun findPdfLinkAt(
        links: List<PdfPageLink>,
        tapX: Float,
        tapY: Float,
        rotationDegrees: Int = 0,
        touchMargin: Float = 0.012f
    ): PdfPageLink? {
        if (links.isEmpty()) return null
        val (px, py) = mapTapForRotation(tapX, tapY, rotationDegrees)
        var best: PdfPageLink? = null
        var bestArea = Float.MAX_VALUE
        for (link in links) {
            val minX = minOf(link.x1, link.x2) - touchMargin
            val maxX = maxOf(link.x1, link.x2) + touchMargin
            val minY = minOf(link.y1, link.y2) - touchMargin
            val maxY = maxOf(link.y1, link.y2) + touchMargin
            if (px in minX..maxX && py in minY..maxY) {
                val area = (maxX - minX) * (maxY - minY)
                if (area < bestArea) {
                    bestArea = area
                    best = link
                }
            }
        }
        return best
    }

    internal fun mapTapForRotation(nx: Float, ny: Float, rotationDegrees: Int): Pair<Float, Float> {
        val r = ((rotationDegrees % 360) + 360) % 360
        return when (r) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
    }
}

/**
 * Material 3 confirmation bottom sheet shown before leaving Leafpress to open an external URL.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExternalLinkConfirmSheet(
    url: String?,
    onDismiss: () -> Unit
) {
    val activeUrl = url ?: return
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("external_link_confirm_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Open external link?",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = activeUrl,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(14.dp)
                )
            }

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        LinkLauncher.copyToClipboard(context, activeUrl)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("external_link_copy_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Copy link")
                }

                Button(
                    onClick = {
                        LinkLauncher.openExternal(context, activeUrl)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("external_link_open_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Open")
                }
            }
        }
    }
}
