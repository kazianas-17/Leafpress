package com.example.ui.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.pdf.SavedPdfResult
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Color swatches shared by Watermark and Page Numbers tools.
 */
data class PdfToolColorSwatch(
    val label: String,
    val hex: String,
    val color: Color
)

val PDF_TOOL_COLOR_SWATCHES = listOf(
    PdfToolColorSwatch("Gray", "#6B7280", Color(0xFF6B7280)),
    PdfToolColorSwatch("Dark Slate", "#334155", Color(0xFF334155)),
    PdfToolColorSwatch("Red", "#C62828", Color(0xFFC62828)),
    PdfToolColorSwatch("Forest Green", "#1B5E20", Color(0xFF1B5E20)),
    PdfToolColorSwatch("Navy Blue", "#1E3A8A", Color(0xFF1E3A8A))
)

/**
 * Returns `true` if [text] contains any non-ASCII character (e.g., Bangla, Arabic, Devanagari, CJK),
 * indicating it should be rendered via Android [StaticLayout] into a raw RGBA bitmap for native PDF embedding.
 */
fun containsNonAsciiChars(text: String): Boolean = text.any { it.code > 127 }

object PdfToolkitRunner {

    private fun exportsDir(context: Context): File =
        File(context.filesDir, "folio_exports").apply { mkdirs() }

    private fun tempDir(context: Context): File =
        File(context.cacheDir, "pdf_toolkit_tmp").apply { mkdirs() }

    suspend fun copySourceUriToTempPdf(context: Context, uriString: String): File =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(uriString)
            val temp = File.createTempFile("toolkit_src_", ".pdf", tempDir(context))
            val input = if (uri.scheme == "file" || uri.scheme == null) {
                FileInputStream(File(uri.path ?: uriString))
            } else {
                context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open source PDF.")
            }
            input.use { stream ->
                FileOutputStream(temp).use { out ->
                    stream.copyTo(out)
                    out.flush()
                }
            }
            if (temp.length() == 0L) {
                temp.delete()
                throw IllegalStateException("Source PDF appears to be empty.")
            }
            temp
        }

    fun createExportFile(context: Context, sourceDisplayName: String, suffix: String): File {
        val rawStem = sourceDisplayName
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifBlank { "document" }
        val dir = exportsDir(context)
        var candidate = File(dir, "${rawStem}_${suffix}.pdf")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(dir, "${rawStem}_${suffix}_$counter.pdf")
            counter++
        }
        return candidate
    }

    suspend fun recordOutputPdf(
        repository: DocumentRepository,
        file: File,
        reportedPageCount: Int
    ): RecentDocument = withContext(Dispatchers.IO) {
        val pageCount = if (reportedPageCount > 0) {
            reportedPageCount
        } else {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer -> renderer.pageCount }
                }
            }.getOrDefault(1).coerceAtLeast(1)
        }
        val saved = SavedPdfResult(
            uriString = Uri.fromFile(file).toString(),
            localFilePath = file.absolutePath,
            displayName = file.name,
            pageCount = pageCount,
            sizeBytes = file.length()
        )
        repository.recordSavedPdf(saved)
    }

    suspend fun copyFileToSafUri(context: Context, file: File, destUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!file.exists()) return@runCatching false
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    FileInputStream(file).use { input ->
                        input.copyTo(out)
                        out.flush()
                    }
                } ?: return@runCatching false
                true
            }.getOrDefault(false)
        }

    /**
     * Renders text (such as Bangla or Unicode watermarks) at 3x DPI onto a transparent ARGB_8888
     * bitmap using [StaticLayout] + [TextPaint], then writes raw unpremultiplied RGBA bytes via
     * [PdfNativeBridge.writeBitmapToRawRgbaFile].
     */
    suspend fun renderTextWatermarkToRgbaFile(
        context: Context,
        text: String,
        fontSizePt: Float,
        colorHex: String
    ): File = withContext(Dispatchers.IO) {
        val cleanText = text.trim().ifEmpty { "WATERMARK" }
        val dpiScale = 3f
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG or TextPaint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = (fontSizePt.coerceIn(12f, 120f)) * dpiScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            color = runCatching { AndroidColor.parseColor(colorHex) }
                .getOrDefault(AndroidColor.parseColor("#6B7280"))
        }

        val lines = cleanText.split('\n')
        val maxLineWidth = lines.maxOfOrNull { paint.measureText(it) } ?: 100f
        val horizontalPad = (16f * dpiScale).roundToInt()
        val verticalPad = (12f * dpiScale).roundToInt()
        val layoutWidth = ceil(maxLineWidth).toInt().coerceIn(32, 1900)

        val layout = StaticLayout.Builder
            .obtain(cleanText, 0, cleanText.length, paint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(true)
            .build()

        val bmpWidth = (layoutWidth + horizontalPad * 2).coerceIn(32, 2048)
        val bmpHeight = (layout.height + verticalPad * 2).coerceIn(32, 2048)

        val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(AndroidColor.TRANSPARENT)
            canvas.save()
            canvas.translate(horizontalPad.toFloat(), verticalPad.toFloat())
            layout.draw(canvas)
            canvas.restore()

            val outFile = File.createTempFile("wm_text_", ".rgba", tempDir(context))
            PdfNativeBridge.writeBitmapToRawRgbaFile(bitmap, outFile)
            outFile
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Decodes an image picked via Android Photo Picker (`PickVisualMedia`), scales it down safely
     * to max [maxSidePx] preserving aspect ratio and alpha channel, and writes raw RGBA bytes via
     * [PdfNativeBridge.writeBitmapToRawRgbaFile].
     */
    suspend fun decodeAndScaleImageToRgbaFile(
        context: Context,
        imageUri: Uri,
        maxSidePx: Int = 1024
    ): File = withContext(Dispatchers.IO) {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(imageUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
        } ?: throw IllegalStateException("Could not read selected image.")

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) {
            throw IllegalStateException("Invalid image dimensions.")
        }

        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > maxSidePx * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(imageUri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: throw IllegalStateException("Could not decode selected image.")

        val maxSide = max(decoded.width, decoded.height)
        val scaled = if (maxSide > maxSidePx) {
            val scale = maxSidePx.toFloat() / maxSide.toFloat()
            val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        try {
            val outFile = File.createTempFile("wm_img_", ".rgba", tempDir(context))
            PdfNativeBridge.writeBitmapToRawRgbaFile(scaled, outFile)
            outFile
        } finally {
            scaled.recycle()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToolTopBar(
    title: String,
    onBack: () -> Unit
) {
    TopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("pdf_tool_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back)
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    )
}

@Composable
fun PdfToolSourceHeader(
    displayName: String,
    subtitle: String = "Local PDF document"
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun PdfToolErrorBanner(message: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pdf_tool_error_banner")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
fun PdfToolPrimaryButton(
    label: String,
    isProcessing: Boolean,
    enabled: Boolean = true,
    testTag: String,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled && !isProcessing,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag(testTag)
    ) {
        if (isProcessing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
            Spacer(Modifier.width(10.dp))
            Text("Processing…")
        } else {
            Text(label, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun PdfToolColorSwatchRow(
    selectedHex: String,
    onSelectHex: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PDF_TOOL_COLOR_SWATCHES.forEach { swatch ->
            val selected = selectedHex.equals(swatch.hex, ignoreCase = true)
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.RadioButton) { onSelectHex(swatch.hex) }
                    .semantics { contentDescription = "${swatch.label} color" },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (selected) 34.dp else 28.dp)
                        .clip(CircleShape)
                        .background(swatch.color)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape
                        )
                )
            }
        }
    }
}

@Composable
fun PdfToolSuccessCard(
    document: RecentDocument,
    summary: String,
    onOpenNow: () -> Unit,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sizeLabel = if (document.sizeBytes > 0L) {
        Formatter.formatShortFileSize(context, document.sizeBytes)
    } else ""

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pdf_tool_success_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = listOfNotNull(
                            document.displayName,
                            sizeLabel.takeIf { it.isNotEmpty() }
                        ).joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onOpenNow,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pdf_tool_open_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Open Now")
                }
                FilledTonalButton(
                    onClick = onShare,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("pdf_tool_share_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.action_share),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            OutlinedButton(
                onClick = onSaveToDevice,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pdf_tool_save_saf_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_save_to_device))
            }
        }
    }
}
