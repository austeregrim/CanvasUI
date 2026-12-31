package org.canvasui.app

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.canvasui.app.backend.ComfyWorkflowBuilder
import org.canvasui.app.backend.MissingModelException
import org.canvasui.app.canvas.CanvasState
import org.canvasui.app.canvas.CanvasTool
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.LoraEntry
import org.canvasui.app.core.model.OutpaintPadding
import org.canvasui.app.core.model.SamplerPreset
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComfyWorkflowBuilderTest {

    private val defaultSampler = SamplerPreset(sampler = "dpmpp_2m", scheduler = "karras", steps = 20, cfg = 7.0f)

    private fun classTypes(graph: kotlinx.serialization.json.JsonObject): Set<String> =
        graph.values.mapNotNull { it.jsonObject["class_type"]?.jsonPrimitive?.content }.toSet()

    @Test
    fun `SD15 generate builds standard CheckpointLoader and EmptyLatentImage`() {
        val models = ServerModels(checkpoints = listOf("dreamshaper_8.safetensors"))
        val style = StylePreset(
            name = "Digital Artwork",
            architecture = DiffusionArch.SD15,
            checkpoints = listOf("dreamshaper_8.safetensors")
        )
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "a lighthouse",
                negativePrompt = "blurry",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                batchSize = 2,
                seed = 123L
            ),
            models = models
        )
        val types = classTypes(graph)
        assertTrue("CheckpointLoaderSimple" in types)
        assertTrue("EmptyLatentImage" in types)
        assertTrue("KSampler" in types)
        assertTrue("VAEDecode" in types)
        assertTrue("SaveImage" in types)
    }

    @Test
    fun `SDXL illustrious applies LoRA, clip skip, and v_prediction`() {
        val models = ServerModels(
            checkpoints = listOf("noobaiXLNAIXL_vPred.safetensors"),
            loras = listOf("detail_enhancer.safetensors")
        )
        val style = StylePreset(
            name = "Anime V-Pred",
            architecture = DiffusionArch.ILLUSTRIOUS_V,
            checkpoints = listOf("noobaiXLNAIXL_vPred.safetensors"),
            loras = listOf(LoraEntry("detail_enhancer.safetensors", strength = 0.8f)),
            clipSkip = 2,
            vPredictionZsnr = true
        )
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "portrait",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024
            ),
            models = models
        )
        val types = classTypes(graph)
        assertTrue("LoraLoader" in types)
        assertTrue("CLIPSetLastLayer" in types)
        assertTrue("ModelSamplingDiscrete" in types)
    }

    @Test
    fun `Flux generate uses UNETLoader, DualCLIPLoader, FluxGuidance, and EmptySD3LatentImage`() {
        val models = ServerModels(
            diffusionModels = listOf("flux1-dev-fp8.safetensors"),
            textEncoders = listOf("clip_l.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
            vaes = listOf("ae.safetensors")
        )
        val style = StylePreset(
            name = "Flux Dev",
            architecture = DiffusionArch.FLUX,
            checkpoints = listOf("flux1-dev-fp8.safetensors"),
            cfgScale = 3.5f
        )
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "alpine valley",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset("euler", "simple", 20, cfg = 1.0f),
                width = 1024,
                height = 1024
            ),
            models = models
        )
        val types = classTypes(graph)
        assertTrue("UNETLoader" in types)
        assertTrue("DualCLIPLoader" in types)
        assertTrue("FluxGuidance" in types)
        assertTrue("EmptySD3LatentImage" in types)
        assertTrue("ConditioningZeroOut" in types)
    }

    @Test
    fun `Refine mode uses LoadImage and VAEEncode with denoise strength`() {
        val models = ServerModels(checkpoints = listOf("dreamshaper_8.safetensors"))
        val style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "sharpen details",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                strength = 0.45f
            ),
            models = models,
            uploadedImageName = "canvas.png"
        )
        val types = classTypes(graph)
        assertTrue("LoadImage" in types)
        assertTrue("VAEEncode" in types)
        val sampler = graph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "KSampler" }.jsonObject
        val denoise = sampler["inputs"]!!.jsonObject["denoise"]!!.jsonPrimitive.content.toFloat()
        assertEquals(0.45f, denoise, 0.001f)
    }

    @Test
    fun `Inpaint uses INPAINT_MaskedFill when Acly nodes exist and VAEEncodeForInpaint otherwise`() {
        val style = StylePreset(name = "SDXL", checkpoints = listOf("juggernautXL.safetensors"))
        val req = GenerationRequest(
            mode = WorkMode.EDIT,
            editSubMode = EditSubMode.INPAINT_REMOVE,
            prompt = "",
            negativePrompt = "",
            style = style,
            samplerPreset = defaultSampler,
            width = 1024,
            height = 1024
        )
        val aclyGraph = ComfyWorkflowBuilder.build(
            req,
            models = ServerModels(
                checkpoints = listOf("juggernautXL.safetensors"),
                availableNodeClasses = setOf("INPAINT_MaskedFill")
            ),
            uploadedImageName = "img.png",
            uploadedMaskName = "mask.png"
        )
        assertTrue("INPAINT_MaskedFill" in classTypes(aclyGraph))

        val vanillaGraph = ComfyWorkflowBuilder.build(
            req,
            models = ServerModels(checkpoints = listOf("juggernautXL.safetensors")),
            uploadedImageName = "img.png",
            uploadedMaskName = "mask.png"
        )
        assertTrue("VAEEncodeForInpaint" in classTypes(vanillaGraph))
    }

    @Test
    fun `Outpaint expand uses ImagePadForOutpaint`() {
        val models = ServerModels(checkpoints = listOf("juggernautXL.safetensors"))
        val style = StylePreset(name = "SDXL", checkpoints = listOf("juggernautXL.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.OUTPAINT_EXPAND,
                prompt = "wide forest",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 1024,
                height = 1024,
                outpaintPadding = OutpaintPadding(left = 128, right = 128)
            ),
            models = models,
            uploadedImageName = "img.png"
        )
        assertTrue("ImagePadForOutpaint" in classTypes(graph))
    }

    @Test
    fun `Instruction edit uses ReferenceLatent when available`() {
        val models = ServerModels(
            diffusionModels = listOf("flux1-dev-kontext_fp8_scaled.safetensors"),
            textEncoders = listOf("clip_l.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
            vaes = listOf("ae.safetensors"),
            availableNodeClasses = setOf("ReferenceLatent")
        )
        val style = StylePreset(
            name = "Flux Kontext",
            checkpoints = listOf("flux1-dev-kontext_fp8_scaled.safetensors")
        )
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.INSTRUCTION_EDIT,
                prompt = "make it winter",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset("euler", "simple", 20, cfg = 1.0f),
                width = 1024,
                height = 1024
            ),
            models = models,
            uploadedImageName = "img.png"
        )
        assertTrue("ReferenceLatent" in classTypes(graph))
    }

    @Test(expected = MissingModelException::class)
    fun `Missing checkpoint throws MissingModelException`() {
        ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "test",
                negativePrompt = "",
                style = StylePreset(name = "Missing", checkpoints = listOf("nonexistent.safetensors")),
                samplerPreset = defaultSampler,
                width = 512,
                height = 512
            ),
            models = ServerModels()
        )
    }

    @Test
    fun `Generate mode with strength below 100 uses LoadImage and VAEEncode with denoise and RepeatLatentBatch for batch`() {
        val models = ServerModels(checkpoints = listOf("dreamshaper_8.safetensors"))
        val style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "painterly sunset",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                strength = 0.65f,
                batchSize = 2
            ),
            models = models,
            uploadedImageName = "canvas.png"
        )
        val types = classTypes(graph)
        assertTrue("LoadImage" in types)
        assertTrue("VAEEncode" in types)
        assertTrue("RepeatLatentBatch" in types)
        val sampler = graph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "KSampler" }.jsonObject
        val denoise = sampler["inputs"]!!.jsonObject["denoise"]!!.jsonPrimitive.content.toFloat()
        assertEquals(0.65f, denoise, 0.001f)
    }

    @Test
    fun `CanvasTool has AI Mark (MASK_BRUSH) as topmost tool`() {
        assertEquals(CanvasTool.MASK_BRUSH, CanvasTool.entries.first())
        assertEquals("AI Mark", CanvasTool.MASK_BRUSH.label)
    }

    @Test
    fun `CanvasState defaults to Pan tool`() {
        assertEquals(CanvasTool.PAN_ZOOM, CanvasState().activeTool)
    }

    @Test
    fun `Flux Kontext selects clip_l even when clip_g appears first in textEncoders`() {
        val models = ServerModels(
            diffusionModels = listOf("flux1-dev-kontext_fp8_scaled.safetensors"),
            textEncoders = listOf("clip_g.safetensors", "clip_l.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
            vaes = listOf("ae.safetensors"),
            availableNodeClasses = setOf("ReferenceLatent")
        )
        val style = StylePreset(
            name = "Flux Kontext",
            architecture = DiffusionArch.FLUX_KONTEXT,
            checkpoints = listOf("flux1-dev-kontext_fp8_scaled.safetensors")
        )
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.INSTRUCTION_EDIT,
                prompt = "make them cartoons",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset("euler", "simple", 20, cfg = 1.0f),
                width = 1024,
                height = 1024
            ),
            models = models,
            uploadedImageName = "img.png"
        )
        val dualClip = graph.values.first {
            it.jsonObject["class_type"]?.jsonPrimitive?.content == "DualCLIPLoader"
        }.jsonObject["inputs"]!!.jsonObject
        assertEquals("clip_l.safetensors", dualClip["clip_name1"]!!.jsonPrimitive.content)
        assertEquals("t5xxl_fp8_e4m3fn.safetensors", dualClip["clip_name2"]!!.jsonPrimitive.content)
    }

    @Test(expected = MissingModelException::class)
    fun `Flux throws MissingModelException when only clip_g and t5 are present without clip_l`() {
        val models = ServerModels(
            diffusionModels = listOf("flux1-dev-fp8.safetensors"),
            textEncoders = listOf("clip_g.safetensors", "t5xxl_fp8_e4m3fn.safetensors"),
            vaes = listOf("ae.safetensors")
        )
        val style = StylePreset(
            name = "Flux Dev",
            architecture = DiffusionArch.FLUX,
            checkpoints = listOf("flux1-dev-fp8.safetensors")
        )
        ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "test",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset("euler", "simple", 20, cfg = 1.0f),
                width = 1024,
                height = 1024
            ),
            models = models
        )
    }
}
