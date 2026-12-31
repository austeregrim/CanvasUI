package org.canvasui.app.ui.importimage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.canvasui.app.canvas.CropAspectPreset
import org.canvasui.app.canvas.ImageTransformOps
import org.canvasui.app.canvas.ImportScalePreset
import org.canvasui.app.canvas.NormalizedCropRect
import org.canvasui.app.ui.PendingImageImport
import org.canvasui.app.ui.styles.copyToClipboard
import org.canvasui.app.ui.theme.StudioColors
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private enum class DragHandle { NONE, TL, TR, BL, BR, MOVE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportImageScreen(
    pending: PendingImageImport,
    isExpanded: Boolean,
    onCancel: () -> Unit,
    onImportFullRes: (applyMetadata: Boolean) -> Unit,
    onConfirm: (crop: NormalizedCropRect, targetWidth: Int?, targetHeight: Int?, applyMetadata: Boolean) -> Unit
) {
    val srcW = pending.originalWidth.coerceAtLeast(1)
    val srcH = pending.originalHeight.coerceAtLeast(1)
    val originalMp = (srcW.toLong() * srcH.toLong()) / 1_000_000f

    var cropRect by remember(pending.uri) { mutableStateOf(NormalizedCropRect()) }
    var aspectPreset by remember(pending.uri) { mutableStateOf(CropAspectPreset.FREE) }
    var scalePreset by remember(pending.uri) {
        val defaultPreset = if (srcW.toLong() * srcH.toLong() > 1_500_000L) {
            ImportScalePreset.SDXL_1MP
        } else {
            ImportScalePreset.ORIGINAL
        }
        mutableStateOf<ImportScalePreset?>(defaultPreset)
    }
    var alignTo8 by remember(pending.uri) { mutableStateOf(true) }
    var lockAspect by remember(pending.uri) { mutableStateOf(true) }
    var applyMetadata by remember(pending.uri) { mutableStateOf(!pending.asNewLayer && pending.detectedMetadata?.hasContent == true) }
    var showMetadataDetails by remember(pending.uri) { mutableStateOf(false) }

    val cropPx = remember(cropRect, srcW, srcH) { cropRect.toPixelRect(srcW, srcH) }
    val cropRatio = remember(cropPx) { cropPx.width.toFloat() / cropPx.height.toFloat().coerceAtLeast(1f) }

    var widthText by remember(pending.uri) { mutableStateOf("") }
    var heightText by remember(pending.uri) { mutableStateOf("") }

    // Keep text fields synchronized when user changes crop, preset, or ×8 alignment
    LaunchedEffect(cropPx.width, cropPx.height, scalePreset, alignTo8) {
        val preset = scalePreset ?: return@LaunchedEffect
        val (tw, th) = ImageTransformOps.computeTargetDimensions(
            cropW = cropPx.width,
            cropH = cropPx.height,
            targetPixels = preset.targetPixels,
            alignMultipleOf8 = alignTo8 && preset != ImportScalePreset.ORIGINAL
        )
        widthText = tw.toString()
        heightText = th.toString()
    }

    val outW = widthText.toIntOrNull()?.coerceIn(64, 8192) ?: cropPx.width
    val outH = heightText.toIntOrNull()?.coerceIn(64, 8192) ?: cropPx.height
    val outMp = (outW.toLong() * outH.toLong()) / 1_000_000f
    val showLargeWarning = outW > 2048 || outH > 2048

    val performConfirm = {
        val useOriginalSize = cropRect.isFullImage &&
            scalePreset == ImportScalePreset.ORIGINAL &&
            !alignTo8
        if (useOriginalSize) {
            onImportFullRes(applyMetadata)
        } else {
            val targetW = if (scalePreset == ImportScalePreset.ORIGINAL && outW == cropPx.width && outH == cropPx.height) {
                null
            } else {
                outW
            }
            val targetH = if (targetW == null) null else outH
            onConfirm(cropRect, targetW, targetH, applyMetadata)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel import")
                    }
                },
                title = {
                    Column {
                        Text(
                            if (pending.asNewLayer) "Import as Layer" else "Import Image",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${srcW}×${srcH} • ${"%.1f".format(originalMp)} MP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { onImportFullRes(applyMetadata) }) {
                        Text("Import Anyway")
                    }
                }
            )
        }
    ) { padding ->
        val previewContent: @Composable (Modifier) -> Unit = { mod ->
            CropPreviewArea(
                pending = pending,
                cropRect = cropRect,
                aspectRatio = aspectPreset.resolveRatio(srcW, srcH),
                onCropChange = { cropRect = it },
                modifier = mod
            )
        }

        val controlsContent: @Composable (Modifier) -> Unit = { mod ->
            Column(
                modifier = mod
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Crop aspect presets
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Crop, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Crop", style = MaterialTheme.typography.titleSmall)
                    }
                    TextButton(
                        onClick = {
                            aspectPreset = CropAspectPreset.FREE
                            cropRect = NormalizedCropRect()
                        },
                        enabled = !cropRect.isFullImage || aspectPreset != CropAspectPreset.FREE
                    ) {
                        Icon(Icons.Default.RestartAlt, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset Crop")
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(CropAspectPreset.entries) { preset ->
                        FilterChip(
                            selected = aspectPreset == preset,
                            onClick = {
                                aspectPreset = preset
                                val ratio = preset.resolveRatio(srcW, srcH)
                                if (ratio != null) {
                                    cropRect = NormalizedCropRect.fitAspectRatio(ratio, srcW, srcH)
                                }
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }

                HorizontalDivider()

                pending.detectedMetadata?.takeIf { it.hasContent }?.let { meta ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Generation Metadata Found", style = MaterialTheme.typography.labelMedium)
                                val summary = buildList {
                                    if (meta.styleName.isNotBlank()) add(meta.styleName)
                                    else if (meta.modelFilename.isNotBlank()) add(meta.modelFilename.take(20))
                                    if (meta.seed > 0L) add("seed ${meta.seed}")
                                }.joinToString(" • ")
                                if (summary.isNotBlank()) {
                                    Text(summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (meta.prompt.isNotBlank()) {
                                    Text(
                                        meta.prompt,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = { showMetadataDetails = true }) {
                                    Text("View All", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Switch(
                                checked = applyMetadata,
                                onCheckedChange = { applyMetadata = it }
                            )
                        }
                    }

                    if (showMetadataDetails) {
                        val context = LocalContext.current
                        AlertDialog(
                            onDismissRequest = { showMetadataDetails = false },
                            title = { Text("Detected Metadata") },
                            text = {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (meta.prompt.isNotBlank()) {
                                        Text("Prompt", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(meta.prompt, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (meta.negativePrompt.isNotBlank()) {
                                        Text("Negative Prompt", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(meta.negativePrompt, style = MaterialTheme.typography.bodySmall)
                                    }
                                    val details = buildList {
                                        if (meta.styleName.isNotBlank()) add("Style" to meta.styleName)
                                        if (meta.modelFilename.isNotBlank()) add("Model" to meta.modelFilename)
                                        if (meta.seed > 0L) add("Seed" to meta.seed.toString())
                                        if (meta.steps > 0) add("Steps" to meta.steps.toString())
                                        add("CFG Scale" to meta.cfgScale.toString())
                                        if (meta.sampler.isNotBlank()) {
                                            val s = if (meta.scheduler.isNotBlank()) "${meta.sampler} / ${meta.scheduler}" else meta.sampler
                                            add("Sampler" to s)
                                        }
                                        add("Strength" to "${(meta.strength * 100).toInt()}%")
                                        if (meta.width > 0 && meta.height > 0) add("Size" to "${meta.width}×${meta.height}")
                                    }
                                    if (details.isNotEmpty()) {
                                        HorizontalDivider()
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
                            },
                            confirmButton = {
                                TextButton(onClick = { showMetadataDetails = false }) { Text("Close") }
                            },
                            dismissButton = {
                                TextButton(onClick = { copyToClipboard(context, meta.toA1111Parameters()) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Copy All")
                                }
                            }
                        )
                    }
                }

                // Resolution Summary
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Crop: ${cropPx.width}×${cropPx.height}  →  Output: ${outW}×${outH}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            "${"%.2f".format(outMp)} MP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Text("Scale for ComfyUI", style = MaterialTheme.typography.titleSmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ImportScalePreset.entries) { preset ->
                        FilterChip(
                            selected = scalePreset == preset,
                            onClick = {
                                scalePreset = preset
                                if (preset == ImportScalePreset.ORIGINAL) {
                                    alignTo8 = false
                                }
                            },
                            label = { Text(preset.label) }
                        )
                    }
                }

                // Custom Width / Height
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }
                            widthText = filtered
                            scalePreset = null
                            if (lockAspect) {
                                filtered.toIntOrNull()?.let { w ->
                                    if (w > 0) {
                                        heightText = (w / cropRatio).roundToInt().coerceAtLeast(1).toString()
                                    }
                                }
                            }
                        },
                        label = { Text("Width") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { lockAspect = !lockAspect }) {
                        Icon(
                            if (lockAspect) Icons.Default.Link else Icons.Default.LinkOff,
                            contentDescription = "Lock aspect ratio",
                            tint = if (lockAspect) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() }
                            heightText = filtered
                            scalePreset = null
                            if (lockAspect) {
                                filtered.toIntOrNull()?.let { h ->
                                    if (h > 0) {
                                        widthText = (h * cropRatio).roundToInt().coerceAtLeast(1).toString()
                                    }
                                }
                            }
                        },
                        label = { Text("Height") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = alignTo8,
                        onClick = {
                            alignTo8 = !alignTo8
                            if (alignTo8) {
                                widthText = ImageTransformOps.alignTo8(outW).toString()
                                heightText = ImageTransformOps.alignTo8(outH).toString()
                            }
                        },
                        label = { Text("Align ×8") }
                    )
                    if (outW % 8 != 0 || outH % 8 != 0) {
                        Text(
                            "ComfyUI rounds to ×8 internally",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (showLargeWarning) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = StudioColors.WarningAmber.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, null, tint = StudioColors.WarningAmber, modifier = Modifier.size(18.dp))
                            Text(
                                "Large resolution (>2048px) — ComfyUI may need more VRAM. You can still import at this size.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioColors.WarningAmber
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onImportFullRes(applyMetadata) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Full Res")
                    }
                    Button(
                        onClick = performConfirm,
                        modifier = Modifier.weight(1.6f)
                    ) {
                        Text("Import (${outW}×${outH})", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (isExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                previewContent(Modifier.weight(1.25f).fillMaxHeight())
                VerticalDivider()
                controlsContent(Modifier.weight(0.95f).fillMaxHeight())
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                previewContent(Modifier.fillMaxWidth().weight(0.95f))
                HorizontalDivider()
                controlsContent(Modifier.fillMaxWidth().weight(1.05f))
            }
        }
    }
}

@Composable
private fun CropPreviewArea(
    pending: PendingImageImport,
    cropRect: NormalizedCropRect,
    aspectRatio: Float?,
    onCropChange: (NormalizedCropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    val bmp = pending.previewBitmap
    val imgW = bmp.width.toFloat().coerceAtLeast(1f)
    val imgH = bmp.height.toFloat().coerceAtLeast(1f)

    Box(
        modifier = modifier
            .background(Color(0xFF0E1013))
            .padding(12.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(cropRect, aspectRatio, imgW, imgH) {
                    var activeHandle = DragHandle.NONE
                    var startCrop = cropRect

                    detectDragGestures(
                        onDragStart = { startPos ->
                            val scale = min(size.width / imgW, size.height / imgH)
                            val drawW = imgW * scale
                            val drawH = imgH * scale
                            val offX = (size.width - drawW) / 2f
                            val offY = (size.height - drawH) / 2f

                            val l = offX + cropRect.left * drawW
                            val t = offY + cropRect.top * drawH
                            val r = offX + cropRect.right * drawW
                            val b = offY + cropRect.bottom * drawH
                            val hit = 36.dp.toPx()

                            startCrop = cropRect
                            activeHandle = when {
                                hypot(startPos.x - l, startPos.y - t) <= hit -> DragHandle.TL
                                hypot(startPos.x - r, startPos.y - t) <= hit -> DragHandle.TR
                                hypot(startPos.x - l, startPos.y - b) <= hit -> DragHandle.BL
                                hypot(startPos.x - r, startPos.y - b) <= hit -> DragHandle.BR
                                startPos.x in l..r && startPos.y in t..b -> DragHandle.MOVE
                                else -> DragHandle.NONE
                            }
                        },
                        onDrag = { change, dragAmount ->
                            if (activeHandle == DragHandle.NONE) return@detectDragGestures
                            change.consume()

                            val scale = min(size.width / imgW, size.height / imgH)
                            val drawW = (imgW * scale).coerceAtLeast(1f)
                            val drawH = (imgH * scale).coerceAtLeast(1f)
                            val dx = dragAmount.x / drawW
                            val dy = dragAmount.y / drawH
                            val minSpan = NormalizedCropRect.MIN_SPAN

                            val next = when (activeHandle) {
                                DragHandle.MOVE -> {
                                    val w = startCrop.width
                                    val h = startCrop.height
                                    val nl = (startCrop.left + dx).coerceIn(0f, 1f - w)
                                    val nt = (startCrop.top + dy).coerceIn(0f, 1f - h)
                                    NormalizedCropRect(nl, nt, nl + w, nt + h)
                                }
                                DragHandle.TL -> {
                                    val nl = (startCrop.left + dx).coerceIn(0f, startCrop.right - minSpan)
                                    val nt = if (aspectRatio != null) {
                                        val normRatio = aspectRatio * (imgH / imgW)
                                        val newH = (startCrop.right - nl) / normRatio
                                        (startCrop.bottom - newH).coerceIn(0f, startCrop.bottom - minSpan)
                                    } else {
                                        (startCrop.top + dy).coerceIn(0f, startCrop.bottom - minSpan)
                                    }
                                    NormalizedCropRect(nl, nt, startCrop.right, startCrop.bottom)
                                }
                                DragHandle.TR -> {
                                    val nr = (startCrop.right + dx).coerceIn(startCrop.left + minSpan, 1f)
                                    val nt = if (aspectRatio != null) {
                                        val normRatio = aspectRatio * (imgH / imgW)
                                        val newH = (nr - startCrop.left) / normRatio
                                        (startCrop.bottom - newH).coerceIn(0f, startCrop.bottom - minSpan)
                                    } else {
                                        (startCrop.top + dy).coerceIn(0f, startCrop.bottom - minSpan)
                                    }
                                    NormalizedCropRect(startCrop.left, nt, nr, startCrop.bottom)
                                }
                                DragHandle.BL -> {
                                    val nl = (startCrop.left + dx).coerceIn(0f, startCrop.right - minSpan)
                                    val nb = if (aspectRatio != null) {
                                        val normRatio = aspectRatio * (imgH / imgW)
                                        val newH = (startCrop.right - nl) / normRatio
                                        (startCrop.top + newH).coerceIn(startCrop.top + minSpan, 1f)
                                    } else {
                                        (startCrop.bottom + dy).coerceIn(startCrop.top + minSpan, 1f)
                                    }
                                    NormalizedCropRect(nl, startCrop.top, startCrop.right, nb)
                                }
                                DragHandle.BR -> {
                                    val nr = (startCrop.right + dx).coerceIn(startCrop.left + minSpan, 1f)
                                    val nb = if (aspectRatio != null) {
                                        val normRatio = aspectRatio * (imgH / imgW)
                                        val newH = (nr - startCrop.left) / normRatio
                                        (startCrop.top + newH).coerceIn(startCrop.top + minSpan, 1f)
                                    } else {
                                        (startCrop.bottom + dy).coerceIn(startCrop.top + minSpan, 1f)
                                    }
                                    NormalizedCropRect(startCrop.left, startCrop.top, nr, nb)
                                }
                                DragHandle.NONE -> startCrop
                            }.normalized()

                            startCrop = next
                            onCropChange(next)
                        },
                        onDragEnd = { activeHandle = DragHandle.NONE }
                    )
                }
        ) {
            val scale = min(size.width / imgW, size.height / imgH)
            val drawW = imgW * scale
            val drawH = imgH * scale
            val offX = (size.width - drawW) / 2f
            val offY = (size.height - drawH) / 2f

            drawImage(
                image = bmp.asImageBitmap(),
                dstOffset = IntOffset(offX.roundToInt(), offY.roundToInt()),
                dstSize = IntSize(drawW.roundToInt(), drawH.roundToInt())
            )

            val cl = offX + cropRect.left * drawW
            val ct = offY + cropRect.top * drawH
            val cr = offX + cropRect.right * drawW
            val cb = offY + cropRect.bottom * drawH
            val cw = cr - cl
            val ch = cb - ct

            // Dimmed scrim outside the crop box
            val scrim = Color(0x99000000)
            drawRect(scrim, Offset(offX, offY), Size(drawW, (ct - offY).coerceAtLeast(0f)))
            drawRect(scrim, Offset(offX, cb), Size(drawW, (offY + drawH - cb).coerceAtLeast(0f)))
            drawRect(scrim, Offset(offX, ct), Size((cl - offX).coerceAtLeast(0f), ch))
            drawRect(scrim, Offset(cr, ct), Size((offX + drawW - cr).coerceAtLeast(0f), ch))

            // Crop outline
            drawRect(
                color = StudioColors.AccentCyan,
                topLeft = Offset(cl, ct),
                size = Size(cw, ch),
                style = Stroke(width = 2.5.dp.toPx())
            )

            // Rule-of-thirds grid
            val gridColor = Color(0x66FFFFFF)
            val stroke = 1.dp.toPx()
            drawLine(gridColor, Offset(cl + cw / 3f, ct), Offset(cl + cw / 3f, cb), stroke)
            drawLine(gridColor, Offset(cl + cw * 2f / 3f, ct), Offset(cl + cw * 2f / 3f, cb), stroke)
            drawLine(gridColor, Offset(cl, ct + ch / 3f), Offset(cr, ct + ch / 3f), stroke)
            drawLine(gridColor, Offset(cl, ct + ch * 2f / 3f), Offset(cr, ct + ch * 2f / 3f), stroke)

            // Corner handles
            val hLen = 18.dp.toPx()
            val hStroke = 4.dp.toPx()
            val hc = Color.White
            // Top-left
            drawLine(hc, Offset(cl, ct), Offset(cl + hLen, ct), hStroke)
            drawLine(hc, Offset(cl, ct), Offset(cl, ct + hLen), hStroke)
            // Top-right
            drawLine(hc, Offset(cr, ct), Offset(cr - hLen, ct), hStroke)
            drawLine(hc, Offset(cr, ct), Offset(cr, ct + hLen), hStroke)
            // Bottom-left
            drawLine(hc, Offset(cl, cb), Offset(cl + hLen, cb), hStroke)
            drawLine(hc, Offset(cl, cb), Offset(cl, cb - hLen), hStroke)
            // Bottom-right
            drawLine(hc, Offset(cr, cb), Offset(cr - hLen, cb), hStroke)
            drawLine(hc, Offset(cr, cb), Offset(cr, cb - hLen), hStroke)
        }
    }
}
