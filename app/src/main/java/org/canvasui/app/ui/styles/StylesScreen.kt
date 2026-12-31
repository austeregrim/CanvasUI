package org.canvasui.app.ui.styles

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.canvasui.app.backend.ComfyManagerClient
import org.canvasui.app.core.model.ArchFilterGroup
import org.canvasui.app.core.model.ConnectionStatus
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.ModelGuidance
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadinessStatus
import org.canvasui.app.ui.StudioUiState
import org.canvasui.app.ui.WorkspaceViewModel
import org.canvasui.app.ui.theme.StudioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StylesScreen(
    uiState: StudioUiState,
    viewModel: WorkspaceViewModel,
    onBack: () -> Unit,
    onImportJson: () -> Unit,
    onImportWorkflowJson: () -> Unit,
    onExportJson: (StylePreset) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("ALL") }
    var editingStyle by remember { mutableStateOf<StylePreset?>(null) }
    var fallbackSpecs by remember { mutableStateOf<List<ModelDownloadSpec>?>(null) }

    val filtered = remember(uiState.styles, search, filter, uiState.diagnostics) {
        uiState.styles.filter { style ->
            val readiness = viewModel.evaluateStyleReadiness(style)
            val matchesQuery = search.isBlank() ||
                style.name.contains(search, ignoreCase = true) ||
                style.checkpoints.any { it.contains(search, ignoreCase = true) }
            val matchesFilter = when (filter) {
                "ALL" -> true
                "READY" -> readiness.status == StyleReadinessStatus.READY
                else -> readiness.resolvedArch.filterGroup.name == filter
            }
            matchesQuery && matchesFilter
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Styles & Downloads") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onImportWorkflowJson) {
                        Icon(Icons.Default.Code, contentDescription = "Import ComfyUI Workflow JSON")
                    }
                    IconButton(onClick = onImportJson) {
                        Icon(Icons.Default.FileUpload, contentDescription = "Import Krita style JSON")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editingStyle = StylePreset(name = "Custom Style") }) {
                Icon(Icons.Default.Add, contentDescription = "New style")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search styles or checkpoints...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(selected = filter == "ALL", onClick = { filter = "ALL" }, label = { Text("All") })
                }
                item {
                    FilterChip(selected = filter == "READY", onClick = { filter = "READY" }, label = { Text("Ready") })
                }
                items(ArchFilterGroup.entries) { grp ->
                    FilterChip(
                        selected = filter == grp.name,
                        onClick = { filter = grp.name },
                        label = { Text(grp.label) }
                    )
                }
            }

            if (uiState.serverDownloads.isNotEmpty()) {
                val activeOrRecent = uiState.serverDownloads.take(3)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    activeOrRecent.forEach { job ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        job.filename,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        job.status.replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when (job.status) {
                                            "completed" -> StudioColors.ReadyGreen
                                            "failed" -> StudioColors.ErrorRed
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                    )
                                }
                                if (job.status == "downloading" || job.status == "queued") {
                                    LinearProgressIndicator(
                                        progress = { (job.percent / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val dlMb = job.downloadedBytes / (1024f * 1024f)
                                        val totMb = job.totalBytes / (1024f * 1024f)
                                        val spdMb = job.speedBps / (1024f * 1024f)
                                        Text(
                                            if (job.totalBytes > 0) {
                                                "${"%.0f".format(job.percent)}% • ${"%.0f".format(dlMb)} / ${"%.0f".format(totMb)} MB • ${"%.1f".format(spdMb)} MB/s"
                                            } else {
                                                "${"%.0f".format(dlMb)} MB • ${"%.1f".format(spdMb)} MB/s"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        TextButton(onClick = { viewModel.cancelServerDownload(job.jobId) }) {
                                            Text("Cancel")
                                        }
                                    }
                                } else if (!job.error.isNullOrBlank()) {
                                    Text(job.error, style = MaterialTheme.typography.labelSmall, color = StudioColors.ErrorRed)
                                }
                            }
                        }
                    }
                }
            }

            if (uiState.installStatusMessage != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(uiState.installStatusMessage, style = MaterialTheme.typography.bodySmall)
                        if (!uiState.pendingFallbackCommands.isNullOrBlank()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    copyToClipboard(context, uiState.pendingFallbackCommands)
                                }) {
                                    Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy Command")
                                }
                                TextButton(onClick = viewModel::clearInstallFeedback) {
                                    Text("Dismiss")
                                }
                            }
                        } else {
                            TextButton(onClick = viewModel::clearInstallFeedback) { Text("Dismiss") }
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { style ->
                    val isSelected = style.id == uiState.activeStyleId
                    val readiness = viewModel.evaluateStyleReadiness(style)
                    val badgeColor = when (readiness.status) {
                        StyleReadinessStatus.READY -> StudioColors.ReadyGreen
                        StyleReadinessStatus.MISSING_CHECKPOINT,
                        StyleReadinessStatus.MISSING_SUPPORT_MODELS -> StudioColors.WarningAmber
                        StyleReadinessStatus.DISCONNECTED -> MaterialTheme.colorScheme.outline
                    }

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            else MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.selectStyle(style)
                                onBack()
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(style.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                        if (isSelected) {
                                            Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Text(
                                        if (style.isCustomWorkflow) "Custom Workflow • ComfyUI API JSON"
                                        else "${readiness.resolvedArch.displayName} • ${style.sampler} • ${style.samplerSteps} steps • CFG ${style.cfgScale}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = badgeColor.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        readiness.status.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            val archGuide = ModelGuidance.archGuide(readiness.resolvedArch, style.isCustomWorkflow)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(archGuide.capabilities) { cap ->
                                    val highlight = cap == "Instruction Edit"
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (highlight) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        Text(
                                            cap,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (highlight) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                archGuide.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            val reqs = if (uiState.diagnostics.status == ConnectionStatus.CONNECTED) {
                                ModelGuidance.evaluateRequirements(style, readiness, uiState.diagnostics.models)
                            } else emptyList()
                            if (reqs.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(reqs) { r ->
                                        val prefix = when {
                                            r.satisfied -> "✓"
                                            r.optional -> "○"
                                            else -> "✗"
                                        }
                                        val color = when {
                                            r.satisfied -> StudioColors.ReadyGreen
                                            r.optional -> MaterialTheme.colorScheme.onSurfaceVariant
                                            else -> StudioColors.WarningAmber
                                        }
                                        Text(
                                            "$prefix ${r.label.take(28)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = color
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    "Needs: ${archGuide.setupRequirements.joinToString(" • ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            val ckptHint = readiness.matchedModel?.filename ?: style.checkpoints.firstOrNull().orEmpty()
                            if (ckptHint.isNotBlank()) {
                                Text(
                                    ckptHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (readiness.missingFiles.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            val primary = readiness.missingFiles.first()
                                            if (uiState.diagnostics.status == ConnectionStatus.CONNECTED) {
                                                viewModel.installModelOnServer(primary)
                                            } else {
                                                fallbackSpecs = readiness.missingFiles
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Download to Server")
                                    }
                                    IconButton(onClick = { fallbackSpecs = readiness.missingFiles }) {
                                        Icon(Icons.Default.Terminal, contentDescription = "Manual install commands")
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { onExportJson(style) }) {
                                    Icon(Icons.Default.FileDownload, contentDescription = "Export JSON", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { editingStyle = style }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit style", modifier = Modifier.size(18.dp))
                                }
                                if (!style.isBuiltIn) {
                                    IconButton(onClick = { viewModel.deleteUserStyle(style) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete style", tint = StudioColors.ErrorRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }

    fallbackSpecs?.let { specs ->
        val commands = ComfyManagerClient.buildModelFallbackCommands(specs)
        AlertDialog(
            onDismissRequest = { fallbackSpecs = null },
            title = { Text("Manual Server Download Guide") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Run these commands on your ComfyUI host (or copy the URLs). If ComfyUI-Manager returned 403, set `security_level = weak` or `normal-` in its `config.ini`.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            commands,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    copyToClipboard(context, commands)
                    fallbackSpecs = null
                }) {
                    Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy")
                }
            },
            dismissButton = {
                TextButton(onClick = { fallbackSpecs = null }) { Text("Close") }
            }
        )
    }

    editingStyle?.let { initial ->
        StyleEditorDialog(
            initial = initial,
            availableCheckpoints = uiState.diagnostics.models.allBaseModels,
            availableSamplers = viewModel.styleRepo.samplers.value.keys.toList(),
            onDismiss = { editingStyle = null },
            onSave = { updated ->
                viewModel.saveUserStyle(updated)
                editingStyle = null
            }
        )
    }
}

@Composable
private fun StyleEditorDialog(
    initial: StylePreset,
    availableCheckpoints: List<String>,
    availableSamplers: List<String>,
    onDismiss: () -> Unit,
    onSave: (StylePreset) -> Unit
) {
    var name by remember { mutableStateOf(if (initial.isBuiltIn) "${initial.name} (Copy)" else initial.name) }
    var checkpoint by remember { mutableStateOf(initial.checkpoints.firstOrNull().orEmpty()) }
    var stylePrompt by remember { mutableStateOf(initial.stylePrompt) }
    var negativePrompt by remember { mutableStateOf(initial.negativePrompt) }
    var steps by remember { mutableIntStateOf(initial.samplerSteps) }
    var cfg by remember { mutableFloatStateOf(initial.cfgScale) }
    var clipSkip by remember { mutableIntStateOf(initial.clipSkip) }
    var sampler by remember { mutableStateOf(initial.sampler) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.isBuiltIn) "Duplicate & Edit Style" else "Edit Style") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Style Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = checkpoint, onValueChange = { checkpoint = it }, label = { Text("Checkpoint / Diffusion Model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (availableCheckpoints.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(availableCheckpoints.take(8)) { ck ->
                            FilterChip(selected = checkpoint == ck, onClick = { checkpoint = ck }, label = { Text(ck.substringAfterLast('/').take(20)) })
                        }
                    }
                }
                OutlinedTextField(value = stylePrompt, onValueChange = { stylePrompt = it }, label = { Text("Style Prompt ({prompt})") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = negativePrompt, onValueChange = { negativePrompt = it }, label = { Text("Negative Prompt") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (availableSamplers.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(availableSamplers) { s ->
                            FilterChip(selected = sampler == s, onClick = { sampler = s }, label = { Text(s) })
                        }
                    }
                }
                Text("Steps: $steps", style = MaterialTheme.typography.labelMedium)
                Slider(value = steps.toFloat(), onValueChange = { steps = it.toInt() }, valueRange = 1f..60f)
                Text("CFG: ${"%.1f".format(cfg)}", style = MaterialTheme.typography.labelMedium)
                Slider(value = cfg, onValueChange = { cfg = it }, valueRange = 1f..15f)
                Text("Clip Skip: $clipSkip", style = MaterialTheme.typography.labelMedium)
                Slider(value = clipSkip.toFloat(), onValueChange = { clipSkip = it.toInt() }, valueRange = 0f..4f)
            }
        },
        confirmButton = {
            Button(onClick = {
                val ckpts = buildList {
                    if (checkpoint.isNotBlank()) add(checkpoint.trim())
                    addAll(initial.checkpoints.filterNot { it.equals(checkpoint.trim(), ignoreCase = true) })
                }
                onSave(
                    initial.copy(
                        name = name.ifBlank { "Custom Style" },
                        checkpoints = ckpts,
                        stylePrompt = stylePrompt,
                        negativePrompt = negativePrompt,
                        sampler = sampler,
                        samplerSteps = steps,
                        cfgScale = cfg,
                        clipSkip = clipSkip,
                        isBuiltIn = false
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

internal fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("CanvasUI Command", text))
}
