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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import kotlin.math.max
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
                val lines = tool.text.split('\n').size.coerceAtLeast(1)
                val maxLen = tool.text.split('\n').maxOfOrNull { it.length } ?: 1
                val w = (0.06f + maxLen * 0.017f).coerceIn(0.16f, 0.65f)
                val h = (0.032f * lines).coerceIn(0.035f, 0.35f)
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, 1f - w),
                    y = (ny - h * 0.5f).coerceIn(0f, 1f - h),
                    w = w,
                    h = h,
                    colorHex = tool.colorHex,
                    aspectRatio = (w * pageAspect) / h,
                    keepAspect = false,
                    kind = FillSignElementKind.Text(tool.text, tool.bold)
                )
            }
            is ArmedFillTool.PlaceDate -> {
                val w = (0.06f + tool.text.length * 0.016f).coerceIn(0.18f, 0.42f)
                val h = 0.034f
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, 1f - w),
                    y = (ny - h * 0.5f).coerceIn(0f, 1f - h),
                    w = w,
                    h = h,
                    colorHex = tool.colorHex,
                    aspectRatio = (w * pageAspect) / h,
                    keepAspect = false,
                    kind = FillSignElementKind.DateText(tool.text)
                )
            }
            is ArmedFillTool.PlaceMark -> {
                val w = 0.048f
                val h = (w * pageAspect).coerceIn(0.025f, 0.12f)
                FillSignElement(
                    pageIndex = currentPageIndex,
                    x = (nx - w * 0.5f).coerceIn(0f, 1f - w),
                    y = (ny - h * 0.5f).coerceIn(0f, 1f - h),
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
                                val fontPt = (el.h * pH * 0.68f).coerceIn(7f, 72f)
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
                                        scaleFactor = 4f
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
                                val fontPt = (el.h * pH * 0.68f).coerceIn(7f, 48f)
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
                                        scaleFactor = 4f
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

            // Main Interactive PDF Canvas Viewport
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                    .pointerInput(Unit) {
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
                                .pointerInput(armedTool, pageWPx, pageHPx) {
                                    detectTapGestures { tapOffset ->
                                        val tool = armedTool
                                        if (tool != null) {
                                            val nx = (tapOffset.x / pageWPx).coerceIn(0f, 1f)
                                            val ny = (tapOffset.y / pageHPx).coerceIn(0f, 1f)
                                            placeElementAt(tool, nx, ny)
                                        } else {
                                            selectedElementId = null
                                        }
                                    }
                                }
                        ) {
                            Image(
                                bitmap = currentPageBitmap!!,
                                contentDescription = "PDF page ${currentPageIndex + 1}",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            // Render placed elements on current page
                            for (el in pageElements) {
                                val isSelected = el.id == selectedElementId
                                PlacedElementOverlay(
                                    element = el,
                                    pageWPx = pageWPx,
                                    pageHPx = pageHPx,
                                    pageAspect = pageAspect,
                                    zoom = zoom,
                                    isSelected = isSelected,
                                    onSelect = { selectedElementId = el.id },
                                    onDragStart = { pushUndoSnapshot() },
                                    onMove = { dxNorm, dyNorm ->
                                        elements = elements.map { item ->
                                            if (item.id == el.id) {
                                                item.copy(
                                                    x = (item.x + dxNorm).coerceIn(0f, (1f - item.w).coerceAtLeast(0f)),
                                                    y = (item.y + dyNorm).coerceIn(0f, (1f - item.h).coerceAtLeast(0f))
                                                )
                                            } else item
                                        }
                                    },
                                    onResizeStart = { pushUndoSnapshot() },
                                    onResize = { dwNorm, dhNorm ->
                                        elements = elements.map { item ->
                                            if (item.id == el.id) {
                                                val newW = (item.w + dwNorm).coerceIn(0.03f, 1f - item.x)
                                                val newH = if (item.keepAspect) {
                                                    ((newW * pageAspect) / item.aspectRatio.coerceIn(0.3f, 6f))
                                                        .coerceIn(0.02f, 1f - item.y)
                                                } else {
                                                    (item.h + dhNorm).coerceIn(0.025f, 1f - item.y)
                                                }
                                                item.copy(w = newW, h = newH)
                                            } else item
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Floating selection actions pill
            if (selectedElement != null) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("fill_sign_selection_bar")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        val canEdit = selectedElement.kind is FillSignElementKind.Text ||
                            selectedElement.kind is FillSignElementKind.DateText
                        if (canEdit) {
                            IconButton(
                                onClick = {
                                    editingElementId = selectedElement.id
                                    showTextDialog = true
                                },
                                modifier = Modifier.testTag("fill_sign_edit_selected")
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit text")
                            }
                        }
                        IconButton(
                            onClick = { showColorDialog = true },
                            modifier = Modifier.testTag("fill_sign_color_selected")
                        ) {
                            Icon(
                                Icons.Rounded.Palette,
                                contentDescription = "Change color",
                                tint = hexToComposeColor(selectedElement.colorHex)
                            )
                        }
                        IconButton(
                            onClick = {
                                pushUndoSnapshot()
                                val dup = selectedElement.copy(
                                    id = UUID.randomUUID().toString(),
                                    x = (selectedElement.x + 0.03f).coerceIn(0f, (1f - selectedElement.w).coerceAtLeast(0f)),
                                    y = (selectedElement.y + 0.03f).coerceIn(0f, (1f - selectedElement.h).coerceAtLeast(0f))
                                )
                                elements = elements + dup
                                selectedElementId = dup.id
                            },
                            modifier = Modifier.testTag("fill_sign_duplicate_selected")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate")
                        }
                        IconButton(
                            onClick = {
                                pushUndoSnapshot()
                                elements = elements.filterNot { it.id == selectedElement.id }
                                selectedElementId = null
                            },
                            modifier = Modifier.testTag("fill_sign_delete_selected")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete",
                                tint = MaterialTheme.colorScheme.error
                            )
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
                                elements = elements.map { el ->
                                    if (el.id == editing.id) {
                                        val updatedKind = when (el.kind) {
                                            is FillSignElementKind.DateText -> FillSignElementKind.DateText(clean)
                                            else -> FillSignElementKind.Text(clean, isBold)
                                        }
                                        el.copy(colorHex = chosenColor, kind = updatedKind)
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

@Composable
private fun PlacedElementOverlay(
    element: FillSignElement,
    pageWPx: Float,
    pageHPx: Float,
    pageAspect: Float,
    zoom: Float,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDragStart: () -> Unit,
    onMove: (dxNorm: Float, dyNorm: Float) -> Unit,
    onResizeStart: () -> Unit,
    onResize: (dwNorm: Float, dhNorm: Float) -> Unit
) {
    val density = LocalDensity.current
    val xPx = element.x * pageWPx
    val yPx = element.y * pageHPx
    val wPx = max(element.w * pageWPx, 18f)
    val hPx = max(element.h * pageHPx, 18f)
    val wDp = with(density) { wPx.toDp() }
    val hDp = with(density) { hPx.toDp() }
    val color = remember(element.colorHex) { hexToComposeColor(element.colorHex) }
    val primaryColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .offset { IntOffset(xPx.roundToInt(), yPx.roundToInt()) }
            .size(wDp, hDp)
            .pointerInput(element.id) {
                detectTapGestures { onSelect() }
            }
            .pointerInput(element.id, pageWPx, pageHPx, zoom) {
                detectDragGestures(
                    onDragStart = {
                        onSelect()
                        onDragStart()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onMove(dragAmount.x / pageWPx, dragAmount.y / pageHPx)
                    }
                )
            }
    ) {
        // Element content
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
            is FillSignElementKind.Text -> {
                val lines = k.text.split('\n').size.coerceAtLeast(1)
                val fontSp = with(density) { (hPx / lines * 0.70f).toSp() }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = k.text,
                        color = color,
                        fontWeight = if (k.bold) FontWeight.Bold else FontWeight.Normal,
                        fontSize = fontSp,
                        lineHeight = fontSp * 1.15f
                    )
                }
            }
            is FillSignElementKind.DateText -> {
                val fontSp = with(density) { (hPx * 0.68f).toSp() }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = k.text,
                        color = color,
                        fontSize = fontSp,
                        maxLines = 1
                    )
                }
            }
        }

        // Dashed forest-green selection border + bottom-right resize handle
        if (isSelected) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    color = primaryColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, size.height),
                    style = Stroke(
                        width = 1.6.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 12.dp, y = 12.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(primaryColor)
                    .border(2.dp, Color.White, CircleShape)
                    .pointerInput(element.id, pageWPx, pageHPx, pageAspect) {
                        detectDragGestures(
                            onDragStart = { onResizeStart() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                onResize(dragAmount.x / pageWPx, dragAmount.y / pageHPx)
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenWith,
                    contentDescription = "Resize",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}
