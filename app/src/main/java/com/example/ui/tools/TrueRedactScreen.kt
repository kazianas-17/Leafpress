package com.example.ui.tools

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.components.PdfPasswordPromptDialog
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class RedactionBox(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

private val REDACT_FILL_SWATCHES = listOf(
    "#000000" to "Black",
    "#FFFFFF" to "White",
    "#1E293B" to "Slate"
)

private val REDACT_LABELS = listOf(
    "" to "None",
    "REDACTED" to "REDACTED",
    "CONFIDENTIAL" to "CONFIDENTIAL"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrueRedactScreen(
    uriString: String,
    displayName: String,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val density = LocalDensity.current

    var sourceTempFile by remember { mutableStateOf<File?>(null) }
    var workingPdfFile by remember { mutableStateOf<File?>(null) }
    var rendererPfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var pdfRenderer by remember { mutableStateOf<PdfRenderer?>(null) }
    val renderMutex = remember { Mutex() }

    var pageCount by remember { mutableIntStateOf(0) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var currentPageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var currentPageSizePt by remember { mutableStateOf(612f to 792f) }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var activePassword by remember { mutableStateOf("") }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var isUnlocking by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    // Interaction mode & viewport transform
    var isDrawMode by remember { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    // Redaction boxes & draft drag state
    var redactionBoxes by remember { mutableStateOf<List<RedactionBox>>(emptyList()) }
    var selectedBoxId by remember { mutableStateOf<String?>(null) }
    var dragStartNorm by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentNorm by remember { mutableStateOf<Offset?>(null) }

    // Redaction options
    var fillColorHex by remember { mutableStateOf("#000000") }
    var overlayLabel by remember { mutableStateOf("") }
    var scrubMetadata by remember { mutableStateOf(true) }
    var scrubBookmarks by remember { mutableStateOf(true) }
    var scrubAllLinks by remember { mutableStateOf(false) }

    var showOptionsSheet by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var isApplying by remember { mutableStateOf(false) }
    var applyProgressLabel by remember { mutableStateOf("") }

    var savedOutputFile by remember { mutableStateOf<File?>(null) }
    var savedOutputDoc by remember { mutableStateOf<RecentDocument?>(null) }
    var savedSummary by remember { mutableStateOf("") }
    var showExitConfirm by remember { mutableStateOf(false) }

    fun openPdfForRendering(file: File) {
        scope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    renderMutex.withLock {
                        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = PdfRenderer(pfd)
                        pfd to renderer
                    }
                }
                rendererPfd = opened.first
                pdfRenderer = opened.second
                pageCount = opened.second.pageCount
                currentPageIndex = 0
                workingPdfFile = file
                isLoading = false
                loadError = null
            } catch (e: SecurityException) {
                isLoading = false
                showPasswordDialog = true
                passwordError = if (activePassword.isNotEmpty()) "Incorrect password." else null
            } catch (e: Exception) {
                isLoading = false
                loadError = "Could not open PDF: ${e.message ?: "Unknown error"}"
            }
        }
    }

    LaunchedEffect(uriString) {
        isLoading = true
        loadError = null
        try {
            val temp = PdfToolkitRunner.copySourceUriToTempPdf(context, uriString)
            sourceTempFile = temp
            val enc = PdfNativeBridge.checkPdfEncryption(temp)
            if (enc.requiresPassword) {
                isLoading = false
                showPasswordDialog = true
            } else {
                openPdfForRendering(temp)
            }
        } catch (e: Exception) {
            isLoading = false
            loadError = "Could not load PDF: ${e.message ?: "Unknown error"}"
        }
    }

    LaunchedEffect(pdfRenderer, currentPageIndex) {
        val renderer = pdfRenderer ?: return@LaunchedEffect
        val rendered = renderPdfPageSafely(renderer, renderMutex, currentPageIndex, targetMaxSidePx = 1600)
        if (rendered != null) {
            currentPageBitmap = rendered.first.asImageBitmap()
            currentPageSizePt = rendered.second.first.toFloat() to rendered.second.second.toFloat()
        }
        zoom = 1f
        pan = Offset.Zero
        selectedBoxId = null
        dragStartNorm = null
        dragCurrentNorm = null
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { pdfRenderer?.close() }
            runCatching { rendererPfd?.close() }
            if (workingPdfFile != null && workingPdfFile != sourceTempFile) {
                runCatching { workingPdfFile?.delete() }
            }
            runCatching { sourceTempFile?.delete() }
        }
    }

    val saveSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val out = savedOutputFile
        if (destUri != null && out != null && out.exists()) {
            scope.launch {
                val ok = PdfToolkitRunner.copyFileToSafUri(context, out, destUri)
                snackbarHostState.showSnackbar(
                    if (ok) "Saved redacted copy to device." else "Could not save copy to selected location."
                )
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            selectedBoxId != null -> selectedBoxId = null
            redactionBoxes.isNotEmpty() && savedOutputDoc == null -> showExitConfirm = true
            else -> onBack()
        }
    }

    fun executeTrueRedaction() {
        val src = sourceTempFile ?: return
        val renderer = pdfRenderer ?: return
        if (isApplying) return

        isApplying = true
        applyProgressLabel = "Preparing redaction…"

        scope.launch {
            val tempJpegs = mutableListOf<File>()
            try {
                val outFile = PdfToolkitRunner.createExportFile(context, displayName, "redacted")
                val tmpDir = File(context.cacheDir, "redact_tmp").apply { mkdirs() }
                val boxesByPage = redactionBoxes.groupBy { it.pageIndex }.toSortedMap()
                val fillAndroidColor = parseColorHexSafe(fillColorHex, AndroidColor.BLACK)
                val labelAndroidColor = if (fillColorHex.equals("#FFFFFF", ignoreCase = true)) {
                    AndroidColor.BLACK
                } else {
                    AndroidColor.WHITE
                }
                val flattenedPagesJson = JSONArray()

                withContext(Dispatchers.IO) {
                    val fillPaint = Paint().apply {
                        style = Paint.Style.FILL
                        color = fillAndroidColor
                        isAntiAlias = false
                    }
                    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                        color = labelAndroidColor
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textAlign = Paint.Align.CENTER
                    }

                    for ((pageIdx, pageBoxes) in boxesByPage) {
                        if (pageBoxes.isEmpty()) continue
                        withContext(Dispatchers.Main) {
                            applyProgressLabel = "Flattening page ${pageIdx + 1}…"
                        }
                        var bitmap: Bitmap? = null
                        try {
                            val dims = renderMutex.withLock {
                                renderer.openPage(pageIdx).use { page ->
                                    val pW = page.width.coerceAtLeast(1)
                                    val pH = page.height.coerceAtLeast(1)
                                    val scale = (2400f / max(pW, pH).toFloat()).coerceIn(1f, 3.5f)
                                    val bmpW = (pW * scale).roundToInt().coerceIn(64, 3000)
                                    val bmpH = (pH * scale).roundToInt().coerceIn(64, 3000)
                                    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                    bmp.eraseColor(AndroidColor.WHITE)
                                    val matrix = Matrix().apply {
                                        setScale(bmpW.toFloat() / pW.toFloat(), bmpH.toFloat() / pH.toFloat())
                                    }
                                    page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    bitmap = bmp
                                    bmpW to bmpH
                                }
                            }

                            val targetBmp = bitmap ?: continue
                            val canvas = AndroidCanvas(targetBmp)
                            for (box in pageBoxes) {
                                val rLeft = (box.left * targetBmp.width).coerceIn(0f, targetBmp.width.toFloat())
                                val rTop = (box.top * targetBmp.height).coerceIn(0f, targetBmp.height.toFloat())
                                val rRight = (box.right * targetBmp.width).coerceIn(rLeft, targetBmp.width.toFloat())
                                val rBottom = (box.bottom * targetBmp.height).coerceIn(rTop, targetBmp.height.toFloat())
                                canvas.drawRect(RectF(rLeft, rTop, rRight, rBottom), fillPaint)

                                if (overlayLabel.isNotBlank()) {
                                    val boxW = rRight - rLeft
                                    val boxH = rBottom - rTop
                                    if (boxW >= 40f && boxH >= 16f) {
                                        val rawSize = min(boxH * 0.42f, boxW * 0.14f).coerceIn(10f, 36f)
                                        labelPaint.textSize = rawSize
                                        val measuredW = labelPaint.measureText(overlayLabel)
                                        if (measuredW > boxW * 0.88f && measuredW > 0f) {
                                            labelPaint.textSize *= (boxW * 0.88f / measuredW)
                                        }
                                        val fm = labelPaint.fontMetrics
                                        val cx = (rLeft + rRight) * 0.5f
                                        val cy = (rTop + rBottom) * 0.5f - (fm.ascent + fm.descent) * 0.5f
                                        canvas.drawText(overlayLabel, cx, cy, labelPaint)
                                    }
                                }
                            }

                            val jpgFile = File(tmpDir, "redact_p${pageIdx}.jpg")
                            tempJpegs.add(jpgFile)
                            FileOutputStream(jpgFile).use { fos ->
                                targetBmp.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                                fos.flush()
                            }

                            flattenedPagesJson.put(JSONObject().apply {
                                put("pageIndex", pageIdx)
                                put("jpegPath", jpgFile.absolutePath)
                                put("widthPx", dims.first)
                                put("heightPx", dims.second)
                            })
                        } finally {
                            bitmap?.recycle()
                        }
                    }
                }

                applyProgressLabel = "Scrubbing hidden objects & metadata…"
                val opts = JSONObject().apply {
                    put("password", activePassword)
                    put("scrubMetadata", scrubMetadata)
                    put("scrubBookmarks", scrubBookmarks)
                    put("scrubAllLinks", scrubAllLinks)
                    put("flattenedPages", flattenedPagesJson)
                }

                val result = PdfNativeBridge.applyTrueRedactions(src, outFile, opts.toString())
                when {
                    result.ok -> {
                        val doc = PdfToolkitRunner.recordOutputPdf(repository, outFile, pageCount)
                        savedOutputFile = outFile
                        savedOutputDoc = doc
                        val parts = buildList {
                            add("Saved redacted copy")
                            add("${result.redactedPages} page${if (result.redactedPages == 1) "" else "s"} flattened")
                            if (result.removedAnnots > 0 || result.removedFormFields > 0) {
                                add("${result.removedAnnots} annotation${if (result.removedAnnots == 1) "" else "s"} & ${result.removedFormFields} form field${if (result.removedFormFields == 1) "" else "s"} removed")
                            }
                            if (result.removedObjects > 0) {
                                add("${result.removedObjects} hidden object${if (result.removedObjects == 1) "" else "s"} purged")
                            }
                            if (result.metadataScrubbed) {
                                add("Metadata scrubbed")
                            }
                        }
                        savedSummary = parts.joinToString(" · ")
                    }
                    result.wrongPassword -> {
                        showPasswordDialog = true
                        passwordError = "Incorrect password."
                    }
                    else -> {
                        snackbarHostState.showSnackbar(result.error ?: "Redaction failed.")
                    }
                }
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "Redaction failed.")
            } finally {
                tempJpegs.forEach { runCatching { it.delete() } }
                isApplying = false
                applyProgressLabel = ""
            }
        }
    }

    val currentPageBoxes = remember(redactionBoxes, currentPageIndex) {
        redactionBoxes.filter { it.pageIndex == currentPageIndex }
    }
    val touchedPagesCount = remember(redactionBoxes) {
        redactionBoxes.map { it.pageIndex }.distinct().size
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Top bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (redactionBoxes.isNotEmpty() && savedOutputDoc == null) {
                                showExitConfirm = true
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.testTag("redact_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Redact PDF",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (pageCount > 0) {
                                Text(
                                    text = "Page ${currentPageIndex + 1} / $pageCount",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (redactionBoxes.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.errorContainer
                                ) {
                                    Text(
                                        text = "${redactionBoxes.size} mark${if (redactionBoxes.size == 1) "" else "s"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (pageCount > 1) {
                        IconButton(
                            onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                            enabled = currentPageIndex > 0,
                            modifier = Modifier.testTag("redact_prev_page")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous page")
                        }
                        IconButton(
                            onClick = { if (currentPageIndex < pageCount - 1) currentPageIndex++ },
                            enabled = currentPageIndex < pageCount - 1,
                            modifier = Modifier.testTag("redact_next_page")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next page")
                        }
                    }
                    Button(
                        onClick = { showConfirmDialog = true },
                        enabled = !isLoading && loadError == null && !isApplying,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .height(40.dp)
                            .testTag("redact_apply_button")
                    ) {
                        Text("Apply", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Interactive PDF Viewport
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                    // Two-finger pinch/pan always works; 1-finger pan works in Pan/Zoom mode
                    .pointerInput(isDrawMode) {
                        if (!isDrawMode) {
                            detectTransformGestures { _, panChange, zoomChange, _ ->
                                val newZoom = (zoom * zoomChange).coerceIn(1f, 3.5f)
                                val maxPanX = (size.width * (newZoom - 1f)) * 0.6f
                                val maxPanY = (size.height * (newZoom - 1f)) * 0.6f
                                zoom = newZoom
                                pan = Offset(
                                    x = (pan.x + panChange.x).coerceIn(-maxPanX, maxPanX),
                                    y = (pan.y + panChange.y).coerceIn(-maxPanY, maxPanY)
                                )
                            }
                        } else {
                            awaitEachGesture {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) {
                                        val zChange = event.calculateZoom()
                                        val pChange = event.calculatePan()
                                        val newZoom = (zoom * zChange).coerceIn(1f, 3.5f)
                                        val maxPanX = (size.width * (newZoom - 1f)) * 0.6f
                                        val maxPanY = (size.height * (newZoom - 1f)) * 0.6f
                                        zoom = newZoom
                                        pan = Offset(
                                            x = (pan.x + pChange.x).coerceIn(-maxPanX, maxPanX),
                                            y = (pan.y + pChange.y).coerceIn(-maxPanY, maxPanY)
                                        )
                                        event.changes.forEach { it.consume() }
                                    }
                                    if (event.changes.none { it.pressed }) break
                                }
                            }
                        }
                    }
            ) {
                when {
                    isLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                    loadError != null -> {
                        Text(
                            text = loadError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }
                    currentPageBitmap != null -> {
                        val viewW = constraints.maxWidth.toFloat()
                        val viewH = constraints.maxHeight.toFloat()
                        val marginPx = with(density) { 14.dp.toPx() }
                        val pageAspect = if (currentPageSizePt.second > 0f) {
                            currentPageSizePt.first / currentPageSizePt.second
                        } else 0.77f
                        val (_, _, fitSize) = computeFittedPageRect(viewW, viewH, pageAspect, marginPx)
                        val pageWPx = fitSize.first
                        val pageHPx = fitSize.second
                        val pageWDp = with(density) { pageWPx.toDp() }
                        val pageHDp = with(density) { pageHPx.toDp() }

                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(pageWDp, pageHDp)
                                .graphicsLayer {
                                    scaleX = zoom
                                    scaleY = zoom
                                    translationX = pan.x
                                    translationY = pan.y
                                }
                                .background(Color.White)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                .pointerInput(isDrawMode, pageWPx, pageHPx, currentPageIndex) {
                                    detectTapGestures { selectedBoxId = null }
                                }
                                .pointerInput(isDrawMode, pageWPx, pageHPx, currentPageIndex) {
                                    if (isDrawMode) {
                                        detectDragGestures(
                                            onDragStart = { start ->
                                                selectedBoxId = null
                                                val norm = Offset(
                                                    (start.x / pageWPx).coerceIn(0f, 1f),
                                                    (start.y / pageHPx).coerceIn(0f, 1f)
                                                )
                                                dragStartNorm = norm
                                                dragCurrentNorm = norm
                                            },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                val norm = Offset(
                                                    (change.position.x / pageWPx).coerceIn(0f, 1f),
                                                    (change.position.y / pageHPx).coerceIn(0f, 1f)
                                                )
                                                dragCurrentNorm = norm
                                            },
                                            onDragEnd = {
                                                val s = dragStartNorm
                                                val e = dragCurrentNorm
                                                if (s != null && e != null && abs(e.x - s.x) > 0.015f && abs(e.y - s.y) > 0.012f) {
                                                    val box = RedactionBox(
                                                        pageIndex = currentPageIndex,
                                                        left = min(s.x, e.x),
                                                        top = min(s.y, e.y),
                                                        right = max(s.x, e.x),
                                                        bottom = max(s.y, e.y)
                                                    )
                                                    redactionBoxes = redactionBoxes + box
                                                    selectedBoxId = box.id
                                                }
                                                dragStartNorm = null
                                                dragCurrentNorm = null
                                            },
                                            onDragCancel = {
                                                dragStartNorm = null
                                                dragCurrentNorm = null
                                            }
                                        )
                                    }
                                }
                        ) {
                            Image(
                                bitmap = currentPageBitmap!!,
                                contentDescription = "PDF page ${currentPageIndex + 1}",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            // Draft rectangle preview while dragging
                            val dStart = dragStartNorm
                            val dCurr = dragCurrentNorm
                            if (dStart != null && dCurr != null) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val l = min(dStart.x, dCurr.x) * size.width
                                    val t = min(dStart.y, dCurr.y) * size.height
                                    val w = abs(dCurr.x - dStart.x) * size.width
                                    val h = abs(dCurr.y - dStart.y) * size.height
                                    drawRect(
                                        color = Color(0x66111827),
                                        topLeft = Offset(l, t),
                                        size = Size(w, h)
                                    )
                                    drawRect(
                                        color = Color(0xFFEF4444),
                                        topLeft = Offset(l, t),
                                        size = Size(w, h),
                                        style = Stroke(
                                            width = 2.dp.toPx(),
                                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                                        )
                                    )
                                }
                            }

                            // Existing unapplied redaction boxes (translucent dark tint + dashed crimson border)
                            for (box in currentPageBoxes) {
                                val isSelected = box.id == selectedBoxId
                                val xPx = box.left * pageWPx
                                val yPx = box.top * pageHPx
                                val wPx = max(box.width * pageWPx, 12f)
                                val hPx = max(box.height * pageHPx, 12f)
                                val wDp = with(density) { wPx.toDp() }
                                val hDp = with(density) { hPx.toDp() }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                                        .size(wDp, hDp)
                                        .pointerInput(box.id) {
                                            detectTapGestures { selectedBoxId = box.id }
                                        }
                                ) {
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        drawRect(
                                            color = Color(0x70111827),
                                            topLeft = Offset.Zero,
                                            size = size
                                        )
                                        drawRect(
                                            color = if (isSelected) Color(0xFFDC2626) else Color(0xFFF97316),
                                            topLeft = Offset.Zero,
                                            size = size,
                                            style = Stroke(
                                                width = if (isSelected) 2.2.dp.toPx() else 1.5.dp.toPx(),
                                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                                            )
                                        )
                                    }

                                    if (isSelected) {
                                        // Bottom-right resize handle
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 12.dp, y = 12.dp)
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFDC2626))
                                                .border(2.dp, Color.White, CircleShape)
                                                .pointerInput(box.id, pageWPx, pageHPx) {
                                                    detectDragGestures { change, drag ->
                                                        change.consume()
                                                        redactionBoxes = redactionBoxes.map { b ->
                                                            if (b.id == box.id) {
                                                                b.copy(
                                                                    right = (b.right + drag.x / pageWPx).coerceIn(b.left + 0.02f, 1f),
                                                                    bottom = (b.bottom + drag.y / pageHPx).coerceIn(b.top + 0.015f, 1f)
                                                                )
                                                            } else b
                                                        }
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.OpenWith,
                                                contentDescription = "Resize redaction box",
                                                tint = Color.White,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Applying overlay
                if (isApplying) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = applyProgressLabel.ifBlank { "Applying permanent redactions…" },
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                    }
                }
            }

            // Quick delete chip when a box is selected
            if (selectedBoxId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    FilterChip(
                        selected = true,
                        onClick = {
                            redactionBoxes = redactionBoxes.filterNot { it.id == selectedBoxId }
                            selectedBoxId = null
                        },
                        leadingIcon = {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text("Delete selected box") },
                        modifier = Modifier.testTag("redact_delete_selected_chip")
                    )
                }
            }

            // Bottom mode toggle + Options bar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = isDrawMode,
                            onClick = { isDrawMode = true },
                            leadingIcon = {
                                Icon(Icons.Rounded.Draw, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            label = { Text("Draw Box") },
                            modifier = Modifier.testTag("redact_mode_draw")
                        )
                        FilterChip(
                            selected = !isDrawMode,
                            onClick = { isDrawMode = false },
                            leadingIcon = {
                                Icon(Icons.Rounded.PanTool, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            label = { Text("Pan / Zoom") },
                            modifier = Modifier.testTag("redact_mode_pan")
                        )
                    }
                    TextButton(
                        onClick = { showOptionsSheet = true },
                        modifier = Modifier.testTag("redact_options_button")
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Options")
                    }
                }
            }
        }
    }

    // Options sheet
    if (showOptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showOptionsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Redaction Options", style = MaterialTheme.typography.titleLarge)

                // Fill color
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Fill Color", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        REDACT_FILL_SWATCHES.forEach { (hex, label) ->
                            val selected = fillColorHex.equals(hex, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { fillColorHex = hex },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(hexToComposeColor(hex))
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("redact_color_${label.lowercase()}")
                            )
                        }
                    }
                }

                // Overlay label
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Overlay Label", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        REDACT_LABELS.forEach { (value, label) ->
                            FilterChip(
                                selected = overlayLabel == value,
                                onClick = { overlayLabel = value },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.testTag("redact_label_${label.lowercase()}")
                            )
                        }
                    }
                }

                // Scrub switches
                RedactSwitchRow(
                    title = "Scrub document metadata & XMP",
                    subtitle = "Wipes Info, Metadata, StructTreeRoot, PieceInfo, Threads & Names",
                    checked = scrubMetadata,
                    onCheckedChange = { scrubMetadata = it },
                    testTag = "redact_scrub_metadata_switch"
                )
                RedactSwitchRow(
                    title = "Scrub bookmarks / outline",
                    subtitle = "Removes document navigation outline entries",
                    checked = scrubBookmarks,
                    onCheckedChange = { scrubBookmarks = it },
                    testTag = "redact_scrub_bookmarks_switch"
                )
                RedactSwitchRow(
                    title = "Strip links on non-redacted pages",
                    subtitle = "Removes clickable link annotations across the entire PDF",
                    checked = scrubAllLinks,
                    onCheckedChange = { scrubAllLinks = it },
                    testTag = "redact_scrub_links_switch"
                )
            }
        }
    }

    // Permanent redaction confirmation dialog
    if (showConfirmDialog) {
        val boxCount = redactionBoxes.size
        val message = if (boxCount > 0) {
            "Permanently redact $boxCount area${if (boxCount == 1) "" else "s"} across $touchedPagesCount page${if (touchedPagesCount == 1) "" else "s"}? Redacted pages are converted to flat images so hidden text, vectors, form fields, and links underneath cannot be recovered. Your original file will not be modified."
        } else {
            "No areas are marked for black-out. Save a sanitized copy with your selected metadata, bookmark, and link scrubbing options? Your original file will not be modified."
        }
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text(if (boxCount > 0) "Permanently Redact PDF?" else "Sanitize PDF?") },
            text = { Text(message) },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        executeTrueRedaction()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("redact_confirm_apply_button")
                ) {
                    Text(if (boxCount > 0) "Redact Permanently" else "Sanitize Copy")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPasswordDialog) {
        PdfPasswordPromptDialog(
            documentName = displayName,
            isUnlocking = isUnlocking,
            errorMessage = passwordError,
            onUnlock = { pwd ->
                val src = sourceTempFile ?: return@PdfPasswordPromptDialog
                isUnlocking = true
                passwordError = null
                scope.launch {
                    val unlockedTmp = File.createTempFile("redact_unlocked_", ".pdf", File(context.cacheDir, "pdf_toolkit_tmp").apply { mkdirs() })
                    val res = PdfNativeBridge.unlockPdf(src, pwd, unlockedTmp)
                    isUnlocking = false
                    if (res.ok) {
                        activePassword = pwd
                        showPasswordDialog = false
                        openPdfForRendering(unlockedTmp)
                    } else {
                        unlockedTmp.delete()
                        passwordError = if (res.wrongPassword) "Incorrect password." else (res.error ?: "Could not unlock PDF.")
                    }
                }
            },
            onCancel = {
                showPasswordDialog = false
                if (pdfRenderer == null) onBack()
            }
        )
    }

    val doneDoc = savedOutputDoc
    val doneFile = savedOutputFile
    if (doneDoc != null && doneFile != null) {
        AlertDialog(
            onDismissRequest = { savedOutputDoc = null },
            title = { Text("Redacted PDF Saved") },
            text = {
                PdfToolSuccessCard(
                    document = doneDoc,
                    summary = savedSummary,
                    onOpenNow = {
                        savedOutputDoc = null
                        onOpenDocument(doneDoc)
                    },
                    onSaveToDevice = { saveSafLauncher.launch(doneDoc.displayName) },
                    onShare = { sharePdfFile(context, doneFile, doneDoc.displayName) }
                )
            },
            confirmButton = {
                TextButton(onClick = { savedOutputDoc = null; onBack() }) { Text("Done") }
            }
        )
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text(stringResource(R.string.dialog_unsaved_title)) },
            text = { Text("Discard unapplied redaction marks on this PDF?") },
            confirmButton = {
                Button(onClick = {
                    showExitConfirm = false
                    onBack()
                }) { Text(stringResource(R.string.dialog_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) { Text(stringResource(R.string.dialog_cancel)) }
            }
        )
    }
}

@Composable
private fun RedactSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
