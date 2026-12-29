package com.example.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.components.PdfPasswordPromptDialog
import com.example.ui.components.SelectPdfBottomSheet
import com.leafpress.app.engine.OcrNativeBridge
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private enum class OcrSourceKind {
    NONE,
    PDF,
    IMAGE
}

private enum class OcrOutputMode(val routeValue: String, val label: String) {
    EXTRACT_TEXT("extract", "Extract Text"),
    SEARCHABLE_PDF("searchable", "Searchable PDF");

    companion object {
        fun fromRouteValue(value: String): OcrOutputMode =
            if (value.equals(SEARCHABLE_PDF.routeValue, ignoreCase = true)) {
                SEARCHABLE_PDF
            } else {
                EXTRACT_TEXT
            }
    }
}

private enum class OcrPageRangeMode(val label: String) {
    ALL("All Pages"),
    CURRENT("Current Page"),
    CUSTOM("Custom Range")
}

private data class OcrTextResult(
    val text: String,
    val totalWords: Int,
    val avgConfidence: Float,
    val pagesProcessed: Int,
    val maxDeskewDeg: Float,
    val invertedPages: Int
)

private data class OcrSearchablePdfResult(
    val document: RecentDocument,
    val outputFile: File,
    val pagesProcessed: Int,
    val totalWords: Int,
    val avgConfidence: Float
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrScreen(
    initialPdfUri: String = "",
    initialDisplayName: String = "",
    initialPageIndex: Int = -1,
    initialMode: String = "extract",
    recentPdfs: List<RecentDocument>,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val banglaFontFamily = remember(context) {
        val tf = loadBundledBanglaTypeface(context)
        if (tf !== Typeface.DEFAULT) FontFamily(tf) else FontFamily.Default
    }

    var sourceKind by remember {
        mutableStateOf(if (initialPdfUri.isNotBlank()) OcrSourceKind.PDF else OcrSourceKind.NONE)
    }
    var selectedPdfUri by remember { mutableStateOf(initialPdfUri) }
    var selectedDisplayName by remember { mutableStateOf(initialDisplayName.ifBlank { "document.pdf" }) }
    var hasReaderPage by remember { mutableStateOf(initialPageIndex >= 0 && initialPdfUri.isNotBlank()) }
    var readerPageIndex by remember { mutableIntStateOf(initialPageIndex.coerceAtLeast(0)) }

    // PDF rendering / unlock state
    var pdfTempFile by remember { mutableStateOf<File?>(null) }
    var pdfWorkingFile by remember { mutableStateOf<File?>(null) }
    var pdfPfd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var pdfRenderer by remember { mutableStateOf<PdfRenderer?>(null) }
    val renderMutex = remember { Mutex() }
    var pdfPageCount by remember { mutableIntStateOf(0) }
    var isLoadingSource by remember { mutableStateOf(false) }
    var sourceError by remember { mutableStateOf<String?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var isUnlocking by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var showRecentPdfSheet by remember { mutableStateOf(false) }

    // PDF range controls
    var pageRangeMode by remember {
        mutableStateOf(if (initialPageIndex >= 0 && initialPdfUri.isNotBlank()) OcrPageRangeMode.CURRENT else OcrPageRangeMode.ALL)
    }
    var customRangeText by remember { mutableStateOf("") }

    // Image pre-flight state
    var imageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var imageRotationDeg by remember { mutableIntStateOf(0) }
    var cropRect by remember { mutableStateOf(NormalizedCropRect()) }
    var pendingCameraPhotoFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    // OCR settings
    var selectedLang by remember { mutableStateOf("eng+ben") }
    var outputMode by remember { mutableStateOf(OcrOutputMode.fromRouteValue(initialMode)) }
    var enhancePhoto by remember { mutableStateOf(false) }

    // Running state
    var runningJob by remember { mutableStateOf<Job?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var progressMessage by remember { mutableStateOf("") }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var runError by remember { mutableStateOf<String?>(null) }

    // Results
    var textResult by remember { mutableStateOf<OcrTextResult?>(null) }
    var editableText by remember { mutableStateOf("") }
    var pdfResult by remember { mutableStateOf<OcrSearchablePdfResult?>(null) }

    fun closePdfResources() {
        runCatching { pdfRenderer?.close() }
        pdfRenderer = null
        runCatching { pdfPfd?.close() }
        pdfPfd = null
        if (pdfWorkingFile != null && pdfWorkingFile != pdfTempFile) {
            runCatching { pdfWorkingFile?.delete() }
        }
        pdfWorkingFile = null
        runCatching { pdfTempFile?.delete() }
        pdfTempFile = null
        pdfPageCount = 0
    }

    fun clearImageResource() {
        val old = imageBitmap
        imageBitmap = null
        old?.recycle()
        imageRotationDeg = 0
        cropRect = NormalizedCropRect()
    }

    fun clearResults() {
        textResult = null
        editableText = ""
        pdfResult = null
        runError = null
    }

    fun openPdfFileIntoRenderer(file: File): Boolean {
        return try {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            if (renderer.pageCount <= 0) {
                renderer.close()
                pfd.close()
                sourceError = "This PDF has no pages."
                false
            } else {
                runCatching { pdfRenderer?.close() }
                runCatching { pdfPfd?.close() }
                pdfPfd = pfd
                pdfRenderer = renderer
                pdfWorkingFile = file
                pdfPageCount = renderer.pageCount
                if (readerPageIndex >= renderer.pageCount) {
                    readerPageIndex = 0
                }
                true
            }
        } catch (_: SecurityException) {
            pdfWorkingFile = file
            passwordError = null
            showPasswordDialog = true
            false
        } catch (e: Exception) {
            sourceError = e.message ?: "Could not open PDF for OCR."
            false
        }
    }

    fun loadPdfFromUri(uriString: String, name: String, pageIdx: Int = -1) {
        clearResults()
        clearImageResource()
        closePdfResources()
        sourceKind = OcrSourceKind.PDF
        selectedPdfUri = uriString
        selectedDisplayName = name.ifBlank { "document.pdf" }
        hasReaderPage = pageIdx >= 0
        readerPageIndex = pageIdx.coerceAtLeast(0)
        pageRangeMode = if (hasReaderPage) OcrPageRangeMode.CURRENT else OcrPageRangeMode.ALL
        customRangeText = ""
        enhancePhoto = false // Auto-OFF for printed PDF scans
        sourceError = null
        isLoadingSource = true

        scope.launch {
            try {
                val temp = PdfToolkitRunner.copySourceUriToTempPdf(context, uriString)
                pdfTempFile = temp
                openPdfFileIntoRenderer(temp)
            } catch (e: Exception) {
                sourceError = e.message ?: "Could not load selected PDF."
            } finally {
                isLoadingSource = false
            }
        }
    }

    fun loadImageFromUri(uri: Uri, name: String) {
        clearResults()
        closePdfResources()
        clearImageResource()
        sourceKind = OcrSourceKind.IMAGE
        selectedDisplayName = name
        enhancePhoto = true // Auto-ON for Camera / Gallery photos
        sourceError = null
        isLoadingSource = true

        scope.launch {
            try {
                val decoded = decodeImageRespectingExif(context, uri, maxSidePx = 2800)
                imageBitmap = decoded
            } catch (e: Exception) {
                sourceError = e.message ?: "Could not load selected image."
            } finally {
                isLoadingSource = false
            }
        }
    }

    // Load initial PDF if passed from reader / route
    LaunchedEffect(initialPdfUri) {
        if (initialPdfUri.isNotBlank()) {
            loadPdfFromUri(initialPdfUri, initialDisplayName, initialPageIndex)
        }
    }

    // Always clean up native engine, PdfRenderer, bitmaps, and temp camera file on exit
    DisposableEffect(Unit) {
        onDispose {
            runningJob?.cancel()
            OcrNativeBridge.releaseEngine()
            closePdfResources()
            clearImageResource()
            runCatching { pendingCameraPhotoFile?.delete() }
        }
    }

    BackHandler(enabled = true) {
        if (isRunning) {
            runningJob?.cancel()
            isRunning = false
        } else {
            onBack()
        }
    }

    // Activity launchers
    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val name = queryDisplayName(context, uri) ?: "document.pdf"
            loadPdfFromUri(uri.toString(), name, pageIdx = -1)
        }
    }

    val pickGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "scan_image.jpg"
            loadImageFromUri(uri, name)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            loadImageFromUri(uri, "camera_scan.jpg")
        } else {
            runCatching { pendingCameraPhotoFile?.delete() }
            pendingCameraPhotoFile = null
            pendingCameraUri = null
        }
    }

    val saveTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(editableText.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } != null
                    }.getOrDefault(false)
                }
                snackbarHostState.showSnackbar(
                    if (ok) "Saved text file to device." else "Could not save text file."
                )
            }
        }
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val outFile = pdfResult?.outputFile
        if (uri != null && outFile != null) {
            scope.launch {
                val ok = PdfToolkitRunner.copyFileToSafUri(context, outFile, uri)
                snackbarHostState.showSnackbar(
                    if (ok) "Saved searchable PDF to device." else "Could not save PDF."
                )
            }
        }
    }

    fun launchCameraScan() {
        runCatching {
            val dir = File(context.cacheDir, "ocr_cam").apply { mkdirs() }
            pendingCameraPhotoFile?.delete()
            val file = File.createTempFile("leafpress_scan_", ".jpg", dir)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            pendingCameraPhotoFile = file
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        }.onFailure { err ->
            scope.launch {
                snackbarHostState.showSnackbar(err.message ?: "Camera unavailable on this device.")
            }
        }
    }

    fun runOcr() {
        if (isRunning) return
        clearResults()

        if (!OcrNativeBridge.isAvailable) {
            runError = "Offline OCR engine (libleafpress_ocr.so) is not bundled in this build."
            return
        }

        if (sourceKind == OcrSourceKind.PDF) {
            val renderer = pdfRenderer
            if (renderer == null || pdfPageCount <= 0) {
                runError = "Please select a readable PDF first."
                return
            }
            val targetIndices = when (pageRangeMode) {
                OcrPageRangeMode.ALL -> (0 until pdfPageCount).toList()
                OcrPageRangeMode.CURRENT -> listOf(readerPageIndex.coerceIn(0, pdfPageCount - 1))
                OcrPageRangeMode.CUSTOM -> {
                    val parsed = parseOcrPageRange(customRangeText, pdfPageCount)
                    if (parsed == null) {
                        runError = "Enter a valid page range (e.g., 1-5, 8) within 1–$pdfPageCount."
                        return
                    }
                    parsed
                }
            }

            isRunning = true
            progressFraction = 0f
            progressMessage = "Preparing offline OCR models…"
            runningJob = scope.launch {
                val collectedText = StringBuilder()
                var totalWords = 0
                var confWeightedSum = 0f
                var maxDeskew = 0f
                var invertedCount = 0
                var searchableSession: SearchablePdfSession? = null
                var outPdfFile: File? = null

                try {
                    OcrNativeBridge.ensureTessdataReady(context)
                    if (outputMode == OcrOutputMode.SEARCHABLE_PDF) {
                        searchableSession = SearchablePdfSession(context)
                        outPdfFile = PdfToolkitRunner.createExportFile(
                            context = context,
                            sourceDisplayName = selectedDisplayName,
                            suffix = "searchable"
                        )
                    }

                    targetIndices.forEachIndexed { stepIdx, pageIdx ->
                        ensureActive()
                        val displayPage = pageIdx + 1
                        progressMessage = "Recognizing page ${stepIdx + 1} of ${targetIndices.size}…"
                        progressFraction = stepIdx.toFloat() / targetIndices.size.toFloat()

                        var pageBmp: Bitmap? = null
                        try {
                            val rendered = renderPdfPageForOcr(renderer, renderMutex, pageIdx)
                                ?: throw IllegalStateException("Could not render page $displayPage.")
                            pageBmp = rendered.bitmap
                            val pageWidthPt = rendered.pageWidthPt
                            val pageHeightPt = rendered.pageHeightPt

                            val res = OcrNativeBridge.recognizeBitmap(
                                context = context,
                                bitmap = pageBmp,
                                lang = selectedLang,
                                enhancePhoto = enhancePhoto,
                                dpi = 300
                            )
                            ensureActive()
                            if (!res.ok) {
                                throw IllegalStateException(
                                    res.error ?: "OCR failed on page $displayPage."
                                )
                            }

                            totalWords += res.wordCount
                            confWeightedSum += res.meanConfidence * max(res.wordCount, 1)
                            if (abs(res.deskewAngle) > abs(maxDeskew)) {
                                maxDeskew = res.deskewAngle
                            }
                            if (res.inverted) invertedCount++

                            if (outputMode == OcrOutputMode.EXTRACT_TEXT) {
                                if (targetIndices.size > 1) {
                                    if (collectedText.isNotEmpty()) collectedText.append("\n\n")
                                    collectedText.append("--- Page ").append(displayPage).append(" ---\n")
                                }
                                collectedText.append(res.text.trim())
                            } else {
                                searchableSession?.addPage(
                                    pageBitmap = pageBmp,
                                    pageWidthPt = pageWidthPt,
                                    pageHeightPt = pageHeightPt,
                                    words = res.words
                                )
                            }
                        } finally {
                            pageBmp?.recycle()
                        }

                        progressFraction = (stepIdx + 1).toFloat() / targetIndices.size.toFloat()
                    }

                    val weightDenom = max(totalWords, targetIndices.size).toFloat()
                    val avgConf = (confWeightedSum / weightDenom).coerceIn(0f, 100f)

                    if (outputMode == OcrOutputMode.EXTRACT_TEXT) {
                        val finalText = collectedText.toString().trim()
                        textResult = OcrTextResult(
                            text = finalText,
                            totalWords = totalWords,
                            avgConfidence = avgConf,
                            pagesProcessed = targetIndices.size,
                            maxDeskewDeg = maxDeskew,
                            invertedPages = invertedCount
                        )
                        editableText = finalText
                    } else {
                        val dest = outPdfFile ?: throw IllegalStateException("Output file unavailable.")
                        val session = searchableSession ?: throw IllegalStateException("PDF builder unavailable.")
                        withContext(Dispatchers.IO) {
                            session.writeToFile(dest)
                        }
                        val savedDoc = PdfToolkitRunner.recordOutputPdf(
                            repository = repository,
                            file = dest,
                            reportedPageCount = targetIndices.size
                        )
                        pdfResult = OcrSearchablePdfResult(
                            document = savedDoc,
                            outputFile = dest,
                            pagesProcessed = targetIndices.size,
                            totalWords = totalWords,
                            avgConfidence = avgConf
                        )
                    }
                } catch (_: CancellationException) {
                    runCatching { outPdfFile?.delete() }
                    snackbarHostState.showSnackbar("OCR cancelled.")
                } catch (e: Exception) {
                    runCatching { outPdfFile?.delete() }
                    runError = e.message ?: "Offline OCR failed."
                } finally {
                    searchableSession?.close()
                    isRunning = false
                    runningJob = null
                }
            }
        } else if (sourceKind == OcrSourceKind.IMAGE) {
            val baseBmp = imageBitmap
            if (baseBmp == null || baseBmp.isRecycled) {
                runError = "Please select or scan an image first."
                return
            }
            isRunning = true
            progressFraction = 0.2f
            progressMessage = "Recognizing image text…"
            runningJob = scope.launch {
                var preparedBmp: Bitmap? = null
                var searchableSession: SearchablePdfSession? = null
                var outPdfFile: File? = null
                try {
                    OcrNativeBridge.ensureTessdataReady(context)
                    preparedBmp = withContext(Dispatchers.IO) {
                        applyRotationAndCrop(baseBmp, imageRotationDeg, cropRect)
                    }
                    ensureActive()
                    progressFraction = 0.55f

                    val res = OcrNativeBridge.recognizeBitmap(
                        context = context,
                        bitmap = preparedBmp,
                        lang = selectedLang,
                        enhancePhoto = enhancePhoto,
                        dpi = 300
                    )
                    ensureActive()
                    if (!res.ok) {
                        throw IllegalStateException(res.error ?: "OCR failed on this image.")
                    }

                    if (outputMode == OcrOutputMode.EXTRACT_TEXT) {
                        val finalText = res.text.trim()
                        textResult = OcrTextResult(
                            text = finalText,
                            totalWords = res.wordCount,
                            avgConfidence = res.meanConfidence.coerceIn(0f, 100f),
                            pagesProcessed = 1,
                            maxDeskewDeg = res.deskewAngle,
                            invertedPages = if (res.inverted) 1 else 0
                        )
                        editableText = finalText
                    } else {
                        progressMessage = "Building searchable PDF…"
                        progressFraction = 0.85f
                        val bmpW = preparedBmp.width.coerceAtLeast(1)
                        val bmpH = preparedBmp.height.coerceAtLeast(1)
                        val pageW = 595
                        val pageH = ((595f * bmpH.toFloat()) / bmpW.toFloat()).roundToInt().coerceIn(100, 2000)

                        outPdfFile = PdfToolkitRunner.createExportFile(
                            context = context,
                            sourceDisplayName = selectedDisplayName,
                            suffix = "searchable"
                        )
                        searchableSession = SearchablePdfSession(context)
                        withContext(Dispatchers.IO) {
                            searchableSession.addPage(
                                pageBitmap = preparedBmp,
                                pageWidthPt = pageW,
                                pageHeightPt = pageH,
                                words = res.words
                            )
                            searchableSession.writeToFile(outPdfFile)
                        }
                        val savedDoc = PdfToolkitRunner.recordOutputPdf(
                            repository = repository,
                            file = outPdfFile,
                            reportedPageCount = 1
                        )
                        pdfResult = OcrSearchablePdfResult(
                            document = savedDoc,
                            outputFile = outPdfFile,
                            pagesProcessed = 1,
                            totalWords = res.wordCount,
                            avgConfidence = res.meanConfidence.coerceIn(0f, 100f)
                        )
                    }
                    progressFraction = 1f
                } catch (_: CancellationException) {
                    runCatching { outPdfFile?.delete() }
                    snackbarHostState.showSnackbar("OCR cancelled.")
                } catch (e: Exception) {
                    runCatching { outPdfFile?.delete() }
                    runError = e.message ?: "Offline OCR failed."
                } finally {
                    searchableSession?.close()
                    preparedBmp?.recycle()
                    isRunning = false
                    runningJob = null
                }
            }
        }
    }

    Scaffold(
        topBar = {
            PdfToolTopBar(
                title = if (outputMode == OcrOutputMode.SEARCHABLE_PDF) "Searchable PDF" else "Offline OCR",
                onBack = {
                    if (isRunning) {
                        runningJob?.cancel()
                        isRunning = false
                    } else {
                        onBack()
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
            if (!OcrNativeBridge.isAvailable) {
                PdfToolErrorBanner(
                    message = "Native OCR engine (libleafpress_ocr.so) is not bundled in this build. You can still configure sources and settings here."
                )
            }

            // Source picker bar
            OcrSourcePickerCard(
                sourceKind = sourceKind,
                displayName = selectedDisplayName,
                pageCount = pdfPageCount,
                enabled = !isRunning,
                onPickPdf = {
                    if (recentPdfs.isNotEmpty()) {
                        showRecentPdfSheet = true
                    } else {
                        pickPdfLauncher.launch(arrayOf("application/pdf"))
                    }
                },
                onPickGallery = {
                    runCatching { pickGalleryLauncher.launch("image/*") }
                        .onFailure {
                            scope.launch {
                                snackbarHostState.showSnackbar("Image picker unavailable.")
                            }
                        }
                },
                onCameraScan = { launchCameraScan() }
            )

            if (isLoadingSource) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text("Loading source…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            sourceError?.let { PdfToolErrorBanner(it) }

            // Pre-flight panel (PDF range OR Image rotate/crop)
            if (sourceKind == OcrSourceKind.IMAGE && imageBitmap != null && textResult == null && pdfResult == null) {
                val bmp = imageBitmap!!
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp)
                    ) {
                        OcrImageCropView(
                            bitmap = bmp,
                            rotationDegrees = imageRotationDeg,
                            cropRect = cropRect,
                            onCropRectChange = { cropRect = it }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                imageRotationDeg = (imageRotationDeg + 90) % 360
                                cropRect = NormalizedCropRect()
                            },
                            enabled = !isRunning,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ocr_rotate_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Rotate 90°")
                        }
                        OutlinedButton(
                            onClick = { cropRect = NormalizedCropRect() },
                            enabled = !isRunning && !cropRect.isFullImage,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ocr_reset_crop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Crop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Reset Crop")
                        }
                    }
                }
            }

            if (sourceKind == OcrSourceKind.PDF && pdfPageCount > 0 && textResult == null && pdfResult == null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Pages to Recognize ($pdfPageCount total)",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = pageRangeMode == OcrPageRangeMode.ALL,
                                onClick = { pageRangeMode = OcrPageRangeMode.ALL },
                                enabled = !isRunning,
                                label = { Text("All Pages") },
                                modifier = Modifier.testTag("ocr_range_all")
                            )
                            if (hasReaderPage) {
                                FilterChip(
                                    selected = pageRangeMode == OcrPageRangeMode.CURRENT,
                                    onClick = { pageRangeMode = OcrPageRangeMode.CURRENT },
                                    enabled = !isRunning,
                                    label = { Text("Page ${readerPageIndex + 1}") },
                                    modifier = Modifier.testTag("ocr_range_current")
                                )
                            }
                            FilterChip(
                                selected = pageRangeMode == OcrPageRangeMode.CUSTOM,
                                onClick = { pageRangeMode = OcrPageRangeMode.CUSTOM },
                                enabled = !isRunning,
                                label = { Text("Custom Range") },
                                modifier = Modifier.testTag("ocr_range_custom")
                            )
                        }
                        if (pageRangeMode == OcrPageRangeMode.CUSTOM) {
                            val parsedPreview = parseOcrPageRange(customRangeText, pdfPageCount)
                            OutlinedTextField(
                                value = customRangeText,
                                onValueChange = { customRangeText = it },
                                label = { Text("e.g., 1-5, 8") },
                                singleLine = true,
                                enabled = !isRunning,
                                isError = customRangeText.isNotBlank() && parsedPreview == null,
                                supportingText = {
                                    Text(
                                        when {
                                            customRangeText.isBlank() -> "Enter pages between 1 and $pdfPageCount"
                                            parsedPreview == null -> "Invalid range. Use commas and hyphens within 1–$pdfPageCount."
                                            else -> "${parsedPreview.size} page(s) selected"
                                        }
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ocr_custom_range_input")
                            )
                        }
                    }
                }
            }

            // OCR Settings card
            if (textResult == null && pdfResult == null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "OCR Settings",
                            style = MaterialTheme.typography.titleSmall
                        )

                        // Language chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val langs = listOf(
                                "eng+ben" to "Bangla + English",
                                "eng" to "English",
                                "ben" to "Bangla"
                            )
                            langs.forEach { (code, label) ->
                                FilterChip(
                                    selected = selectedLang == code,
                                    onClick = { selectedLang = code },
                                    enabled = !isRunning,
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("ocr_lang_$code")
                                )
                            }
                        }

                        // Output mode segmented toggle
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            OcrOutputMode.entries.forEachIndexed { idx, mode ->
                                SegmentedButton(
                                    selected = outputMode == mode,
                                    onClick = { outputMode = mode },
                                    enabled = !isRunning,
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = OcrOutputMode.entries.size
                                    ),
                                    modifier = Modifier.testTag("ocr_mode_${mode.routeValue}")
                                ) {
                                    Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        // Enhance Photo / Scan switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Enhance Photo / Scan",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Text(
                                    text = "Removes shadows, auto-deskews, and improves uneven photos.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = enhancePhoto,
                                onCheckedChange = { enhancePhoto = it },
                                enabled = !isRunning,
                                modifier = Modifier.testTag("ocr_enhance_switch")
                            )
                        }
                    }
                }
            }

            runError?.let { PdfToolErrorBanner(it) }

            // Live progress card
            if (isRunning) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ocr_progress_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = progressMessage,
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(progressFraction * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        OutlinedButton(
                            onClick = { runningJob?.cancel() },
                            modifier = Modifier
                                .align(Alignment.End)
                                .height(48.dp)
                                .testTag("ocr_cancel_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }
            } else if (textResult == null && pdfResult == null) {
                val canRun = when (sourceKind) {
                    OcrSourceKind.PDF -> pdfRenderer != null && pdfPageCount > 0
                    OcrSourceKind.IMAGE -> imageBitmap != null
                    OcrSourceKind.NONE -> false
                }
                Button(
                    onClick = { runOcr() },
                    enabled = canRun && !isLoadingSource,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("ocr_run_button")
                ) {
                    Icon(
                        imageVector = if (outputMode == OcrOutputMode.SEARCHABLE_PDF) {
                            Icons.Rounded.PictureAsPdf
                        } else {
                            Icons.Rounded.DocumentScanner
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (outputMode == OcrOutputMode.SEARCHABLE_PDF) {
                            "Create Searchable PDF"
                        } else {
                            "Extract Text Offline"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Result 1: Extract Text
            textResult?.let { result ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OcrStatChip("${result.totalWords} words")
                        OcrStatChip("${result.avgConfidence.roundToInt()}% confidence")
                        if (result.pagesProcessed > 1) {
                            OcrStatChip("${result.pagesProcessed} pages")
                        }
                        if (abs(result.maxDeskewDeg) >= 0.4f) {
                            OcrStatChip(
                                String.format(Locale.US, "Deskewed %.1f°", result.maxDeskewDeg)
                            )
                        }
                        if (result.invertedPages > 0) {
                            OcrStatChip("Auto-inverted")
                        }
                    }

                    OutlinedTextField(
                        value = editableText,
                        onValueChange = { editableText = it },
                        label = { Text("Extracted Text (Editable)") },
                        textStyle = TextStyle(
                            fontFamily = banglaFontFamily,
                            fontSize = 15.sp,
                            lineHeight = 23.sp
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 460.dp)
                            .testTag("ocr_extracted_text_field")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("OCR Text", editableText))
                                scope.launch {
                                    snackbarHostState.showSnackbar("Copied extracted text to clipboard.")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ocr_copy_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Copy All")
                        }
                        FilledTonalButton(
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, editableText)
                                    putExtra(Intent.EXTRA_SUBJECT, selectedDisplayName)
                                }
                                context.startActivity(
                                    Intent.createChooser(sendIntent, context.getString(R.string.action_share))
                                )
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("ocr_share_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = "Share extracted text",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val stem = selectedDisplayName.substringBeforeLast('.').ifBlank { "ocr_text" }
                                saveTxtLauncher.launch("${stem}.txt")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("ocr_save_txt_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Save .txt")
                        }
                        OutlinedButton(
                            onClick = { clearResults() },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("ocr_run_again_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Again")
                        }
                    }
                }
            }

            // Result 2: Searchable PDF
            pdfResult?.let { result ->
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PdfToolSuccessCard(
                        document = result.document,
                        summary = "Searchable PDF ready · ${result.pagesProcessed} ${if (result.pagesProcessed == 1) "page" else "pages"} · ${result.totalWords} words indexed · ${result.avgConfidence.roundToInt()}% avg confidence",
                        onOpenNow = { onOpenDocument(result.document) },
                        onSaveToDevice = { savePdfLauncher.launch(result.outputFile.name) },
                        onShare = { sharePdfFile(context, result.outputFile, result.document.displayName) }
                    )
                    TextButton(
                        onClick = { clearResults() },
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .testTag("ocr_new_run_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Run another OCR")
                    }
                }
            }

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showRecentPdfSheet) {
        SelectPdfBottomSheet(
            title = "Select a Scanned PDF",
            recentPdfs = recentPdfs,
            onBrowseStorage = {
                showRecentPdfSheet = false
                pickPdfLauncher.launch(arrayOf("application/pdf"))
            },
            onSelectPdf = { pdf ->
                showRecentPdfSheet = false
                loadPdfFromUri(pdf.uriString, pdf.displayName, pageIdx = -1)
            },
            onDismiss = { showRecentPdfSheet = false }
        )
    }

    if (showPasswordDialog) {
        PdfPasswordPromptDialog(
            documentName = selectedDisplayName,
            isUnlocking = isUnlocking,
            errorMessage = passwordError,
            onUnlock = { pwd ->
                val src = pdfTempFile ?: return@PdfPasswordPromptDialog
                isUnlocking = true
                passwordError = null
                scope.launch {
                    val unlocked = File.createTempFile("ocr_unlocked_", ".pdf", File(context.cacheDir, "ocr_tmp").apply { mkdirs() })
                    val res = PdfNativeBridge.unlockPdf(inputFile = src, password = pwd, outputFile = unlocked)
                    isUnlocking = false
                    if (res.ok && unlocked.exists() && unlocked.length() > 0L) {
                        showPasswordDialog = false
                        openPdfFileIntoRenderer(unlocked)
                    } else {
                        unlocked.delete()
                        passwordError = when {
                            res.wrongPassword -> "Incorrect password. Please try again."
                            !res.error.isNullOrBlank() -> res.error
                            else -> "Could not unlock PDF."
                        }
                    }
                }
            },
            onCancel = {
                showPasswordDialog = false
                sourceError = "PDF is encrypted. Unlock it to run OCR."
            }
        )
    }
}

private data class RenderedOcrPage(
    val bitmap: Bitmap,
    val pageWidthPt: Int,
    val pageHeightPt: Int
)

private suspend fun renderPdfPageForOcr(
    renderer: PdfRenderer,
    mutex: Mutex,
    pageIndex: Int
): RenderedOcrPage? = withContext(Dispatchers.IO) {
    mutex.withLock {
        runCatching {
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withLock null
            renderer.openPage(pageIndex).use { page ->
                val pageW = page.width.coerceAtLeast(1)
                val pageH = page.height.coerceAtLeast(1)
                val maxDim = max(pageW, pageH).toFloat()
                val scale = (2400f / maxDim).coerceIn(1f, 3.5f)
                val bmpW = (pageW * scale).roundToInt().coerceIn(64, 3400)
                val bmpH = (pageH * scale).roundToInt().coerceIn(64, 3400)
                val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(AndroidColor.WHITE)
                val matrix = Matrix().apply {
                    setScale(bmpW.toFloat() / pageW.toFloat(), bmpH.toFloat() / pageH.toFloat())
                }
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                RenderedOcrPage(bitmap = bitmap, pageWidthPt = pageW, pageHeightPt = pageH)
            }
        }.getOrNull()
    }
}

@Composable
private fun OcrSourcePickerCard(
    sourceKind: OcrSourceKind,
    displayName: String,
    pageCount: Int,
    enabled: Boolean,
    onPickPdf: () -> Unit,
    onPickGallery: () -> Unit,
    onCameraScan: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (sourceKind != OcrSourceKind.NONE) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (sourceKind == OcrSourceKind.PDF) {
                            Icons.Rounded.PictureAsPdf
                        } else {
                            Icons.Rounded.PhotoLibrary
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (sourceKind == OcrSourceKind.PDF && pageCount > 0) {
                                "$pageCount ${if (pageCount == 1) "page" else "pages"} · 100% offline"
                            } else if (sourceKind == OcrSourceKind.PDF) {
                                "Scanned PDF · 100% offline"
                            } else {
                                "Image scan · 100% offline"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Text(
                    text = "Choose a document or scan to recognize (100% offline)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceTileButton(
                    label = "PDF",
                    icon = Icons.Rounded.PictureAsPdf,
                    selected = sourceKind == OcrSourceKind.PDF,
                    enabled = enabled,
                    onClick = onPickPdf,
                    testTag = "ocr_pick_pdf_button",
                    modifier = Modifier.weight(1f)
                )
                SourceTileButton(
                    label = "Gallery",
                    icon = Icons.Rounded.PhotoLibrary,
                    selected = false,
                    enabled = enabled,
                    onClick = onPickGallery,
                    testTag = "ocr_pick_gallery_button",
                    modifier = Modifier.weight(1f)
                )
                SourceTileButton(
                    label = "Camera",
                    icon = Icons.Rounded.CameraAlt,
                    selected = false,
                    enabled = enabled,
                    onClick = onCameraScan,
                    testTag = "ocr_camera_scan_button",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SourceTileButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OcrStatChip(label: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
