package org.canvasui.app

import org.canvasui.app.canvas.ImageTransformOps
import org.canvasui.app.canvas.ImportScalePreset
import org.canvasui.app.canvas.NormalizedCropRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageTransformOpsTest {

    @Test
    fun `toPixelRect maps full and partial crops accurately`() {
        val full = NormalizedCropRect()
        assertTrue(full.isFullImage)
        val fullPx = full.toPixelRect(1920, 1080)
        assertEquals(0, fullPx.left)
        assertEquals(0, fullPx.top)
        assertEquals(1920, fullPx.width)
        assertEquals(1080, fullPx.height)

        val partial = NormalizedCropRect(0.25f, 0.25f, 0.75f, 0.75f)
        assertFalse(partial.isFullImage)
        val partialPx = partial.toPixelRect(1000, 800)
        assertEquals(250, partialPx.left)
        assertEquals(200, partialPx.top)
        assertEquals(500, partialPx.width)
        assertEquals(400, partialPx.height)
    }

    @Test
    fun `fitAspectRatio centers crop properly for landscape and portrait sources`() {
        val free = NormalizedCropRect.fitAspectRatio(null, 4000, 3000)
        assertTrue(free.isFullImage)

        val square = NormalizedCropRect.fitAspectRatio(1f, 4000, 2000)
        val sqPx = square.toPixelRect(4000, 2000)
        assertEquals(2000, sqPx.width)
        assertEquals(2000, sqPx.height)
        assertEquals(1000, sqPx.left)

        val vertical = NormalizedCropRect.fitAspectRatio(9f / 16f, 1600, 1600)
        val vPx = vertical.toPixelRect(1600, 1600)
        assertEquals(1600, vPx.height)
        assertEquals(900, vPx.width)
        assertEquals(350, vPx.left)

        val wide = NormalizedCropRect.fitAspectRatio(16f / 9f, 1000, 1000)
        val wPx = wide.toPixelRect(1000, 1000)
        assertEquals(1000, wPx.width)
        assertEquals(562, wPx.height)
        assertEquals(219, wPx.top)
    }

    @Test
    fun `computeTargetDimensions preserves full res when targetPixels is null`() {
        val (w, h) = ImageTransformOps.computeTargetDimensions(
            cropW = 4032,
            cropH = 3024,
            targetPixels = ImportScalePreset.ORIGINAL.targetPixels,
            alignMultipleOf8 = false
        )
        assertEquals(4032, w)
        assertEquals(3024, h)
    }

    @Test
    fun `computeTargetDimensions scales 12MP photo to roughly 1MP aligned to 8`() {
        val (w, h) = ImageTransformOps.computeTargetDimensions(
            cropW = 4032,
            cropH = 3024,
            targetPixels = ImportScalePreset.SDXL_1MP.targetPixels,
            alignMultipleOf8 = true
        )
        assertEquals(0, w % 8)
        assertEquals(0, h % 8)
        val mp = (w.toLong() * h.toLong()) / 1_000_000.0
        assertTrue("Expected ~1.05 MP, got $mp", mp in 0.9..1.2)
        val ratio = w.toDouble() / h.toDouble()
        assertEquals(4.0 / 3.0, ratio, 0.03)
    }

    @Test
    fun `computeTargetDimensions does not upscale smaller images on preset`() {
        val (w, h) = ImageTransformOps.computeTargetDimensions(
            cropW = 640,
            cropH = 480,
            targetPixels = ImportScalePreset.SDXL_1MP.targetPixels,
            alignMultipleOf8 = false
        )
        assertEquals(640, w)
        assertEquals(480, h)
    }
}
