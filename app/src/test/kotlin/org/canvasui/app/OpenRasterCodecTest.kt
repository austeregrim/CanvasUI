package org.canvasui.app

import org.canvasui.app.canvas.OraDocumentSpec
import org.canvasui.app.canvas.OraLayerSpec
import org.canvasui.app.canvas.OraStackXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRasterCodecTest {

    @Test
    fun `stack xml round-trips dimensions, ordering, opacity, visibility, and special chars`() {
        val original = OraDocumentSpec(
            width = 1280,
            height = 720,
            layersTopToBottom = listOf(
                OraLayerSpec(
                    name = """Highlights & "Glow" <top>""",
                    src = "data/layer_0.png",
                    x = 12,
                    y = 24,
                    opacity = 0.75f,
                    visible = false
                ),
                OraLayerSpec(
                    name = "Background",
                    src = "data/layer_1.png",
                    x = 0,
                    y = 0,
                    opacity = 1.0f,
                    visible = true
                )
            )
        )

        val xml = OraStackXml.buildStackXml(original)
        val parsed = OraStackXml.parseStackXml(xml)

        assertEquals(1280, parsed.width)
        assertEquals(720, parsed.height)
        assertEquals(2, parsed.layersTopToBottom.size)

        val top = parsed.layersTopToBottom[0]
        assertEquals("""Highlights & "Glow" <top>""", top.name)
        assertEquals("data/layer_0.png", top.src)
        assertEquals(12, top.x)
        assertEquals(24, top.y)
        assertEquals(0.75f, top.opacity, 0.01f)
        assertFalse(top.visible)

        val bottom = parsed.layersTopToBottom[1]
        assertEquals("Background", bottom.name)
        assertTrue(bottom.visible)
    }

    @Test
    fun `parseStackXml flattens nested stack groups top-to-bottom`() {
        val nestedXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <image version="0.0.3" w="800" h="600">
              <stack name="root">
                <stack name="FX">
                  <layer name="Bloom" src="data/bloom.png" opacity="0.5" visibility="visible" />
                </stack>
                <layer name="Base" src="data/base.png" opacity="1.0" visibility="visible" />
              </stack>
            </image>
        """.trimIndent()

        val parsed = OraStackXml.parseStackXml(nestedXml)
        assertEquals(800, parsed.width)
        assertEquals(600, parsed.height)
        assertEquals(listOf("Bloom", "Base"), parsed.layersTopToBottom.map { it.name })
    }
}
