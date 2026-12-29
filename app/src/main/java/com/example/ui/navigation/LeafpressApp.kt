package com.example.ui.navigation

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.R
import com.example.data.LeafpressContainer
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import com.example.ui.books.BooksScreen
import com.example.ui.books.EpubBookReaderScreen
import com.example.ui.books.EpubBookReaderViewModel
import com.example.ui.books.PdfBookReaderScreen
import com.example.ui.components.SelectPdfBottomSheet
import com.example.ui.crop.CropScreen
import com.example.ui.crop.CropViewModel
import com.example.ui.docx.DocxViewerScreen
import com.example.ui.docx.DocxViewerViewModel
import com.example.ui.home.HomeScreen
import com.example.ui.home.HomeViewModel
import com.example.ui.organizer.PageOrganizerScreen
import com.example.ui.organizer.PageOrganizerViewModel
import com.example.ui.pdf.PdfViewerScreen
import com.example.ui.pdf.PdfViewerViewModel
import com.example.ui.presentation.PresentationReaderScreen
import com.example.ui.reader.PlainTextReaderScreen
import com.example.ui.reader.RichTextReaderScreen
import com.example.ui.settings.AppearanceSettingsScreen
import com.example.ui.spreadsheet.SpreadsheetReaderScreen
import com.example.ui.tools.CombineScreen
import com.example.ui.tools.CompressScreen
import com.example.ui.tools.FillAndSignScreen
import com.example.ui.tools.LockUnlockPdfScreen
import com.example.ui.tools.MergeScreen
import com.example.ui.tools.NUpPdfScreen
import com.example.ui.tools.OcrScreen
import com.example.ui.tools.PageNumbersPdfScreen
import com.example.ui.tools.SplitScreen
import com.example.ui.tools.ToolsHubScreen
import com.example.ui.tools.ToolsViewModel
import com.example.ui.tools.TrueRedactScreen
import com.example.ui.tools.WatermarkPdfScreen
import kotlinx.serialization.Serializable

data class IncomingDocumentLaunch(
    val uriString: String,
    val displayName: String,
    val type: DocumentType,
    val pageIndex: Int = 0
)

// Type-safe @Serializable Navigation Compose routes
@Serializable object HubRoute
@Serializable object MergeRoute
@Serializable object SplitRoute
@Serializable object CombineRoute
@Serializable object CompressRoute
@Serializable object AppearanceSettingsRoute

@Serializable
data class PdfViewerRoute(
    val uriString: String,
    val displayName: String,
    val initialPageIndex: Int = 0
)

@Serializable
data class PdfBookReaderRoute(
    val uriString: String,
    val displayName: String,
    val initialPageIndex: Int = 0
)

@Serializable
data class EpubBookReaderRoute(
    val uriString: String,
    val displayName: String,
    val initialChapterIndex: Int = 0
)

@Serializable
data class RichTextReaderRoute(
    val uriString: String,
    val displayName: String,
    val docTypeName: String
)

@Serializable
data class PlainTextReaderRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class PageOrganizerRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class CropRoute(
    val uriString: String,
    val displayName: String,
    val pageIndex: Int = 0
)

@Serializable
data class DocxViewerRoute(
    val uriString: String,
    val displayName: String,
    val docTypeName: String = DocumentType.DOCX.name
)

@Serializable
data class SpreadsheetReaderRoute(
    val uriString: String,
    val displayName: String,
    val docTypeName: String = DocumentType.XLSX.name
)

@Serializable
data class PresentationReaderRoute(
    val uriString: String,
    val displayName: String,
    val docTypeName: String = DocumentType.PPTX.name
)

@Serializable
data class NUpRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class WatermarkRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class PageNumbersRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class LockUnlockRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class FillAndSignRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class RedactPdfRoute(
    val uriString: String,
    val displayName: String
)

@Serializable
data class OcrRoute(
    val uriString: String = "",
    val displayName: String = "",
    val initialPageIndex: Int = -1,
    val initialMode: String = "extract"
)

private enum class HubDestination(
    val tabIndex: Int,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HOME(
        tabIndex = 0,
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        tag = "nav_tab_home"
    ),
    BOOKS(
        tabIndex = 1,
        labelRes = R.string.nav_books,
        selectedIcon = Icons.AutoMirrored.Filled.MenuBook,
        unselectedIcon = Icons.AutoMirrored.Outlined.MenuBook,
        tag = "nav_tab_books"
    ),
    TOOLS(
        tabIndex = 2,
        labelRes = R.string.nav_tools,
        selectedIcon = Icons.Filled.Build,
        unselectedIcon = Icons.Outlined.Build,
        tag = "nav_tab_tools"
    )
}

private enum class PendingPdfPickerAction {
    OPEN_VIEWER,
    OPEN_ORGANIZE,
    OPEN_CROP,
    OPEN_NUP,
    OPEN_WATERMARK,
    OPEN_PAGE_NUMBERS,
    OPEN_LOCK_UNLOCK,
    OPEN_FILL_SIGN,
    OPEN_REDACT
}

private val WORD_MIME_TYPES = arrayOf(
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/rtf",
    "text/rtf",
    "application/vnd.oasis.opendocument.text"
)

private val SPREADSHEET_MIME_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "application/vnd.ms-excel.sheet.binary.macroEnabled.12",
    "application/vnd.oasis.opendocument.spreadsheet",
    "text/csv",
    "text/comma-separated-values",
    "application/csv",
    "text/tab-separated-values"
)

private val PRESENTATION_MIME_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/vnd.ms-powerpoint",
    "application/vnd.openxmlformats-officedocument.presentationml.template",
    "application/vnd.openxmlformats-officedocument.presentationml.slideshow"
)

@Composable
fun LeafpressApp(
    container: LeafpressContainer,
    incomingUri: Uri?,
    onIncomingUriConsumed: () -> Unit,
    incomingLaunch: IncomingDocumentLaunch? = null,
    onIncomingLaunchConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.factory(container.documentRepository)
    )
    val toolsViewModel: ToolsViewModel = viewModel(
        factory = ToolsViewModel.factory(
            renderEngine = container.renderEngine,
            manipulationEngine = container.manipulationEngine,
            repository = container.documentRepository
        )
    )

    val homeUiState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val toolsUiState by toolsViewModel.uiState.collectAsStateWithLifecycle()
    val allRecentDocs by container.documentRepository.recentDocuments.collectAsStateWithLifecycle(initialValue = emptyList())
    val booksList by container.documentRepository.books.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentPdfs = remember(allRecentDocs) {
        allRecentDocs.filter { it.type == DocumentType.PDF }
    }

    val hubSnackbarState = remember { SnackbarHostState() }
    val saveableStateHolder = rememberSaveableStateHolder()
    var selectedHubTab by rememberSaveable { mutableIntStateOf(HubDestination.HOME.tabIndex) }
    var pendingPickerAction by remember { mutableStateOf(PendingPdfPickerAction.OPEN_VIEWER) }
    var pendingPdfSheetAction by remember { mutableStateOf<PendingPdfPickerAction?>(null) }
    var documentMutationSignal by remember { mutableIntStateOf(0) }

    // General document routing (from Home, Tools, or external QuickPreview hand-off)
    val openDocument: (RecentDocument) -> Unit = { doc ->
        homeViewModel.touchDocument(doc)
        when (doc.type) {
            DocumentType.PDF -> navController.navigate(
                PdfViewerRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    initialPageIndex = doc.lastPageIndex
                )
            )
            DocumentType.EPUB -> navController.navigate(
                EpubBookReaderRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    initialChapterIndex = doc.lastPageIndex
                )
            )
            DocumentType.DOC,
            DocumentType.DOCX,
            DocumentType.RTF,
            DocumentType.ODT -> navController.navigate(
                DocxViewerRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    docTypeName = doc.type.name
                )
            )
            DocumentType.MARKDOWN,
            DocumentType.HTML -> navController.navigate(
                RichTextReaderRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    docTypeName = doc.type.name
                )
            )
            DocumentType.TEXT -> navController.navigate(
                PlainTextReaderRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName
                )
            )
            DocumentType.XLSX,
            DocumentType.XLS,
            DocumentType.XLSB,
            DocumentType.ODS,
            DocumentType.CSV,
            DocumentType.TSV -> navController.navigate(
                SpreadsheetReaderRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    docTypeName = doc.type.name
                )
            )
            DocumentType.PPTX,
            DocumentType.PPT,
            DocumentType.POTX,
            DocumentType.PPSX -> navController.navigate(
                PresentationReaderRoute(
                    uriString = doc.uriString,
                    displayName = doc.displayName,
                    docTypeName = doc.type.name
                )
            )
        }
    }

    // Distraction-free Book Reader routing exclusively from the Books tab (ZERO studio tools!)
    val openBookInSanctuary: (RecentDocument) -> Unit = { book ->
        homeViewModel.touchDocument(book)
        when (book.type) {
            DocumentType.PDF -> navController.navigate(
                PdfBookReaderRoute(
                    uriString = book.uriString,
                    displayName = book.displayName,
                    initialPageIndex = book.lastPageIndex
                )
            )
            DocumentType.EPUB -> navController.navigate(
                EpubBookReaderRoute(
                    uriString = book.uriString,
                    displayName = book.displayName,
                    initialChapterIndex = book.lastPageIndex
                )
            )
            else -> openDocument(book)
        }
    }

    val pickPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            homeViewModel.openExternalUri(uri, forcedType = DocumentType.PDF) { doc ->
                when (pendingPickerAction) {
                    PendingPdfPickerAction.OPEN_VIEWER -> openDocument(doc)
                    PendingPdfPickerAction.OPEN_ORGANIZE -> navController.navigate(
                        PageOrganizerRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_CROP -> navController.navigate(
                        CropRoute(doc.uriString, doc.displayName, 0)
                    )
                    PendingPdfPickerAction.OPEN_NUP -> navController.navigate(
                        NUpRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_WATERMARK -> navController.navigate(
                        WatermarkRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_PAGE_NUMBERS -> navController.navigate(
                        PageNumbersRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_LOCK_UNLOCK -> navController.navigate(
                        LockUnlockRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_FILL_SIGN -> navController.navigate(
                        FillAndSignRoute(doc.uriString, doc.displayName)
                    )
                    PendingPdfPickerAction.OPEN_REDACT -> navController.navigate(
                        RedactPdfRoute(doc.uriString, doc.displayName)
                    )
                }
            }
        }
    }

    val pickDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            homeViewModel.openExternalUri(uri, forcedType = null) { doc ->
                openDocument(doc)
            }
        }
    }

    // Multi-format picker for EPUB, Markdown, HTML, TXT, Word, Sheets, Slides, PDF
    val pickMultiFormatLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            homeViewModel.openExternalUri(uri, forcedType = null) { doc ->
                openDocument(doc)
            }
        }
    }

    // Dedicated Bookshelf picker strictly filtered to PDF and EPUB books
    val pickBookOnlyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            homeViewModel.openExternalUri(uri, forcedType = null) { book ->
                openBookInSanctuary(book)
            }
        }
    }

    val launchPdfToolPicker: (PendingPdfPickerAction) -> Unit = { action ->
        if (recentPdfs.isNotEmpty()) {
            pendingPdfSheetAction = action
        } else {
            pendingPickerAction = action
            pickPdfLauncher.launch(arrayOf("application/pdf"))
        }
    }

    val launchQuickOrganize: () -> Unit = {
        launchPdfToolPicker(PendingPdfPickerAction.OPEN_ORGANIZE)
    }

    val launchQuickCrop: () -> Unit = {
        launchPdfToolPicker(PendingPdfPickerAction.OPEN_CROP)
    }

    // Handle direct hand-off from QuickPreviewActivity -> "Open in Leafpress"
    LaunchedEffect(incomingLaunch) {
        val launch = incomingLaunch ?: return@LaunchedEffect
        when (launch.type) {
            DocumentType.PDF -> navController.navigate(
                PdfViewerRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    initialPageIndex = launch.pageIndex
                )
            )
            DocumentType.EPUB -> navController.navigate(
                EpubBookReaderRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    initialChapterIndex = launch.pageIndex
                )
            )
            DocumentType.DOC,
            DocumentType.DOCX,
            DocumentType.RTF,
            DocumentType.ODT -> navController.navigate(
                DocxViewerRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    docTypeName = launch.type.name
                )
            )
            DocumentType.MARKDOWN,
            DocumentType.HTML -> navController.navigate(
                RichTextReaderRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    docTypeName = launch.type.name
                )
            )
            DocumentType.TEXT -> navController.navigate(
                PlainTextReaderRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName
                )
            )
            DocumentType.XLSX,
            DocumentType.XLS,
            DocumentType.XLSB,
            DocumentType.ODS,
            DocumentType.CSV,
            DocumentType.TSV -> navController.navigate(
                SpreadsheetReaderRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    docTypeName = launch.type.name
                )
            )
            DocumentType.PPTX,
            DocumentType.PPT,
            DocumentType.POTX,
            DocumentType.PPSX -> navController.navigate(
                PresentationReaderRoute(
                    uriString = launch.uriString,
                    displayName = launch.displayName,
                    docTypeName = launch.type.name
                )
            )
        }
        onIncomingLaunchConsumed()
    }

    LaunchedEffect(incomingUri) {
        val uri = incomingUri ?: return@LaunchedEffect
        homeViewModel.openExternalUri(uri) { doc ->
            openDocument(doc)
            onIncomingUriConsumed()
        }
    }

    LaunchedEffect(toolsUiState.statusMessage) {
        val msg = toolsUiState.statusMessage
        if (msg != null) {
            hubSnackbarState.showSnackbar(msg)
            toolsViewModel.clearStatus()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    // Strictly show bottom NavigationBar / side NavigationRail ONLY on the 3 clean hub tabs
    val isHubDestination = currentDestination == null || currentDestination.hasRoute<HubRoute>()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        val navHostContent: @Composable (Modifier) -> Unit = { contentModifier ->
            NavHost(
                navController = navController,
                startDestination = HubRoute,
                modifier = contentModifier
            ) {
                composable<HubRoute> {
                    BackHandler(enabled = selectedHubTab != HubDestination.HOME.tabIndex) {
                        selectedHubTab = HubDestination.HOME.tabIndex
                    }

                    AnimatedContent(
                        targetState = selectedHubTab,
                        transitionSpec = {
                            val isForward = targetState > initialState
                            val enter = slideInHorizontally(
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                            ) { fullWidth ->
                                val offset = (fullWidth * 0.06f).toInt()
                                if (isForward) offset else -offset
                            } + fadeIn(
                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                            )
                            val exit = slideOutHorizontally(
                                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                            ) { fullWidth ->
                                val offset = (fullWidth * 0.04f).toInt()
                                if (isForward) -offset else offset
                            } + fadeOut(
                                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                            )
                            (enter togetherWith exit).using(SizeTransform(clip = true))
                        },
                        label = "hub_tab_transition",
                        modifier = Modifier.fillMaxSize()
                    ) { tabIndex ->
                        saveableStateHolder.SaveableStateProvider(key = tabIndex) {
                            when (tabIndex) {
                                HubDestination.HOME.tabIndex -> {
                                    HomeScreen(
                                        uiState = homeUiState,
                                        renderEngine = container.renderEngine,
                                        onSelectFilter = { homeViewModel.setFilter(it) },
                                        onToggleSearch = { homeViewModel.toggleSearch(it) },
                                        onSearchQueryChange = { homeViewModel.setSearchQuery(it) },
                                        onOpenDocument = openDocument,
                                        onRemoveRecent = { homeViewModel.removeRecent(it) },
                                        onNavigateMerge = { navController.navigate(MergeRoute) },
                                        onNavigateSplit = { navController.navigate(SplitRoute) },
                                        onNavigateCombine = { navController.navigate(CombineRoute) },
                                        onQuickOrganize = launchQuickOrganize,
                                        onQuickCrop = launchQuickCrop,
                                        onPickPdf = {
                                            pendingPickerAction = PendingPdfPickerAction.OPEN_VIEWER
                                            pickPdfLauncher.launch(arrayOf("application/pdf"))
                                        },
                                        onPickDocx = {
                                            pickDocxLauncher.launch(WORD_MIME_TYPES)
                                        },
                                        onPickSpreadsheet = {
                                            pickMultiFormatLauncher.launch(SPREADSHEET_MIME_TYPES)
                                        },
                                        onPickPresentation = {
                                            pickMultiFormatLauncher.launch(PRESENTATION_MIME_TYPES)
                                        },
                                        onPickMultiFormat = {
                                            pickMultiFormatLauncher.launch(
                                                arrayOf(
                                                    "application/epub+zip",
                                                    "text/markdown",
                                                    "text/x-markdown",
                                                    "text/html",
                                                    "text/plain",
                                                    "application/pdf",
                                                    *WORD_MIME_TYPES,
                                                    *SPREADSHEET_MIME_TYPES,
                                                    *PRESENTATION_MIME_TYPES
                                                )
                                            )
                                        },
                                        onOpenAppearanceSettings = {
                                            navController.navigate(AppearanceSettingsRoute)
                                        }
                                    )
                                }

                                HubDestination.BOOKS.tabIndex -> {
                                    BooksScreen(
                                        books = booksList,
                                        renderEngine = container.renderEngine,
                                        onOpenBook = openBookInSanctuary,
                                        onToggleFavorite = { homeViewModel.toggleFavorite(it) },
                                        onDeleteBook = { homeViewModel.removeRecent(it.id) },
                                        onImportBook = {
                                            pickBookOnlyLauncher.launch(
                                                arrayOf(
                                                    "application/pdf",
                                                    "application/epub+zip",
                                                    *WORD_MIME_TYPES,
                                                    *SPREADSHEET_MIME_TYPES,
                                                    *PRESENTATION_MIME_TYPES
                                                )
                                            )
                                        }
                                    )
                                }

                                HubDestination.TOOLS.tabIndex -> {
                                    ToolsHubScreen(
                                        onOpenMerge = { navController.navigate(MergeRoute) },
                                        onOpenSplit = { navController.navigate(SplitRoute) },
                                        onOpenOrganize = launchQuickOrganize,
                                        onOpenCrop = launchQuickCrop,
                                        onOpenCombine = { navController.navigate(CombineRoute) },
                                        onOpenCompress = { navController.navigate(CompressRoute) },
                                        onOpenNUp = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_NUP) },
                                        onOpenWatermark = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_WATERMARK) },
                                        onOpenPageNumbers = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_PAGE_NUMBERS) },
                                        onOpenLockUnlock = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_LOCK_UNLOCK) },
                                        onOpenFillAndSign = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_FILL_SIGN) },
                                        onOpenRedactPdf = { launchPdfToolPicker(PendingPdfPickerAction.OPEN_REDACT) },
                                        onOpenOcrExtract = {
                                            navController.navigate(OcrRoute(initialMode = "extract"))
                                        },
                                        onOpenSearchablePdf = {
                                            navController.navigate(OcrRoute(initialMode = "searchable"))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                composable<AppearanceSettingsRoute> {
                    val themeSettings by container.themePreferencesRepository.settings.collectAsStateWithLifecycle()
                    AppearanceSettingsScreen(
                        themeSettings = themeSettings,
                        onThemeModeSelected = { container.themePreferencesRepository.setThemeMode(it) },
                        onPureBlackChanged = { container.themePreferencesRepository.setPureBlack(it) },
                        onDynamicColorChanged = { container.themePreferencesRepository.setDynamicColor(it) },
                        onPaletteSelected = { container.themePreferencesRepository.selectPalette(it) },
                        onBack = { navController.popBackStack() }
                    )
                }

                composable<MergeRoute> {
                    MergeScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<SplitRoute> {
                    SplitScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<CombineRoute> {
                    CombineScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<CompressRoute> {
                    CompressScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<NUpRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<NUpRoute>()
                    NUpPdfScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<WatermarkRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<WatermarkRoute>()
                    WatermarkPdfScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<PageNumbersRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PageNumbersRoute>()
                    PageNumbersPdfScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<LockUnlockRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<LockUnlockRoute>()
                    LockUnlockPdfScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<FillAndSignRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<FillAndSignRoute>()
                    FillAndSignScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<RedactPdfRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RedactPdfRoute>()
                    TrueRedactScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                composable<OcrRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<OcrRoute>()
                    OcrScreen(
                        initialPdfUri = route.uriString,
                        initialDisplayName = route.displayName,
                        initialPageIndex = route.initialPageIndex,
                        initialMode = route.initialMode,
                        recentPdfs = recentPdfs,
                        repository = container.documentRepository,
                        onBack = { navController.popBackStack() },
                        onOpenDocument = openDocument
                    )
                }

                // Studio PDF Viewer (full tools: Annotate, Organize, Crop)
                composable<PdfViewerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PdfViewerRoute>()
                    val vm: PdfViewerViewModel = viewModel(
                        key = "pdf_${route.uriString}",
                        factory = PdfViewerViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            renderEngine = container.renderEngine,
                            manipulationEngine = container.manipulationEngine,
                            repository = container.documentRepository
                        )
                    )
                    var lastSeenMutation by remember { mutableIntStateOf(documentMutationSignal) }
                    LaunchedEffect(documentMutationSignal) {
                        if (documentMutationSignal != lastSeenMutation) {
                            lastSeenMutation = documentMutationSignal
                            vm.reloadDocument(forceClearCache = true)
                        }
                    }
                    PdfViewerScreen(
                        viewModel = vm,
                        initialPageIndex = route.initialPageIndex,
                        onBack = { navController.popBackStack() },
                        onOpenOrganize = { uri, name ->
                            navController.navigate(PageOrganizerRoute(uri, name))
                        },
                        onOpenCrop = { uri, name, pageIdx ->
                            navController.navigate(CropRoute(uri, name, pageIdx))
                        },
                        onOpenFillAndSign = { uri, name ->
                            navController.navigate(FillAndSignRoute(uri, name))
                        },
                        onOpenRedactPdf = { uri, name ->
                            navController.navigate(RedactPdfRoute(uri, name))
                        },
                        onOpenOcr = { uri, name, pageIdx ->
                            navController.navigate(
                                OcrRoute(
                                    uriString = uri,
                                    displayName = name,
                                    initialPageIndex = pageIdx,
                                    initialMode = "extract"
                                )
                            )
                        }
                    )
                }

                // Distraction-Free PDF Book Reader (opened from Books tab — ZERO studio tools!)
                composable<PdfBookReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PdfBookReaderRoute>()
                    val vm: PdfViewerViewModel = viewModel(
                        key = "book_pdf_${route.uriString}",
                        factory = PdfViewerViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            renderEngine = container.renderEngine,
                            manipulationEngine = container.manipulationEngine,
                            repository = container.documentRepository
                        )
                    )
                    PdfBookReaderScreen(
                        viewModel = vm,
                        repository = container.documentRepository,
                        readerPreferencesRepository = container.readerPreferencesRepository,
                        initialPageIndex = route.initialPageIndex,
                        onBack = { navController.popBackStack() }
                    )
                }

                // Distraction-Free EPUB Book Reader (TOC drawer, Reading Comfort, Bookmarks & Notes)
                composable<EpubBookReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<EpubBookReaderRoute>()
                    val vm: EpubBookReaderViewModel = viewModel(
                        key = "book_epub_${route.uriString}",
                        factory = EpubBookReaderViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            initialChapterIndex = route.initialChapterIndex,
                            epubParser = container.epubParser,
                            repository = container.documentRepository,
                            readerPreferences = container.readerPreferencesRepository
                        )
                    )
                    EpubBookReaderScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() }
                    )
                }

                // Dedicated Markdown & Offline HTML Reader
                composable<RichTextReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<RichTextReaderRoute>()
                    val docType = runCatching { DocumentType.valueOf(route.docTypeName) }
                        .getOrDefault(DocumentType.MARKDOWN)
                    RichTextReaderScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        documentType = docType,
                        universalConverter = container.universalHtmlConverter,
                        readerPreferencesRepository = container.readerPreferencesRepository,
                        onBack = { navController.popBackStack() }
                    )
                }

                // Dedicated Fast Plain Text (.txt) Reader
                composable<PlainTextReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PlainTextReaderRoute>()
                    PlainTextReaderScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        universalConverter = container.universalHtmlConverter,
                        readerPreferencesRepository = container.readerPreferencesRepository,
                        onBack = { navController.popBackStack() }
                    )
                }

                composable<PageOrganizerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PageOrganizerRoute>()
                    val vm: PageOrganizerViewModel = viewModel(
                        key = "org_${route.uriString}",
                        factory = PageOrganizerViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            renderEngine = container.renderEngine,
                            manipulationEngine = container.manipulationEngine,
                            repository = container.documentRepository
                        )
                    )
                    PageOrganizerScreen(
                        viewModel = vm,
                        onBack = {
                            documentMutationSignal++
                            navController.popBackStack()
                        },
                        onOpenExtractedDocument = { extracted ->
                            openDocument(extracted)
                        }
                    )
                }

                composable<CropRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<CropRoute>()
                    val vm: CropViewModel = viewModel(
                        key = "crop_${route.uriString}_${route.pageIndex}",
                        factory = CropViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            pageIndex = route.pageIndex,
                            renderEngine = container.renderEngine,
                            manipulationEngine = container.manipulationEngine,
                            repository = container.documentRepository
                        )
                    )
                    CropScreen(
                        viewModel = vm,
                        onBack = {
                            documentMutationSignal++
                            navController.popBackStack()
                        }
                    )
                }

                composable<DocxViewerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<DocxViewerRoute>()
                    val appContext = LocalContext.current.applicationContext
                    val docType = runCatching { DocumentType.valueOf(route.docTypeName) }
                        .getOrDefault(DocumentType.DOCX)
                    val vm: DocxViewerViewModel = viewModel(
                        key = "docx_${route.uriString}_${docType.name}",
                        factory = DocxViewerViewModel.factory(
                            appContext = appContext,
                            uriString = route.uriString,
                            displayName = route.displayName,
                            documentType = docType,
                            docxEngine = container.docxEngine,
                            universalConverter = container.universalHtmlConverter,
                            renderEngine = container.renderEngine,
                            repository = container.documentRepository
                        )
                    )
                    DocxViewerScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onOpenExportedPdf = { pdfDoc ->
                            openDocument(pdfDoc)
                        }
                    )
                }

                composable<SpreadsheetReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<SpreadsheetReaderRoute>()
                    val docType = runCatching { DocumentType.valueOf(route.docTypeName) }
                        .getOrDefault(DocumentType.XLSX)
                    SpreadsheetReaderScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        documentType = docType,
                        onBack = { navController.popBackStack() }
                    )
                }

                composable<PresentationReaderRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PresentationReaderRoute>()
                    val docType = runCatching { DocumentType.valueOf(route.docTypeName) }
                        .getOrDefault(DocumentType.PPTX)
                    PresentationReaderScreen(
                        uriString = route.uriString,
                        displayName = route.displayName,
                        documentType = docType,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }

        if (isHubDestination) {
            if (useNavRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail {
                        HubDestination.entries.forEach { dest ->
                            val selected = selectedHubTab == dest.tabIndex
                            NavigationRailItem(
                                selected = selected,
                                onClick = { selectedHubTab = dest.tabIndex },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.tag)
                            )
                        }
                    }
                    Scaffold(
                        snackbarHost = { SnackbarHost(hubSnackbarState) },
                        modifier = Modifier.weight(1f)
                    ) { innerPadding ->
                        navHostContent(
                            Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        )
                    }
                }
            } else {
                Scaffold(
                    snackbarHost = { SnackbarHost(hubSnackbarState) },
                    bottomBar = {
                        NavigationBar {
                            HubDestination.entries.forEach { dest ->
                                val selected = selectedHubTab == dest.tabIndex
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { selectedHubTab = dest.tabIndex },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes)) },
                                    modifier = Modifier.testTag(dest.tag)
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    navHostContent(
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                navHostContent(Modifier.fillMaxSize())
            }
        }

        val activeSheetAction = pendingPdfSheetAction
        if (activeSheetAction != null) {
            val sheetTitle = when (activeSheetAction) {
                PendingPdfPickerAction.OPEN_ORGANIZE -> "Select a PDF to Organize"
                PendingPdfPickerAction.OPEN_CROP -> "Select a PDF to Crop"
                PendingPdfPickerAction.OPEN_NUP -> "Select a PDF for Pages Per Sheet"
                PendingPdfPickerAction.OPEN_WATERMARK -> "Select a PDF to Watermark"
                PendingPdfPickerAction.OPEN_PAGE_NUMBERS -> "Select a PDF for Page Numbers"
                PendingPdfPickerAction.OPEN_LOCK_UNLOCK -> "Select a PDF to Lock or Unlock"
                PendingPdfPickerAction.OPEN_FILL_SIGN -> "Select a PDF to Fill & Sign"
                PendingPdfPickerAction.OPEN_REDACT -> "Select a PDF to Redact"
                PendingPdfPickerAction.OPEN_VIEWER -> "Select a PDF"
            }
            SelectPdfBottomSheet(
                title = sheetTitle,
                recentPdfs = recentPdfs,
                onBrowseStorage = {
                    pendingPdfSheetAction = null
                    pendingPickerAction = activeSheetAction
                    pickPdfLauncher.launch(arrayOf("application/pdf"))
                },
                onSelectPdf = { pdf ->
                    pendingPdfSheetAction = null
                    when (activeSheetAction) {
                        PendingPdfPickerAction.OPEN_ORGANIZE ->
                            navController.navigate(PageOrganizerRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_CROP ->
                            navController.navigate(CropRoute(pdf.uriString, pdf.displayName, 0))
                        PendingPdfPickerAction.OPEN_NUP ->
                            navController.navigate(NUpRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_WATERMARK ->
                            navController.navigate(WatermarkRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_PAGE_NUMBERS ->
                            navController.navigate(PageNumbersRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_LOCK_UNLOCK ->
                            navController.navigate(LockUnlockRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_FILL_SIGN ->
                            navController.navigate(FillAndSignRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_REDACT ->
                            navController.navigate(RedactPdfRoute(pdf.uriString, pdf.displayName))
                        PendingPdfPickerAction.OPEN_VIEWER ->
                            openDocument(pdf)
                    }
                },
                onDismiss = { pendingPdfSheetAction = null }
            )
        }
    }
}
