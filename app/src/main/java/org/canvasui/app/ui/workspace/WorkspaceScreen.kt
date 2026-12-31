package org.canvasui.app.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.canvasui.app.canvas.AutoSaveStatus
import org.canvasui.app.canvas.CanvasState
import org.canvasui.app.canvas.CanvasTool
import org.canvasui.app.canvas.ExportFormat
import org.canvasui.app.core.model.ConnectionStatus
import org.canvasui.app.core.model.WorkMode
import org.canvasui.app.ui.AppDestination
import org.canvasui.app.ui.StudioUiState
import org.canvasui.app.ui.WorkspaceViewModel
import org.canvasui.app.ui.canvas.InteractiveCanvasView
import org.canvasui.app.ui.components.AiStudioPanel
import org.canvasui.app.ui.components.BrushSettingsPanel
import org.canvasui.app.ui.components.LayersPanel
import org.canvasui.app.ui.components.MetadataInspectorDialog
import org.canvasui.app.ui.components.NewCanvasDialog
import org.canvasui.app.ui.components.ResultHistoryStrip
import org.canvasui.app.ui.components.toolIcon
import org.canvasui.app.ui.styles.copyToClipboard
import org.canvasui.app.ui.theme.StudioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    isExpanded: Boolean,
    uiState: StudioUiState,
    canvasState: CanvasState,
    viewModel: WorkspaceViewModel,
    onOpenPhoto: () -> Unit,
    onOpenImageFile: () -> Unit,
    onImportImageAsLayer: () -> Unit,
    onImportOra: () -> Unit,
    onExportOra: () -> Unit,
    onExportImage: (ExportFormat) -> Unit,
    onShareImage: () -> Unit,
    onLoadMetadataFromImage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.statusBanner) {
        val msg = uiState.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    var showOverflow by remember { mutableStateOf(false) }
    var showAiSheet by remember { mutableStateOf(false) }
    var showLayersSheet by remember { mutableStateOf(false) }
    var showBrushSheet by remember { mutableStateOf(false) }
    var showNewCanvasDialog by remember { mutableStateOf(false) }
    var tabletTab by remember { mutableIntStateOf(0) }
    var bottomPanelCollapsed by remember { mutableStateOf(false) }

    val previewOverlay = uiState.livePreviewBitmap
        ?: uiState.previewingResultId?.let { uiState.previewBitmapCache[it] }

    val connColor = when (uiState.diagnostics.status) {
        ConnectionStatus.CONNECTED -> StudioColors.ReadyGreen
        ConnectionStatus.CONNECTING -> StudioColors.WarningAmber
        ConnectionStatus.ERROR -> StudioColors.ErrorRed
        ConnectionStatus.DISCONNECTED -> MaterialTheme.colorScheme.outline
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowWidth = maxWidth
        val windowHeight = maxHeight
        val layoutSpec = WorkspaceLayoutCalculator.calculate(
            widthDp = windowWidth.value.toInt(),
            heightDp = windowHeight.value.toInt()
        )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            Text(
                                canvasState.projectName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (uiState.autoSaveStatus != AutoSaveStatus.IDLE) {
                                val (statusText, statusColor) = when (uiState.autoSaveStatus) {
                                    AutoSaveStatus.UNSAVED -> "Unsaved" to StudioColors.WarningAmber
                                    AutoSaveStatus.SAVING -> "Saving..." to MaterialTheme.colorScheme.onSurfaceVariant
                                    AutoSaveStatus.AUTO_SAVED -> "Auto-saved" to MaterialTheme.colorScheme.onSurfaceVariant
                                    AutoSaveStatus.SAVED -> "Saved" to MaterialTheme.colorScheme.onSurfaceVariant
                                    AutoSaveStatus.IDLE -> "" to MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(
                                    statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor,
                                    maxLines = 1
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { viewModel.navigate(AppDestination.SERVER) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(connColor))
                                Text(
                                    uiState.settings.activeServer?.name ?: "Server",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.canvasEngine.undo() }, enabled = canvasState.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = { viewModel.canvasEngine.redo() }, enabled = canvasState.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                    }
                    if (layoutSpec.showTopBarLayersButton) {
                        IconButton(onClick = { showLayersSheet = true }) {
                            Icon(Icons.Default.Layers, contentDescription = "Layers")
                        }
                    }
                    Box {
                        IconButton(onClick = { showOverflow = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                        }
                        DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                            DropdownMenuItem(
                                text = { Text("New Blank Canvas") },
                                leadingIcon = { Icon(Icons.Default.Add, null) },
                                onClick = { showOverflow = false; showNewCanvasDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Save Project") },
                                leadingIcon = { Icon(Icons.Default.Save, null) },
                                onClick = { showOverflow = false; viewModel.saveActiveProject() }
                            )
                            DropdownMenuItem(
                                text = { Text("Projects") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                onClick = { showOverflow = false; viewModel.navigate(AppDestination.PROJECTS) }
                            )
                            DropdownMenuItem(
                                text = { Text("Open Photo (Gallery)") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                onClick = { showOverflow = false; onOpenPhoto() }
                            )
                            DropdownMenuItem(
                                text = { Text("Open Image File (Browser)") },
                                leadingIcon = { Icon(Icons.Default.FolderOpen, null) },
                                onClick = { showOverflow = false; onOpenImageFile() }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Image as Layer") },
                                leadingIcon = { Icon(Icons.Default.Layers, null) },
                                onClick = { showOverflow = false; onImportImageAsLayer() }
                            )
                            DropdownMenuItem(
                                text = { Text("Inspect / Recover Image Metadata") },
                                leadingIcon = { Icon(Icons.Default.ImageSearch, null) },
                                onClick = { showOverflow = false; onLoadMetadataFromImage() }
                            )
                            DropdownMenuItem(
                                text = { Text("Styles & Downloads") },
                                leadingIcon = { Icon(Icons.Default.Palette, null) },
                                onClick = { showOverflow = false; viewModel.navigate(AppDestination.STYLES) }
                            )
                            DropdownMenuItem(
                                text = { Text("Server & Diagnostics") },
                                leadingIcon = { Icon(Icons.Default.Dns, null) },
                                onClick = { showOverflow = false; viewModel.navigate(AppDestination.SERVER) }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.settings.keepScreenOn) "Keep Screen Awake (On)"
                                        else "Keep Screen Awake (Off)"
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        if (uiState.settings.keepScreenOn) Icons.Default.Check
                                        else Icons.Default.BrightnessHigh,
                                        null
                                    )
                                },
                                onClick = {
                                    showOverflow = false
                                    viewModel.setKeepScreenOn(!uiState.settings.keepScreenOn)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.settings.autoSaveEnabled) "Auto-Save (On)"
                                        else "Auto-Save (Off)"
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        if (uiState.settings.autoSaveEnabled) Icons.Default.Check
                                        else Icons.Default.Save,
                                        null
                                    )
                                },
                                onClick = {
                                    showOverflow = false
                                    viewModel.setAutoSaveEnabled(!uiState.settings.autoSaveEnabled)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Krita (.ora)") },
                                leadingIcon = { Icon(Icons.Default.Layers, null) },
                                onClick = { showOverflow = false; onImportOra() }
                            )
                            DropdownMenuItem(
                                text = { Text("Export Krita (.ora)") },
                                leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
                                onClick = { showOverflow = false; onExportOra() }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Export PNG") },
                                leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
                                onClick = { showOverflow = false; onExportImage(ExportFormat.PNG) }
                            )
                            DropdownMenuItem(
                                text = { Text("Export JPEG") },
                                leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
                                onClick = { showOverflow = false; onExportImage(ExportFormat.JPEG) }
                            )
                            DropdownMenuItem(
                                text = { Text("Export WebP") },
                                leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
                                onClick = { showOverflow = false; onExportImage(ExportFormat.WEBP) }
                            )
                            DropdownMenuItem(
                                text = { Text("Share Image") },
                                leadingIcon = { Icon(Icons.Default.Share, null) },
                                onClick = { showOverflow = false; onShareImage() }
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        when (layoutSpec.mode) {
            WorkspaceLayoutMode.LANDSCAPE_SIDE_PANELS -> {
                // TABLET / LANDSCAPE LAYOUT: Krita-like docked tool rail + canvas + right inspector panel
                val rightPanelWidth = (windowWidth * 0.36f).coerceIn(260.dp, 340.dp)
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    // Left Tool Rail
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .width(76.dp)
                            .fillMaxHeight()
                    ) {
                        LazyColumn(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            val tools = CanvasTool.entries
                            items(tools.size) { index ->
                                val tool = tools[index]
                                if (index == 4) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp))
                                }
                                val selected = canvasState.activeTool == tool
                                TooltipBox(
                                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                                    tooltip = { PlainTooltip { Text("${tool.label}: ${tool.description}") } },
                                    state = rememberTooltipState()
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .width(64.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { viewModel.canvasEngine.setTool(tool) }
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp)
                                        ) {
                                            Icon(
                                                toolIcon(tool),
                                                contentDescription = tool.label,
                                                tint = if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Text(
                                                tool.label,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (selected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                            item {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier
                                        .width(64.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { showBrushSheet = true }
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Tune,
                                            contentDescription = "Brush settings",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Text(
                                            "Brush",
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    VerticalDivider()

                    // Center Canvas + Result History Strip
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        InteractiveCanvasView(
                            canvasState = canvasState,
                            canvasEngine = viewModel.canvasEngine,
                            previewOverlayBitmap = previewOverlay,
                            workMode = uiState.workMode,
                            editSubMode = uiState.editSubMode,
                            outpaintPadding = uiState.outpaintPadding,
                            onStrokeEnded = { viewModel.onCanvasInteractionEnded() },
                            modifier = Modifier.weight(1f)
                        )
                        ResultHistoryStrip(
                            results = uiState.results,
                            previewingResultId = uiState.previewingResultId,
                            bitmapCache = uiState.previewBitmapCache,
                            onSelectPreview = viewModel::previewResult,
                            onApplyNewLayer = { viewModel.applyPreviewingResult(asNewLayer = true) },
                            onApplyReplace = { viewModel.applyPreviewingResult(asNewLayer = false) },
                            onDiscard = viewModel::discardResult,
                            onLoadSettings = viewModel::inspectResultMetadata
                        )
                    }

                    VerticalDivider()

                    // Right Docked Inspector Panel
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .width(rightPanelWidth)
                            .fillMaxHeight()
                    ) {
                        Column {
                            PrimaryTabRow(selectedTabIndex = tabletTab) {
                                Tab(selected = tabletTab == 0, onClick = { tabletTab = 0 }, text = { Text("AI Studio") })
                                Tab(selected = tabletTab == 1, onClick = { tabletTab = 1 }, text = { Text("Layers") })
                                Tab(selected = tabletTab == 2, onClick = { tabletTab = 2 }, text = { Text("Brush") })
                            }
                            when (tabletTab) {
                                0 -> AiStudioPanel(
                                    uiState = uiState,
                                    canvasState = canvasState,
                                    viewModel = viewModel,
                                    onOpenStyles = { viewModel.navigate(AppDestination.STYLES) },
                                    onLoadMetadataFromImage = onLoadMetadataFromImage,
                                    twoColumn = false,
                                    modifier = Modifier.weight(1f)
                                )
                                1 -> LayersPanel(
                                    canvasState = canvasState,
                                    canvasEngine = viewModel.canvasEngine,
                                    onImportImageAsLayer = onImportImageAsLayer,
                                    onChanged = {},
                                    twoColumn = false,
                                    modifier = Modifier.weight(1f)
                                )
                                2 -> BrushSettingsPanel(
                                    brush = canvasState.brush,
                                    onUpdate = { viewModel.canvasEngine.updateBrush(it) },
                                    twoColumn = false
                                )
                            }
                        }
                    }
                }
            }

            WorkspaceLayoutMode.PORTRAIT_BOTTOM_PANEL -> {
                // PORTRAIT TABLET / WIDE PHONE: Top tool strip + middle canvas + bottom 2-column inspector
                val expandedPanelHeight = (windowHeight * 0.38f)
                    .coerceIn(240.dp, 400.dp)
                    .coerceAtMost((windowHeight - 240.dp).coerceAtLeast(180.dp))
                val useTwoColumns = layoutSpec.inspectorColumns >= 2

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    TopToolStrip(
                        activeTool = canvasState.activeTool,
                        showLabels = true,
                        onSelectTool = { viewModel.canvasEngine.setTool(it) },
                        onOpenBrush = {
                            tabletTab = 2
                            bottomPanelCollapsed = false
                        }
                    )
                    HorizontalDivider()

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        InteractiveCanvasView(
                            canvasState = canvasState,
                            canvasEngine = viewModel.canvasEngine,
                            previewOverlayBitmap = previewOverlay,
                            workMode = uiState.workMode,
                            editSubMode = uiState.editSubMode,
                            outpaintPadding = uiState.outpaintPadding,
                            onStrokeEnded = { viewModel.onCanvasInteractionEnded() },
                            modifier = Modifier.weight(1f)
                        )
                        ResultHistoryStrip(
                            results = uiState.results,
                            previewingResultId = uiState.previewingResultId,
                            bitmapCache = uiState.previewBitmapCache,
                            onSelectPreview = viewModel::previewResult,
                            onApplyNewLayer = { viewModel.applyPreviewingResult(asNewLayer = true) },
                            onApplyReplace = { viewModel.applyPreviewingResult(asNewLayer = false) },
                            onDiscard = viewModel::discardResult,
                            onLoadSettings = viewModel::inspectResultMetadata
                        )
                    }

                    HorizontalDivider()

                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (bottomPanelCollapsed) Modifier
                                else Modifier.height(expandedPanelHeight)
                            )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PrimaryTabRow(
                                    selectedTabIndex = tabletTab,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Tab(
                                        selected = tabletTab == 0,
                                        onClick = { tabletTab = 0; bottomPanelCollapsed = false },
                                        text = { Text("AI Studio") }
                                    )
                                    Tab(
                                        selected = tabletTab == 1,
                                        onClick = { tabletTab = 1; bottomPanelCollapsed = false },
                                        text = { Text("Layers") }
                                    )
                                    Tab(
                                        selected = tabletTab == 2,
                                        onClick = { tabletTab = 2; bottomPanelCollapsed = false },
                                        text = { Text("Brush") }
                                    )
                                }
                                IconButton(onClick = { bottomPanelCollapsed = !bottomPanelCollapsed }) {
                                    Icon(
                                        if (bottomPanelCollapsed) Icons.Default.KeyboardArrowUp
                                        else Icons.Default.KeyboardArrowDown,
                                        contentDescription = if (bottomPanelCollapsed) "Expand panel" else "Collapse panel"
                                    )
                                }
                            }
                            if (!bottomPanelCollapsed) {
                                when (tabletTab) {
                                    0 -> AiStudioPanel(
                                        uiState = uiState,
                                        canvasState = canvasState,
                                        viewModel = viewModel,
                                        onOpenStyles = { viewModel.navigate(AppDestination.STYLES) },
                                        onLoadMetadataFromImage = onLoadMetadataFromImage,
                                        twoColumn = useTwoColumns,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )
                                    1 -> LayersPanel(
                                        canvasState = canvasState,
                                        canvasEngine = viewModel.canvasEngine,
                                        onImportImageAsLayer = onImportImageAsLayer,
                                        onChanged = {},
                                        twoColumn = useTwoColumns,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )
                                    2 -> BrushSettingsPanel(
                                        brush = canvasState.brush,
                                        onUpdate = { viewModel.canvasEngine.updateBrush(it) },
                                        twoColumn = useTwoColumns,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            WorkspaceLayoutMode.COMPACT_TOP_TOOLS_BOTTOM_DOCK -> {
                // COMPACT PHONE: Top tool strip + unobstructed canvas + compact bottom AI dock
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    TopToolStrip(
                        activeTool = canvasState.activeTool,
                        showLabels = false,
                        onSelectTool = { viewModel.canvasEngine.setTool(it) },
                        onOpenBrush = { showBrushSheet = true }
                    )
                    HorizontalDivider()

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        InteractiveCanvasView(
                            canvasState = canvasState,
                            canvasEngine = viewModel.canvasEngine,
                            previewOverlayBitmap = previewOverlay,
                            workMode = uiState.workMode,
                            editSubMode = uiState.editSubMode,
                            outpaintPadding = uiState.outpaintPadding,
                            onStrokeEnded = { viewModel.onCanvasInteractionEnded() }
                        )
                    }

                    ResultHistoryStrip(
                        results = uiState.results,
                        previewingResultId = uiState.previewingResultId,
                        bitmapCache = uiState.previewBitmapCache,
                        onSelectPreview = viewModel::previewResult,
                        onApplyNewLayer = { viewModel.applyPreviewingResult(asNewLayer = true) },
                        onApplyReplace = { viewModel.applyPreviewingResult(asNewLayer = false) },
                        onDiscard = viewModel::discardResult,
                        onLoadSettings = viewModel::inspectResultMetadata
                    )

                    // Compact Bottom AI Dock
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 3.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                WorkMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = uiState.workMode == mode,
                                        onClick = { viewModel.setWorkMode(mode) },
                                        label = { Text(mode.label, maxLines = 1) }
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { showAiSheet = true }) {
                                    Icon(Icons.Default.Tune, contentDescription = "All AI controls")
                                }
                            }

                            if (uiState.activeJob != null) {
                                if (uiState.activeJob.totalImages > 1) {
                                    Text(
                                        "${uiState.activeJob.completedImages}/${uiState.activeJob.totalImages} images (Batch ${uiState.activeJob.currentChunkIndex}/${uiState.activeJob.totalChunks})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { uiState.activeJob.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (uiState.workMode != WorkMode.UPSCALE) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("Strength", style = MaterialTheme.typography.labelSmall)
                                    Slider(
                                        value = uiState.strength,
                                        onValueChange = viewModel::setStrength,
                                        valueRange = 0.05f..1.0f,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "${(uiState.strength * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = uiState.prompt,
                                    onValueChange = viewModel::setPrompt,
                                    placeholder = { Text("Prompt for ${uiState.activeStyle?.name ?: "Style"}...") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                if (uiState.activeJob != null) {
                                    IconButton(
                                        onClick = viewModel::cancelActiveJob,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.error)
                                    ) {
                                        Icon(Icons.Default.Stop, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onError)
                                    }
                                } else {
                                    IconButton(
                                        onClick = viewModel::runGeneration,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = "Generate", tint = MaterialTheme.colorScheme.onPrimary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    } // end BoxWithConstraints

    if (showAiSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAiSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            AiStudioPanel(
                uiState = uiState,
                canvasState = canvasState,
                viewModel = viewModel,
                onOpenStyles = { showAiSheet = false; viewModel.navigate(AppDestination.STYLES) },
                onLoadMetadataFromImage = { showAiSheet = false; onLoadMetadataFromImage() },
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }

    if (showLayersSheet) {
        ModalBottomSheet(onDismissRequest = { showLayersSheet = false }) {
            LayersPanel(
                canvasState = canvasState,
                canvasEngine = viewModel.canvasEngine,
                onImportImageAsLayer = { showLayersSheet = false; onImportImageAsLayer() },
                onChanged = {},
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }

    if (showBrushSheet) {
        ModalBottomSheet(onDismissRequest = { showBrushSheet = false }) {
            BrushSettingsPanel(
                brush = canvasState.brush,
                onUpdate = { viewModel.canvasEngine.updateBrush(it) },
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }

    if (showNewCanvasDialog) {
        NewCanvasDialog(
            initialWidth = uiState.settings.defaultCanvasWidth,
            initialHeight = uiState.settings.defaultCanvasHeight,
            onDismiss = { showNewCanvasDialog = false },
            onCreate = { width, height, name, bg ->
                viewModel.createNewCanvas(width, height, name, bg)
                showNewCanvasDialog = false
            }
        )
    }

    val inspectedMeta = uiState.inspectedMetadata
    if (inspectedMeta != null) {
        MetadataInspectorDialog(
            inspection = inspectedMeta,
            onDismiss = viewModel::dismissMetadataInspector,
            onPickAnotherImage = onLoadMetadataFromImage,
            onApplySelected = { meta, opts ->
                viewModel.applyGenerationMetadata(meta, options = opts, showBanner = true)
            }
        )
    }

    val errorMsg = uiState.errorDialogMessage
    if (errorMsg != null) {
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = viewModel::clearErrorDialog,
            title = { Text("Generation Error") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(errorMsg, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::clearErrorDialog) {
                    Text("Dismiss")
                }
            },
            dismissButton = {
                TextButton(onClick = { copyToClipboard(context, errorMsg) }) {
                    Text("Copy")
                }
            }
        )
    }
}

@Composable
private fun TopToolStrip(
    activeTool: CanvasTool,
    showLabels: Boolean,
    onSelectTool: (CanvasTool) -> Unit,
    onOpenBrush: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = if (showLabels) 4.dp else 2.dp)
        ) {
            val tools = CanvasTool.entries
            items(tools.size) { index ->
                val tool = tools[index]
                if (index == 4) {
                    VerticalDivider(
                        modifier = Modifier
                            .height(if (showLabels) 28.dp else 22.dp)
                            .padding(horizontal = 2.dp)
                    )
                }
                val selected = activeTool == tool
                if (showLabels) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectTool(tool) }
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                toolIcon(tool),
                                contentDescription = tool.label,
                                tint = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                tool.label,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = { onSelectTool(tool) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            toolIcon(tool),
                            contentDescription = tool.label,
                            tint = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            item {
                VerticalDivider(
                    modifier = Modifier
                        .height(if (showLabels) 28.dp else 22.dp)
                        .padding(horizontal = 2.dp)
                )
                if (showLabels) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenBrush)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = "Brush settings",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Brush",
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = onOpenBrush,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = "Brush size",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
