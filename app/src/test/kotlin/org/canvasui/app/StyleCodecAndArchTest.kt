package org.canvasui.app

import org.canvasui.app.canvas.LayerStackOps
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadinessStatus
import org.canvasui.app.data.StyleCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StyleCodecAndArchTest {

    @Test
    fun `all bundled Krita style JSON files deserialize cleanly`() {
        val stylesDir = File("src/main/assets/krita_styles")
        assertTrue("Expected bundled krita_styles directory", stylesDir.isDirectory)
        val files = stylesDir.listFiles { f -> f.extension == "json" }.orEmpty()
        assertTrue("Expected at least 20 bundled styles, found ${files.size}", files.size >= 20)

        for (file in files) {
            val decoded = StyleCodec.decodeStyle(
                rawJson = file.readText(),
                id = "builtin:${file.nameWithoutExtension}",
                fileName = file.name,
                isBuiltIn = true
            )
            assertTrue("Style name blank for ${file.name}", decoded.name.isNotBlank())
        }
    }

    @Test
    fun `bundled samplers json decodes cleanly`() {
        val file = File("src/main/assets/krita_presets/samplers.json")
        val samplers = StyleCodec.decodeSamplers(file.readText())
        assertTrue(samplers.containsKey("Default - DPM++ 2M"))
        assertTrue(samplers.containsKey("Flux - Euler simple"))
    }

    @Test
    fun `applyPrompt handles placeholder and suffix`() {
        val wrapped = StylePreset(stylePrompt = "digital artwork of {prompt}, 4k")
        assertEquals("digital artwork of a cat, 4k", wrapped.applyPrompt("a cat"))

        val suffixed = StylePreset(stylePrompt = "best quality")
        assertEquals("a dog, best quality", suffixed.applyPrompt("a dog"))
    }

    @Test
    fun `DiffusionArch filename detection handles modern architectures`() {
        assertEquals(DiffusionArch.FLUX_KONTEXT, DiffusionArch.detectFromFilename("flux1-dev-kontext_fp8_scaled.safetensors"))
        assertEquals(DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.detectFromFilename("flux-2-klein-4b-fp8.safetensors"))
        assertEquals(DiffusionArch.QWEN_EDIT_PLUS, DiffusionArch.detectFromFilename("qwen_image_edit_2511_fp8mixed.safetensors"))
        assertEquals(DiffusionArch.ZIMAGE, DiffusionArch.detectFromFilename("z-image-turbo.safetensors"))
        assertEquals(DiffusionArch.ILLUSTRIOUS, DiffusionArch.detectFromFilename("novaAnimeXL_ilV125.safetensors"))
        assertEquals(DiffusionArch.SDXL, DiffusionArch.detectFromFilename("juggernautXL_v9.safetensors"))
        assertEquals(DiffusionArch.SD15, DiffusionArch.detectFromFilename("dreamshaper_8.safetensors"))
    }

    @Test
    fun `readiness detects missing checkpoint and missing flux encoders`() {
        val fluxStyle = StylePreset(
            name = "Flux",
            architecture = DiffusionArch.FLUX,
            checkpoints = listOf("flux1-dev-fp8.safetensors")
        )
        val missing = StyleCodec.evaluateReadinessForModels(fluxStyle, ServerModels(), emptyList())
        assertEquals(StyleReadinessStatus.MISSING_CHECKPOINT, missing.status)

        val missingEncoders = StyleCodec.evaluateReadinessForModels(
            fluxStyle,
            ServerModels(diffusionModels = listOf("flux1-dev-fp8.safetensors")),
            emptyList()
        )
        assertEquals(StyleReadinessStatus.MISSING_SUPPORT_MODELS, missingEncoders.status)

        val ready = StyleCodec.evaluateReadinessForModels(
            fluxStyle,
            ServerModels(
                diffusionModels = listOf("flux1-dev-fp8.safetensors"),
                textEncoders = listOf("clip_l.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
                vaes = listOf("ae.safetensors")
            ),
            emptyList()
        )
        assertEquals(StyleReadinessStatus.READY, ready.status)
    }

    @Test
    fun `layer stack operations reorder and protect last layer`() {
        val layers = listOf("bg", "mid", "top")
        assertEquals(listOf("mid", "bg", "top"), LayerStackOps.moveUp(layers, 0))
        assertEquals(listOf("bg", "top", "mid"), LayerStackOps.moveDown(layers, 2))
        assertEquals(listOf("bg", "top"), LayerStackOps.removeAtSafe(layers, 1))
        assertEquals(listOf("only"), LayerStackOps.removeAtSafe(listOf("only"), 0))
    }

    @Test
    fun `readiness reports missing clip_l for Flux Kontext when only clip_g and t5 are present`() {
        val kontextStyle = StylePreset(
            name = "Flux Kontext",
            architecture = DiffusionArch.FLUX_KONTEXT,
            checkpoints = listOf("flux1-dev-kontext_fp8_scaled.safetensors")
        )
        val result = StyleCodec.evaluateReadinessForModels(
            kontextStyle,
            ServerModels(
                diffusionModels = listOf("flux1-dev-kontext_fp8_scaled.safetensors"),
                textEncoders = listOf("clip_g.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
                vaes = listOf("ae.safetensors")
            ),
            emptyList()
        )
        assertEquals(StyleReadinessStatus.MISSING_SUPPORT_MODELS, result.status)
    }
}
