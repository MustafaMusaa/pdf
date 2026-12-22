package com.example.ui.navigation

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.components.BusyProgressDialog
import com.example.ui.components.ErrorAlertDialog
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.screens.ImagesToPdfScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MergePdfsScreen
import com.example.ui.screens.PageEditorScreen
import com.example.ui.screens.PdfReaderScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.viewmodel.ImagesToPdfViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.MergeViewModel
import com.example.ui.viewmodel.PageEditorViewModel
import com.example.ui.viewmodel.UiEvent
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File

object Routes {
    const val LIBRARY = "library"
    const val TOOLS = "tools"
    const val SETTINGS = "settings"
    const val IMAGES_TO_PDF = "images_to_pdf"
    const val MERGE = "merge"
    const val EDITOR = "editor?path={path}&isLibrary={isLibrary}"
    const val READER = "reader?path={path}"

    fun editor(filePath: String, isLibrary: Boolean): String =
        "editor?path=${Uri.encode(filePath)}&isLibrary=$isLibrary"

    fun reader(filePath: String): String =
        "reader?path=${Uri.encode(filePath)}"
}

@Composable
fun PdfStudioAppRoot(
    mainViewModel: MainViewModel,
    incomingPdfUri: Uri?,
    onIncomingPdfHandled: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val preferences by mainViewModel.preferences.collectAsStateWithLifecycle()
    val filteredDocs by mainViewModel.filteredDocuments.collectAsStateWithLifecycle()
    val allDocs by mainViewModel.allDocuments.collectAsStateWithLifecycle()
    val searchQuery by mainViewModel.searchQuery.collectAsStateWithLifecycle()
    val sortOrder by mainViewModel.sortOrder.collectAsStateWithLifecycle()
    val busyMessage by mainViewModel.busyMessage.collectAsStateWithLifecycle()
    val storageUsage by mainViewModel.storageUsage.collectAsStateWithLifecycle()

    var errorDialogMessage by remember { mutableStateOf<String?>(null) }

    // SAF save fallback for API 24-28
    val safCreateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        uri?.let { mainViewModel.completeSafSave(it) }
    }

    // SAF import PDF to edit
    val safImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { mainViewModel.importExternalPdfForEditing(it) }
    }

    // ML Kit Document Scanner client & launcher
    // Request JPEG pages so we assemble an A4 PDF with clean white margins (preventing edge cropping)
    val scannerOptions = remember {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(25)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }
    val scannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pageUris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            if (pageUris.isNotEmpty()) {
                mainViewModel.handleScannedPages(pageUris)
            } else {
                val pdfUri = scanResult?.pdf?.uri
                if (pdfUri != null) {
                    mainViewModel.handleScannedPdf(pdfUri)
                }
            }
        }
    }

    val launchDocumentScanner: () -> Unit = {
        val activity = context.findActivity()
        if (activity == null) {
            mainViewModel.showError(strings.scannerUnavailableMsg)
        } else {
            runCatching {
                GmsDocumentScanning.getClient(scannerOptions)
                    .getStartScanIntent(activity)
                    .addOnSuccessListener { intentSender ->
                        runCatching {
                            scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                        }.onFailure {
                            mainViewModel.showError(strings.scannerUnavailableMsg)
                        }
                    }
                    .addOnFailureListener {
                        mainViewModel.showError(strings.scannerUnavailableMsg)
                    }
            }.onFailure {
                mainViewModel.showError(strings.scannerUnavailableMsg)
            }
        }
    }

    // Handle incoming external PDF intent
    LaunchedEffect(incomingPdfUri) {
        if (incomingPdfUri != null) {
            onIncomingPdfHandled()
            mainViewModel.importExternalPdfForEditing(incomingPdfUri)
        }
    }

    // Listen to ViewModel one-shot UI events
    LaunchedEffect(Unit) {
        mainViewModel.events.collect { event ->
            when (event) {
                is UiEvent.Snackbar -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.ErrorDialog -> errorDialogMessage = event.message
                is UiEvent.RequestSafSave -> safCreateLauncher.launch(event.file.name)
                is UiEvent.OpenEditor -> navController.navigate(
                    Routes.editor(event.filePath, event.isLibraryFile)
                )
            }
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showTopLevelNav = currentRoute in setOf(Routes.LIBRARY, Routes.TOOLS, Routes.SETTINGS)

    val shareFile: (File) -> Unit = { file ->
        runCatching {
            val intent = mainViewModel.repository.buildShareIntent(file)
            context.startActivity(Intent.createChooser(intent, strings.share))
        }.onFailure {
            mainViewModel.showError(strings.errorGenericPdf)
        }
    }

    val openExternally: (File) -> Unit = { file ->
        try {
            val intent = mainViewModel.repository.buildExternalViewIntent(file)
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            mainViewModel.showSnackbar(strings.noPdfViewerMsg)
        } catch (_: Throwable) {
            mainViewModel.showSnackbar(strings.noPdfViewerMsg)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        NavigationBarItem(
                            selected = currentRoute == Routes.LIBRARY,
                            onClick = {
                                navController.navigate(Routes.LIBRARY) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == Routes.LIBRARY) Icons.Rounded.Folder else Icons.Outlined.Folder,
                                    contentDescription = strings.navLibrary
                                )
                            },
                            label = { Text(strings.navLibrary) },
                            modifier = Modifier.testTag("nav_library")
                        )
                        NavigationBarItem(
                            selected = currentRoute == Routes.TOOLS,
                            onClick = {
                                navController.navigate(Routes.TOOLS) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == Routes.TOOLS) Icons.Rounded.Build else Icons.Outlined.Build,
                                    contentDescription = strings.navTools
                                )
                            },
                            label = { Text(strings.navTools) },
                            modifier = Modifier.testTag("nav_tools")
                        )
                        NavigationBarItem(
                            selected = currentRoute == Routes.SETTINGS,
                            onClick = {
                                navController.navigate(Routes.SETTINGS) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (currentRoute == Routes.SETTINGS) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                    contentDescription = strings.navSettings
                                )
                            },
                            label = { Text(strings.navSettings) },
                            modifier = Modifier.testTag("nav_settings")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showTopLevelNav && useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        NavigationRailItem(
                            selected = currentRoute == Routes.LIBRARY,
                            onClick = {
                                navController.navigate(Routes.LIBRARY) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    if (currentRoute == Routes.LIBRARY) Icons.Rounded.Folder else Icons.Outlined.Folder,
                                    contentDescription = strings.navLibrary
                                )
                            },
                            label = { Text(strings.navLibrary) }
                        )
                        NavigationRailItem(
                            selected = currentRoute == Routes.TOOLS,
                            onClick = {
                                navController.navigate(Routes.TOOLS) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    if (currentRoute == Routes.TOOLS) Icons.Rounded.Build else Icons.Outlined.Build,
                                    contentDescription = strings.navTools
                                )
                            },
                            label = { Text(strings.navTools) }
                        )
                        NavigationRailItem(
                            selected = currentRoute == Routes.SETTINGS,
                            onClick = {
                                navController.navigate(Routes.SETTINGS) {
                                    popUpTo(Routes.LIBRARY) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    if (currentRoute == Routes.SETTINGS) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                    contentDescription = strings.navSettings
                                )
                            },
                            label = { Text(strings.navSettings) }
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.LIBRARY
                    ) {
                        composable(Routes.LIBRARY) {
                            LibraryScreen(
                                documents = filteredDocs,
                                totalDocumentCount = allDocs.size,
                                totalStorageBytes = storageUsage.first,
                                searchQuery = searchQuery,
                                sortOrder = sortOrder,
                                repository = mainViewModel.repository,
                                onSearchQueryChange = mainViewModel::updateSearchQuery,
                                onSortOrderChange = mainViewModel::updateSortOrder,
                                onOpenDocument = { doc ->
                                    navController.navigate(Routes.reader(doc.filePath))
                                },
                                onEditDocument = { doc ->
                                    navController.navigate(Routes.editor(doc.filePath, isLibrary = true))
                                },
                                onRenameDocument = mainViewModel::renameDocument,
                                onDeleteDocument = mainViewModel::deleteDocument,
                                onShareDocument = { doc -> shareFile(File(doc.filePath)) },
                                onSaveToDownloads = mainViewModel::saveToDownloads,
                                onScanClick = launchDocumentScanner,
                                onImagesToPdfClick = { navController.navigate(Routes.IMAGES_TO_PDF) },
                                onMergeClick = { navController.navigate(Routes.MERGE) },
                                onImportPdfClick = { safImportLauncher.launch(arrayOf("application/pdf")) }
                            )
                        }

                        composable(Routes.TOOLS) {
                            ToolsScreen(
                                onScanClick = launchDocumentScanner,
                                onImagesToPdfClick = { navController.navigate(Routes.IMAGES_TO_PDF) },
                                onMergeClick = { navController.navigate(Routes.MERGE) },
                                onImportAndEditClick = { safImportLauncher.launch(arrayOf("application/pdf")) }
                            )
                        }

                        composable(Routes.SETTINGS) {
                            SettingsScreen(
                                preferences = preferences,
                                libraryBytes = storageUsage.first,
                                cacheBytes = storageUsage.second,
                                onLanguageChange = mainViewModel::setLanguage,
                                onThemeModeChange = mainViewModel::setThemeMode,
                                onDefaultPageSizeChange = mainViewModel::setDefaultPageSize,
                                onDefaultMarginChange = mainViewModel::setDefaultMargin,
                                onDefaultQualityChange = mainViewModel::setDefaultQuality,
                                onClearCache = mainViewModel::clearCache
                            )
                        }

                        composable(Routes.IMAGES_TO_PDF) {
                            val vm: ImagesToPdfViewModel = viewModel(
                                factory = object : ViewModelProvider.Factory {
                                    @Suppress("UNCHECKED_CAST")
                                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                        return ImagesToPdfViewModel(
                                            pdfEngine = mainViewModel.pdfEngine,
                                            repository = mainViewModel.repository,
                                            initialPageSize = preferences.defaultPageSize,
                                            initialMargin = preferences.defaultMargin,
                                            initialQuality = preferences.defaultQuality
                                        ) as T
                                    }
                                }
                            )
                            ImagesToPdfScreen(
                                viewModel = vm,
                                onBack = { navController.popBackStack() },
                                onExportSuccess = { file ->
                                    mainViewModel.refreshAll()
                                    mainViewModel.showSnackbar(strings.exportedMsg)
                                    navController.navigate(Routes.reader(file.absolutePath)) {
                                        popUpTo(Routes.LIBRARY)
                                    }
                                }
                            )
                        }

                        composable(Routes.MERGE) {
                            val vm: MergeViewModel = viewModel(
                                factory = object : ViewModelProvider.Factory {
                                    @Suppress("UNCHECKED_CAST")
                                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                        return MergeViewModel(
                                            pdfEngine = mainViewModel.pdfEngine,
                                            repository = mainViewModel.repository
                                        ) as T
                                    }
                                }
                            )
                            MergePdfsScreen(
                                viewModel = vm,
                                libraryDocuments = allDocs,
                                onBack = { navController.popBackStack() },
                                onMergeSuccess = { file ->
                                    mainViewModel.refreshAll()
                                    mainViewModel.showSnackbar(strings.mergedMsg)
                                    navController.navigate(Routes.reader(file.absolutePath)) {
                                        popUpTo(Routes.LIBRARY)
                                    }
                                }
                            )
                        }

                        composable(
                            route = Routes.EDITOR,
                            arguments = listOf(
                                navArgument("path") { type = NavType.StringType },
                                navArgument("isLibrary") { type = NavType.BoolType; defaultValue = false }
                            )
                        ) { entry ->
                            val encodedPath = entry.arguments?.getString("path").orEmpty()
                            val path = Uri.decode(encodedPath)
                            val isLibrary = entry.arguments?.getBoolean("isLibrary") ?: false
                            val vm: PageEditorViewModel = viewModel(
                                key = "editor_$path",
                                factory = object : ViewModelProvider.Factory {
                                    @Suppress("UNCHECKED_CAST")
                                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                        return PageEditorViewModel(
                                            sourceFilePath = path,
                                            isLibraryFile = isLibrary,
                                            pdfEngine = mainViewModel.pdfEngine,
                                            repository = mainViewModel.repository
                                        ) as T
                                    }
                                }
                            )
                            PageEditorScreen(
                                viewModel = vm,
                                repository = mainViewModel.repository,
                                onBack = { navController.popBackStack() },
                                onSaved = { file, isExtract ->
                                    mainViewModel.refreshAll()
                                    mainViewModel.showSnackbar(
                                        if (isExtract) strings.extractedMsg else strings.changesSavedMsg
                                    )
                                    if (!isExtract) {
                                        navController.navigate(Routes.reader(file.absolutePath)) {
                                            popUpTo(Routes.LIBRARY)
                                        }
                                    }
                                },
                                onShowMessage = mainViewModel::showSnackbar
                            )
                        }

                        composable(
                            route = Routes.READER,
                            arguments = listOf(
                                navArgument("path") { type = NavType.StringType }
                            )
                        ) { entry ->
                            val encodedPath = entry.arguments?.getString("path").orEmpty()
                            val path = Uri.decode(encodedPath)
                            val isLibraryFile = File(path).parentFile?.absolutePath ==
                                mainViewModel.repository.libraryDir.absolutePath
                            PdfReaderScreen(
                                filePath = path,
                                pdfEngine = mainViewModel.pdfEngine,
                                onBack = { navController.popBackStack() },
                                onEditPages = {
                                    navController.navigate(Routes.editor(path, isLibrary = isLibraryFile))
                                },
                                onOpenExternally = openExternally
                            )
                        }
                    }
                }
            }
        }
    }

    busyMessage?.let { msg ->
        BusyProgressDialog(message = msg)
    }

    errorDialogMessage?.let { msg ->
        ErrorAlertDialog(
            message = msg,
            onDismiss = { errorDialogMessage = null }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
