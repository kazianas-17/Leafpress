package com.example.ui.tools

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.graphics.BitmapFactory
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.books.shareBookExternally
import com.example.ui.components.PdfPasswordPromptDialog
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private val WATERMARK_PRESETS = listOf("CONFIDENTIAL", "DRAFT", "SAMPLE", "DO NOT COPY")
private val WATERMARK_POSITIONS = listOf(
    "top_left" to "Top Left",
    "top_right" to "Top Right",
    "center" to "Center",
    "bottom_left" to "Bottom Left",
    "bottom_right" to "Bottom Right"
)
private val WATERMARK_ROTATIONS = listOf(-45f to "-45°", 0f to "0°", 45f to "45°")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WatermarkPdfScreen(
    uriString: String,
    displayName: String,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // 0 = Add Watermark, 1 = Remove Watermark
    var selectedTab by remember { mutableIntStateOf(0) }
    // 0 = Text, 1 = Image / Logo
    var watermarkMode by remember { mutableIntStateOf(0) }

    var watermarkText by remember { mutableStateOf("CONFIDENTIAL") }
    var fontSizePt by remember { mutableFloatStateOf(48f) }
    var opacityFraction by remember { mutableFloatStateOf(0.28f) }
    var rotationDeg by remember { mutableFloatStateOf(-45f) }
    var colorHex by remember { mutableStateOf("#6B7280") }
    var tiled by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf("center") }

    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var imageScale by remember { mutableFloatStateOf(0.35f) }

    var aggressiveRemove by remember { mutableStateOf(false) }

    var isProcessing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var outputFile by remember { mutableStateOf<File?>(null) }
    var outputDoc by remember { mutableStateOf<RecentDocument?>(null) }
    var outputSummary by remember { mutableStateOf("") }

    var sourceTempFile by remember { mutableStateOf<File?>(null) }
    var activePassword by remember { mutableStateOf("") }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    DisposableEffect(Unit) {
        onDispose {
            runCatching { sourceTempFile?.delete() }
        }
    }

    // Load thumbnail preview when user picks an image via zero-permission Photo Picker
    LaunchedEffect(selectedImageUri) {
        val uri = selectedImageUri
        previewBitmap = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedImageUri = uri
            errorMessage = null
        }
    }

    val saveSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val file = outputFile
        if (destUri != null && file != null) {
            scope.launch {
                val ok = PdfToolkitRunner.copyFileToSafUri(context, file, destUri)
                snackbarHostState.showSnackbar(
                    if (ok) "Saved PDF to device." else "Could not save PDF to selected location."
                )
            }
        }
    }

    fun executeAction(password: String) {
        if (isProcessing) return
        scope.launch {
            isProcessing = true
            errorMessage = null
            passwordError = null
            var candidateOut: File? = null
            var tempRgbaFile: File? = null
            try {
                val src = sourceTempFile?.takeIf { it.exists() }
                    ?: PdfToolkitRunner.copySourceUriToTempPdf(context, uriString).also {
                        sourceTempFile = it
                    }

                if (selectedTab == 0) {
                    val out = PdfToolkitRunner.createExportFile(context, displayName, "watermarked")
                    candidateOut = out

                    val rgbaPath: String
                    val textForEngine: String

                    if (watermarkMode == 0) {
                        val trimmed = watermarkText.trim()
                        if (trimmed.isEmpty()) {
                            errorMessage = "Please enter watermark text."
                            return@launch
                        }
                        if (containsNonAsciiChars(trimmed)) {
                            // Bangla & non-ASCII text rendered cleanly via StaticLayout -> 3x RGBA bitmap
                            tempRgbaFile = PdfToolkitRunner.renderTextWatermarkToRgbaFile(
                                context = context,
                                text = trimmed,
                                fontSizePt = fontSizePt,
                                colorHex = colorHex
                            )
                            rgbaPath = tempRgbaFile.absolutePath
                            textForEngine = ""
                        } else {
                            rgbaPath = ""
                            textForEngine = trimmed
                        }
                    } else {
                        val imgUri = selectedImageUri
                        if (imgUri == null) {
                            errorMessage = "Please select a logo or watermark image first."
                            return@launch
                        }
                        tempRgbaFile = PdfToolkitRunner.decodeAndScaleImageToRgbaFile(
                            context = context,
                            imageUri = imgUri,
                            maxSidePx = 1024
                        )
                        rgbaPath = tempRgbaFile.absolutePath
                        textForEngine = ""
                    }

                    val result = PdfNativeBridge.addWatermark(
                        inputFile = src,
                        outputFile = out,
                        password = password,
                        text = textForEngine,
                        rgbaPath = rgbaPath,
                        fontSize = fontSizePt,
                        opacity = opacityFraction,
                        rotationDeg = rotationDeg,
                        colorHex = colorHex,
                        tiled = tiled,
                        position = position,
                        imageScale = imageScale
                    )

                    if (!result.ok) {
                        out.delete()
                        if (result.wrongPassword) {
                            passwordError = if (password.isEmpty()) null else "Incorrect password. Try again."
                            showPasswordDialog = true
                        } else {
                            errorMessage = result.error ?: "Could not add watermark."
                        }
                        return@launch
                    }

                    showPasswordDialog = false
                    passwordError = null
                    activePassword = password
                    val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                    outputFile = out
                    outputDoc = doc
                    outputSummary = "Watermark added to ${doc.pageCount} page${if (doc.pageCount == 1) "" else "s"}"
                } else {
                    val out = PdfToolkitRunner.createExportFile(context, displayName, "no_watermark")
                    candidateOut = out

                    val result = PdfNativeBridge.removeWatermark(
                        inputFile = src,
                        outputFile = out,
                        password = password,
                        aggressive = aggressiveRemove
                    )

                    if (!result.ok) {
                        out.delete()
                        if (result.wrongPassword) {
                            passwordError = if (password.isEmpty()) null else "Incorrect password. Try again."
                            showPasswordDialog = true
                        } else {
                            errorMessage = result.error ?: "Could not remove watermarks."
                        }
                        return@launch
                    }

                    showPasswordDialog = false
                    passwordError = null
                    activePassword = password
                    val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                    outputFile = out
                    outputDoc = doc
                    outputSummary = if (result.removedCount > 0) {
                        "Removed ${result.removedCount} watermark element${if (result.removedCount == 1) "" else "s"}"
                    } else {
                        "No matching watermark elements found"
                    }
                }
            } catch (e: Exception) {
                candidateOut?.delete()
                errorMessage = e.message ?: "Watermark operation failed."
            } finally {
                runCatching { tempRgbaFile?.delete() }
                isProcessing = false
            }
        }
    }

    Scaffold(
        topBar = { PdfToolTopBar(title = "Watermark PDF", onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = {
                            selectedTab = 0
                            errorMessage = null
                        },
                        text = { Text("Add Watermark") },
                        modifier = Modifier.testTag("watermark_tab_add")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            errorMessage = null
                        },
                        text = { Text("Remove Watermark") },
                        modifier = Modifier.testTag("watermark_tab_remove")
                    )
                }

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    PdfToolSourceHeader(
                        displayName = displayName,
                        subtitle = if (selectedTab == 0) {
                            "Supports English, Bangla Unicode & transparent logos"
                        } else {
                            "Losslessly strip watermarks from PDF pages"
                        }
                    )

                    if (selectedTab == 0) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = watermarkMode == 0,
                                onClick = { watermarkMode = 0 },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                modifier = Modifier.testTag("watermark_mode_text")
                            ) { Text("Text") }
                            SegmentedButton(
                                selected = watermarkMode == 1,
                                onClick = { watermarkMode = 1 },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                modifier = Modifier.testTag("watermark_mode_image")
                            ) { Text("Image / Logo") }
                        }

                        if (watermarkMode == 0) {
                            OutlinedTextField(
                                value = watermarkText,
                                onValueChange = { watermarkText = it },
                                label = { Text("Watermark text (English or বাংলা)") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("watermark_text_input")
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                WATERMARK_PRESETS.forEach { preset ->
                                    FilterChip(
                                        selected = watermarkText.equals(preset, ignoreCase = true),
                                        onClick = { watermarkText = preset },
                                        label = { Text(preset) },
                                        modifier = Modifier.height(48.dp)
                                    )
                                }
                            }

                            if (containsNonAsciiChars(watermarkText)) {
                                Text(
                                    text = "Unicode script detected — will render crisp high-DPI bitmap overlay automatically.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            // Font size slider (16–96 pt)
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Font size", style = MaterialTheme.typography.titleSmall)
                                    Text("${fontSizePt.roundToInt()} pt", style = MaterialTheme.typography.labelLarge)
                                }
                                Slider(
                                    value = fontSizePt,
                                    onValueChange = { fontSizePt = it },
                                    valueRange = 16f..96f,
                                    modifier = Modifier.testTag("watermark_font_size_slider")
                                )
                            }

                            // Color swatches
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Color", style = MaterialTheme.typography.titleSmall)
                                PdfToolColorSwatchRow(
                                    selectedHex = colorHex,
                                    onSelectHex = { colorHex = it }
                                )
                            }
                        } else {
                            // Zero-permission Android Photo Picker
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    val bmp = previewBitmap
                                    if (bmp != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(110.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.White.copy(alpha = 0.85f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = "Selected watermark logo",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(6.dp)
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("watermark_pick_image_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AddPhotoAlternate,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (bmp == null) "Choose Image / Logo" else "Change Image / Logo")
                                    }
                                }
                            }

                            // Image scale slider
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Logo scale", style = MaterialTheme.typography.titleSmall)
                                    Text("${(imageScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                                }
                                Slider(
                                    value = imageScale,
                                    onValueChange = { imageScale = it },
                                    valueRange = 0.15f..0.80f,
                                    modifier = Modifier.testTag("watermark_image_scale_slider")
                                )
                            }
                        }

                        // Opacity slider (10–80%)
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Opacity", style = MaterialTheme.typography.titleSmall)
                                Text("${(opacityFraction * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                            }
                            Slider(
                                value = opacityFraction,
                                onValueChange = { opacityFraction = it },
                                valueRange = 0.10f..0.80f,
                                modifier = Modifier.testTag("watermark_opacity_slider")
                            )
                        }

                        // Rotation chips
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Rotation", style = MaterialTheme.typography.titleSmall)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                WATERMARK_ROTATIONS.forEach { (deg, label) ->
                                    FilterChip(
                                        selected = rotationDeg == deg,
                                        onClick = { rotationDeg = deg },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    )
                                }
                            }
                        }

                        // Single vs Tiled
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Layout", style = MaterialTheme.typography.titleSmall)
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                SegmentedButton(
                                    selected = !tiled,
                                    onClick = { tiled = false },
                                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                    modifier = Modifier.testTag("watermark_layout_single")
                                ) { Text("Single") }
                                SegmentedButton(
                                    selected = tiled,
                                    onClick = { tiled = true },
                                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                    modifier = Modifier.testTag("watermark_layout_tiled")
                                ) { Text("Tiled") }
                            }
                        }

                        if (!tiled) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Position", style = MaterialTheme.typography.titleSmall)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    WATERMARK_POSITIONS.forEach { (value, label) ->
                                        FilterChip(
                                            selected = position == value,
                                            onClick = { position = value },
                                            label = { Text(label) },
                                            modifier = Modifier.height(48.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // Remove Watermark tab
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CleaningServices,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Lossless Watermark Removal",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Removes Leafpress watermarks and standard PDF watermark tags and annotations without re-rasterizing your document text.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Deep scan for third-party translucent watermarks",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = "Also scans semi-transparent overlays created by other apps.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = aggressiveRemove,
                                    onCheckedChange = { aggressiveRemove = it },
                                    modifier = Modifier.testTag("watermark_aggressive_switch")
                                )
                            }
                        }
                    }

                    errorMessage?.let { PdfToolErrorBanner(it) }

                    PdfToolPrimaryButton(
                        label = if (selectedTab == 0) "Apply Watermark" else "Remove Watermarks",
                        isProcessing = isProcessing,
                        testTag = "watermark_apply_button",
                        onClick = { executeAction(activePassword) }
                    )

                    val doneDoc = outputDoc
                    if (doneDoc != null && outputFile != null) {
                        PdfToolSuccessCard(
                            document = doneDoc,
                            summary = outputSummary,
                            onOpenNow = { onOpenDocument(doneDoc) },
                            onSaveToDevice = { saveSafLauncher.launch(doneDoc.displayName) },
                            onShare = { shareBookExternally(context, doneDoc) }
                        )
                    }
                }
            }
        }
    }

    if (showPasswordDialog) {
        PdfPasswordPromptDialog(
            documentName = displayName,
            isUnlocking = isProcessing,
            errorMessage = passwordError,
            onUnlock = { pwd -> executeAction(pwd) },
            onCancel = { showPasswordDialog = false }
        )
    }
}
