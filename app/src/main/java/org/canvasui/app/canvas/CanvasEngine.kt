package org.canvasui.app.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.canvasui.app.core.model.OutpaintPadding
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class PersistableCanvasSnapshot(
    val state: CanvasState,
    val compositeBitmap: Bitmap
) {
    fun recycle() {
        for (layer in state.layers) {
            if (!layer.bitmap.isRecycled) layer.bitmap.recycle()
        }
        state.maskBitmap?.let { if (!it.isRecycled) it.recycle() }
        if (!compositeBitmap.isRecycled) compositeBitmap.recycle()
    }
}

class CanvasEngine(
    private val maxUndoDepth: Int = 15
) {
    private data class Snapshot(
        val width: Int,
        val height: Int,
        val layers: List<CanvasLayer>,
        val activeLayerId: String?,
        val maskBitmap: Bitmap?,
        val hasActiveMask: Boolean,
        val contentVersion: Long
    )

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var redoBackupBeforeStroke: List<Snapshot>? = null
    private var nextContentVersion: Long = 0L
    private var activeStrokeVersion: Long? = null

    @Volatile
    var isStrokeInProgress: Boolean = false
        private set

    private val _state = MutableStateFlow(createInitialState(1024, 1024, "Untitled Canvas"))
    val state: StateFlow<CanvasState> = _state.asStateFlow()

    private var strokePath: Path? = null
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var lassoPoints: MutableList<Pair<Float, Float>> = mutableListOf()
    private var rectStart: Pair<Float, Float>? = null

    private val previewColorPaint = Paint().apply { isFilterBitmap = true }

    private fun createInitialState(
        width: Int,
        height: Int,
        name: String,
        backgroundColorArgb: Int = Color.WHITE
    ): CanvasState {
        val base = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        base.eraseColor(backgroundColorArgb)
        val baseLayer = CanvasLayer(
            name = "Background",
            type = LayerType.PAINT,
            bitmap = base
        )
        val mask = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return CanvasState(
            projectId = UUID.randomUUID().toString(),
            projectName = name,
            width = width,
            height = height,
            layers = listOf(baseLayer),
            activeLayerId = baseLayer.id,
            maskBitmap = mask,
            hasActiveMask = false
        )
    }

    fun newCanvas(
        width: Int,
        height: Int,
        name: String = "Untitled Canvas",
        backgroundColorArgb: Int = Color.WHITE
    ) {
        clearHistory()
        nextContentVersion = 0L
        activeStrokeVersion = null
        isStrokeInProgress = false
        _state.value = createInitialState(
            width = width.coerceIn(64, 8192),
            height = height.coerceIn(64, 8192),
            name = name,
            backgroundColorArgb = backgroundColorArgb
        )
    }

    fun loadProject(
        projectId: String,
        projectName: String,
        width: Int,
        height: Int,
        layers: List<CanvasLayer>,
        activeLayerId: String?,
        maskBitmap: Bitmap?,
        hasActiveMask: Boolean
    ) {
        clearHistory()
        nextContentVersion = 0L
        activeStrokeVersion = null
        isStrokeInProgress = false
        val safeMask = maskBitmap ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val safeLayers = if (layers.isEmpty()) {
            val base = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            listOf(CanvasLayer(name = "Background", type = LayerType.PAINT, bitmap = base))
        } else {
            layers
        }
        _state.value = CanvasState(
            projectId = projectId,
            projectName = projectName,
            width = width,
            height = height,
            layers = safeLayers,
            activeLayerId = activeLayerId ?: safeLayers.last().id,
            maskBitmap = safeMask,
            hasActiveMask = hasActiveMask,
            activeTool = CanvasTool.PAN_ZOOM,
            brush = _state.value.brush,
            revision = _state.value.revision + 1,
            contentVersion = 0L
        )
    }

    fun openImageAsProject(bitmap: Bitmap, name: String = "Imported Image") {
        clearHistory()
        nextContentVersion = 0L
        activeStrokeVersion = null
        isStrokeInProgress = false
        val w = bitmap.width
        val h = bitmap.height
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val layer = CanvasLayer(
            name = name,
            type = LayerType.IMAGE,
            bitmap = copy
        )
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        _state.value = CanvasState(
            projectId = UUID.randomUUID().toString(),
            projectName = name,
            width = w,
            height = h,
            layers = listOf(layer),
            activeLayerId = layer.id,
            maskBitmap = mask,
            hasActiveMask = false,
            activeTool = CanvasTool.PAN_ZOOM,
            brush = _state.value.brush,
            revision = _state.value.revision + 1,
            contentVersion = 0L
        )
    }

    fun renameProject(name: String) {
        val normalized = name.ifBlank { "Untitled Canvas" }
        val s = _state.value
        if (normalized != s.projectName) {
            _state.value = s.copy(
                projectName = normalized,
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
        }
    }

    fun setTool(tool: CanvasTool) {
        _state.value = _state.value.copy(activeTool = tool)
    }

    fun updateBrush(transform: (BrushSettings) -> BrushSettings) {
        _state.value = _state.value.copy(brush = transform(_state.value.brush))
    }

    fun selectLayer(layerId: String) {
        if (_state.value.layers.any { it.id == layerId }) {
            _state.value = _state.value.copy(activeLayerId = layerId)
        }
    }

    fun addLayer(name: String = "Paint Layer", type: LayerType = LayerType.PAINT, bitmap: Bitmap? = null) {
        pushUndo()
        val s = _state.value
        val layerBmp = if (bitmap != null) {
            if (bitmap.width == s.width && bitmap.height == s.height) {
                bitmap.copy(Bitmap.Config.ARGB_8888, true)
            } else {
                Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888).also { dst ->
                    Canvas(dst).drawBitmap(bitmap, null, Rect(0, 0, s.width, s.height), previewColorPaint)
                }
            }
        } else {
            Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        }
        val layer = CanvasLayer(name = name, type = type, bitmap = layerBmp)
        _state.value = s.copy(
            layers = s.layers + layer,
            activeLayerId = layer.id,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun toggleLayerVisibility(layerId: String) {
        val s = _state.value
        _state.value = s.copy(
            layers = s.layers.map { if (it.id == layerId) it.copy(visible = !it.visible) else it },
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun setLayerOpacity(layerId: String, opacity: Float) {
        val s = _state.value
        val clamped = opacity.coerceIn(0f, 1f)
        _state.value = s.copy(
            layers = s.layers.map { if (it.id == layerId) it.copy(opacity = clamped) else it },
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun moveLayerUp(layerId: String) {
        val s = _state.value
        val idx = s.layers.indexOfFirst { it.id == layerId }
        val updated = LayerStackOps.moveUp(s.layers, idx)
        if (updated !== s.layers) {
            pushUndo()
            _state.value = s.copy(
                layers = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
        }
    }

    fun moveLayerDown(layerId: String) {
        val s = _state.value
        val idx = s.layers.indexOfFirst { it.id == layerId }
        val updated = LayerStackOps.moveDown(s.layers, idx)
        if (updated !== s.layers) {
            pushUndo()
            _state.value = s.copy(
                layers = updated,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
        }
    }

    fun deleteLayer(layerId: String) {
        val s = _state.value
        if (s.layers.size <= 1) return
        val idx = s.layers.indexOfFirst { it.id == layerId }
        if (idx < 0) return
        pushUndo()
        val updated = LayerStackOps.removeAtSafe(s.layers, idx)
        val newActive = if (s.activeLayerId == layerId) updated.last().id else s.activeLayerId
        _state.value = s.copy(
            layers = updated,
            activeLayerId = newActive,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun mergeDown(layerId: String) {
        val s = _state.value
        val idx = s.layers.indexOfFirst { it.id == layerId }
        if (idx <= 0) return
        pushUndo()
        val upper = s.layers[idx]
        val lower = s.layers[idx - 1]
        val mergedBmp = lower.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val paint = Paint().apply {
            alpha = (upper.opacity * 255).toInt()
            isFilterBitmap = true
        }
        if (upper.visible) {
            Canvas(mergedBmp).drawBitmap(upper.bitmap, 0f, 0f, paint)
        }
        val mergedLayer = lower.copy(bitmap = mergedBmp)
        val newList = s.layers.toMutableList().apply {
            set(idx - 1, mergedLayer)
            removeAt(idx)
        }
        _state.value = s.copy(
            layers = newList,
            activeLayerId = mergedLayer.id,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun applyGeneratedResult(resultBitmap: Bitmap, asNewLayer: Boolean, isOutpaint: Boolean, label: String) {
        pushUndo()
        val s = _state.value
        if (isOutpaint) {
            val newW = resultBitmap.width
            val newH = resultBitmap.height
            val layer = CanvasLayer(
                name = label,
                type = LayerType.GENERATED,
                bitmap = resultBitmap.copy(Bitmap.Config.ARGB_8888, true)
            )
            val newMask = Bitmap.createBitmap(newW, newH, Bitmap.Config.ARGB_8888)
            _state.value = s.copy(
                width = newW,
                height = newH,
                layers = s.layers + layer,
                activeLayerId = layer.id,
                maskBitmap = newMask,
                hasActiveMask = false,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
            return
        }

        val fitted = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        Canvas(fitted).drawBitmap(resultBitmap, null, Rect(0, 0, s.width, s.height), previewColorPaint)

        if (asNewLayer) {
            val layer = CanvasLayer(name = label, type = LayerType.GENERATED, bitmap = fitted)
            _state.value = s.copy(
                layers = s.layers + layer,
                activeLayerId = layer.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
        } else {
            val active = s.activeLayer ?: return
            val replaced = active.copy(bitmap = fitted, type = LayerType.GENERATED)
            _state.value = s.copy(
                layers = s.layers.map { if (it.id == active.id) replaced else it },
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                revision = s.revision + 1,
                contentVersion = ++nextContentVersion
            )
        }
    }

    fun beginStroke(x: Float, y: Float, pressure: Float = 1f) {
        val s = _state.value
        val tool = s.activeTool
        if (tool == CanvasTool.PAN_ZOOM) return

        if (tool == CanvasTool.EYEDROPPER) {
            sampleColorAt(x, y)
            return
        }

        isStrokeInProgress = true
        redoBackupBeforeStroke = redoStack.toList()
        pushUndo()
        lastX = x
        lastY = y

        when (tool) {
            CanvasTool.SELECT_RECT -> {
                rectStart = x to y
            }
            CanvasTool.SELECT_LASSO -> {
                lassoPoints = mutableListOf(x to y)
            }
            else -> {
                activeStrokeVersion = ++nextContentVersion
                strokePath = Path().apply { moveTo(x, y) }
                drawSegment(x, y, x + 0.01f, y + 0.01f, pressure)
            }
        }
    }

    fun continueStroke(x: Float, y: Float, pressure: Float = 1f) {
        val s = _state.value
        val tool = s.activeTool
        when (tool) {
            CanvasTool.PAN_ZOOM -> return
            CanvasTool.EYEDROPPER -> sampleColorAt(x, y)
            CanvasTool.SELECT_RECT -> {
                lastX = x
                lastY = y
            }
            CanvasTool.SELECT_LASSO -> {
                lassoPoints.add(x to y)
                lastX = x
                lastY = y
            }
            else -> {
                drawSegment(lastX, lastY, x, y, pressure)
                lastX = x
                lastY = y
            }
        }
    }

    fun endStroke() {
        val s = _state.value
        var discardNoOpUndo = false
        when (s.activeTool) {
            CanvasTool.SELECT_RECT -> {
                val start = rectStart
                if (start != null) {
                    val left = min(start.first, lastX).coerceIn(0f, s.width.toFloat())
                    val top = min(start.second, lastY).coerceIn(0f, s.height.toFloat())
                    val right = max(start.first, lastX).coerceIn(0f, s.width.toFloat())
                    val bottom = max(start.second, lastY).coerceIn(0f, s.height.toFloat())
                    if (right - left > 4f && bottom - top > 4f) {
                        val mask = ensureMask()
                        val paint = Paint().apply {
                            color = Color.WHITE
                            style = Paint.Style.FILL
                            isAntiAlias = false
                        }
                        Canvas(mask).drawRect(RectF(left, top, right, bottom), paint)
                        _state.value = s.copy(
                            maskBitmap = mask,
                            hasActiveMask = true,
                            canUndo = undoStack.isNotEmpty(),
                            canRedo = redoStack.isNotEmpty(),
                            revision = s.revision + 1,
                            contentVersion = ++nextContentVersion
                        )
                    } else {
                        discardNoOpUndo = true
                    }
                } else {
                    discardNoOpUndo = true
                }
                rectStart = null
            }
            CanvasTool.SELECT_LASSO -> {
                if (lassoPoints.size >= 3) {
                    val mask = ensureMask()
                    val path = Path().apply {
                        moveTo(lassoPoints.first().first, lassoPoints.first().second)
                        for (i in 1 until lassoPoints.size) {
                            lineTo(lassoPoints[i].first, lassoPoints[i].second)
                        }
                        close()
                    }
                    val paint = Paint().apply {
                        color = Color.WHITE
                        style = Paint.Style.FILL
                        isAntiAlias = true
                    }
                    Canvas(mask).drawPath(path, paint)
                    _state.value = s.copy(
                        maskBitmap = mask,
                        hasActiveMask = true,
                        canUndo = undoStack.isNotEmpty(),
                        canRedo = redoStack.isNotEmpty(),
                        revision = s.revision + 1,
                        contentVersion = ++nextContentVersion
                    )
                } else {
                    discardNoOpUndo = true
                }
                lassoPoints.clear()
            }
            else -> Unit
        }
        if (discardNoOpUndo) {
            undoStack.removeLastOrNull()
            redoBackupBeforeStroke?.let { backup ->
                redoStack.clear()
                redoStack.addAll(backup)
            }
            _state.value = _state.value.copy(
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        strokePath = null
        redoBackupBeforeStroke = null
        activeStrokeVersion = null
        isStrokeInProgress = false
    }

    fun cancelCurrentStroke() {
        val prev = undoStack.removeLastOrNull()
        if (prev != null) {
            redoBackupBeforeStroke?.let { backup ->
                redoStack.clear()
                redoStack.addAll(backup)
            }
            restoreSnapshot(prev)
        }
        redoBackupBeforeStroke = null
        strokePath = null
        rectStart = null
        lassoPoints.clear()
        activeStrokeVersion = null
        isStrokeInProgress = false
    }

    private fun drawSegment(x0: Float, y0: Float, x1: Float, y1: Float, pressure: Float) {
        val s = _state.value
        val brush = s.brush
        val effectiveWidth = (brush.sizePx * pressure.coerceIn(0.2f, 1.5f)).coerceAtLeast(2f)
        val strokeVersion = activeStrokeVersion ?: s.contentVersion

        val paint = Paint().apply {
            isAntiAlias = true
            strokeWidth = effectiveWidth
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }

        when (s.activeTool) {
            CanvasTool.BRUSH -> {
                val active = s.activeLayer ?: return
                if (active.locked) return
                paint.color = brush.colorArgb
                paint.alpha = (brush.opacity.coerceIn(0.05f, 1f) * 255).toInt()
                Canvas(active.bitmap).drawLine(x0, y0, x1, y1, paint)
                _state.value = s.copy(
                    revision = s.revision + 1,
                    contentVersion = strokeVersion,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            CanvasTool.ERASER -> {
                val active = s.activeLayer ?: return
                if (active.locked) return
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                Canvas(active.bitmap).drawLine(x0, y0, x1, y1, paint)
                _state.value = s.copy(
                    revision = s.revision + 1,
                    contentVersion = strokeVersion,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            CanvasTool.MASK_BRUSH -> {
                val mask = ensureMask()
                paint.color = Color.WHITE
                paint.alpha = 255
                Canvas(mask).drawLine(x0, y0, x1, y1, paint)
                _state.value = s.copy(
                    maskBitmap = mask,
                    hasActiveMask = true,
                    revision = s.revision + 1,
                    contentVersion = strokeVersion,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            CanvasTool.MASK_ERASER -> {
                val mask = ensureMask()
                paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                Canvas(mask).drawLine(x0, y0, x1, y1, paint)
                _state.value = s.copy(
                    maskBitmap = mask,
                    hasActiveMask = detectMaskNonEmpty(mask),
                    revision = s.revision + 1,
                    contentVersion = strokeVersion,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            else -> Unit
        }
    }

    fun clearMask() {
        val s = _state.value
        if (!s.hasActiveMask) return
        pushUndo()
        val mask = ensureMask()
        mask.eraseColor(Color.TRANSPARENT)
        _state.value = s.copy(
            maskBitmap = mask,
            hasActiveMask = false,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    fun invertMask() {
        val s = _state.value
        pushUndo()
        val mask = ensureMask()
        val w = mask.width
        val h = mask.height
        val pixels = IntArray(w * h)
        mask.getPixels(pixels, 0, w, 0, 0, w, h)
        var anyNonEmpty = false
        for (i in pixels.indices) {
            val a = Color.alpha(pixels[i])
            if (a > 127) {
                pixels[i] = Color.TRANSPARENT
            } else {
                pixels[i] = Color.WHITE
                anyNonEmpty = true
            }
        }
        mask.setPixels(pixels, 0, w, 0, 0, w, h)
        _state.value = s.copy(
            maskBitmap = mask,
            hasActiveMask = anyNonEmpty,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = ++nextContentVersion
        )
    }

    private fun sampleColorAt(x: Float, y: Float) {
        val comp = compositeLayers()
        val ix = x.toInt().coerceIn(0, comp.width - 1)
        val iy = y.toInt().coerceIn(0, comp.height - 1)
        val color = comp.getPixel(ix, iy)
        comp.recycle()
        updateBrush { it.copy(colorArgb = color or (0xFF shl 24)) }
    }

    fun compositeLayers(): Bitmap {
        val s = _state.value
        val result = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint().apply { isFilterBitmap = true }
        for (layer in s.layers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            paint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255).toInt()
            canvas.drawBitmap(layer.bitmap, 0f, 0f, paint)
        }
        return result
    }

    fun exportCompositePng(): ByteArray {
        val bmp = compositeLayers()
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    /**
     * Exports mask as an opaque black/white PNG suitable for ComfyUI `ImageToMask (channel=red)`.
     * White = area to regenerate; Black = preserved area.
     */
    fun exportMaskPng(): ByteArray? {
        val s = _state.value
        if (!s.hasActiveMask) return null
        val mask = s.maskBitmap ?: return null
        val bw = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bw)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(mask, 0f, 0f, null)
        val out = ByteArrayOutputStream()
        bw.compress(Bitmap.CompressFormat.PNG, 100, out)
        bw.recycle()
        return out.toByteArray()
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(captureSnapshot())
        restoreSnapshot(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(captureSnapshot())
        restoreSnapshot(next)
    }

    private fun ensureMask(): Bitmap {
        val s = _state.value
        val existing = s.maskBitmap
        if (existing != null && existing.width == s.width && existing.height == s.height) {
            return existing
        }
        return Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
    }

    private fun detectMaskNonEmpty(mask: Bitmap): Boolean {
        val step = 8
        for (y in 0 until mask.height step step) {
            for (x in 0 until mask.width step step) {
                if (Color.alpha(mask.getPixel(x, y)) > 32) return true
            }
        }
        return false
    }

    private fun pushUndo() {
        undoStack.addLast(captureSnapshot())
        while (undoStack.size > maxUndoDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    fun capturePersistableSnapshot(): PersistableCanvasSnapshot {
        val s = _state.value
        val copiedLayers = s.layers.map {
            it.copy(bitmap = it.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        }
        val copiedMask = if (s.hasActiveMask) {
            s.maskBitmap?.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            null
        }
        val copiedState = s.copy(
            layers = copiedLayers,
            maskBitmap = copiedMask
        )
        val composite = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(composite)
        val paint = Paint().apply { isFilterBitmap = true }
        for (layer in copiedLayers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            paint.alpha = (layer.opacity.coerceIn(0f, 1f) * 255).toInt()
            canvas.drawBitmap(layer.bitmap, 0f, 0f, paint)
        }
        return PersistableCanvasSnapshot(copiedState, composite)
    }

    private fun captureSnapshot(): Snapshot {
        val s = _state.value
        return Snapshot(
            width = s.width,
            height = s.height,
            layers = s.layers.map { it.copy(bitmap = it.bitmap.copy(Bitmap.Config.ARGB_8888, true)) },
            activeLayerId = s.activeLayerId,
            maskBitmap = s.maskBitmap?.copy(Bitmap.Config.ARGB_8888, true),
            hasActiveMask = s.hasActiveMask,
            contentVersion = s.contentVersion
        )
    }

    private fun restoreSnapshot(snap: Snapshot) {
        val s = _state.value
        _state.value = s.copy(
            width = snap.width,
            height = snap.height,
            layers = snap.layers,
            activeLayerId = snap.activeLayerId,
            maskBitmap = snap.maskBitmap,
            hasActiveMask = snap.hasActiveMask,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            revision = s.revision + 1,
            contentVersion = snap.contentVersion
        )
    }

    private fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
    }
}
