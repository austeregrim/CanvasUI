package org.canvasui.app.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.canvasui.app.canvas.ImageTransformOps
import org.canvasui.app.ui.theme.StudioColors

private data class BackgroundOption(val label: String, val argb: Int)

private val backgroundOptions = listOf(
    BackgroundOption("White", AndroidColor.WHITE),
    BackgroundOption("Dark Gray", 0xFF2B2F36.toInt()),
    BackgroundOption("Black", AndroidColor.BLACK),
    BackgroundOption("Transparent", AndroidColor.TRANSPARENT)
)

@Composable
fun NewCanvasDialog(
    initialWidth: Int = 1024,
    initialHeight: Int = 1024,
    onDismiss: () -> Unit,
    onCreate: (width: Int, height: Int, name: String, backgroundColorArgb: Int) -> Unit
) {
    var name by remember { mutableStateOf("Untitled Canvas") }
    var widthText by remember { mutableStateOf(initialWidth.toString()) }
    var heightText by remember { mutableStateOf(initialHeight.toString()) }
    var selectedBg by remember { mutableIntStateOf(AndroidColor.WHITE) }

    val parsedW = widthText.toIntOrNull()
    val parsedH = heightText.toIntOrNull()
    val isValid = parsedW != null && parsedH != null && parsedW in 64..8192 && parsedH in 64..8192
    val needsSnap = parsedW != null && parsedH != null && (parsedW % 8 != 0 || parsedH % 8 != 0)
    val isLarge = parsedW != null && parsedH != null && (parsedW > 2048 || parsedH > 2048)
    val mp = if (parsedW != null && parsedH != null) {
        (parsedW.toLong() * parsedH.toLong()) / 1_000_000f
    } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Blank Canvas") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Canvas Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Standard Presets", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ImageTransformOps.standardCanvasPresets) { preset ->
                        val selected = parsedW == preset.width && parsedH == preset.height
                        FilterChip(
                            selected = selected,
                            onClick = {
                                widthText = preset.width.toString()
                                heightText = preset.height.toString()
                            },
                            label = { Text("${preset.label} (${preset.width}×${preset.height})") }
                        )
                    }
                }

                Text("Custom Size (px)", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { widthText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Width") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        val tmp = widthText
                        widthText = heightText
                        heightText = tmp
                    }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = "Swap width and height")
                    }
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { heightText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Height") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        if (mp != null) "${"%.2f".format(mp)} MP" else "Enter width & height (64–8192)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (needsSnap) {
                        TextButton(onClick = {
                            widthText = ImageTransformOps.alignTo8(parsedW).coerceIn(64, 8192).toString()
                            heightText = ImageTransformOps.alignTo8(parsedH).coerceIn(64, 8192).toString()
                        }) {
                            Text("Snap to ×8")
                        }
                    }
                }

                if (isLarge) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = StudioColors.WarningAmber.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Warning, null, tint = StudioColors.WarningAmber, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Large canvas (>2048px) — ComfyUI may need more VRAM.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioColors.WarningAmber
                            )
                        }
                    }
                }

                Text("Background", style = MaterialTheme.typography.labelMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(backgroundOptions) { bg ->
                        FilterChip(
                            selected = selectedBg == bg.argb,
                            onClick = { selectedBg = bg.argb },
                            label = { Text(bg.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    val w = parsedW ?: return@Button
                    val h = parsedH ?: return@Button
                    onCreate(w, h, name.ifBlank { "Untitled Canvas" }, selectedBg)
                }
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
