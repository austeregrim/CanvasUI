package org.canvasui.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.canvasui.app.canvas.ExportFormat
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.service.GenerationForegroundService
import org.canvasui.app.ui.AppDestination
import org.canvasui.app.ui.WorkspaceViewModel
import org.canvasui.app.ui.importimage.ImportImageScreen
import org.canvasui.app.ui.projects.ProjectsScreen
import org.canvasui.app.ui.server.ServerSettingsScreen
import org.canvasui.app.ui.styles.StylesScreen
import org.canvasui.app.ui.theme.CanvasUiTheme
import org.canvasui.app.ui.theme.StudioColors
import org.canvasui.app.ui.workspace.WorkspaceScreen

class MainActivity : ComponentActivity() {

    private val viewModel: WorkspaceViewModel by viewModels()

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingImageIntent(intent)

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            val canvasState by viewModel.canvasState.collectAsState()

            DisposableEffect(uiState.settings.keepScreenOn) {
                if (uiState.settings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            val windowSizeClass = calculateWindowSizeClass(this)
            val isExpanded = windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact

            var importAsLayer by remember { mutableStateOf(false) }
            var pendingExportFormat by remember { mutableStateOf(ExportFormat.PNG) }
            var pendingExportStyle by remember { mutableStateOf<StylePreset?>(null) }
            var showExitConfirmDialog by remember { mutableStateOf(false) }

            BackHandler(enabled = uiState.destination != AppDestination.WORKSPACE) {
                if (uiState.destination == AppDestination.IMPORT_IMAGE) {
                    viewModel.cancelImageImport()
                } else {
                    viewModel.navigate(AppDestination.WORKSPACE)
                }
            }

            BackHandler(enabled = uiState.destination == AppDestination.WORKSPACE && uiState.shouldWarnOnExit) {
                showExitConfirmDialog = true
            }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.PickVisualMedia()
            ) { uri: Uri? ->
                if (uri != null) viewModel.stageImageImport(uri, asNewLayer = importAsLayer)
            }

            val openImageFileLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) viewModel.stageImageImport(uri, asNewLayer = importAsLayer)
            }

            val openMetadataImageLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) viewModel.loadMetadataFromUri(uri)
            }

            var askedNotificationPermission by remember { mutableStateOf(false) }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            LaunchedEffect(uiState.activeJob != null) {
                if (uiState.activeJob != null &&
                    !askedNotificationPermission &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    askedNotificationPermission = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            val exportDocLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("*/*")
            ) { uri: Uri? ->
                if (uri != null) viewModel.exportCanvasToUri(uri, pendingExportFormat)
            }

            val importStyleLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) viewModel.importStyleFromUri(uri)
            }

            val importWorkflowLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) viewModel.importCustomWorkflowFromUri(uri)
            }

            val importOraLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) viewModel.importOraFromUri(uri)
            }

            val exportOraLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("image/openraster")
            ) { uri: Uri? ->
                if (uri != null) viewModel.exportOraToUri(uri)
            }

            val exportStyleLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri: Uri? ->
                val style = pendingExportStyle
                if (uri != null && style != null) viewModel.exportStyleToUri(style, uri)
                pendingExportStyle = null
            }

            val onOpenPhoto = {
                importAsLayer = false
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            val onOpenImageFile = {
                importAsLayer = false
                openImageFileLauncher.launch(arrayOf("image/*"))
            }
            val onLoadMetadataFromImage = {
                openMetadataImageLauncher.launch(arrayOf("image/*"))
            }
            val onImportAsLayer = {
                importAsLayer = true
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            val onExportImage: (ExportFormat) -> Unit = { format ->
                pendingExportFormat = format
                val fileName = "${canvasState.projectName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.${format.extension}"
                exportDocLauncher.launch(fileName)
            }
            val onShareImage = {
                viewModel.shareCurrentCanvas { shareIntent ->
                    startActivity(Intent.createChooser(shareIntent, "Share image"))
                }
            }

            val onImportOra = {
                importOraLauncher.launch(arrayOf("image/openraster", "application/octet-stream", "*/*"))
            }
            val onExportOra = {
                val safe = canvasState.projectName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "canvasui" }
                exportOraLauncher.launch("$safe.ora")
            }

            CanvasUiTheme(themePreference = uiState.settings.themePreference) {
                when (uiState.destination) {
                    AppDestination.WORKSPACE -> WorkspaceScreen(
                        isExpanded = isExpanded,
                        uiState = uiState,
                        canvasState = canvasState,
                        viewModel = viewModel,
                        onOpenPhoto = onOpenPhoto,
                        onOpenImageFile = onOpenImageFile,
                        onImportImageAsLayer = onImportAsLayer,
                        onImportOra = onImportOra,
                        onExportOra = onExportOra,
                        onExportImage = onExportImage,
                        onShareImage = onShareImage,
                        onLoadMetadataFromImage = onLoadMetadataFromImage
                    )
                    AppDestination.IMPORT_IMAGE -> {
                        val pending = uiState.pendingImport
                        if (pending != null) {
                            ImportImageScreen(
                                pending = pending,
                                isExpanded = isExpanded,
                                onCancel = viewModel::cancelImageImport,
                                onImportFullRes = viewModel::importPendingFullResolution,
                                onConfirm = viewModel::confirmImageImport
                            )
                        } else {
                            viewModel.navigate(AppDestination.WORKSPACE)
                        }
                    }
                    AppDestination.STYLES -> StylesScreen(
                        uiState = uiState,
                        viewModel = viewModel,
                        onBack = { viewModel.navigate(AppDestination.WORKSPACE) },
                        onImportJson = { importStyleLauncher.launch(arrayOf("application/json", "*/*")) },
                        onImportWorkflowJson = { importWorkflowLauncher.launch(arrayOf("application/json", "*/*")) },
                        onExportJson = { style ->
                            pendingExportStyle = style
                            val safe = style.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                            exportStyleLauncher.launch("$safe.json")
                        }
                    )
                    AppDestination.SERVER -> ServerSettingsScreen(
                        uiState = uiState,
                        viewModel = viewModel,
                        onBack = { viewModel.navigate(AppDestination.WORKSPACE) }
                    )
                    AppDestination.PROJECTS -> ProjectsScreen(
                        uiState = uiState,
                        currentProjectName = canvasState.projectName,
                        viewModel = viewModel,
                        onBack = { viewModel.navigate(AppDestination.WORKSPACE) },
                        onOpenPhoto = onOpenPhoto,
                        onImportOra = onImportOra
                    )
                }

                if (showExitConfirmDialog) {
                    val hasUnsaved = uiState.hasUnsavedChanges
                    val hasJob = uiState.activeJob != null
                    val unappliedCount = uiState.unappliedResultIds.size
                    val isBusy = uiState.isSavingForExit

                    val dialogTitle = when {
                        hasUnsaved -> "Unsaved Changes"
                        hasJob -> "Generation In Progress"
                        else -> "Unapplied Generated Images"
                    }
                    val details = buildList {
                        if (hasUnsaved) {
                            val autoSaveNote = if (uiState.settings.autoSaveEnabled) {
                                "Auto-save is enabled, so a recovery draft is kept, or you can save the project explicitly."
                            } else {
                                "Auto-save is turned off, so exiting without saving will lose your edits."
                            }
                            add("You have unsaved edits in '${canvasState.projectName}'. $autoSaveNote")
                        }
                        if (unappliedCount > 0) {
                            add("$unappliedCount generated image(s) have not been applied to the canvas yet.")
                        }
                        if (hasJob) {
                            add("A generation job is currently running and will be cancelled if you exit.")
                        }
                    }.joinToString("\n\n")

                    AlertDialog(
                        onDismissRequest = { if (!isBusy) showExitConfirmDialog = false },
                        title = { Text(dialogTitle) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(details, style = MaterialTheme.typography.bodyMedium)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (hasUnsaved) {
                                        Button(
                                            enabled = !isBusy,
                                            onClick = {
                                                viewModel.saveAndExit {
                                                    showExitConfirmDialog = false
                                                    finish()
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(if (isBusy) "Saving..." else "Save & Exit")
                                        }
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            onClick = {
                                                showExitConfirmDialog = false
                                                onExportImage(ExportFormat.PNG)
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Export Image (PNG)")
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = {
                                                viewModel.discardAndExit {
                                                    showExitConfirmDialog = false
                                                    finish()
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Discard & Exit", color = StudioColors.ErrorRed)
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = { showExitConfirmDialog = false },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Cancel")
                                        }
                                    } else {
                                        Button(
                                            enabled = !isBusy,
                                            onClick = {
                                                viewModel.discardAndExit {
                                                    showExitConfirmDialog = false
                                                    finish()
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Exit Anyway")
                                        }
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = { showExitConfirmDialog = false },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Stay")
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {}
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        GenerationForegroundService.clearCompletionNotification(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.flushAutoSaveOnBackground()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingImageIntent(intent)
    }

    private fun handleIncomingImageIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            else -> null
        }
        val mime = intent.type.orEmpty()
        if (uri != null) {
            if (mime == "image/openraster" || uri.toString().endsWith(".ora", ignoreCase = true)) {
                viewModel.importOraFromUri(uri)
            } else {
                viewModel.importImageUri(uri, asNewLayer = false)
            }
        }
    }
}
