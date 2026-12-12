package com.example.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MergeType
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.R
import com.example.data.FolioContainer
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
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
import com.example.ui.settings.AppearanceSettingsScreen
import com.example.ui.tools.CombineScreen
import com.example.ui.tools.MergeScreen
import com.example.ui.tools.SplitScreen
import com.example.ui.tools.ToolsViewModel
import kotlinx.serialization.Serializable

// Type-safe @Serializable Navigation Compose routes
@Serializable object HomeRoute
@Serializable object MergeRoute
@Serializable object SplitRoute
@Serializable object CombineRoute
@Serializable object AppearanceSettingsRoute

@Serializable
data class PdfViewerRoute(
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
    val displayName: String
)

private enum class HubDestination(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    HOME(HomeRoute, R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_tab_home"),
    MERGE(MergeRoute, R.string.nav_merge, Icons.Filled.MergeType, Icons.Outlined.MergeType, "nav_tab_merge"),
    SPLIT(SplitRoute, R.string.nav_split, Icons.AutoMirrored.Filled.CallSplit, Icons.AutoMirrored.Filled.CallSplit, "nav_tab_split"),
    COMBINE(CombineRoute, R.string.nav_combine, Icons.Filled.Collections, Icons.Outlined.Collections, "nav_tab_combine")
}

private enum class PendingPdfPickerAction {
    OPEN_VIEWER,
    OPEN_ORGANIZE,
    OPEN_CROP
}

@Composable
fun FolioApp(
    container: FolioContainer,
    incomingUri: Uri?,
    onIncomingUriConsumed: () -> Unit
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
    val recentPdfs = remember(allRecentDocs) {
        allRecentDocs.filter { it.type == DocumentType.PDF }
    }

    val hubSnackbarState = remember { SnackbarHostState() }
    var pendingPickerAction by remember { mutableStateOf(PendingPdfPickerAction.OPEN_VIEWER) }
    var documentMutationSignal by remember { mutableIntStateOf(0) }

    val openDocument: (RecentDocument) -> Unit = { doc ->
        homeViewModel.touchDocument(doc)
        when (doc.type) {
            DocumentType.PDF -> navController.navigate(
                PdfViewerRoute(uriString = doc.uriString, displayName = doc.displayName)
            )
            DocumentType.DOCX -> navController.navigate(
                DocxViewerRoute(uriString = doc.uriString, displayName = doc.displayName)
            )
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
                }
            }
        }
    }

    val pickDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            homeViewModel.openExternalUri(uri, forcedType = DocumentType.DOCX) { doc ->
                openDocument(doc)
            }
        }
    }

    // Handle external ACTION_VIEW intents for PDF / DOCX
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

    // Strictly hide ALL Home navigation chrome whenever a document screen is open
    val isHubDestination = currentDestination == null ||
        currentDestination.hasRoute<HomeRoute>() ||
        currentDestination.hasRoute<MergeRoute>() ||
        currentDestination.hasRoute<SplitRoute>() ||
        currentDestination.hasRoute<CombineRoute>()

    val navigateToHubTab: (Any) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        val navHostContent: @Composable (Modifier) -> Unit = { contentModifier ->
            NavHost(
                navController = navController,
                startDestination = HomeRoute,
                modifier = contentModifier
            ) {
                composable<HomeRoute> {
                    HomeScreen(
                        uiState = homeUiState,
                        onSelectFilter = { homeViewModel.setFilter(it) },
                        onOpenDocument = openDocument,
                        onRemoveRecent = { homeViewModel.removeRecent(it) },
                        onNavigateMerge = { navigateToHubTab(MergeRoute) },
                        onNavigateSplit = { navigateToHubTab(SplitRoute) },
                        onNavigateCombine = { navigateToHubTab(CombineRoute) },
                        onQuickOrganize = {
                            val latestPdf = recentPdfs.firstOrNull()
                            if (latestPdf != null) {
                                navController.navigate(
                                    PageOrganizerRoute(latestPdf.uriString, latestPdf.displayName)
                                )
                            } else {
                                pendingPickerAction = PendingPdfPickerAction.OPEN_ORGANIZE
                                pickPdfLauncher.launch(arrayOf("application/pdf"))
                            }
                        },
                        onQuickCrop = {
                            val latestPdf = recentPdfs.firstOrNull()
                            if (latestPdf != null) {
                                navController.navigate(
                                    CropRoute(latestPdf.uriString, latestPdf.displayName, 0)
                                )
                            } else {
                                pendingPickerAction = PendingPdfPickerAction.OPEN_CROP
                                pickPdfLauncher.launch(arrayOf("application/pdf"))
                            }
                        },
                        onPickPdf = {
                            pendingPickerAction = PendingPdfPickerAction.OPEN_VIEWER
                            pickPdfLauncher.launch(arrayOf("application/pdf"))
                        },
                        onPickDocx = {
                            pickDocxLauncher.launch(
                                arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                            )
                        },
                        onOpenAppearanceSettings = {
                            navController.navigate(AppearanceSettingsRoute)
                        }
                    )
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
                        onOpenDocument = openDocument
                    )
                }

                composable<SplitRoute> {
                    SplitScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onOpenDocument = openDocument
                    )
                }

                composable<CombineRoute> {
                    CombineScreen(
                        uiState = toolsUiState,
                        recentPdfs = recentPdfs,
                        viewModel = toolsViewModel,
                        onOpenDocument = openDocument
                    )
                }

                // Focused Document Destinations — NO Home navigation bar or rail!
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
                    // Refresh bitmaps if Crop or Organizer mutated this PDF while on top of the backstack
                    var lastSeenMutation by remember { mutableIntStateOf(documentMutationSignal) }
                    LaunchedEffect(documentMutationSignal) {
                        if (documentMutationSignal != lastSeenMutation) {
                            lastSeenMutation = documentMutationSignal
                            vm.reloadDocument(forceClearCache = true)
                        }
                    }
                    PdfViewerScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() },
                        onOpenOrganize = { uri, name ->
                            navController.navigate(PageOrganizerRoute(uri, name))
                        },
                        onOpenCrop = { uri, name, pageIdx ->
                            navController.navigate(CropRoute(uri, name, pageIdx))
                        }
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
                    val vm: DocxViewerViewModel = viewModel(
                        key = "docx_${route.uriString}",
                        factory = DocxViewerViewModel.factory(
                            uriString = route.uriString,
                            displayName = route.displayName,
                            docxEngine = container.docxEngine,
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
            }
        }

        if (isHubDestination) {
            if (useNavRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail {
                        HubDestination.entries.forEach { dest ->
                            val selected = when (dest) {
                                HubDestination.HOME -> currentDestination?.hasRoute<HomeRoute>() ?: true
                                HubDestination.MERGE -> currentDestination?.hasRoute<MergeRoute>() ?: false
                                HubDestination.SPLIT -> currentDestination?.hasRoute<SplitRoute>() ?: false
                                HubDestination.COMBINE -> currentDestination?.hasRoute<CombineRoute>() ?: false
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToHubTab(dest.route) },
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
                                val selected = when (dest) {
                                    HubDestination.HOME -> currentDestination?.hasRoute<HomeRoute>() ?: true
                                    HubDestination.MERGE -> currentDestination?.hasRoute<MergeRoute>() ?: false
                                    HubDestination.SPLIT -> currentDestination?.hasRoute<SplitRoute>() ?: false
                                    HubDestination.COMBINE -> currentDestination?.hasRoute<CombineRoute>() ?: false
                                }
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateToHubTab(dest.route) },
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
            // Document open: Zero Home navigation chrome — full-bleed document canvas
            Box(modifier = Modifier.fillMaxSize()) {
                navHostContent(Modifier.fillMaxSize())
            }
        }
    }
}
