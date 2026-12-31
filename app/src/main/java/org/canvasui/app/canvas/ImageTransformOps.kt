package org.canvasui.app.canvas

import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(MIN_SPAN)
    val height: Float get() = (bottom - top).coerceAtLeast(MIN_SPAN)

    val isFullImage: Boolean
        get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f

    fun normalized(): NormalizedCropRect {
        val l = left.coerceIn(0f, 1f - MIN_SPAN)
        val t = top.coerceIn(0f, 1f - MIN_SPAN)
        val r = right.coerceIn(l + MIN_SPAN, 1f)
        val b = bottom.coerceIn(t + MIN_SPAN, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    fun toPixelRect(srcWidth: Int, srcHeight: Int): PixelRect {
        val safeW = srcWidth.coerceAtLeast(1)
        val safeH = srcHeight.coerceAtLeast(1)
        val n = normalized()
        val pxLeft = (n.left * safeW).roundToInt().coerceIn(0, safeW - 1)
        val pxTop = (n.top * safeH).roundToInt().coerceIn(0, safeH - 1)
        val pxRight = (n.right * safeW).roundToInt().coerceIn(pxLeft + 1, safeW)
        val pxBottom = (n.bottom * safeH).roundToInt().coerceIn(pxTop + 1, safeH)
        return PixelRect(pxLeft, pxTop, pxRight, pxBottom)
    }

    companion object {
        const val MIN_SPAN = 0.05f

        /**
         * Returns the largest centered crop rectangle matching [aspectRatio] (width / height)
         * within an image of size [srcWidth] x [srcHeight]. If [aspectRatio] is null, returns full image.
         */
        fun fitAspectRatio(aspectRatio: Float?, srcWidth: Int, srcHeight: Int): NormalizedCropRect {
            if (aspectRatio == null || aspectRatio <= 0f || srcWidth <= 0 || srcHeight <= 0) {
                return NormalizedCropRect()
            }
            val srcRatio = srcWidth.toFloat() / srcHeight.toFloat()
            return if (aspectRatio > srcRatio) {
                // Target is wider than source: use full width, trim height
                val h = (srcRatio / aspectRatio).coerceIn(MIN_SPAN, 1f)
                val top = (1f - h) / 2f
                NormalizedCropRect(0f, top, 1f, top + h)
            } else {
                // Target is taller than source: use full height, trim width
                val w = (aspectRatio / srcRatio).coerceIn(MIN_SPAN, 1f)
                val left = (1f - w) / 2f
                NormalizedCropRect(left, 0f, left + w, 1f)
            }
        }
    }
}

enum class CropAspectPreset(val label: String, val ratio: Float?) {
    FREE("Free", null),
    ORIGINAL("Original", -1f),
    SQUARE("1:1", 1f),
    PORTRAIT_4_5("4:5", 4f / 5f),
    PORTRAIT_3_4("3:4", 3f / 4f),
    LANDSCAPE_4_3("4:3", 4f / 3f),
    WIDESCREEN_16_9("16:9", 16f / 9f),
    VERTICAL_9_16("9:16", 9f / 16f);

    fun resolveRatio(srcWidth: Int, srcHeight: Int): Float? = when {
        ratio == null -> null
        ratio < 0f -> if (srcHeight > 0) srcWidth.toFloat() / srcHeight.toFloat() else 1f
        else -> ratio
    }
}

enum class ImportScalePreset(val label: String, val targetPixels: Long?) {
    ORIGINAL("Full Res", null),
    SDXL_1MP("1 MP (SDXL/Flux)", 1024L * 1024L),
    MED_768("0.6 MP (~768)", 768L * 768L),
    SD15_512("0.25 MP (SD1.5)", 512L * 512L),
    HIGH_1_5MP("1.5 MP (~1250)", 1256L * 1256L),
    HIGH_2MP("2 MP (~1440)", 1448L * 1448L)
}

object ImageTransformOps {

    fun alignTo8(value: Int): Int = ((value + 4) / 8 * 8).coerceAtLeast(8)

    fun computeTargetDimensions(
        cropW: Int,
        cropH: Int,
        targetPixels: Long?,
        alignMultipleOf8: Boolean
    ): Pair<Int, Int> {
        val safeW = cropW.coerceAtLeast(1)
        val safeH = cropH.coerceAtLeast(1)
        if (targetPixels == null || targetPixels <= 0L) {
            return if (alignMultipleOf8) {
                alignTo8(safeW) to alignTo8(safeH)
            } else {
                safeW to safeH
            }
        }
        val currentPixels = safeW.toDouble() * safeH.toDouble()
        val scale = sqrt(targetPixels.toDouble() / currentPixels).coerceAtMost(1.0)
        var outW = (safeW * scale).roundToInt().coerceAtLeast(64)
        var outH = (safeH * scale).roundToInt().coerceAtLeast(64)
        if (alignMultipleOf8) {
            outW = alignTo8(outW).coerceAtLeast(64)
            outH = alignTo8(outH).coerceAtLeast(64)
        }
        return outW to outH
    }

    data class CanvasSizePreset(
        val label: String,
        val width: Int,
        val height: Int
    )

    val standardCanvasPresets: List<CanvasSizePreset> = listOf(
        CanvasSizePreset("1:1 SDXL / Flux", 1024, 1024),
        CanvasSizePreset("4:5 Portrait", 896, 1152),
        CanvasSizePreset("5:4 Landscape", 1152, 896),
        CanvasSizePreset("2:3 Portrait", 832, 1216),
        CanvasSizePreset("3:2 Landscape", 1216, 832),
        CanvasSizePreset("16:9 Wide", 1344, 768),
        CanvasSizePreset("9:16 Vertical", 768, 1344),
        CanvasSizePreset("1:1 SD 1.5", 512, 512),
        CanvasSizePreset("2:3 SD 1.5", 512, 768)
    )
}
