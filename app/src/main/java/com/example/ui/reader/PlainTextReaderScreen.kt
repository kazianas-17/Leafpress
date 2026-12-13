package com.example.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.docx.UniversalDocumentHtmlConverter
import com.example.data.repository.ReaderPreferencesRepository
import com.example.domain.model.TxtFontFamily
import com.example.ui.components.DocumentTopBar
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Fast, scrollable offline Plain Text (.txt) reader with adjustable font size,
 * line spacing, and Sans / Serif / Monospace font family selector.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlainTextReaderScreen(
    uriString: String,
    displayName: String,
    universalConverter: UniversalDocumentHtmlConverter,
    readerPreferencesRepository: ReaderPreferencesRepository,
    onBack: () -> Unit
) {
    val comfort by readerPreferencesRepository.settings.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    var textChunks by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isTopBarVisible by remember { mutableStateOf(true) }
    var autoHideTrigger by remember { mutableIntStateOf(0) }
    var showTypographySheet by remember { mutableStateOf(false) }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(uriString) {
        isLoading = true
        errorMessage = null
        try {
            val raw = universalConverter.readRawText(uriString)
            // Chunk lines in groups of 24 so LazyColumn handles very large .txt files smoothly
            val lines = raw.replace("\r\n", "\n").split('\n')
            textChunks = if (lines.isEmpty()) {
                listOf("(Empty file)")
            } else {
                lines.chunked(24).map { it.joinToString("\n") }
            }
            isLoading = false
        } catch (e: Exception) {
            isLoading = false
            errorMessage = "Could not open text file: ${e.message ?: "Unknown error"}"
        }
    }

    LaunchedEffect(isLoading, autoHideTrigger, showTypographySheet) {
        if (!isLoading && errorMessage == null && isTopBarVisible && !showTypographySheet) {
            delay(2500L)
            if (!showTypographySheet) isTopBarVisible = false
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -14f && isTopBarVisible) {
                    isTopBarVisible = false
                } else if (available.y > 14f && !isTopBarVisible) {
                    isTopBarVisible = true
                    autoHideTrigger++
                }
                return Offset.Zero
            }
        }
    }

    val activeFontFamily = when (comfort.txtFontFamily) {
        TxtFontFamily.SANS -> FontFamily.SansSerif
        TxtFontFamily.SERIF -> FontFamily.Serif
        TxtFontFamily.MONOSPACE -> FontFamily.Monospace
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
                .nestedScroll(nestedScrollConnection)
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                errorMessage != null -> {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
                else -> {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .align(Alignment.TopCenter)
                                .widthIn(max = 760.dp)
                                .statusBarsPadding()
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onTap = {
                                            isTopBarVisible = !isTopBarVisible
                                            if (isTopBarVisible) autoHideTrigger++
                                        }
                                    )
                                }
                                .testTag("plain_text_reader_list"),
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = 20.dp,
                                top = 72.dp,
                                bottom = 96.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(textChunks) { _, chunk ->
                                Text(
                                    text = chunk,
                                    fontFamily = activeFontFamily,
                                    fontSize = comfort.txtFontSizeSp.sp,
                                    lineHeight = (comfort.txtFontSizeSp * comfort.txtLineHeightMultiplier).sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isTopBarVisible || isLoading || errorMessage != null,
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
                    title = displayName,
                    onBack = onBack,
                    actions = {
                        IconButton(
                            onClick = { showTypographySheet = true },
                            modifier = Modifier.testTag("txt_typography_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = "Text appearance"
                            )
                        }
                    }
                )
            }
        }
    }

    if (showTypographySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTypographySheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Text(
                    text = "Text Reading Settings",
                    style = MaterialTheme.typography.titleLarge
                )

                // Font Family Selector (Sans / Serif / Monospace)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Font Style",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                    ) {
                        val families = TxtFontFamily.entries
                        families.forEachIndexed { idx, family ->
                            val shapes = when (idx) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                families.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            }
                            ToggleButton(
                                checked = comfort.txtFontFamily == family,
                                onCheckedChange = { readerPreferencesRepository.setTxtFontFamily(family) },
                                shapes = shapes,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("txt_font_${family.name.lowercase()}")
                            ) {
                                Text(family.label)
                            }
                        }
                    }
                }

                // Font Size Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Font Size",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${comfort.txtFontSizeSp.roundToInt()} sp",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.txtFontSizeSp,
                        onValueChange = { readerPreferencesRepository.setTxtFontSize(it) },
                        valueRange = 12f..28f,
                        modifier = Modifier.testTag("txt_font_size_slider")
                    )
                }

                // Line Spacing Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Line Spacing",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = String.format("%.2fx", comfort.txtLineHeightMultiplier),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = comfort.txtLineHeightMultiplier,
                        onValueChange = { readerPreferencesRepository.setTxtLineHeight(it) },
                        valueRange = 1.15f..2.2f,
                        modifier = Modifier.testTag("txt_line_spacing_slider")
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
