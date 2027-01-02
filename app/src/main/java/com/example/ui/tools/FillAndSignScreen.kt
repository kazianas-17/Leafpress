package com.example.ui.tools

import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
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
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private sealed class FillSignElementKind {
    data class Signature(val saved: SavedSignature) : FillSignElementKind()
    data class Text(val text: String, val bold: Boolean = false) : FillSignElementKind()
    data class DateText(val text: String) : FillSignElementKind()
    data class Mark(val kind: String) : FillSignElementKind() // "check", "cross", "dot", "circle"
}

private data class FillSignElement(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val colorHex: String,
    val strokeWidthPt: Float = 2.5f,
    val fontSizePt: Float = 14f,
    val aspectRatio: Float = 2.5f,
    val keepAspect: Boolean = true,
    val kind: FillSignElementKind
)

private sealed class ArmedFillTool {
    data class PlaceSignature(val signature: SavedSignature) : ArmedFillTool()
    data class PlaceText(val text: String, val bold: Boolean, val colorHex: String) : ArmedFillTool()
    data class PlaceDate(val text: String, val colorHex: String) : ArmedFillTool()
    data class PlaceMark(val markKind: String, val colorHex: String) : ArmedFillTool()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FillAndSignScreen(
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
    val banglaTypeface = remember(context) { loadBundledBanglaTypeface(context) }

    fun typefaceFor(text: String): Typeface? =
        if (text.any { it in '\u0980'..'\u09FF' }) banglaTypeface else null

    var sourceTempFile by remember { mutableStateOf<File?>(null) }
    var workingPdfFile by remember { mutableStateOf<File?>(null) }
    var rendererPfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var pdfRenderer by remember { mutableStateOf<PdfRenderer?>(null) }
    val renderMutex = remember { Mutex() }

    var pageCount by remember { mutableIntStateOf(0) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var currentPageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var currentPageSizePt by remember { mutableStateOf(612f to 792f) }
    var allPageSizesPt by remember { mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap()) }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var activePassword by remember { mutableStateOf("") }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var isUnlocking by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    // Zoom & pan state
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }

    // Placed elements & undo/redo history
    var elements by remember { mutableStateOf<List<FillSignElement>>(emptyList()) }
    val undoStack = remember { mutableStateListOf<List<FillSignElement>>() }
    val redoStack = remember { mutableStateListOf<List<FillSignElement>>() }
    var selectedElementId by remember { mutableStateOf<String?>(null) }
    var armedTool by remember { mutableStateOf<ArmedFillTool?>(null) }

    // Sheets & dialogs
    var savedSignatures by remember { mutableStateOf<List<SavedSignature>>(emptyList()) }
    var showSignaturePicker by remember { mutableStateOf(false) }
    var showCreateSignature by remember { mutableStateOf(false) }
    var createSignatureTab by remember { mutableIntStateOf(0) }
    var showTextDialog by remember { mutableStateOf(false) }
    var editingElementId by remember { mutableStateOf<String?>(null) }
    var showDateSheet by remember { mutableStateOf(false) }
    var showMarkSheet by remember { mutableStateOf(false) }
    var showColorDialog by remember { mutableStateOf(false) }

    // Saving / result state
    var isSaving by remember { mutableStateOf(false) }
    var savedOutputFile by remember { mutableStateOf<File?>(null) }
    var savedOutputDoc by remember { mutableStateOf<RecentDocument?>(null) }
    var savedSummary by remember { mutableStateOf("") }
    var showUnsavedExitDialog by remember { mutableStateOf(false) }

    fun pushUndoSnapshot(snapshot: List<FillSignElement> = elements) {
        undoStack.add(snapshot)
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun openPdfForRendering(file: File) {
        scope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    renderMutex.withLock {
                        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = PdfRenderer(pfd)
                        val sizes = mutableMapOf<Int, Pair<Float, Float>>()
                        for (i in 0 until renderer.pageCount) {
                            renderer.openPage(i).use { p ->
                                sizes[i] = p.width.toFloat() to p.height.toFloat()
                            }
                        }
                        Triple(pfd, renderer, sizes)
                    }
                }
                rendererPfd = opened.first
                pdfRenderer = opened.second
                allPageSizesPt = opened.third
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

    // Load saved signatures + source PDF
    LaunchedEffect(uriString) {
        savedSignatures = SignatureStore.loadSignatures(context)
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

    // Render current page bitmap sharply whenever page index or renderer changes
    LaunchedEffect(pdfRenderer, currentPageIndex) {
        val renderer = pdfRenderer ?: return@LaunchedEffect
        val rendered = renderPdfPageSafely(renderer, renderMutex, currentPageIndex, targetMaxSidePx = 1600)
        if (rendered != null) {
            currentPageBitmap = rendered.first.asImageBitmap()
            currentPageSizePt = rendered.second.first.toFloat() to rendered.second.second.toFloat()
        }
        zoom = 1f
        pan = Offset.Zero
        selectedElementId = null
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
                    if (ok) "Saved copy to device." else "Could not save copy to selected location."
                )
            }
        }
    }

    BackHandler(enabled = true) {
        when {
            armedTool != null -> armedTool = null
            selectedElementId != null -> selectedElementId = null
            elements.isNotEmpty() && savedOutputDoc == null -> showUnsavedExitDialog = true
            else -> onBack()
        }
    }

    fun placeElementAt(tool: ArmedFillTool, nx: Float, ny: Float) {
        val (pageW, pageH) = currentPageSizePt
        val pageAspect = if (pageH > 0f) pageW / pageH else 0.77f
        val newElement = when (tool) {
            is ArmedFillTool.PlaceSignature -> {
                val sig = tool.signature
                val w = 0.28f
                val h = ((w * pageAspect) / sig.aspectRatio.coerceIn(0.4f, 6f)).coerceIn(0.03f, 0.35f)
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, 1f - w),
                    y = (ny - h * 0.5f).coerceIn(0f, 1f - h),
                    w = w,
                    h = h,
                    colorHex = sig.colorHex,
                    strokeWidthPt = sig.strokeWidthPt,
                    aspectRatio = sig.aspectRatio,
                    keepAspect = true,
                    kind = FillSignElementKind.Signature(sig)
                )
            }
            is ArmedFillTool.PlaceText -> {
                val fontPt = 16f
                val (w, h) = measureTextElementSizeNormalized(
                    text = tool.text,
                    bold = tool.bold,
                    fontSizePt = fontPt,
                    pageWPt = pageW,
                    pageHPt = pageH,
                    customTypeface = typefaceFor(tool.text)
                )
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, (1f - w).coerceAtLeast(0f)),
                    y = (ny - h * 0.5f).coerceIn(0f, (1f - h).coerceAtLeast(0f)),
                    w = w,
                    h = h,
                    colorHex = tool.colorHex,
                    fontSizePt = fontPt,
                    aspectRatio = (w * pageAspect) / h.coerceAtLeast(0.001f),
                    keepAspect = true,
                    kind = FillSignElementKind.Text(tool.text, tool.bold)
                )
            }
            is ArmedFillTool.PlaceDate -> {
                val fontPt = 14f
                val (w, h) = measureTextElementSizeNormalized(
                    text = tool.text,
                    bold = false,
                    fontSizePt = fontPt,
                    pageWPt = pageW,
                    pageHPt = pageH,
                    customTypeface = typefaceFor(tool.text)
                )
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, (1f - w).coerceAtLeast(0f)),
                    y = (ny - h * 0.5f).coerceIn(0f, (1f - h).coerceAtLeast(0f)),
                    w = w,
                    h = h,
                    colorHex = tool.colorHex,
                    fontSizePt = fontPt,
                    aspectRatio = (w * pageAspect) / h.coerceAtLeast(0.001f),
                    keepAspect = true,
                    kind = FillSignElementKind.DateText(tool.text)
                )
            }
            is ArmedFillTool.PlaceMark -> {
                val w = 0.048f
                val h = (w * pageAspect).coerceIn(0.025f, 0.12f)
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, (1f - w).coerceAtLeast(0f)),
                    y = (ny - h * 0.5f).coerceIn(0f, (1f - h).coerceAtLeast(0f)),
                    w = w,
                    h = h,
                    colorHex = tool.colorHex,
                    strokeWidthPt = 2.6f,
                    aspectRatio = 1f,
                    keepAspect = true,
                    kind = FillSignElementKind.Mark(tool.markKind)
                )
            }
        }
        pushUndoSnapshot()
        elements = elements + newElement
        selectedElementId = newElement.id
        armedTool = null
    }

    fun executeSave() {
        val src = sourceTempFile ?: return
        if (elements.isEmpty() || isSaving) return
        isSaving = true
        scope.launch {
            val tempRgbaFiles = mutableListOf<File>()
            try {
                val outFile = PdfToolkitRunner.createExportFile(context, displayName, "signed")
                val itemsJson = JSONArray()
                val tmpDir = File(context.cacheDir, "fill_sign_tmp").apply { mkdirs() }

                withContext(Dispatchers.IO) {
                    for (el in elements) {
                        val (pW, pH) = allPageSizesPt[el.pageIndex] ?: currentPageSizePt
                        val item = JSONObject().apply {
                            put("pageIndex", el.pageIndex)
                            put("x", el.x.toDouble())
                            put("y", el.y.toDouble())
                            put("w", el.w.toDouble())
                            put("h", el.h.toDouble())
                        }
                        when (val k = el.kind) {
                            is FillSignElementKind.Signature -> {
                                if (!k.saved.isTyped && k.saved.strokes.isNotEmpty()) {
                                    val strokesArr = JSONArray()
                                    for (stroke in k.saved.strokes) {
                                        val ptsArr = JSONArray()
                                        for (pt in stroke) {
                                            ptsArr.put(JSONArray().apply {
                                                put(pt.x.toDouble())
                                                put(pt.y.toDouble())
                                            })
                                        }
                                        strokesArr.put(ptsArr)
                                    }
                                    item.put("type", "signature")
                                    item.put("colorHex", el.colorHex)
                                    item.put("strokeWidthPt", el.strokeWidthPt.toDouble())
                                    item.put("strokes", strokesArr)
                                } else {
                                    val bmp = renderTypedSignatureToBitmap(k.saved.typedText, el.colorHex, scaleFactor = 4f)
                                    val rgba = File.createTempFile("sig_", ".rgba", tmpDir)
                                    tempRgbaFiles.add(rgba)
                                    try {
                                        PdfNativeBridge.writeBitmapAsRgbaFile(bmp, rgba)
                                    } finally {
                                        bmp.recycle()
                                    }
                                    item.put("type", "image")
                                    item.put("rgbaPath", rgba.absolutePath)
                                }
                            }
                            is FillSignElementKind.Mark -> {
                                item.put("type", "mark")
                                item.put("markKind", k.kind)
                                item.put("colorHex", el.colorHex)
                                item.put("strokeWidthPt", el.strokeWidthPt.toDouble())
                            }
                            is FillSignElementKind.Text -> {
                                val isSimpleAscii = !k.text.contains('\n') && k.text.all { it.code in 32..126 }
                                val fontPt = el.fontSizePt.coerceIn(8f, 72f)
                                if (isSimpleAscii) {
                                    item.put("type", "text")
                                    item.put("text", k.text)
                                    item.put("bold", k.bold)
                                    item.put("colorHex", el.colorHex)
                                    item.put("fontSizePt", fontPt.toDouble())
                                } else {
                                    val bmp = renderUnicodeTextToBitmap(
                                        text = k.text,
                                        colorHex = el.colorHex,
                                        bold = k.bold,
                                        targetBoxWidthPt = el.w * pW,
                                        fontSizePt = fontPt,
                                        scaleFactor = 4f,
                                        customTypeface = typefaceFor(k.text)
                                    )
                                    val rgba = File.createTempFile("txt_", ".rgba", tmpDir)
                                    tempRgbaFiles.add(rgba)
                                    try {
                                        PdfNativeBridge.writeBitmapAsRgbaFile(bmp, rgba)
                                    } finally {
                                        bmp.recycle()
                                    }
                                    item.put("type", "image")
                                    item.put("rgbaPath", rgba.absolutePath)
                                }
                            }
                            is FillSignElementKind.DateText -> {
                                val isSimpleAscii = !k.text.contains('\n') && k.text.all { it.code in 32..126 }
                                val fontPt = el.fontSizePt.coerceIn(8f, 72f)
                                if (isSimpleAscii) {
                                    item.put("type", "text")
                                    item.put("text", k.text)
                                    item.put("bold", false)
                                    item.put("colorHex", el.colorHex)
                                    item.put("fontSizePt", fontPt.toDouble())
                                } else {
                                    val bmp = renderUnicodeTextToBitmap(
                                        text = k.text,
                                        colorHex = el.colorHex,
                                        bold = false,
                                        targetBoxWidthPt = el.w * pW,
                                        fontSizePt = fontPt,
                                        scaleFactor = 4f,
                                        customTypeface = typefaceFor(k.text)
                                    )
                                    val rgba = File.createTempFile("date_", ".rgba", tmpDir)
                                    tempRgbaFiles.add(rgba)
                                    try {
                                        PdfNativeBridge.writeBitmapAsRgbaFile(bmp, rgba)
                                    } finally {
                                        bmp.recycle()
                                    }
                                    item.put("type", "image")
                                    item.put("rgbaPath", rgba.absolutePath)
                                }
                            }
                        }
                        itemsJson.put(item)
                    }
                }

                val opts = JSONObject().apply {
                    put("password", activePassword)
                    put("items", itemsJson)
                }

                val result = PdfNativeBridge.applyFillAndSign(src, outFile, opts.toString())
                when {
                    result.ok -> {
                        val doc = PdfToolkitRunner.recordOutputPdf(repository, outFile, pageCount)
                        savedOutputFile = outFile
                        savedOutputDoc = doc
                        savedSummary = "Saved signed copy · ${result.stampedCount} item${if (result.stampedCount == 1) "" else "s"} across ${result.touchedPages} page${if (result.touchedPages == 1) "" else "s"}"
                    }
                    result.wrongPassword -> {
                        showPasswordDialog = true
                        passwordError = "Incorrect password."
                    }
                    else -> {
                        snackbarHostState.showSnackbar(result.error ?: "Could not save signed PDF.")
                    }
                }
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(e.message ?: "Failed to save signed PDF.")
            } finally {
                tempRgbaFiles.forEach { runCatching { it.delete() } }
                isSaving = false
            }
        }
    }

    val pageElements = remember(elements, currentPageIndex) {
        elements.filter { it.pageIndex == currentPageIndex }
    }
    val selectedElement = remember(elements, selectedElementId) {
        elements.firstOrNull { it.id == selectedElementId }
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
            // Top bar with page navigation & Save action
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
                            if (elements.isNotEmpty() && savedOutputDoc == null) {
                                showUnsavedExitDialog = true
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.testTag("fill_sign_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Fill & Sign",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (pageCount > 0) {
                            Text(
                                text = "Page ${currentPageIndex + 1} / $pageCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (pageCount > 1) {
                        IconButton(
                            onClick = { if (currentPageIndex > 0) currentPageIndex-- },
                            enabled = currentPageIndex > 0,
                            modifier = Modifier.testTag("fill_sign_prev_page")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous page"
                            )
                        }
                        IconButton(
                            onClick = { if (currentPageIndex < pageCount - 1) currentPageIndex++ },
                            enabled = currentPageIndex < pageCount - 1,
                            modifier = Modifier.testTag("fill_sign_next_page")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next page"
                            )
                        }
                    }
                    Button(
                        onClick = { executeSave() },
                        enabled = elements.isNotEmpty() && !isSaving,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .height(40.dp)
                            .testTag("fill_sign_save_button")
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Save,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
            }

            // Armed tool banner
            val currentArmed = armedTool
            if (currentArmed != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = when (currentArmed) {
                                is ArmedFillTool.PlaceSignature -> "Tap on page to place ${currentArmed.signature.label}"
                                is ArmedFillTool.PlaceText -> "Tap on page to place text"
                                is ArmedFillTool.PlaceDate -> "Tap on page to place date"
                                is ArmedFillTool.PlaceMark -> "Tap on page to place mark"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                        TextButton(onClick = { armedTool = null }) {
                            Text("Cancel")
                        }
                    }
                }
            }

            // Main Interactive PDF Canvas Viewport with ONE fixed page-bounds gesture overlay
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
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
                        val primaryColor = MaterialTheme.colorScheme.primary
                        val latestElements by androidx.compose.runtime.rememberUpdatedState(pageElements)
                        val latestAllElements by androidx.compose.runtime.rememberUpdatedState(elements)
                        val latestSelectedId by androidx.compose.runtime.rememberUpdatedState(selectedElementId)
                        val latestArmedTool by androidx.compose.runtime.rememberUpdatedState(armedTool)
                        val latestZoom by androidx.compose.runtime.rememberUpdatedState(zoom)
                        val latestPan by androidx.compose.runtime.rememberUpdatedState(pan)
                        val latestPageSizePt by androidx.compose.runtime.rememberUpdatedState(currentPageSizePt)

                        // Transformed PDF page & pure visual overlays (no nested gesture handlers)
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
                        ) {
                            Image(
                                bitmap = currentPageBitmap!!,
                                contentDescription = "PDF page ${currentPageIndex + 1}",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            // Pure visual rendering of all placed elements on the current page (no nested gesture handlers)
                            for (el in pageElements) {
                                val xPx = el.x * pageWPx
                                val yPx = el.y * pageHPx
                                val wPx = max(el.w * pageWPx, 10f)
                                val hPx = max(el.h * pageHPx, 10f)
                                val wDp = with(density) { wPx.toDp() }
                                val hDp = with(density) { hPx.toDp() }

                                Box(
                                    modifier = Modifier
                                        .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
                                        .size(wDp, hDp)
                                ) {
                                    FillSignElementVisual(
                                        element = el,
                                        pageHPx = pageHPx,
                                        pageHPt = currentPageSizePt.second.coerceAtLeast(1f),
                                        customTypeface = when (val k = el.kind) {
                                            is FillSignElementKind.Text -> typefaceFor(k.text)
                                            is FillSignElementKind.DateText -> typefaceFor(k.text)
                                            else -> null
                                        }
                                    )
                                }
                            }

                            // Selection dashed border + 4 corner handles (visual dots drawn cleanly at inverse zoom scale)
                            val selOnPage = pageElements.firstOrNull { it.id == selectedElementId }
                            if (selOnPage != null) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val l = selOnPage.x * size.width
                                    val t = selOnPage.y * size.height
                                    val w = selOnPage.w * size.width
                                    val h = selOnPage.h * size.height
                                    val r = l + w
                                    val b = t + h
                                    val invZ = 1f / zoom.coerceAtLeast(1f)
                                    drawRect(
                                        color = primaryColor,
                                        topLeft = Offset(l, t),
                                        size = Size(w, h),
                                        style = Stroke(
                                            width = 1.6.dp.toPx() * invZ,
                                            pathEffect = PathEffect.dashPathEffect(
                                                floatArrayOf(8f * invZ, 6f * invZ),
                                                0f
                                            )
                                        )
                                    )
                                    val dotRadius = 6.5.dp.toPx() * invZ
                                    val borderW = 2.dp.toPx() * invZ
                                    for (corner in CORNER_HANDLES) {
                                        val pt = corner.positionIn(l, t, r, b)
                                        drawCircle(color = Color.White, radius = dotRadius + borderW, center = pt)
                                        drawCircle(color = primaryColor, radius = dotRadius, center = pt)
                                    }
                                }
                            }
                        }

                        // Single fixed untransformed gesture overlay covering the viewport
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(pageWPx, pageHPx, currentPageIndex, viewW, viewH) {
                                    val touchSlop = viewConfiguration.touchSlop
                                    val handleScreenRadiusPx = with(density) { 44.dp.toPx() }
                                    val bodyPadScreenPx = with(density) { 8.dp.toPx() }

                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val downScreen = down.position
                                        val startZoom = latestZoom.coerceAtLeast(1f)
                                        val startPan = latestPan
                                        val downLocal = screenToPageLocal(
                                            screenPos = downScreen,
                                            viewW = viewW,
                                            viewH = viewH,
                                            pageW = pageWPx,
                                            pageH = pageHPx,
                                            zoom = startZoom,
                                            pan = startPan
                                        )
                                        val handleRadiusPagePx = handleScreenRadiusPx / startZoom
                                        val pageEls = latestElements
                                        val selEl = pageEls.firstOrNull { it.id == latestSelectedId }

                                        var mode = FillGestureMode.NONE
                                        var targetId: String? = null
                                        var activeHandle: BoxHandle? = null
                                        var originEl: FillSignElement? = null
                                        var anchorCorner = Offset.Zero
                                        var initialAnchorDist = 1f
                                        var undoPushed = false
                                        var movedBeyondSlop = false
                                        var lastScreenPos = downScreen

                                        if (latestArmedTool == null) {
                                            // Priority 1: Resize handles of the currently selected item
                                            if (selEl != null) {
                                                val l = selEl.x * pageWPx
                                                val t = selEl.y * pageHPx
                                                val r = (selEl.x + selEl.w) * pageWPx
                                                val b = (selEl.y + selEl.h) * pageHPx
                                                val hitHandle = hitTestBoxHandle(
                                                    touchPos = downLocal,
                                                    left = l,
                                                    top = t,
                                                    right = r,
                                                    bottom = b,
                                                    handles = CORNER_HANDLES,
                                                    touchRadiusPx = handleRadiusPagePx
                                                )
                                                if (hitHandle != null) {
                                                    mode = FillGestureMode.RESIZE
                                                    targetId = selEl.id
                                                    activeHandle = hitHandle
                                                    originEl = selEl
                                                    val opp = when (hitHandle) {
                                                        BoxHandle.TOP_LEFT -> BoxHandle.BOTTOM_RIGHT
                                                        BoxHandle.TOP_RIGHT -> BoxHandle.BOTTOM_LEFT
                                                        BoxHandle.BOTTOM_LEFT -> BoxHandle.TOP_RIGHT
                                                        else -> BoxHandle.TOP_LEFT
                                                    }
                                                    anchorCorner = opp.positionIn(l, t, r, b)
                                                    val handlePos = hitHandle.positionIn(l, t, r, b)
                                                    initialAnchorDist = max(
                                                        hypot(handlePos.x - anchorCorner.x, handlePos.y - anchorCorner.y),
                                                        12f
                                                    )
                                                }
                                            }
                                            // Priority 2: Body of any existing item (top-most first)
                                            if (mode == FillGestureMode.NONE) {
                                                val padPx = bodyPadScreenPx / startZoom
                                                val hit = pageEls.asReversed().firstOrNull { el ->
                                                    val l = el.x * pageWPx - padPx
                                                    val t = el.y * pageHPx - padPx
                                                    val r = (el.x + el.w) * pageWPx + padPx
                                                    val b = (el.y + el.h) * pageHPx + padPx
                                                    downLocal.x in l..r && downLocal.y in t..b
                                                }
                                                if (hit != null) {
                                                    selectedElementId = hit.id
                                                    mode = FillGestureMode.MOVE
                                                    targetId = hit.id
                                                    originEl = hit
                                                }
                                            }
                                            // Priority 3: Empty space
                                            if (mode == FillGestureMode.NONE) {
                                                mode = FillGestureMode.EMPTY_OR_PAN
                                            }
                                        } else {
                                            mode = FillGestureMode.ARMED_TAP
                                        }

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.filter { it.pressed }
                                            if (pressed.isEmpty()) {
                                                if (!movedBeyondSlop) {
                                                    when (mode) {
                                                        FillGestureMode.ARMED_TAP -> {
                                                            val tool = latestArmedTool
                                                            val insidePage = downLocal.x in 0f..pageWPx && downLocal.y in 0f..pageHPx
                                                            if (tool != null && insidePage) {
                                                                val nx = (downLocal.x / pageWPx).coerceIn(0f, 1f)
                                                                val ny = (downLocal.y / pageHPx).coerceIn(0f, 1f)
                                                                placeElementAt(tool, nx, ny)
                                                            }
                                                        }
                                                        FillGestureMode.EMPTY_OR_PAN -> {
                                                            selectedElementId = null
                                                        }
                                                        else -> Unit
                                                    }
                                                }
                                                break
                                            }

                                            // Multi-touch pinch-zoom / pan always takes over seamlessly
                                            if (pressed.size >= 2) {
                                                mode = FillGestureMode.PINCH_TRANSFORM
                                                movedBeyondSlop = true
                                                val zChange = event.calculateZoom()
                                                val pChange = event.calculatePan()
                                                val newZoom = (latestZoom * zChange).coerceIn(1f, 3.5f)
                                                val maxPanX = (viewW * (newZoom - 1f)) * 0.6f
                                                val maxPanY = (viewH * (newZoom - 1f)) * 0.6f
                                                zoom = newZoom
                                                pan = Offset(
                                                    x = (latestPan.x + pChange.x).coerceIn(-maxPanX, maxPanX),
                                                    y = (latestPan.y + pChange.y).coerceIn(-maxPanY, maxPanY)
                                                )
                                                event.changes.forEach { it.consume() }
                                                continue
                                            }

                                            val ch = pressed.first()
                                            val curScreen = ch.position
                                            val totalScreenDx = curScreen.x - downScreen.x
                                            val totalScreenDy = curScreen.y - downScreen.y
                                            if (!movedBeyondSlop && hypot(totalScreenDx, totalScreenDy) > touchSlop) {
                                                movedBeyondSlop = true
                                            }
                                            if (!movedBeyondSlop) {
                                                lastScreenPos = curScreen
                                                continue
                                            }

                                            val curLocal = screenToPageLocal(
                                                screenPos = curScreen,
                                                viewW = viewW,
                                                viewH = viewH,
                                                pageW = pageWPx,
                                                pageH = pageHPx,
                                                zoom = latestZoom,
                                                pan = latestPan
                                            )

                                            when (mode) {
                                                FillGestureMode.MOVE -> {
                                                    val orig = originEl ?: continue
                                                    if (!undoPushed) {
                                                        pushUndoSnapshot(latestAllElements)
                                                        undoPushed = true
                                                    }
                                                    val newX = (orig.x + (curLocal.x - downLocal.x) / pageWPx).coerceIn(0f, (1f - orig.w).coerceAtLeast(0f))
                                                    val newY = (orig.y + (curLocal.y - downLocal.y) / pageHPx).coerceIn(0f, (1f - orig.h).coerceAtLeast(0f))
                                                    elements = latestAllElements.map { item ->
                                                        if (item.id == targetId) item.copy(x = newX, y = newY) else item
                                                    }
                                                    ch.consume()
                                                }
                                                FillGestureMode.RESIZE -> {
                                                    val orig = originEl ?: continue
                                                    val hKind = activeHandle ?: continue
                                                    if (!undoPushed) {
                                                        pushUndoSnapshot(latestAllElements)
                                                        undoPushed = true
                                                    }
                                                    val curDist = max(
                                                        hypot(curLocal.x - anchorCorner.x, curLocal.y - anchorCorner.y),
                                                        12f
                                                    )
                                                    val scale = (curDist / initialAnchorDist).coerceIn(0.25f, 4.5f)
                                                    val (pWPt, pHPt) = latestPageSizePt
                                                    val isTextItem = orig.kind is FillSignElementKind.Text ||
                                                        orig.kind is FillSignElementKind.DateText

                                                    val (newW, newH, newFontPt) = if (isTextItem) {
                                                        val txt = when (val k = orig.kind) {
                                                            is FillSignElementKind.Text -> k.text
                                                            is FillSignElementKind.DateText -> k.text
                                                            else -> ""
                                                        }
                                                        val isBold = (orig.kind as? FillSignElementKind.Text)?.bold ?: false
                                                        val scaledFontPt = (orig.fontSizePt * scale).coerceIn(8f, 72f)
                                                        val (mw, mh) = measureTextElementSizeNormalized(
                                                            text = txt,
                                                            bold = isBold,
                                                            fontSizePt = scaledFontPt,
                                                            pageWPt = pWPt,
                                                            pageHPt = pHPt,
                                                            customTypeface = typefaceFor(txt)
                                                        )
                                                        Triple(mw, mh, scaledFontPt)
                                                    } else {
                                                        // Aspect-ratio-locked anchored resize for Signature & Mark
                                                        val ar = orig.aspectRatio.coerceIn(0.35f, 6.5f)
                                                        val pageAr = if (pHPt > 0f) pWPt / pHPt else 0.77f
                                                        var nw = (orig.w * scale).coerceIn(0.03f, 0.96f)
                                                        var nh = (nw * pageAr) / ar
                                                        if (nh > 0.85f) {
                                                            nh = 0.85f
                                                            nw = (nh * ar) / pageAr
                                                        }
                                                        if (nh < 0.025f) {
                                                            nh = 0.025f
                                                            nw = (nh * ar) / pageAr
                                                        }
                                                        Triple(nw, nh, orig.fontSizePt)
                                                    }

                                                    val anchorNormX = anchorCorner.x / pageWPx
                                                    val anchorNormY = anchorCorner.y / pageHPx
                                                    val newX = when (hKind) {
                                                        BoxHandle.TOP_LEFT, BoxHandle.BOTTOM_LEFT -> anchorNormX - newW
                                                        else -> anchorNormX
                                                    }.coerceIn(0f, (1f - newW).coerceAtLeast(0f))
                                                    val newY = when (hKind) {
                                                        BoxHandle.TOP_LEFT, BoxHandle.TOP_RIGHT -> anchorNormY - newH
                                                        else -> anchorNormY
                                                    }.coerceIn(0f, (1f - newH).coerceAtLeast(0f))

                                                    elements = latestAllElements.map { item ->
                                                        if (item.id == targetId) {
                                                            item.copy(x = newX, y = newY, w = newW, h = newH, fontSizePt = newFontPt)
                                                        } else item
                                                    }
                                                    ch.consume()
                                                }
                                                FillGestureMode.EMPTY_OR_PAN -> {
                                                    if (latestZoom > 1.01f) {
                                                        val maxPanX = (viewW * (latestZoom - 1f)) * 0.6f
                                                        val maxPanY = (viewH * (latestZoom - 1f)) * 0.6f
                                                        val stepX = curScreen.x - lastScreenPos.x
                                                        val stepY = curScreen.y - lastScreenPos.y
                                                        pan = Offset(
                                                            x = (latestPan.x + stepX).coerceIn(-maxPanX, maxPanX),
                                                            y = (latestPan.y + stepY).coerceIn(-maxPanY, maxPanY)
                                                        )
                                                        ch.consume()
                                                    }
                                                }
                                                else -> Unit
                                            }
                                            lastScreenPos = curScreen
                                        }
                                    }
                                }
                        )

                        // Contextual floating action pill anchored above (or below) the selected item in viewport space
                        val selOnPage = pageElements.firstOrNull { it.id == selectedElementId }
                        if (selOnPage != null) {
                            val pageLeftInView = (viewW - pageWPx) * 0.5f
                            val pageTopInView = (viewH - pageHPx) * 0.5f
                            val pageCenterX = viewW * 0.5f
                            val pageCenterY = viewH * 0.5f

                            val itemCenterLocalX = (selOnPage.x + selOnPage.w * 0.5f) * pageWPx
                            val itemTopLocalY = selOnPage.y * pageHPx
                            val itemBottomLocalY = (selOnPage.y + selOnPage.h) * pageHPx

                            val itemCenterScreenX = pageCenterX + (pageLeftInView + itemCenterLocalX - pageCenterX) * zoom + pan.x
                            val itemTopScreenY = pageCenterY + (pageTopInView + itemTopLocalY - pageCenterY) * zoom + pan.y
                            val itemBottomScreenY = pageCenterY + (pageTopInView + itemBottomLocalY - pageCenterY) * zoom + pan.y

                            val canEdit = selOnPage.kind is FillSignElementKind.Text ||
                                selOnPage.kind is FillSignElementKind.DateText
                            val estPillW = with(density) { (if (canEdit) 232.dp else 166.dp).toPx() }
                            val pillH = with(density) { 44.dp.toPx() }
                            val gapPx = with(density) { 14.dp.toPx() }
                            val edgePadPx = with(density) { 8.dp.toPx() }

                            val pillX = (itemCenterScreenX - estPillW * 0.5f)
                                .coerceIn(edgePadPx, (viewW - estPillW - edgePadPx).coerceAtLeast(edgePadPx))
                            val preferredAboveY = itemTopScreenY - pillH - gapPx
                            val pillY = if (preferredAboveY >= edgePadPx) {
                                preferredAboveY
                            } else {
                                (itemBottomScreenY + gapPx).coerceIn(
                                    edgePadPx,
                                    (viewH - pillH - edgePadPx).coerceAtLeast(edgePadPx)
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shadowElevation = 6.dp,
                                tonalElevation = 6.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .offset { IntOffset(pillX.roundToInt(), pillY.roundToInt()) }
                                    .testTag("fill_sign_selection_bar")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (canEdit) {
                                        TextButton(
                                            onClick = {
                                                editingElementId = selOnPage.id
                                                showTextDialog = true
                                            },
                                            modifier = Modifier
                                                .height(40.dp)
                                                .testTag("fill_sign_edit_selected")
                                        ) {
                                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Edit", maxLines = 1, softWrap = false)
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            pushUndoSnapshot()
                                            val dup = selOnPage.copy(
                                                id = UUID.randomUUID().toString(),
                                                x = (selOnPage.x + 0.03f).coerceIn(0f, (1f - selOnPage.w).coerceAtLeast(0f)),
                                                y = (selOnPage.y + 0.03f).coerceIn(0f, (1f - selOnPage.h).coerceAtLeast(0f))
                                            )
                                            elements = elements + dup
                                            selectedElementId = dup.id
                                        },
                                        modifier = Modifier
                                            .height(40.dp)
                                            .testTag("fill_sign_duplicate_selected")
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Duplicate", maxLines = 1, softWrap = false)
                                    }
                                    IconButton(
                                        onClick = {
                                            pushUndoSnapshot()
                                            elements = elements.filterNot { it.id == selOnPage.id }
                                            selectedElementId = null
                                        },
                                        modifier = Modifier
                                            .size(40.dp)
                                            .testTag("fill_sign_delete_selected")
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Tool Dock
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FillDockButton(
                        icon = Icons.Rounded.Draw,
                        label = "Sign",
                        active = armedTool is ArmedFillTool.PlaceSignature,
                        testTag = "fill_tool_sign",
                        onClick = { showSignaturePicker = true }
                    )
                    FillDockButton(
                        icon = Icons.Rounded.TextFields,
                        label = "Text",
                        active = armedTool is ArmedFillTool.PlaceText,
                        testTag = "fill_tool_text",
                        onClick = {
                            editingElementId = null
                            showTextDialog = true
                        }
                    )
                    FillDockButton(
                        icon = Icons.Rounded.CalendarToday,
                        label = "Date",
                        active = armedTool is ArmedFillTool.PlaceDate,
                        testTag = "fill_tool_date",
                        onClick = { showDateSheet = true }
                    )
                    FillDockButton(
                        icon = Icons.Rounded.CheckBox,
                        label = "Marks",
                        active = armedTool is ArmedFillTool.PlaceMark,
                        testTag = "fill_tool_marks",
                        onClick = { showMarkSheet = true }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (undoStack.isNotEmpty()) {
                                    redoStack.add(elements)
                                    elements = undoStack.removeAt(undoStack.lastIndex)
                                    selectedElementId = null
                                }
                            },
                            enabled = undoStack.isNotEmpty(),
                            modifier = Modifier.testTag("fill_tool_undo")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.cd_undo))
                        }
                        IconButton(
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    undoStack.add(elements)
                                    elements = redoStack.removeAt(redoStack.lastIndex)
                                    selectedElementId = null
                                }
                            },
                            enabled = redoStack.isNotEmpty(),
                            modifier = Modifier.testTag("fill_tool_redo")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.cd_redo))
                        }
                    }
                }
            }
        }
    }

    // ---- Sheets & Dialogs ----

    if (showSignaturePicker) {
        SignaturePickerBottomSheet(
            signatures = savedSignatures,
            onSelectSignature = { sig ->
                showSignaturePicker = false
                armedTool = ArmedFillTool.PlaceSignature(sig)
            },
            onDeleteSignature = { id ->
                scope.launch {
                    savedSignatures = SignatureStore.deleteSignature(context, id)
                }
            },
            onOpenCreate = { tab ->
                showSignaturePicker = false
                createSignatureTab = tab
                showCreateSignature = true
            },
            onDismiss = { showSignaturePicker = false }
        )
    }

    if (showCreateSignature) {
        CreateSignatureSheet(
            initialTab = createSignatureTab,
            onConfirm = { sig, saveForReuse ->
                showCreateSignature = false
                if (saveForReuse) {
                    scope.launch {
                        savedSignatures = SignatureStore.saveSignature(context, sig)
                    }
                }
                armedTool = ArmedFillTool.PlaceSignature(sig)
            },
            onDismiss = { showCreateSignature = false }
        )
    }

    if (showTextDialog) {
        val editing = elements.firstOrNull { it.id == editingElementId }
        val initialText = when (val k = editing?.kind) {
            is FillSignElementKind.Text -> k.text
            is FillSignElementKind.DateText -> k.text
            else -> ""
        }
        val initialBold = (editing?.kind as? FillSignElementKind.Text)?.bold ?: false
        val initialColor = editing?.colorHex ?: "#111827"
        var textValue by remember(editingElementId) { mutableStateOf(initialText) }
        var isBold by remember(editingElementId) { mutableStateOf(initialBold) }
        var chosenColor by remember(editingElementId) { mutableStateOf(initialColor) }

        AlertDialog(
            onDismissRequest = {
                showTextDialog = false
                editingElementId = null
            },
            title = { Text(if (editing != null) "Edit Text" else "Add Text") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = textValue,
                        onValueChange = { textValue = it },
                        label = { Text("Text (English or বাংলা)") },
                        minLines = 1,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fill_text_input")
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Checkbox(checked = isBold, onCheckedChange = { isBold = it })
                        Text("Bold")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SIGNATURE_INK_SWATCHES.forEach { sw ->
                            val sel = chosenColor.equals(sw.hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.RadioButton) { chosenColor = sw.hex },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (sel) 28.dp else 22.dp)
                                        .clip(CircleShape)
                                        .background(Color(sw.colorArgb))
                                        .border(
                                            if (sel) 3.dp else 1.dp,
                                            if (sel) MaterialTheme.colorScheme.primary else Color.LightGray,
                                            CircleShape
                                        )
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = textValue.trimEnd()
                        if (clean.isNotEmpty()) {
                            if (editing != null) {
                                pushUndoSnapshot()
                                val (pWPt, pHPt) = currentPageSizePt
                                elements = elements.map { el ->
                                    if (el.id == editing.id) {
                                        val updatedKind = when (el.kind) {
                                            is FillSignElementKind.DateText -> FillSignElementKind.DateText(clean)
                                            else -> FillSignElementKind.Text(clean, isBold)
                                        }
                                        val boldFlag = (updatedKind as? FillSignElementKind.Text)?.bold ?: false
                                        val (mw, mh) = measureTextElementSizeNormalized(
                                            text = clean,
                                            bold = boldFlag,
                                            fontSizePt = el.fontSizePt,
                                            pageWPt = pWPt,
                                            pageHPt = pHPt,
                                            customTypeface = typefaceFor(clean)
                                        )
                                        el.copy(
                                            x = el.x.coerceIn(0f, (1f - mw).coerceAtLeast(0f)),
                                            y = el.y.coerceIn(0f, (1f - mh).coerceAtLeast(0f)),
                                            w = mw,
                                            h = mh,
                                            colorHex = chosenColor,
                                            kind = updatedKind
                                        )
                                    } else el
                                }
                            } else {
                                armedTool = ArmedFillTool.PlaceText(clean, isBold, chosenColor)
                            }
                        }
                        showTextDialog = false
                        editingElementId = null
                    },
                    enabled = textValue.isNotBlank(),
                    modifier = Modifier.testTag("fill_text_confirm")
                ) {
                    Text(if (editing != null) "Update" else "Place")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showTextDialog = false
                    editingElementId = null
                }) { Text("Cancel") }
            }
        )
    }

    if (showDateSheet) {
        val now = remember { Date() }
        val presets = remember(now) {
            listOf(
                SimpleDateFormat("dd MMM yyyy", Locale.US).format(now),
                SimpleDateFormat("dd/MM/yyyy", Locale.US).format(now),
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now),
                SimpleDateFormat("MMM dd, yyyy", Locale.US).format(now)
            )
        }
        var customDate by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showDateSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Insert Date", style = MaterialTheme.typography.titleLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { d ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                showDateSheet = false
                                armedTool = ArmedFillTool.PlaceDate(d, "#111827")
                            },
                            label = { Text(d) },
                            modifier = Modifier.testTag("fill_date_preset_$d")
                        )
                    }
                }
                OutlinedTextField(
                    value = customDate,
                    onValueChange = { customDate = it },
                    label = { Text("Custom date") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (customDate.isNotBlank()) {
                            showDateSheet = false
                            armedTool = ArmedFillTool.PlaceDate(customDate.trim(), "#111827")
                        }
                    },
                    enabled = customDate.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Place Custom Date")
                }
            }
        }
    }

    if (showMarkSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMarkSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Insert Mark", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    listOf(
                        "check" to "✓",
                        "cross" to "✗",
                        "dot" to "•",
                        "circle" to "○"
                    ).forEach { (kind, glyph) ->
                        Surface(
                            onClick = {
                                showMarkSheet = false
                                armedTool = ArmedFillTool.PlaceMark(kind, "#111827")
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .size(64.dp)
                                .testTag("fill_mark_$kind")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(glyph, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showColorDialog && selectedElement != null) {
        AlertDialog(
            onDismissRequest = { showColorDialog = false },
            title = { Text("Ink Color") },
            text = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    SIGNATURE_INK_SWATCHES.forEach { sw ->
                        val sel = selectedElement.colorHex.equals(sw.hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    pushUndoSnapshot()
                                    elements = elements.map { el ->
                                        if (el.id == selectedElement.id) {
                                            val newKind = if (el.kind is FillSignElementKind.Signature) {
                                                FillSignElementKind.Signature(el.kind.saved.copy(colorHex = sw.hex))
                                            } else el.kind
                                            el.copy(colorHex = sw.hex, kind = newKind)
                                        } else el
                                    }
                                    showColorDialog = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (sel) 34.dp else 28.dp)
                                    .clip(CircleShape)
                                    .background(Color(sw.colorArgb))
                                    .border(
                                        if (sel) 3.dp else 1.dp,
                                        if (sel) MaterialTheme.colorScheme.primary else Color.LightGray,
                                        CircleShape
                                    )
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showColorDialog = false }) { Text("Close") }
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
                    val unlockedTmp = File.createTempFile("fs_unlocked_", ".pdf", File(context.cacheDir, "pdf_toolkit_tmp").apply { mkdirs() })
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
            title = { Text("Signed PDF Saved") },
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
                TextButton(onClick = { savedOutputDoc = null; onBack() }) {
                    Text("Done")
                }
            }
        )
    }

    if (showUnsavedExitDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedExitDialog = false },
            title = { Text(stringResource(R.string.dialog_unsaved_title)) },
            text = { Text("Discard placed signatures and fields on this PDF?") },
            confirmButton = {
                Button(onClick = {
                    showUnsavedExitDialog = false
                    onBack()
                }) { Text(stringResource(R.string.dialog_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showUnsavedExitDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

@Composable
private fun FillDockButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(22.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = fg)
    }
}

private enum class FillGestureMode {
    NONE,
    RESIZE,
    MOVE,
    EMPTY_OR_PAN,
    ARMED_TAP,
    PINCH_TRANSFORM
}

/**
 * Pure visual renderer for a placed Fill & Sign element.
 * Zero nested gesture modifiers — all input is handled by the single fixed page-bounds overlay.
 * Text and Date items render via Android [StaticLayout] + [TextPaint] matching PDF export 1:1.
 */
@Composable
private fun FillSignElementVisual(
    element: FillSignElement,
    pageHPx: Float,
    pageHPt: Float,
    customTypeface: Typeface?
) {
    val color = remember(element.colorHex) { hexToComposeColor(element.colorHex) }
    val androidColor = remember(element.colorHex) { parseColorHexSafe(element.colorHex) }

    when (val k = element.kind) {
        is FillSignElementKind.Signature -> {
            SignaturePreviewCanvas(
                signature = k.saved.copy(colorHex = element.colorHex),
                modifier = Modifier.fillMaxSize()
            )
        }
        is FillSignElementKind.Mark -> {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val sw = (size.minDimension * 0.14f).coerceIn(2f, 10f)
                val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
                when (k.kind) {
                    "check" -> {
                        val p = androidx.compose.ui.graphics.Path().apply {
                            moveTo(size.width * 0.18f, size.height * 0.54f)
                            lineTo(size.width * 0.42f, size.height * 0.78f)
                            lineTo(size.width * 0.84f, size.height * 0.22f)
                        }
                        drawPath(p, color = color, style = st)
                    }
                    "cross" -> {
                        drawLine(color, Offset(size.width * 0.2f, size.height * 0.2f), Offset(size.width * 0.8f, size.height * 0.8f), sw, StrokeCap.Round)
                        drawLine(color, Offset(size.width * 0.8f, size.height * 0.2f), Offset(size.width * 0.2f, size.height * 0.8f), sw, StrokeCap.Round)
                    }
                    "dot" -> {
                        drawCircle(color = color, radius = size.minDimension * 0.30f)
                    }
                    "circle" -> {
                        drawCircle(color = color, radius = size.minDimension * 0.36f, style = st)
                    }
                }
            }
        }
        is FillSignElementKind.Text, is FillSignElementKind.DateText -> {
            val text = when (k) {
                is FillSignElementKind.Text -> k.text
                is FillSignElementKind.DateText -> k.text
                else -> ""
            }
            val isBold = (k as? FillSignElementKind.Text)?.bold ?: false
            val ptToPx = pageHPx / pageHPt.coerceAtLeast(1f)

            Canvas(modifier = Modifier.fillMaxSize()) {
                val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG or TextPaint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = if (customTypeface != null) {
                        Typeface.create(customTypeface, if (isBold) Typeface.BOLD else Typeface.NORMAL)
                    } else {
                        Typeface.create(Typeface.DEFAULT, if (isBold) Typeface.BOLD else Typeface.NORMAL)
                    }
                    textSize = (element.fontSizePt * ptToPx).coerceAtLeast(4f)
                    this.color = androidColor
                }
                val lines = text.ifEmpty { " " }.split('\n')
                val widestLine = lines.maxOfOrNull { paint.measureText(it) } ?: 16f
                val layoutW = ceil(widestLine).toInt().coerceAtLeast(8)
                val layout = StaticLayout.Builder
                    .obtain(text.ifEmpty { " " }, 0, text.ifEmpty { " " }.length, paint, layoutW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(true)
                    .build()

                val padX = 4f * ptToPx
                val padY = 3f * ptToPx
                val nc = drawContext.canvas.nativeCanvas
                nc.save()
                nc.translate(padX, padY)
                layout.draw(nc)
                nc.restore()
            }
        }
    }
}
