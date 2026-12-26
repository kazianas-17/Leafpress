package com.example.ui.tools

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.books.shareBookExternally
import com.example.ui.components.PdfPasswordPromptDialog
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.launch
import java.io.File

private enum class NUpMarginPreset(val label: String, val marginPt: Float, val gutterPt: Float, val previewDp: Int) {
    COMPACT("Compact", 12f, 6f, 4),
    NORMAL("Normal", 24f, 12f, 10),
    WIDE("Wide", 40f, 18f, 16)
}

@Composable
fun NUpPdfScreen(
    uriString: String,
    displayName: String,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var pagesPerSheet by remember { mutableIntStateOf(2) }
    var landscape by remember { mutableStateOf(true) }
    var drawBorder by remember { mutableStateOf(true) }
    var marginPreset by remember { mutableStateOf(NUpMarginPreset.NORMAL) }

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

    fun executeNUp(password: String) {
        if (isProcessing) return
        scope.launch {
            isProcessing = true
            errorMessage = null
            passwordError = null
            var candidateOut: File? = null
            try {
                val src = sourceTempFile?.takeIf { it.exists() }
                    ?: PdfToolkitRunner.copySourceUriToTempPdf(context, uriString).also {
                        sourceTempFile = it
                    }
                val out = PdfToolkitRunner.createExportFile(context, displayName, "${pagesPerSheet}up")
                candidateOut = out

                val result = PdfNativeBridge.nUpPdf(
                    inputFile = src,
                    outputFile = out,
                    password = password,
                    pagesPerSheet = pagesPerSheet,
                    landscape = landscape,
                    marginPt = marginPreset.marginPt,
                    gutterPt = marginPreset.gutterPt,
                    drawBorder = drawBorder
                )

                if (!result.ok) {
                    out.delete()
                    if (result.wrongPassword) {
                        passwordError = if (password.isEmpty()) null else "Incorrect password. Try again."
                        showPasswordDialog = true
                    } else {
                        errorMessage = result.error ?: "Could not create multi-page PDF."
                    }
                    return@launch
                }

                showPasswordDialog = false
                passwordError = null
                activePassword = password
                val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                outputFile = out
                outputDoc = doc
                outputSummary = "Created ${doc.pageCount} sheet${if (doc.pageCount == 1) "" else "s"} ($pagesPerSheet-up)"
            } catch (e: Exception) {
                candidateOut?.delete()
                errorMessage = e.message ?: "Failed to create multi-page PDF."
            } finally {
                isProcessing = false
            }
        }
    }

    Scaffold(
        topBar = { PdfToolTopBar(title = "Pages Per Sheet", onBack = onBack) },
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
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                PdfToolSourceHeader(displayName = displayName, subtitle = "Arrange multiple pages onto each sheet")

                // Live schematic preview
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Sheet Preview",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    NUpSchematicPreview(
                        pagesPerSheet = pagesPerSheet,
                        landscape = landscape,
                        drawBorder = drawBorder,
                        marginPreset = marginPreset
                    )
                }

                // Pages per sheet selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Pages per sheet",
                        style = MaterialTheme.typography.titleSmall
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val options = listOf(2, 4, 6, 9)
                        options.forEachIndexed { idx, count ->
                            SegmentedButton(
                                selected = pagesPerSheet == count,
                                onClick = {
                                    pagesPerSheet = count
                                    // Auto-default Landscape for 2 & 6, Portrait for 4 & 9
                                    landscape = (count == 2 || count == 6)
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                                modifier = Modifier.testTag("nup_count_$count")
                            ) {
                                Text("$count")
                            }
                        }
                    }
                }

                // Orientation selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Sheet orientation",
                        style = MaterialTheme.typography.titleSmall
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = landscape,
                            onClick = { landscape = true },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("nup_orientation_landscape")
                        ) {
                            Text("Landscape")
                        }
                        SegmentedButton(
                            selected = !landscape,
                            onClick = { landscape = false },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier.testTag("nup_orientation_portrait")
                        ) {
                            Text("Portrait")
                        }
                    }
                }

                // Margins selector
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Margins",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NUpMarginPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = marginPreset == preset,
                                onClick = { marginPreset = preset },
                                label = { Text(preset.label) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("nup_margin_${preset.name.lowercase()}")
                            )
                        }
                    }
                }

                // Page borders toggle
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Page borders",
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = "Draw a crisp outline around each placed page",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = drawBorder,
                            onCheckedChange = { drawBorder = it },
                            modifier = Modifier.testTag("nup_borders_switch")
                        )
                    }
                }

                errorMessage?.let { PdfToolErrorBanner(it) }

                PdfToolPrimaryButton(
                    label = "Create Multi-Page PDF",
                    isProcessing = isProcessing,
                    testTag = "nup_create_button",
                    onClick = { executeNUp(activePassword) }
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

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showPasswordDialog) {
        PdfPasswordPromptDialog(
            documentName = displayName,
            isUnlocking = isProcessing,
            errorMessage = passwordError,
            onUnlock = { pwd -> executeNUp(pwd) },
            onCancel = { showPasswordDialog = false }
        )
    }
}

@Composable
private fun NUpSchematicPreview(
    pagesPerSheet: Int,
    landscape: Boolean,
    drawBorder: Boolean,
    marginPreset: NUpMarginPreset
) {
    val (cols, rows) = when (pagesPerSheet) {
        2 -> if (landscape) 2 to 1 else 1 to 2
        4 -> 2 to 2
        6 -> if (landscape) 3 to 2 else 2 to 3
        9 -> 3 to 3
        else -> 2 to 1
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .background(
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
                shape = MaterialTheme.shapes.large
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(if (landscape) 1.414f else 0.707f),
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 3.dp
        ) {
            val pad = marginPreset.previewDp.dp
            val gap = (marginPreset.previewDp / 2 + 2).dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                var num = 1
                repeat(rows) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(gap)
                    ) {
                        repeat(cols) {
                            val pageNumber = num++
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(2.dp)
                                    )
                                    .then(
                                        if (drawBorder) {
                                            Modifier.border(
                                                width = 1.dp,
                                                color = MaterialTheme.colorScheme.outline,
                                                shape = RoundedCornerShape(2.dp)
                                            )
                                        } else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "$pageNumber",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
