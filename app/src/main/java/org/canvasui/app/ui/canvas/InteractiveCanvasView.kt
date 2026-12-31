package org.canvasui.app.ui.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.canvasui.app.canvas.CanvasEngine
import org.canvasui.app.canvas.CanvasState
import org.canvasui.app.canvas.CanvasTool
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.OutpaintPadding
import org.canvasui.app.core.model.WorkMode
import org.canvasui.app.ui.theme.StudioColors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun InteractiveCanvasView(
    canvasState: CanvasState,
    canvasEngine: CanvasEngine,
    previewOverlayBitmap: Bitmap?,
    workMode: WorkMode,
    editSubMode: EditSubMode,
    outpaintPadding: OutpaintPadding,
    onStrokeEnded: () -> Unit,
    modifier: Modifier = Modifier
) {
    var userScale by remember { mutableFloatStateOf(1f) }
    var userOffsetX by remember { mutableFloatStateOf(0f) }
    var userOffsetY by remember { mutableFloatStateOf(0f) }

    var liveRectStart by remember { mutableStateOf<Offset?>(null) }
    var liveRectEnd by remember { mutableStateOf<Offset?>(null) }
    var liveLassoPts by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val isTransformed = userScale != 1f || userOffsetX != 0f || userOffsetY != 0f

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(Color(0xFF0E1013))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(canvasState.activeTool, canvasState.width, canvasState.height) {
                    val touchSlop = viewConfiguration.touchSlop.coerceAtLeast(10f)
                    awaitPointerEventScope {
                        var isDrawing = false
                        var strokeStartedByTouch = false
                        var strokeStartMs = 0L
                        var gestureWasMultiTouch = false

                        var prevPinchIds: Pair<PointerId, PointerId>? = null
                        var prevPinchDist = 0f
                        var prevCentroid = Offset.Zero

                        var pendingPointerId: PointerId? = null
                        var pendingScreenDown = Offset.Zero
                        var pendingDocDown = Offset.Zero
                        var pendingDownMs = 0L

                        var lastPanPointerId: PointerId? = null

                        while (true) {
                            val event = awaitPointerEvent()
                            val activeChanges = event.changes.filter { it.pressed }

                            if (activeChanges.isEmpty()) {
                                if (isDrawing) {
                                    canvasEngine.endStroke()
                                    liveRectStart = null
                                    liveRectEnd = null
                                    liveLassoPts = emptyList()
                                    isDrawing = false
                                    strokeStartedByTouch = false
                                    onStrokeEnded()
                                } else if (pendingPointerId != null && !gestureWasMultiTouch) {
                                    val tool = canvasState.activeTool
                                    if (tool != CanvasTool.SELECT_RECT &&
                                        tool != CanvasTool.SELECT_LASSO &&
                                        tool != CanvasTool.PAN_ZOOM
                                    ) {
                                        canvasEngine.beginStroke(pendingDocDown.x, pendingDocDown.y, 1f)
                                        canvasEngine.endStroke()
                                        if (tool != CanvasTool.EYEDROPPER) {
                                            onStrokeEnded()
                                        }
                                    }
                                }
                                pendingPointerId = null
                                gestureWasMultiTouch = false
                                prevPinchDist = 0f
                                prevPinchIds = null
                                lastPanPointerId = null
                                strokeStartedByTouch = false
                                continue
                            }

                            val docW = canvasState.width.toFloat().coerceAtLeast(1f)
                            val docH = canvasState.height.toFloat().coerceAtLeast(1f)
                            val fitScale = min(size.width / docW, size.height / docH) * 0.9f
                            val totalScale = (fitScale * userScale).coerceAtLeast(0.05f)
                            val cx = size.width / 2f + userOffsetX
                            val cy = size.height / 2f + userOffsetY

                            fun screenToDoc(p: Offset): Offset = Offset(
                                (p.x - cx) / totalScale + docW / 2f,
                                (p.y - cy) / totalScale + docH / 2f
                            )

                            // Palm rejection: if a stylus is touching, ignore extra touch pointers
                            val stylusChange = activeChanges.firstOrNull { it.type == PointerType.Stylus }
                            val isPanTool = canvasState.activeTool == CanvasTool.PAN_ZOOM

                            if (activeChanges.size >= 2 && stylusChange == null) {
                                // Two-finger pinch zoom & pan ONLY (no rotation)
                                gestureWasMultiTouch = true
                                pendingPointerId = null
                                lastPanPointerId = null

                                if (isDrawing) {
                                    if (strokeStartedByTouch && (System.currentTimeMillis() - strokeStartMs) < 200L) {
                                        canvasEngine.cancelCurrentStroke()
                                    } else {
                                        canvasEngine.endStroke()
                                        onStrokeEnded()
                                    }
                                    liveRectStart = null
                                    liveRectEnd = null
                                    liveLassoPts = emptyList()
                                    isDrawing = false
                                    strokeStartedByTouch = false
                                }

                                val c0 = activeChanges[0]
                                val c1 = activeChanges[1]
                                val ids = c0.id to c1.id
                                val centroid = (c0.position + c1.position) / 2f
                                val dist = hypot(c1.position.x - c0.position.x, c1.position.y - c0.position.y)
                                    .coerceAtLeast(1f)

                                if (prevPinchIds == ids && prevPinchDist > 1f) {
                                    val newScale = (userScale * (dist / prevPinchDist)).coerceIn(0.25f, 8f)
                                    val scaleChange = newScale / userScale
                                    val centerX = size.width / 2f
                                    val centerY = size.height / 2f
                                    userOffsetX = (centroid.x - centerX) -
                                        ((prevCentroid.x - centerX - userOffsetX) * scaleChange)
                                    userOffsetY = (centroid.y - centerY) -
                                        ((prevCentroid.y - centerY - userOffsetY) * scaleChange)
                                    userScale = newScale
                                }

                                prevPinchIds = ids
                                prevPinchDist = dist
                                prevCentroid = centroid
                                activeChanges.forEach { it.consume() }
                            } else {
                                prevPinchDist = 0f
                                prevPinchIds = null

                                if (isPanTool) {
                                    pendingPointerId = null
                                    val p = stylusChange ?: activeChanges.first()
                                    if (!gestureWasMultiTouch) {
                                        if (lastPanPointerId == p.id && p.previousPressed) {
                                            userOffsetX += p.position.x - p.previousPosition.x
                                            userOffsetY += p.position.y - p.previousPosition.y
                                        }
                                        lastPanPointerId = p.id
                                    }
                                    p.consume()
                                } else if (stylusChange != null) {
                                    pendingPointerId = null
                                    lastPanPointerId = null
                                    val docPt = screenToDoc(stylusChange.position)
                                    val pressure = stylusChange.pressure
                                    if (!isDrawing) {
                                        isDrawing = true
                                        strokeStartedByTouch = false
                                        strokeStartMs = System.currentTimeMillis()
                                        canvasEngine.beginStroke(docPt.x, docPt.y, pressure)
                                        when (canvasState.activeTool) {
                                            CanvasTool.SELECT_RECT -> {
                                                liveRectStart = docPt
                                                liveRectEnd = docPt
                                            }
                                            CanvasTool.SELECT_LASSO -> liveLassoPts = listOf(docPt)
                                            else -> Unit
                                        }
                                    } else {
                                        canvasEngine.continueStroke(docPt.x, docPt.y, pressure)
                                        when (canvasState.activeTool) {
                                            CanvasTool.SELECT_RECT -> liveRectEnd = docPt
                                            CanvasTool.SELECT_LASSO -> liveLassoPts = liveLassoPts + docPt
                                            else -> Unit
                                        }
                                    }
                                    stylusChange.consume()
                                } else {
                                    // Single-finger touch on a draw/select tool
                                    val p = activeChanges.first()
                                    if (gestureWasMultiTouch) {
                                        // Wait until all fingers lift after a pinch/pan before allowing a new stroke
                                        p.consume()
                                    } else if (!isDrawing) {
                                        if (pendingPointerId != p.id) {
                                            pendingPointerId = p.id
                                            pendingScreenDown = p.position
                                            pendingDocDown = screenToDoc(p.position)
                                            pendingDownMs = System.currentTimeMillis()
                                        } else {
                                            val moved = hypot(
                                                p.position.x - pendingScreenDown.x,
                                                p.position.y - pendingScreenDown.y
                                            )
                                            if (moved > touchSlop) {
                                                val curDoc = screenToDoc(p.position)
                                                isDrawing = true
                                                strokeStartedByTouch = true
                                                strokeStartMs = pendingDownMs
                                                pendingPointerId = null
                                                canvasEngine.beginStroke(pendingDocDown.x, pendingDocDown.y, 1f)
                                                canvasEngine.continueStroke(curDoc.x, curDoc.y, 1f)
                                                when (canvasState.activeTool) {
                                                    CanvasTool.SELECT_RECT -> {
                                                        liveRectStart = pendingDocDown
                                                        liveRectEnd = curDoc
                                                    }
                                                    CanvasTool.SELECT_LASSO ->
                                                        liveLassoPts = listOf(pendingDocDown, curDoc)
                                                    else -> Unit
                                                }
                                            }
                                        }
                                        p.consume()
                                    } else {
                                        val docPt = screenToDoc(p.position)
                                        canvasEngine.continueStroke(docPt.x, docPt.y, 1f)
                                        when (canvasState.activeTool) {
                                            CanvasTool.SELECT_RECT -> liveRectEnd = docPt
                                            CanvasTool.SELECT_LASSO -> liveLassoPts = liveLassoPts + docPt
                                            else -> Unit
                                        }
                                        p.consume()
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            // Revision read ensures Compose invalidates whenever the mutable layer/mask bitmaps change
            val _rev = canvasState.revision
            val docW = canvasState.width.toFloat().coerceAtLeast(1f)
            val docH = canvasState.height.toFloat().coerceAtLeast(1f)
            val fitScale = min(size.width / docW, size.height / docH) * 0.9f
            val totalScale = (fitScale * userScale).coerceAtLeast(0.05f)

            withTransform({
                translate(left = size.width / 2f + userOffsetX, top = size.height / 2f + userOffsetY)
                scale(scaleX = totalScale, scaleY = totalScale, pivot = Offset.Zero)
                translate(left = -docW / 2f, top = -docH / 2f)
            }) {
                // Outpaint preview border guide
                if (workMode == WorkMode.EDIT && editSubMode == EditSubMode.OUTPAINT_EXPAND) {
                    val pad = outpaintPadding
                    drawRect(
                        color = StudioColors.AccentCyan.copy(alpha = 0.14f),
                        topLeft = Offset(-pad.left.toFloat(), -pad.top.toFloat()),
                        size = Size(docW + pad.left + pad.right, docH + pad.top + pad.bottom)
                    )
                    drawRect(
                        color = StudioColors.AccentCyan,
                        topLeft = Offset(-pad.left.toFloat(), -pad.top.toFloat()),
                        size = Size(docW + pad.left + pad.right, docH + pad.top + pad.bottom),
                        style = Stroke(width = 3f / totalScale)
                    )
                }

                // Checkerboard transparency backdrop
                drawRect(color = Color(0xFF2B2F36), topLeft = Offset.Zero, size = Size(docW, docH))
                val cell = (32f).coerceAtLeast(docW / 32f)
                val cols = (docW / cell).toInt() + 1
                val rows = (docH / cell).toInt() + 1
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        if ((r + c) % 2 == 0) {
                            drawRect(
                                color = Color(0xFF3A3F47),
                                topLeft = Offset(c * cell, r * cell),
                                size = Size(
                                    min(cell, docW - c * cell),
                                    min(cell, docH - r * cell)
                                )
                            )
                        }
                    }
                }

                // Multi-layer stack
                for (layer in canvasState.layers) {
                    if (!layer.visible || layer.opacity <= 0f) continue
                    drawImage(
                        image = layer.bitmap.asImageBitmap(),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(canvasState.width, canvasState.height),
                        alpha = layer.opacity.coerceIn(0f, 1f)
                    )
                }

                // Live WebSocket preview or selected generation result overlay
                if (previewOverlayBitmap != null) {
                    drawImage(
                        image = previewOverlayBitmap.asImageBitmap(),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(canvasState.width, canvasState.height),
                        alpha = 1f
                    )
                }

                // Translucent AI mask overlay
                if (canvasState.hasActiveMask && canvasState.maskBitmap != null && previewOverlayBitmap == null) {
                    drawImage(
                        image = canvasState.maskBitmap.asImageBitmap(),
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(canvasState.width, canvasState.height),
                        colorFilter = ColorFilter.tint(StudioColors.MaskCrimson)
                    )
                }

                // Active rectangle selection preview
                if (liveRectStart != null && liveRectEnd != null) {
                    val s = liveRectStart!!
                    val e = liveRectEnd!!
                    drawRect(
                        color = StudioColors.AccentCyan.copy(alpha = 0.2f),
                        topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                        size = Size(abs(e.x - s.x), abs(e.y - s.y))
                    )
                    drawRect(
                        color = StudioColors.AccentCyan,
                        topLeft = Offset(min(s.x, e.x), min(s.y, e.y)),
                        size = Size(abs(e.x - s.x), abs(e.y - s.y)),
                        style = Stroke(width = 3f / totalScale)
                    )
                }

                // Active lasso preview
                if (liveLassoPts.size >= 2) {
                    val p = Path().apply {
                        moveTo(liveLassoPts.first().x, liveLassoPts.first().y)
                        for (i in 1 until liveLassoPts.size) lineTo(liveLassoPts[i].x, liveLassoPts[i].y)
                    }
                    drawPath(p, color = StudioColors.AccentCyan, style = Stroke(width = 3f / totalScale))
                }

                // Crisp document outline
                drawRect(
                    color = Color(0x66FFFFFF),
                    topLeft = Offset.Zero,
                    size = Size(docW, docH),
                    style = Stroke(width = 1.5f / totalScale)
                )
            }
        }

        // Top-left status pill: active tool, dimensions, zoom (tap to reset view when zoomed/panned)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .then(
                    if (isTransformed) {
                        Modifier.clickable {
                            userScale = 1f
                            userOffsetX = 0f
                            userOffsetY = 0f
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${canvasState.activeTool.label} • ${canvasState.width}×${canvasState.height} • ${(userScale * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isTransformed) {
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Top-right AI Mask overlay indicator with one-tap Clear
        if (canvasState.hasActiveMask) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(StudioColors.ErrorRed)
                    )
                    Text(
                        text = "AI Mask",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = StudioColors.ErrorRed,
                        modifier = Modifier.clickable {
                            canvasEngine.clearMask()
                            onStrokeEnded()
                        }
                    )
                }
            }
        }
    }
}
