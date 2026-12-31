package org.canvasui.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.canvasui.app.core.model.GenerationMetadata
import org.canvasui.app.ui.MetadataApplyOptions
import org.canvasui.app.ui.MetadataInspectionState
import org.canvasui.app.ui.styles.copyToClipboard

@Composable
fun MetadataInspectorDialog(
    inspection: MetadataInspectionState,
    onDismiss: () -> Unit,
    onPickAnotherImage: () -> Unit,
    onApplySelected: (GenerationMetadata, MetadataApplyOptions) -> Unit
) {
    val context = LocalContext.current
    val meta = inspection.metadata

    if (meta == null || !meta.hasContent) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Image Metadata") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        inspection.emptyReason ?: "No generation metadata was found in '${inspection.sourceLabel}'.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Supported Formats", style = MaterialTheme.typography.labelMedium)
                            Text(
                                "• CanvasUI PNG, JPEG, and WebP exports\n" +
                                    "• ComfyUI PNG workflow outputs\n" +
                                    "• Automatic1111 / CivitAI PNG & JPEG parameters",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onDismiss()
                    onPickAnotherImage()
                }) {
                    Icon(Icons.Default.ImageSearch, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Pick Another Image")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        )
        return
    }

    val hasPrompt = meta.prompt.isNotBlank()
    val hasNegative = meta.negativePrompt.isNotBlank()
    val hasStyleOrModel = meta.styleName.isNotBlank() || meta.modelFilename.isNotBlank() || meta.architecture.isNotBlank()
    val hasSeed = meta.seed > 0L

    var applyPrompt by remember(meta) { mutableStateOf(hasPrompt) }
    var applyNegative by remember(meta) { mutableStateOf(hasNegative) }
    var applyStyle by remember(meta) { mutableStateOf(hasStyleOrModel) }
    var applySeed by remember(meta) { mutableStateOf(hasSeed) }
    var applyModeAndStrength by remember(meta) { mutableStateOf(true) }

    val anySelected = (applyPrompt && hasPrompt) ||
        (applyNegative && hasNegative) ||
        (applyStyle && hasStyleOrModel) ||
        (applySeed && hasSeed) ||
        applyModeAndStrength

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Image Metadata", style = MaterialTheme.typography.titleMedium)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        inspection.sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (inspection.formatLabel.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                inspection.formatLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasPrompt) {
                    SelectableMetadataRow(
                        label = "Prompt",
                        value = meta.prompt,
                        checked = applyPrompt,
                        onCheckedChange = { applyPrompt = it },
                        onCopy = { copyToClipboard(context, meta.prompt) }
                    )
                }

                if (hasNegative) {
                    SelectableMetadataRow(
                        label = "Negative Prompt",
                        value = meta.negativePrompt,
                        checked = applyNegative,
                        onCheckedChange = { applyNegative = it },
                        onCopy = { copyToClipboard(context, meta.negativePrompt) }
                    )
                }

                if (hasStyleOrModel) {
                    val modelText = buildList {
                        if (meta.styleName.isNotBlank()) add("Style: ${meta.styleName}")
                        if (meta.modelFilename.isNotBlank()) add("Model: ${meta.modelFilename}")
                        if (meta.architecture.isNotBlank()) add("Arch: ${meta.architecture}")
                    }.joinToString("\n")
                    SelectableMetadataRow(
                        label = "Style & Model",
                        value = modelText,
                        checked = applyStyle,
                        onCheckedChange = { applyStyle = it },
                        onCopy = { copyToClipboard(context, meta.modelFilename.ifBlank { meta.styleName }) }
                    )
                }

                if (hasSeed) {
                    SelectableMetadataRow(
                        label = "Seed (locks seed)",
                        value = meta.seed.toString(),
                        checked = applySeed,
                        onCheckedChange = { applySeed = it },
                        onCopy = { copyToClipboard(context, meta.seed.toString()) },
                        monospace = true
                    )
                }

                val modeSummary = buildList {
                    if (meta.workMode.isNotBlank()) add(meta.workMode.lowercase().replaceFirstChar { it.uppercase() })
                    if (meta.workMode == "EDIT" && meta.editSubMode.isNotBlank()) {
                        add(meta.editSubMode.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
                    }
                    add("${(meta.strength * 100).toInt()}% strength")
                }.joinToString(" • ")
                SelectableMetadataRow(
                    label = "Mode & Strength",
                    value = modeSummary,
                    checked = applyModeAndStrength,
                    onCheckedChange = { applyModeAndStrength = it },
                    onCopy = null
                )

                HorizontalDivider()

                val details = buildList {
                    if (meta.steps > 0) add("Steps" to meta.steps.toString())
                    add("CFG Scale" to meta.cfgScale.toString())
                    if (meta.sampler.isNotBlank()) {
                        val sVal = if (meta.scheduler.isNotBlank()) "${meta.sampler} / ${meta.scheduler}" else meta.sampler
                        add("Sampler" to sVal)
                    }
                    if (meta.width > 0 && meta.height > 0) add("Size" to "${meta.width}×${meta.height}")
                    if (meta.batchSize > 1) add("Batch" to meta.batchSize.toString())
                }
                if (details.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Generation Details", style = MaterialTheme.typography.labelMedium)
                            details.forEach { (k, v) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(k, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(v, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { copyToClipboard(context, meta.toA1111Parameters()) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy All", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onPickAnotherImage()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ImageSearch, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pick Image", maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = anySelected,
                onClick = {
                    onApplySelected(
                        meta,
                        MetadataApplyOptions(
                            applyPrompt = applyPrompt && hasPrompt,
                            applyNegativePrompt = applyNegative && hasNegative,
                            applyStyle = applyStyle && hasStyleOrModel,
                            applySeed = applySeed && hasSeed,
                            applyModeAndStrength = applyModeAndStrength
                        )
                    )
                }
            ) {
                Text("Recover Selected")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun SelectableMetadataRow(
    label: String,
    value: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onCopy: (() -> Unit)?,
    monospace: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 6.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default
                )
            }
            if (onCopy != null) {
                IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy $label",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
