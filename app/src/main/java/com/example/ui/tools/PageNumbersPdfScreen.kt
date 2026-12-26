package com.example.ui.tools

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.repository.DocumentRepository
import com.example.domain.model.RecentDocument
import com.example.ui.books.shareBookExternally
import com.example.ui.components.PdfPasswordPromptDialog
import com.leafpress.app.engine.PdfNativeBridge
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private val PAGE_NUMBER_POSITIONS = listOf(
    listOf("top_left" to "Top Left", "top_center" to "Top Center", "top_right" to "Top Right"),
    listOf("bottom_left" to "Bottom Left", "bottom_center" to "Bottom Center", "bottom_right" to "Bottom Right")
)

private val PAGE_NUMBER_FORMATS = listOf(
    "n_of_total" to "1 / 10",
    "n" to "1",
    "page_n" to "Page 1",
    "page_n_of_total" to "Page 1 of 10",
    "dash_n" to "- 1 -"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PageNumbersPdfScreen(
    uriString: String,
    displayName: String,
    repository: DocumentRepository,
    onBack: () -> Unit,
    onOpenDocument: (RecentDocument) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // 0 = Add Numbers, 1 = Remove Numbers
    var selectedTab by remember { mutableIntStateOf(0) }
    var position by remember { mutableStateOf("bottom_center") }
    var format by remember { mutableStateOf("n_of_total") }
    var startNumberText by remember { mutableStateOf("1") }
    var skipFirstPage by remember { mutableStateOf(false) }
    var fontSizePt by remember { mutableFloatStateOf(11f) }
    var colorHex by remember { mutableStateOf("#334155") }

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

    fun executeAction(password: String) {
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

                if (selectedTab == 0) {
                    val startNum = startNumberText.trim().toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val out = PdfToolkitRunner.createExportFile(context, displayName, "numbered")
                    candidateOut = out

                    val result = PdfNativeBridge.addPageNumbers(
                        inputFile = src,
                        outputFile = out,
                        password = password,
                        position = position,
                        format = format,
                        startNumber = startNum,
                        skipFirstPage = skipFirstPage,
                        fontSize = fontSizePt,
                        marginPt = 24f,
                        colorHex = colorHex
                    )

                    if (!result.ok) {
                        out.delete()
                        if (result.wrongPassword) {
                            passwordError = if (password.isEmpty()) null else "Incorrect password. Try again."
                            showPasswordDialog = true
                        } else {
                            errorMessage = result.error ?: "Could not add page numbers."
                        }
                        return@launch
                    }

                    showPasswordDialog = false
                    passwordError = null
                    activePassword = password
                    val doc = PdfToolkitRunner.recordOutputPdf(repository, out, result.pageCount)
                    outputFile = out
                    outputDoc = doc
                    outputSummary = "Numbered ${doc.pageCount} page${if (doc.pageCount == 1) "" else "s"}"
                } else {
                    val out = PdfToolkitRunner.createExportFile(context, displayName, "unnumbered")
                    candidateOut = out

                    val result = PdfNativeBridge.removePageNumbers(
                        inputFile = src,
                        outputFile = out,
                        password = password
                    )

                    if (!result.ok) {
                        out.delete()
                        if (result.wrongPassword) {
                            passwordError = if (password.isEmpty()) null else "Incorrect password. Try again."
                            showPasswordDialog = true
                        } else {
                            errorMessage = result.error ?: "Could not remove page numbers."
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
                        "Removed ${result.removedCount} page number${if (result.removedCount == 1) "" else "s"}"
                    } else {
                        "No Leafpress page numbers found"
                    }
                }
            } catch (e: Exception) {
                candidateOut?.delete()
                errorMessage = e.message ?: "Page numbers operation failed."
            } finally {
                isProcessing = false
            }
        }
    }

    Scaffold(
        topBar = { PdfToolTopBar(title = "Page Numbers", onBack = onBack) },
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
                        text = { Text("Add Numbers") },
                        modifier = Modifier.testTag("page_numbers_tab_add")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            errorMessage = null
                        },
                        text = { Text("Remove Numbers") },
                        modifier = Modifier.testTag("page_numbers_tab_remove")
                    )
                }

                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    PdfToolSourceHeader(
                        displayName = displayName,
                        subtitle = if (selectedTab == 0) {
                            "Stamp clean header or footer page numbers"
                        } else {
                            "Cleanly remove previously added page numbers"
                        }
                    )

                    if (selectedTab == 0) {
                        // 6-grid position selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Position", style = MaterialTheme.typography.titleSmall)
                            PAGE_NUMBER_POSITIONS.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEach { (key, label) ->
                                        val isSelected = position == key
                                        Surface(
                                            onClick = { position = key },
                                            shape = MaterialTheme.shapes.medium,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            border = BorderStroke(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant
                                                }
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(52.dp)
                                                .testTag("page_num_pos_$key")
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            ) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (isSelected) {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    textAlign = TextAlign.Center,
                                                    maxLines = 2
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Format chips
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Format", style = MaterialTheme.typography.titleSmall)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PAGE_NUMBER_FORMATS.forEach { (key, label) ->
                                    FilterChip(
                                        selected = format == key,
                                        onClick = { format = key },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("page_num_format_$key")
                                    )
                                }
                            }
                        }

                        // Start number
                        OutlinedTextField(
                            value = startNumberText,
                            onValueChange = { input ->
                                if (input.all { it.isDigit() } && input.length <= 5) {
                                    startNumberText = input
                                }
                            },
                            label = { Text("Start numbering at") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("page_num_start_input")
                        )

                        // Skip first page switch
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
                                        text = "Skip first page (cover)",
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(
                                        text = "Leave page 1 unnumbered for title or cover pages",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Switch(
                                    checked = skipFirstPage,
                                    onCheckedChange = { skipFirstPage = it },
                                    modifier = Modifier.testTag("page_num_skip_first_switch")
                                )
                            }
                        }

                        // Font size slider (8–24 pt)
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
                                valueRange = 8f..24f,
                                modifier = Modifier.testTag("page_num_font_size_slider")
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
                                    imageVector = Icons.Rounded.FormatListNumbered,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Remove Page Numbers",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Strips page number stamps added by Leafpress cleanly without affecting body content or embedded fonts.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    errorMessage?.let { PdfToolErrorBanner(it) }

                    PdfToolPrimaryButton(
                        label = if (selectedTab == 0) "Add Page Numbers" else "Remove Page Numbers",
                        isProcessing = isProcessing,
                        testTag = "page_num_apply_button",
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
