package com.example.ui.docx

import android.annotation.SuppressLint
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.docx.DocxThemeTokens
import com.example.domain.model.RecentDocument
import com.example.ui.components.DocumentTopBar
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun DocxViewerScreen(
    viewModel: DocxViewerViewModel,
    onBack: () -> Unit,
    onOpenExportedPdf: (RecentDocument) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val colorScheme = MaterialTheme.colorScheme
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Auto-hiding reading chrome: starts visible, auto-hides after 2.5s, hides on scroll down,
    // shows on scroll up, and toggles on single tap.
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }

    val tokens = remember(colorScheme) {
        DocxThemeTokens(
            surfaceHex = colorScheme.surface.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            surfaceContainerHex = colorScheme.surfaceContainerLow.toCssHex(),
            outlineVariantHex = colorScheme.outlineVariant.toCssHex()
        )
    }

    LaunchedEffect(tokens) {
        viewModel.loadWithTheme(tokens)
    }

    LaunchedEffect(uiState.isLoading, autoHideTrigger) {
        if (!uiState.isLoading && uiState.errorMessage == null && isTopBarVisible) {
            delay(2500L)
            isTopBarVisible = false
        }
    }

    val savePdfToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            viewModel.exportToPdf(destinationSafUri = uri)
        }
    }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(uiState.statusMessage, uiState.exportedPdf) {
        val msg = uiState.statusMessage
        val exported = uiState.exportedPdf
        if (msg != null) {
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = if (exported != null) "Open PDF" else null,
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed && exported != null) {
                onOpenExportedPdf(exported)
            }
            viewModel.clearStatus()
        }
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 88.dp)
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
        ) {
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                uiState.errorMessage != null -> {
                    Text(
                        text = uiState.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                else -> {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .testTag("docx_webview"),
                        factory = { ctx ->
                            val tapDetector = GestureDetector(
                                ctx,
                                object : GestureDetector.SimpleOnGestureListener() {
                                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                        isTopBarVisible = !isTopBarVisible
                                        if (isTopBarVisible) autoHideTrigger++
                                        return false
                                    }
                                }
                            )
                            WebView(ctx).apply {
                                // Strictly sandboxed offline WebView: JS disabled, network disabled, file access disabled
                                settings.javaScriptEnabled = false
                                settings.blockNetworkLoads = true
                                settings.blockNetworkImage = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.useWideViewPort = false
                                settings.loadWithOverviewMode = true
                                setBackgroundColor(colorScheme.surface.toArgb())
                                setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                                    val delta = scrollY - oldScrollY
                                    if (delta > 16 && isTopBarVisible) {
                                        isTopBarVisible = false
                                    } else if (delta < -16 && !isTopBarVisible) {
                                        isTopBarVisible = true
                                        autoHideTrigger++
                                    } else if (scrollY <= 8 && !isTopBarVisible) {
                                        isTopBarVisible = true
                                    }
                                }
                                setOnTouchListener { _, event ->
                                    tapDetector.onTouchEvent(event)
                                    false
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean = true // Block external navigation strictly offline
                                }
                                webViewRef = this
                            }
                        },
                        update = { webView ->
                            webViewRef = webView
                            webView.setBackgroundColor(colorScheme.surface.toArgb())
                            if (webView.tag != uiState.styledHtml) {
                                webView.tag = uiState.styledHtml
                                webView.loadDataWithBaseURL(
                                    null,
                                    uiState.styledHtml,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    )
                }
            }

            // Auto-hiding expressive TopAppBar overlay
            AnimatedVisibility(
                visible = isTopBarVisible || uiState.isLoading || uiState.errorMessage != null,
                enter = slideInVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { -it } + fadeIn(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                exit = slideOutVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { -it } + fadeOut(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                DocumentTopBar(
                    title = uiState.displayName,
                    onBack = onBack,
                    actions = {
                        IconButton(
                            onClick = {
                                val wv = webViewRef ?: return@IconButton
                                val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                                val jobName = uiState.displayName.substringBeforeLast('.') + "_Leafpress"
                                val adapter = wv.createPrintDocumentAdapter(jobName)
                                printManager?.print(jobName, adapter, PrintAttributes.Builder().build())
                            },
                            enabled = !uiState.isLoading && webViewRef != null,
                            modifier = Modifier.testTag("docx_print_pdf_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Print,
                                contentDescription = "Print or Save via System PDF"
                            )
                        }
                    }
                )
            }

            // Floating Export Toolbar above navigationBars (tracks reading chrome visibility)
            AnimatedVisibility(
                visible = !uiState.isLoading && uiState.errorMessage == null && isTopBarVisible,
                enter = slideInVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { it } + fadeIn(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                exit = slideOutVertically(
                    animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
                ) { it } + fadeOut(
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                HorizontalFloatingToolbar(
                    expanded = true,
                    modifier = Modifier.testTag("docx_floating_toolbar")
                ) {
                    FilledTonalButton(
                        onClick = { viewModel.exportToPdf(destinationSafUri = null) },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.testTag("docx_export_pdf_button")
                    ) {
                        if (uiState.isExporting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_export_pdf))
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = {
                            val suggested = uiState.displayName.substringBeforeLast('.') + ".pdf"
                            savePdfToDeviceLauncher.launch(suggested)
                        },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.testTag("docx_save_pdf_device_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SaveAlt,
                            contentDescription = stringResource(R.string.action_save_to_device)
                        )
                    }
                }
            }
        }
    }
}

private fun Color.toCssHex(): String {
    val argb = this.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return String.format("#%02X%02X%02X", r, g, b)
}
