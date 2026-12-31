package org.canvasui.app.canvas

import android.graphics.Bitmap
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class LayerType(val label: String) {
    IMAGE("Image"),
    PAINT("Paint"),
    GENERATED("Generated")
}

data class CanvasLayer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: LayerType,
    val bitmap: Bitmap,
    val visible: Boolean = true,
    val opacity: Float = 1.0f,
    val locked: Boolean = false
)

enum class CanvasTool(val label: String, val description: String) {
    MASK_BRUSH("AI Mark", "Paint red AI mask for Inpaint / Remove"),
    MASK_ERASER("Unmark", "Erase painted AI mask"),
    SELECT_RECT("Box Sel", "Draw rectangular AI mask selection"),
    SELECT_LASSO("Lasso", "Draw freeform AI mask selection"),
    BRUSH("Brush", "Paint color onto active layer"),
    ERASER("Eraser", "Erase pixels on active layer"),
    EYEDROPPER("Picker", "Sample color from canvas"),
    PAN_ZOOM("Pan", "Pan & zoom canvas without drawing")
}

data class BrushSettings(
    val sizePx: Float = 28f,
    val opacity: Float = 1.0f,
    val hardness: Float = 0.85f,
    val colorArgb: Int = 0xFFFFFFFF.toInt()
)

data class ViewportState(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val rotationDegrees: Float = 0f
)

data class CanvasState(
    val projectId: String = UUID.randomUUID().toString(),
    val projectName: String = "Untitled Canvas",
    val width: Int = 1024,
    val height: Int = 1024,
    val layers: List<CanvasLayer> = emptyList(),
    val activeLayerId: String? = null,
    val maskBitmap: Bitmap? = null,
    val hasActiveMask: Boolean = false,
    val activeTool: CanvasTool = CanvasTool.PAN_ZOOM,
    val brush: BrushSettings = BrushSettings(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val revision: Long = 0L,
    val contentVersion: Long = 0L
) {
    val activeLayer: CanvasLayer?
        get() = layers.firstOrNull { it.id == activeLayerId } ?: layers.lastOrNull()
}

/**
 * Pure Kotlin layer stack helper for unit testing ordering/visibility/opacity logic.
 */
object LayerStackOps {
    fun <T> moveUp(items: List<T>, index: Int): List<T> {
        if (index < 0 || index >= items.lastIndex) return items
        return items.toMutableList().apply {
            val item = removeAt(index)
            add(index + 1, item)
        }
    }

    fun <T> moveDown(items: List<T>, index: Int): List<T> {
        if (index <= 0 || index > items.lastIndex) return items
        return items.toMutableList().apply {
            val item = removeAt(index)
            add(index - 1, item)
        }
    }

    fun <T> removeAtSafe(items: List<T>, index: Int): List<T> {
        if (items.size <= 1 || index !in items.indices) return items
        return items.toMutableList().apply { removeAt(index) }
    }
}
