package org.canvasui.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.AutoFixOff
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.canvasui.app.canvas.BrushSettings
import org.canvasui.app.canvas.CanvasEngine
import org.canvasui.app.canvas.CanvasState
import org.canvasui.app.canvas.CanvasTool
import org.canvasui.app.canvas.LayerType
import org.canvasui.app.core.model.BatchChunkPlanner
import org.canvasui.app.core.model.ControlMode
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GeneratedImageResult
import org.canvasui.app.core.model.ModeQuickAction
import org.canvasui.app.core.model.ModelGuidance
import org.canvasui.app.core.model.OutpaintPadding
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadinessStatus
import org.canvasui.app.core.model.UpscaleMode
import org.canvasui.app.core.model.WorkMode
import org.canvasui.app.ui.StudioUiState
import org.canvasui.app.ui.WorkspaceViewModel
import org.canvasui.app.ui.theme.StudioColors

fun toolIcon(tool: CanvasTool): ImageVector = when (tool) {
    CanvasTool.MASK_BRUSH -> Icons.Default.AutoFixHigh
    CanvasTool.MASK_ERASER -> Icons.Default.AutoFixOff
    CanvasTool.SELECT_RECT -> Icons.Default.CropFree
    CanvasTool.SELECT_LASSO -> Icons.Default.Gesture
    CanvasTool.BRUSH -> Icons.Default.Brush
    CanvasTool.ERASER -> Icons.Default.CleaningServices
    CanvasTool.EYEDROPPER -> Icons.Default.Colorize
    CanvasTool.PAN_ZOOM -> Icons.Default.PanTool
}

@Composable
fun AiStudioPanel(
    uiState: StudioUiState,
    canvasState: CanvasState,
    viewModel: WorkspaceViewModel,
    onOpenStyles: () -> Unit,
    onLoadMetadataFromImage: () -> Unit = {},
    twoColumn: Boolean = false,
    modifier: Modifier = Modifier
) {
    var showNegative by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(uiState.controlLayers.isNotEmpty()) }
    var showAddControlDialog by remember { mutableStateOf(false) }
    var showModeGuideDialog by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var seedText by remember { mutableStateOf(uiState.seed.toString()) }
    LaunchedEffect(uiState.seed) {
        if (seedText.toLongOrNull() != uiState.seed) {
            seedText = uiState.seed.toString()
        }
    }
    val activeStyle = uiState.activeStyle
    val readiness = activeStyle?.let { viewModel.evaluateStyleReadiness(it) }
    val resolvedArch = readiness?.resolvedArch ?: activeStyle?.architecture ?: DiffusionArch.SD15
    val modeContextHint = ModelGuidance.modeHint(
        workMode = uiState.workMode,
        editSubMode = uiState.editSubMode,
        upscaleMode = uiState.upscaleConfig.mode,
        arch = resolvedArch,
        hasActiveMask = canvasState.hasActiveMask,
        isCustomWorkflow = activeStyle?.isCustomWorkflow == true
    )

    val modeSelectorSection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(WorkMode.entries) { mode ->
                        FilterChip(
                            selected = uiState.workMode == mode,
                            onClick = { viewModel.setWorkMode(mode) },
                            label = { Text(mode.label, maxLines = 1) }
                        )
                    }
                }
                IconButton(
                    onClick = { showModeGuideDialog = true },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "Mode & model guide",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (modeContextHint.isWarning) {
                    StudioColors.WarningAmber.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        modeContextHint.modeSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    modeContextHint.warningOrTip?.let { tip ->
                        Text(
                            tip,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (modeContextHint.isWarning) StudioColors.WarningAmber else MaterialTheme.colorScheme.primary
                        )
                    }
                    val actionLabel = modeContextHint.quickActionLabel
                    if (modeContextHint.quickAction != ModeQuickAction.NONE && actionLabel != null) {
                        TextButton(
                            onClick = {
                                when (modeContextHint.quickAction) {
                                    ModeQuickAction.SWITCH_TO_INSTRUCTION_EDIT -> {
                                        viewModel.setWorkMode(WorkMode.EDIT)
                                        viewModel.setEditSubMode(EditSubMode.INSTRUCTION_EDIT)
                                    }
                                    ModeQuickAction.SWITCH_TO_REFINE -> {
                                        viewModel.setWorkMode(WorkMode.REFINE)
                                    }
                                    ModeQuickAction.NONE -> Unit
                                }
                            }
                        ) {
                            Text(actionLabel, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    val upscaleConfigSection: @Composable () -> Unit = {
        if (uiState.workMode == WorkMode.UPSCALE) {
            val up = uiState.upscaleConfig
            val targetW = ((canvasState.width * up.factor).toInt() + 4) / 8 * 8
            val targetH = ((canvasState.height * up.factor).toInt() + 4) / 8 * 8
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UpscaleMode.entries.forEach { m ->
                            FilterChip(
                                selected = up.mode == m,
                                onClick = { viewModel.updateUpscaleConfig { it.copy(mode = m) } },
                                label = { Text(m.label) }
                            )
                        }
                    }
                    Text(
                        "Output: ${canvasState.width}×${canvasState.height} → ${targetW}×${targetH}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(1.5f, 2.0f, 3.0f, 4.0f)) { f ->
                            FilterChip(
                                selected = up.factor == f,
                                onClick = { viewModel.updateUpscaleConfig { it.copy(factor = f) } },
                                label = { Text("${f}×") }
                            )
                        }
                    }
                    if (uiState.diagnostics.models.upscalers.isNotEmpty()) {
                        Text("Upscaler Model", style = MaterialTheme.typography.labelSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(uiState.diagnostics.models.upscalers) { model ->
                                FilterChip(
                                    selected = up.upscalerModel == model || (up.upscalerModel.isBlank() && model == uiState.diagnostics.models.upscalers.first()),
                                    onClick = { viewModel.updateUpscaleConfig { it.copy(upscalerModel = model) } },
                                    label = { Text(model.substringBeforeLast('.').take(22)) }
                                )
                            }
                        }
                    }
                    if (up.mode == UpscaleMode.TILED_REFINE) {
                        Text("Denoise: ${(up.denoiseStrength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = up.denoiseStrength,
                            onValueChange = { v -> viewModel.updateUpscaleConfig { it.copy(denoiseStrength = v) } },
                            valueRange = 0.05f..0.85f
                        )
                        Text("Tile Size: ${up.tileSize}px", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = up.tileSize.toFloat(),
                            onValueChange = { v -> viewModel.updateUpscaleConfig { it.copy(tileSize = (v.toInt() / 64) * 64) } },
                            valueRange = 256f..1024f
                        )
                    }
                }
            }
        }
    }

    val editSubModeSection: @Composable () -> Unit = {
        if (uiState.workMode == WorkMode.EDIT) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Edit Mode",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(EditSubMode.entries) { sub ->
                        FilterChip(
                            selected = uiState.editSubMode == sub,
                            onClick = { viewModel.setEditSubMode(sub) },
                            label = { Text(sub.label) }
                        )
                    }
                }
                Text(
                    uiState.editSubMode.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    val stylePickerSection: @Composable () -> Unit = {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenStyles() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        activeStyle?.name ?: "Select Style",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val archLabel = readiness?.resolvedArch?.displayName ?: activeStyle?.architecture?.displayName ?: ""
                    Text(
                        "$archLabel • ${activeStyle?.samplerSteps ?: 20} steps",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (readiness != null) {
                    val dotColor = when (readiness.status) {
                        StyleReadinessStatus.READY -> StudioColors.ReadyGreen
                        StyleReadinessStatus.MISSING_CHECKPOINT,
                        StyleReadinessStatus.MISSING_SUPPORT_MODELS -> StudioColors.WarningAmber
                        StyleReadinessStatus.DISCONNECTED -> MaterialTheme.colorScheme.outline
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
        }
    }

    val promptSection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = uiState.prompt,
                onValueChange = viewModel::setPrompt,
                label = {
                    Text(
                        when {
                            uiState.workMode == WorkMode.EDIT && uiState.editSubMode == EditSubMode.INSTRUCTION_EDIT ->
                                "Describe the edit..."
                            uiState.workMode == WorkMode.EDIT && uiState.editSubMode == EditSubMode.INPAINT_REMOVE ->
                                "Optional background hint..."
                            else -> "Describe what to generate..."
                        }
                    )
                },
                minLines = if (twoColumn) 2 else 3,
                maxLines = if (twoColumn) 4 else 6,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.clickable { showNegative = !showNegative },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Negative Prompt",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (showNegative) "Hide" else "Edit",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(onClick = onLoadMetadataFromImage) {
                        Icon(Icons.Default.ImageSearch, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("From Image", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = { showHistoryDialog = true }) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("History", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (showNegative) {
                OutlinedTextField(
                    value = uiState.negativePrompt,
                    onValueChange = viewModel::setNegativePrompt,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    val strengthSection: @Composable () -> Unit = {
        if (uiState.workMode == WorkMode.GENERATE ||
            uiState.workMode == WorkMode.REFINE ||
            (uiState.workMode == WorkMode.EDIT && uiState.editSubMode == EditSubMode.INPAINT_FILL) ||
            (uiState.workMode == WorkMode.EDIT && uiState.editSubMode == EditSubMode.INSTRUCTION_EDIT)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Strength", style = MaterialTheme.typography.labelMedium)
                    val strengthLabel = if (uiState.workMode == WorkMode.GENERATE) {
                        if (uiState.strength >= 0.995f) "100% (New)" else "${(uiState.strength * 100).toInt()}% (Canvas)"
                    } else {
                        "${(uiState.strength * 100).toInt()}%"
                    }
                    Text(
                        strengthLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = uiState.strength,
                    onValueChange = viewModel::setStrength,
                    valueRange = 0.05f..1.0f
                )
            }
        }
    }

    val outpaintPaddingSection: @Composable () -> Unit = {
        if (uiState.workMode == WorkMode.EDIT && uiState.editSubMode == EditSubMode.OUTPAINT_EXPAND) {
            val pad = uiState.outpaintPadding
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Expand Borders (px)", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaddingStepper("L", pad.left, { viewModel.setOutpaintPadding(pad.copy(left = it)) }, Modifier.weight(1f))
                    PaddingStepper("R", pad.right, { viewModel.setOutpaintPadding(pad.copy(right = it)) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaddingStepper("T", pad.top, { viewModel.setOutpaintPadding(pad.copy(top = it)) }, Modifier.weight(1f))
                    PaddingStepper("B", pad.bottom, { viewModel.setOutpaintPadding(pad.copy(bottom = it)) }, Modifier.weight(1f))
                }
            }
        }
    }

    val maskQuickActionsSection: @Composable () -> Unit = {
        if (uiState.workMode == WorkMode.EDIT &&
            (uiState.editSubMode == EditSubMode.INPAINT_FILL || uiState.editSubMode == EditSubMode.INPAINT_REMOVE)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.canvasEngine.invertMask() },
                    modifier = Modifier.weight(1f)
                ) { Text("Invert Mask") }
                OutlinedButton(
                    onClick = { viewModel.canvasEngine.clearMask() },
                    enabled = canvasState.hasActiveMask,
                    modifier = Modifier.weight(1f)
                ) { Text("Clear Mask") }
            }
        }
    }

    val controlLayersSection: @Composable () -> Unit = {
        if (!(uiState.workMode == WorkMode.UPSCALE && uiState.upscaleConfig.mode == UpscaleMode.SIMPLE)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showControls = !showControls },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Control Layers (${uiState.controlLayers.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showAddControlDialog = true }) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add")
                        }
                    }
                }
                if (showControls || uiState.controlLayers.isNotEmpty()) {
                    uiState.controlLayers.forEach { ctrl ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(ctrl.mode.label, style = MaterialTheme.typography.titleSmall)
                                        Text(ctrl.sourceName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(
                                        checked = ctrl.enabled,
                                        onCheckedChange = { viewModel.toggleControlLayer(ctrl.id) }
                                    )
                                    IconButton(onClick = { viewModel.removeControlLayer(ctrl.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove control", tint = StudioColors.ErrorRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text("Strength: ${(ctrl.strength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = ctrl.strength,
                                    onValueChange = { v -> viewModel.updateControlLayer(ctrl.id) { it.copy(strength = v) } },
                                    valueRange = 0f..1.5f
                                )
                                Text("End Step: ${(ctrl.endPercent * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = ctrl.endPercent,
                                    onValueChange = { v -> viewModel.updateControlLayer(ctrl.id) { it.copy(endPercent = v.coerceAtLeast(it.startPercent + 0.05f)) } },
                                    valueRange = 0.1f..1.0f
                                )
                                if (ctrl.mode.preprocessorNode != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Preprocess on server", style = MaterialTheme.typography.labelSmall)
                                        Switch(
                                            checked = ctrl.runPreprocessor,
                                            onCheckedChange = { checked -> viewModel.updateControlLayer(ctrl.id) { it.copy(runPreprocessor = checked) } }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val batchAndSeedSection: @Composable () -> Unit = {
        var batchText by remember { mutableStateOf(uiState.batchSize.toString()) }
        LaunchedEffect(uiState.batchSize) {
            if (batchText.toIntOrNull() != uiState.batchSize) {
                batchText = uiState.batchSize.toString()
            }
        }
        val showBatch = !(uiState.workMode == WorkMode.UPSCALE && uiState.upscaleConfig.mode == UpscaleMode.SIMPLE)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showBatch) {
                val batchPlan = BatchChunkPlanner.plan(
                    totalImages = uiState.batchSize,
                    width = canvasState.width,
                    height = canvasState.height,
                    mode = uiState.workMode,
                    baseSeed = uiState.seed
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Batch", style = MaterialTheme.typography.labelMedium)
                    Text(
                        batchPlan.summaryLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.setBatchSize(uiState.batchSize - 1) },
                        enabled = uiState.batchSize > 1
                    ) { Text("−") }
                    OutlinedTextField(
                        value = batchText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(2)
                            batchText = digits
                            digits.toIntOrNull()?.let { viewModel.setBatchSize(it) }
                        },
                        label = { Text("1–${BatchChunkPlanner.MAX_TOTAL_IMAGES}") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { viewModel.setBatchSize(uiState.batchSize + 1) },
                        enabled = uiState.batchSize < BatchChunkPlanner.MAX_TOTAL_IMAGES
                    ) { Text("+") }
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(BatchChunkPlanner.PRESET_COUNTS) { count ->
                        FilterChip(
                            selected = uiState.batchSize == count,
                            onClick = { viewModel.setBatchSize(count) },
                            label = { Text("$count") }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = seedText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(18)
                        seedText = digits
                        digits.toLongOrNull()?.let { viewModel.setSeed(it, lock = true) }
                    },
                    label = { Text("Seed") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = viewModel::toggleLockSeed) {
                    Icon(
                        if (uiState.lockSeed) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = "Lock seed",
                        tint = if (uiState.lockSeed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = viewModel::randomizeSeed) {
                    Icon(Icons.Default.Casino, contentDescription = "Randomize seed")
                }
            }
        }
    }

    val generateActionSection: @Composable () -> Unit = {
        val activeJob = uiState.activeJob
        if (activeJob != null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LinearProgressIndicator(
                    progress = { activeJob.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    if (activeJob.totalImages > 1) {
                        "${activeJob.completedImages}/${activeJob.totalImages} images • ${activeJob.currentNode} (${(activeJob.progress * 100).toInt()}%)"
                    } else {
                        "${activeJob.currentNode} (${(activeJob.progress * 100).toInt()}%)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = viewModel::cancelActiveJob,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Cancel")
                }
            }
        } else {
            Button(
                onClick = viewModel::runGeneration,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(uiState.workMode.label, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (twoColumn) {
        Column(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    modeSelectorSection()
                    stylePickerSection()
                    promptSection()
                    generateActionSection()
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    upscaleConfigSection()
                    editSubModeSection()
                    strengthSection()
                    outpaintPaddingSection()
                    maskQuickActionsSection()
                    batchAndSeedSection()
                    controlLayersSection()
                }
            }
        }
    } else {
        Column(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            modeSelectorSection()
            upscaleConfigSection()
            editSubModeSection()
            stylePickerSection()
            promptSection()
            strengthSection()
            outpaintPaddingSection()
            maskQuickActionsSection()
            controlLayersSection()
            batchAndSeedSection()
            generateActionSection()
        }
    }

    if (showAddControlDialog) {
        var selectedMode by remember { mutableStateOf(ControlMode.DEPTH) }
        var selectedSourceId by remember { mutableStateOf<String?>(null) }
        var selectedSourceName by remember { mutableStateOf("Canvas Composite") }

        AlertDialog(
            onDismissRequest = { showAddControlDialog = false },
            title = { Text("Add Control Layer") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Control Mode", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ControlMode.entries) { mode ->
                            FilterChip(
                                selected = selectedMode == mode,
                                onClick = { selectedMode = mode },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Text("Source Image", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = selectedSourceId == null,
                                onClick = { selectedSourceId = null; selectedSourceName = "Canvas Composite" },
                                label = { Text("Canvas Composite") }
                            )
                        }
                        items(canvasState.layers) { layer ->
                            FilterChip(
                                selected = selectedSourceId == layer.id,
                                onClick = { selectedSourceId = layer.id; selectedSourceName = layer.name },
                                label = { Text(layer.name.take(18)) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.addControlLayer(selectedMode, selectedSourceId, selectedSourceName)
                    showControls = true
                    showAddControlDialog = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddControlDialog = false }) { Text("Cancel") } }
        )
    }

    if (showModeGuideDialog) {
        val archGuide = ModelGuidance.archGuide(resolvedArch, activeStyle?.isCustomWorkflow == true)
        val reqs = if (activeStyle != null && readiness != null) {
            ModelGuidance.evaluateRequirements(activeStyle, readiness, uiState.diagnostics.models)
        } else emptyList()

        AlertDialog(
            onDismissRequest = { showModeGuideDialog = false },
            title = { Text("Modes & Models Guide") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Work Modes", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "• Generate: New image at 100% Strength, or canvas blend below 100%.\n" +
                            "• Refine: Restyle the whole canvas with NO mask needed (try 55–80% Strength).\n" +
                            "• Edit → Inpaint / Remove: Regenerate only the painted mask (use AI Mark / Box Sel).\n" +
                            "• Edit → Outpaint: Expand borders outward (no mask).\n" +
                            "• Edit → Instruction Edit: Whole-image prompt edit with NO mask (best with Flux 2 Klein, Flux Kontext, Qwen Edit).\n" +
                            "• Upscale: Simple fast resize or AI tiled refinement.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider()
                    Text("Anime / Drawing → Realistic Photo", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "1. Standard SDXL / Flux style: Use Refine (Strength 55–80%, NO mask) with a realistic photo style.\n" +
                            "2. Edit model (Flux 2 Klein / Flux Kontext / Qwen Edit): Use Edit → Instruction Edit (NO mask) and describe \"turn this into a realistic photo\".",
                        style = MaterialTheme.typography.bodySmall
                    )
                    HorizontalDivider()
                    Text(
                        "Current Style: ${activeStyle?.name ?: "None"} (${resolvedArch.displayName})",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(archGuide.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (reqs.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            reqs.forEach { r ->
                                val statusPrefix = when {
                                    r.satisfied -> "✓"
                                    r.optional -> "○"
                                    else -> "✗"
                                }
                                val statusColor = when {
                                    r.satisfied -> StudioColors.ReadyGreen
                                    r.optional -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> StudioColors.WarningAmber
                                }
                                Text(
                                    "$statusPrefix ${r.label}${if (r.optional && !r.satisfied) " (optional)" else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModeGuideDialog = false }) { Text("Got it") }
            }
        )
    }

    if (showHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            title = { Text("Recover Prompt & Settings") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            showHistoryDialog = false
                            onLoadMetadataFromImage()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ImageSearch, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Inspect Image File...")
                    }
                    if (uiState.settings.promptHistory.isEmpty()) {
                        Text(
                            "No previous generations saved yet. Prompts, seeds, and styles are recorded automatically each time you generate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        uiState.settings.promptHistory.forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.applyGenerationMetadata(entry)
                                        showHistoryDialog = false
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        entry.prompt.ifBlank { "(empty prompt)" },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val details = buildList {
                                        if (entry.styleName.isNotBlank()) add(entry.styleName)
                                        if (entry.seed > 0L) add("seed ${entry.seed}")
                                        add("${(entry.strength * 100).toInt()}%")
                                        add(entry.workMode.lowercase().replaceFirstChar { it.uppercase() })
                                    }.joinToString(" • ")
                                    Text(
                                        details,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) { Text("Close") }
            },
            dismissButton = {
                if (uiState.settings.promptHistory.isNotEmpty()) {
                    TextButton(onClick = { viewModel.clearPromptHistory() }) {
                        Text("Clear History", color = StudioColors.ErrorRed)
                    }
                }
            }
        )
    }
}

@Composable
private fun PaddingStepper(
    label: String,
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = { onChange((value - 64).coerceAtLeast(0)) }) { Text("−") }
            Text("$label: $value", style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { onChange((value + 64).coerceAtMost(512)) }) { Text("+") }
        }
    }
}

@Composable
fun LayersPanel(
    canvasState: CanvasState,
    canvasEngine: CanvasEngine,
    onImportImageAsLayer: () -> Unit,
    onChanged: () -> Unit,
    twoColumn: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (twoColumn) {
        Row(
            modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left column: header + independently scrollable layer list
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Layers (${canvasState.layers.size})", style = MaterialTheme.typography.titleSmall)
                    }
                    Row {
                        IconButton(onClick = onImportImageAsLayer) {
                            Icon(Icons.Default.Palette, contentDescription = "Add image layer")
                        }
                        IconButton(onClick = {
                            canvasEngine.addLayer("Layer ${canvasState.layers.size + 1}", LayerType.PAINT)
                            onChanged()
                        }) {
                            Icon(Icons.Default.Add, contentDescription = "Add paint layer")
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    canvasState.layers.asReversed().forEach { layer ->
                        val isSelected = layer.id == canvasState.activeLayerId
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { canvasEngine.selectLayer(layer.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Image(
                                    bitmap = layer.bitmap.asImageBitmap(),
                                    contentDescription = layer.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF2B2F36))
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(layer.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(layer.type.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    onClick = {
                                        canvasEngine.toggleLayerVisibility(layer.id)
                                        onChanged()
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        if (layer.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = "Toggle visibility",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Right column: selected layer inspector + AI mask overlay card
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                canvasState.activeLayer?.let { active ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(active.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(active.type.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Opacity ${(active.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = active.opacity,
                                onValueChange = { canvasEngine.setLayerOpacity(active.id, it) },
                                onValueChangeFinished = onChanged,
                                valueRange = 0f..1f
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                IconButton(onClick = { canvasEngine.moveLayerUp(active.id); onChanged() }) {
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Move up")
                                }
                                IconButton(onClick = { canvasEngine.moveLayerDown(active.id); onChanged() }) {
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Move down")
                                }
                                IconButton(onClick = { canvasEngine.mergeDown(active.id); onChanged() }) {
                                    Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Merge down")
                                }
                                IconButton(
                                    onClick = { canvasEngine.deleteLayer(active.id); onChanged() },
                                    enabled = canvasState.layers.size > 1
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete layer")
                                }
                            }
                        }
                    }
                }

                if (canvasState.hasActiveMask) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(StudioColors.ErrorRed)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("AI Mask Overlay", style = MaterialTheme.typography.bodyMedium)
                            }
                            Text(
                                "Region mask for AI (not a paint layer)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { canvasEngine.invertMask(); onChanged() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Invert") }
                                OutlinedButton(
                                    onClick = { canvasEngine.clearMask(); onChanged() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Clear", color = StudioColors.ErrorRed) }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Layers (${canvasState.layers.size})", style = MaterialTheme.typography.titleSmall)
            }
            Row {
                IconButton(onClick = onImportImageAsLayer) {
                    Icon(Icons.Default.Palette, contentDescription = "Add image layer")
                }
                IconButton(onClick = {
                    canvasEngine.addLayer("Layer ${canvasState.layers.size + 1}", LayerType.PAINT)
                    onChanged()
                }) {
                    Icon(Icons.Default.Add, contentDescription = "Add paint layer")
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (canvasState.hasActiveMask) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(StudioColors.ErrorRed)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AI Mask Overlay", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Region mask for AI (not a paint layer)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { canvasEngine.invertMask(); onChanged() }) {
                            Text("Invert")
                        }
                        TextButton(onClick = { canvasEngine.clearMask(); onChanged() }) {
                            Text("Clear", color = StudioColors.ErrorRed)
                        }
                    }
                }
            }
            // Render top-most layer first like Krita
            canvasState.layers.asReversed().forEach { layer ->
                val isSelected = layer.id == canvasState.activeLayerId
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { canvasEngine.selectLayer(layer.id) }
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                bitmap = layer.bitmap.asImageBitmap(),
                                contentDescription = layer.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF2B2F36))
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(layer.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(layer.type.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = {
                                canvasEngine.toggleLayerVisibility(layer.id)
                                onChanged()
                            }) {
                                Icon(
                                    if (layer.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = "Toggle visibility",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (isSelected) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Opacity ${(layer.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                                Row {
                                    IconButton(onClick = { canvasEngine.moveLayerUp(layer.id); onChanged() }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { canvasEngine.moveLayerDown(layer.id); onChanged() }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { canvasEngine.mergeDown(layer.id); onChanged() }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Merge down", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        onClick = { canvasEngine.deleteLayer(layer.id); onChanged() },
                                        enabled = canvasState.layers.size > 1,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete layer", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            Slider(
                                value = layer.opacity,
                                onValueChange = { canvasEngine.setLayerOpacity(layer.id, it) },
                                onValueChangeFinished = onChanged,
                                valueRange = 0f..1f
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BrushSettingsPanel(
    brush: BrushSettings,
    onUpdate: ((BrushSettings) -> BrushSettings) -> Unit,
    twoColumn: Boolean = false,
    modifier: Modifier = Modifier
) {
    val swatches = listOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFE53935.toInt(),
        0xFFFF9800.toInt(), 0xFFFFEB3B.toInt(), 0xFF4CAF50.toInt(),
        0xFF2196F3.toInt(), 0xFF9C27B0.toInt(), 0xFF795548.toInt()
    )
    if (twoColumn) {
        Row(
            modifier = modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Brush Size: ${brush.sizePx.toInt()} px", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = brush.sizePx,
                    onValueChange = { v -> onUpdate { it.copy(sizePx = v) } },
                    valueRange = 4f..160f
                )
                Text("Opacity: ${(brush.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = brush.opacity,
                    onValueChange = { v -> onUpdate { it.copy(opacity = v) } },
                    valueRange = 0.05f..1f
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Color", style = MaterialTheme.typography.labelMedium)
                swatches.chunked(5).forEach { rowSwatches ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowSwatches.forEach { argb ->
                            val selected = brush.colorArgb == argb
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { onUpdate { it.copy(colorArgb = argb) } }
                            )
                        }
                    }
                }
            }
        }
        return
    }
    Column(modifier = modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Brush Size: ${brush.sizePx.toInt()} px", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = brush.sizePx,
            onValueChange = { v -> onUpdate { it.copy(sizePx = v) } },
            valueRange = 4f..160f
        )
        Text("Opacity: ${(brush.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = brush.opacity,
            onValueChange = { v -> onUpdate { it.copy(opacity = v) } },
            valueRange = 0.05f..1f
        )
        Text("Color", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(swatches) { argb ->
                val selected = brush.colorArgb == argb
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray,
                            shape = CircleShape
                        )
                        .clickable { onUpdate { it.copy(colorArgb = argb) } }
                )
            }
        }
    }
}

@Composable
fun ResultHistoryStrip(
    results: List<GeneratedImageResult>,
    previewingResultId: String?,
    bitmapCache: Map<String, Bitmap>,
    onSelectPreview: (String?) -> Unit,
    onApplyNewLayer: () -> Unit,
    onApplyReplace: () -> Unit,
    onDiscard: (String) -> Unit,
    onLoadSettings: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (results.isEmpty()) return

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (results.size > 1) {
                val selectedIdx = previewingResultId?.let { id -> results.indexOfFirst { it.id == id } } ?: -1
                Text(
                    if (selectedIdx >= 0) "${selectedIdx + 1}/${results.size}" else "${results.size} results",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            if (previewingResultId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = onApplyNewLayer, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Apply Layer")
                    }
                    OutlinedButton(onClick = onApplyReplace) {
                        Text("Replace")
                    }
                    IconButton(onClick = { onLoadSettings(previewingResultId) }) {
                        Icon(Icons.Default.Info, contentDescription = "Inspect & recover metadata")
                    }
                    IconButton(onClick = { onDiscard(previewingResultId) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Discard result", tint = StudioColors.ErrorRed)
                    }
                    IconButton(onClick = { onSelectPreview(null) }) {
                        Icon(Icons.Default.Close, contentDescription = "Hide preview")
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.id }) { res ->
                    val bmp = bitmapCache[res.id]
                    val selected = res.id == previewingResultId
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                shape = RoundedCornerShape(6.dp)
                            )
                            .clickable { onSelectPreview(if (selected) null else res.id) }
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = res.prompt,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.matchParentSize()
                            )
                        }
                    }
                }
            }
        }
    }
}
