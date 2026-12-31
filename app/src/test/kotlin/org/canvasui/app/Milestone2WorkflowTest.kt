package org.canvasui.app

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.canvasui.app.backend.ComfyWorkflowBuilder
import org.canvasui.app.backend.CustomWorkflowEngine
import org.canvasui.app.backend.MissingModelException
import org.canvasui.app.core.model.ControlLayerConfig
import org.canvasui.app.core.model.ControlMode
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.SamplerPreset
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.UpscaleConfig
import org.canvasui.app.core.model.UpscaleMode
import org.canvasui.app.core.model.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Milestone2WorkflowTest {

    private val defaultSampler = SamplerPreset(sampler = "dpmpp_2m", scheduler = "karras", steps = 20, cfg = 7.0f)

    private fun classTypes(graph: kotlinx.serialization.json.JsonObject): Set<String> =
        graph.values.mapNotNull { it.jsonObject["class_type"]?.jsonPrimitive?.content }.toSet()

    @Test
    fun `ControlNet layer adds ControlNetLoader, preprocessor, and ControlNetApplyAdvanced`() {
        val models = ServerModels(
            checkpoints = listOf("juggernautXL.safetensors"),
            controlNets = listOf("controlnet-depth-sdxl.safetensors"),
            availableNodeClasses = setOf("DepthAnythingV2Preprocessor")
        )
        val ctrl = ControlLayerConfig(
            id = "c1",
            mode = ControlMode.DEPTH,
            strength = 0.75f,
            startPercent = 0f,
            endPercent = 0.8f,
            runPreprocessor = true,
            enabled = true
        )
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "modern living room",
                negativePrompt = "blurry",
                style = StylePreset(name = "SDXL", checkpoints = listOf("juggernautXL.safetensors")),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                controlLayers = listOf(ctrl)
            ),
            models = models,
            uploadedControlImages = mapOf("c1" to "depth_src.png")
        )
        val types = classTypes(graph)
        assertTrue("DepthAnythingV2Preprocessor" in types)
        assertTrue("ControlNetLoader" in types)
        assertTrue("ControlNetApplyAdvanced" in types)
        val applyNode = graph.values
            .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "ControlNetApplyAdvanced" }
            .jsonObject
        assertTrue("vae" in applyNode["inputs"]!!.jsonObject)
    }

    @Test
    fun `ControlNet selection matches model architecture, wires VAE, and configures Union type`() {
        val mixedControlNets = listOf(
            "control_v11p_sd15_canny.safetensors",
            "FLUX.1-dev-ControlNet-Union-Pro-2.0-fp8.safetensors",
            "flux-depth-controlnet-v3.safetensors",
            "noob-sdxl-controlnet-depth_midas-v1-1.fp16.safetensors",
            "xinsir-controlnet-union-sdxl-1.0-promax.safetensors"
        )
        val models = ServerModels(
            checkpoints = listOf(
                "RealVisXL_V5.0_fp16.safetensors",
                "NoobAI-XL-Vpred-v1.0.safetensors",
                "flux1-dev-fp8.safetensors"
            ),
            diffusionModels = listOf("flux-2-klein-4b-fp8.safetensors"),
            textEncoders = listOf("Qwen3-4B-Q4_K_M.gguf"),
            vaes = listOf("flux2-vae.safetensors"),
            controlNets = mixedControlNets,
            availableNodeClasses = setOf("SetUnionControlNetType")
        )
        val depthCtrl = ControlLayerConfig(id = "c1", mode = ControlMode.DEPTH, enabled = true)

        // 1. Standard SDXL picks non-NoobAI SDXL Union ControlNet, wraps with SetUnionControlNetType(depth), wires VAE
        val sdxlGraph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "Winnie the Pooh style",
                negativePrompt = "",
                style = StylePreset(name = "SDXL", architecture = DiffusionArch.SDXL, checkpoints = listOf("RealVisXL_V5.0_fp16.safetensors")),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                strength = 0.75f,
                controlLayers = listOf(depthCtrl)
            ),
            models = models,
            uploadedImageName = "canvas.png",
            uploadedControlImages = mapOf("c1" to "ctrl.png")
        )
        val sdxlLoader = sdxlGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "ControlNetLoader" }.jsonObject
        assertEquals("xinsir-controlnet-union-sdxl-1.0-promax.safetensors", sdxlLoader["inputs"]!!.jsonObject["control_net_name"]!!.jsonPrimitive.content)
        val unionNode = sdxlGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "SetUnionControlNetType" }.jsonObject
        assertEquals("depth", unionNode["inputs"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val sdxlApply = sdxlGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "ControlNetApplyAdvanced" }.jsonObject
        assertTrue("vae" in sdxlApply["inputs"]!!.jsonObject)

        // 2. Illustrious / NoobAI picks noob-sdxl-controlnet-depth
        assertEquals(
            "noob-sdxl-controlnet-depth_midas-v1-1.fp16.safetensors",
            ComfyWorkflowBuilder.pickBestControlNet(DiffusionArch.ILLUSTRIOUS, ControlMode.DEPTH, mixedControlNets)
        )

        // 3. Flux picks flux-depth-controlnet-v3 and wires VAE
        val fluxGraph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "storybook",
                negativePrompt = "",
                style = StylePreset(name = "Flux", architecture = DiffusionArch.FLUX, checkpoints = listOf("flux1-dev-fp8.safetensors")),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                strength = 0.75f,
                controlLayers = listOf(depthCtrl)
            ),
            models = models,
            uploadedImageName = "canvas.png",
            uploadedControlImages = mapOf("c1" to "ctrl.png")
        )
        val fluxLoader = fluxGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "ControlNetLoader" }.jsonObject
        assertEquals("flux-depth-controlnet-v3.safetensors", fluxLoader["inputs"]!!.jsonObject["control_net_name"]!!.jsonPrimitive.content)
        val fluxApply = fluxGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "ControlNetApplyAdvanced" }.jsonObject
        assertTrue("vae" in fluxApply["inputs"]!!.jsonObject)

        // 4. Flux 2 Klein throws MissingModelException cleanly instead of using incompatible ControlNet
        var threwMissing = false
        try {
            ComfyWorkflowBuilder.build(
                request = GenerationRequest(
                    mode = WorkMode.REFINE,
                    prompt = "storybook",
                    negativePrompt = "",
                    style = StylePreset(name = "Flux2", architecture = DiffusionArch.FLUX2_KLEIN_4B, checkpoints = listOf("flux-2-klein-4b-fp8.safetensors")),
                    samplerPreset = defaultSampler,
                    width = 1024,
                    height = 1024,
                    strength = 0.75f,
                    controlLayers = listOf(depthCtrl)
                ),
                models = models,
                uploadedImageName = "canvas.png",
                uploadedControlImages = mapOf("c1" to "ctrl.png")
            )
        } catch (_: MissingModelException) {
            threwMissing = true
        }
        assertTrue(threwMissing)
    }

    @Test
    fun `HEDPreprocessor and LineArtPreprocessor include required kwargs inputs`() {
        val models = ServerModels(
            checkpoints = listOf("zavychromaxl_v80.safetensors"),
            controlNets = listOf("xinsir-controlnet-union-sdxl-1.0-promax.safetensors"),
            availableNodeClasses = setOf("HEDPreprocessor", "LineArtPreprocessor", "SetUnionControlNetType")
        )
        val style = StylePreset(name = "Digital Artwork", checkpoints = listOf("zavychromaxl_v80.safetensors"))

        val hedGraph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "Winnie the Pooh style",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                strength = 0.75f,
                controlLayers = listOf(ControlLayerConfig(id = "c1", mode = ControlMode.SOFT_EDGE, runPreprocessor = true, enabled = true))
            ),
            models = models,
            uploadedImageName = "canvas.png",
            uploadedControlImages = mapOf("c1" to "ctrl.png")
        )
        val hedNode = hedGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "HEDPreprocessor" }.jsonObject
        val hedInputs = hedNode["inputs"]!!.jsonObject
        assertEquals("enable", hedInputs["safe"]!!.jsonPrimitive.content)
        assertEquals("1024", hedInputs["resolution"]!!.jsonPrimitive.content)

        val lineArtGraph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "Winnie the Pooh style",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                strength = 0.75f,
                controlLayers = listOf(ControlLayerConfig(id = "c2", mode = ControlMode.LINE_ART, runPreprocessor = true, enabled = true))
            ),
            models = models,
            uploadedImageName = "canvas.png",
            uploadedControlImages = mapOf("c2" to "ctrl.png")
        )
        val lineNode = lineArtGraph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "LineArtPreprocessor" }.jsonObject
        val lineInputs = lineNode["inputs"]!!.jsonObject
        assertEquals("disable", lineInputs["coarse"]!!.jsonPrimitive.content)
        assertEquals("1024", lineInputs["resolution"]!!.jsonPrimitive.content)
    }

    @Test
    fun `zavychromaxl and pixelwave detect as SDXL while Chroma1-HD detects as CHROMA`() {
        assertEquals(DiffusionArch.SDXL, DiffusionArch.detectFromFilename("zavychromaxl_v80.safetensors"))
        assertEquals(DiffusionArch.SDXL, DiffusionArch.detectFromFilename("ZavyChroma-XL.safetensors"))
        assertEquals(DiffusionArch.SDXL, DiffusionArch.detectFromFilename("pixelwave_11.safetensors"))
        assertEquals(DiffusionArch.CHROMA, DiffusionArch.detectFromFilename("Chroma1-HD.safetensors"))
        assertEquals(DiffusionArch.CHROMA, DiffusionArch.detectFromFilename("chroma-unlocked-v50.safetensors"))
    }

    @Test
    fun `IP-Adapter reference layer adds IPAdapterModelLoader, CLIPVisionLoader, and IPAdapterApply`() {
        val models = ServerModels(
            checkpoints = listOf("juggernautXL.safetensors"),
            ipAdapters = listOf("ip-adapter_sdxl_vit-h.safetensors"),
            clipVisions = listOf("clip-vision_vit-h.safetensors")
        )
        val ctrl = ControlLayerConfig(
            id = "ref1",
            mode = ControlMode.STYLE,
            strength = 0.65f,
            enabled = true
        )
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "forest cottage",
                negativePrompt = "",
                style = StylePreset(name = "SDXL", checkpoints = listOf("juggernautXL.safetensors")),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                controlLayers = listOf(ctrl)
            ),
            models = models,
            uploadedControlImages = mapOf("ref1" to "style_ref.png")
        )
        val types = classTypes(graph)
        assertTrue("IPAdapterModelLoader" in types)
        assertTrue("CLIPVisionLoader" in types)
        assertTrue("IPAdapterApply" in types)
    }

    @Test
    fun `Simple Upscale builds upscaler graph without requiring checkpoint`() {
        val models = ServerModels(upscalers = listOf("2x_RealPLKSR.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.UPSCALE,
                prompt = "",
                negativePrompt = "",
                style = StylePreset(name = "Empty", checkpoints = emptyList()),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                upscaleConfig = UpscaleConfig(mode = UpscaleMode.SIMPLE, factor = 2.0f)
            ),
            models = models,
            uploadedImageName = "canvas.png"
        )
        val types = classTypes(graph)
        assertTrue("UpscaleModelLoader" in types)
        assertTrue("ImageUpscaleWithModel" in types)
        assertTrue("ImageScale" in types)
        assertTrue("SaveImage" in types)
        assertFalse("CheckpointLoaderSimple" in types)
    }

    @Test
    fun `Tiled Refine Upscale uses VAEEncodeTiled, KSampler, and VAEDecodeTiled`() {
        val models = ServerModels(
            checkpoints = listOf("dreamshaper_8.safetensors"),
            upscalers = listOf("2x_RealPLKSR.safetensors")
        )
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.UPSCALE,
                prompt = "sharp textures",
                negativePrompt = "blurry",
                style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors")),
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                upscaleConfig = UpscaleConfig(mode = UpscaleMode.TILED_REFINE, factor = 2.0f, tileSize = 512, denoiseStrength = 0.3f)
            ),
            models = models,
            uploadedImageName = "canvas.png"
        )
        val types = classTypes(graph)
        assertTrue("VAEEncodeTiled" in types)
        assertTrue("KSampler" in types)
        assertTrue("VAEDecodeTiled" in types)
    }

    @Test
    fun `CustomWorkflowEngine rejects UI format JSON cleanly`() {
        val uiJson = """{"last_node_id": 5, "nodes": [{"id": 1, "type": "KSampler"}], "links": []}"""
        val inspection = CustomWorkflowEngine.inspect(uiJson)
        assertFalse(inspection.isValid)
        assertTrue(inspection.error!!.contains("API Format"))
    }

    @Test
    fun `CustomWorkflowEngine inspects and binds prompt, negative, seed, latent, and image`() {
        val apiJson = """
            {
              "1": {"class_type": "CheckpointLoaderSimple", "inputs": {"ckpt_name": "model.safetensors"}},
              "2": {"class_type": "CLIPTextEncode", "inputs": {"text": "old pos", "clip": ["1", 1]}},
              "3": {"class_type": "CLIPTextEncode", "inputs": {"text": "old neg", "clip": ["1", 1]}},
              "4": {"class_type": "EmptyLatentImage", "inputs": {"width": 512, "height": 512, "batch_size": 1}},
              "5": {"class_type": "LoadImage", "inputs": {"image": "old.png"}},
              "6": {"class_type": "KSampler", "inputs": {"model": ["1", 0], "positive": ["2", 0], "negative": ["3", 0], "latent_image": ["4", 0], "seed": 1, "steps": 20, "cfg": 7.0, "denoise": 1.0}}
            }
        """.trimIndent()

        val insp = CustomWorkflowEngine.inspect(apiJson)
        assertTrue(insp.isValid)
        assertEquals("2", insp.detectedPromptNode)
        assertEquals("3", insp.detectedNegativeNode)
        assertEquals("6", insp.detectedSamplerNode)
        assertEquals("4", insp.detectedLatentNode)
        assertEquals("5", insp.detectedImageNode)

        val bound = CustomWorkflowEngine.bindAndBuild(
            workflowJson = apiJson,
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "sunlit castle",
                negativePrompt = "lowres",
                style = StylePreset(name = "Custom", stylePrompt = "", customWorkflowJson = apiJson, samplerSteps = 28, cfgScale = 6.5f),
                samplerPreset = defaultSampler,
                width = 1024,
                height = 768,
                batchSize = 2,
                strength = 0.6f,
                seed = 98765L
            ),
            uploadedImageName = "new_canvas.png"
        )
        assertEquals("sunlit castle", bound["2"]!!.jsonObject["inputs"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("lowres", bound["3"]!!.jsonObject["inputs"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("98765", bound["6"]!!.jsonObject["inputs"]!!.jsonObject["seed"]!!.jsonPrimitive.content)
        assertEquals("1024", bound["4"]!!.jsonObject["inputs"]!!.jsonObject["width"]!!.jsonPrimitive.content)
        assertEquals("768", bound["4"]!!.jsonObject["inputs"]!!.jsonObject["height"]!!.jsonPrimitive.content)
        assertEquals("new_canvas.png", bound["5"]!!.jsonObject["inputs"]!!.jsonObject["image"]!!.jsonPrimitive.content)
    }
}
