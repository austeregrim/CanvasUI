package org.canvasui.app

import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.canvasui.app.backend.ComfyApiClient
import org.canvasui.app.backend.ComfyWorkflowBuilder
import org.canvasui.app.backend.MissingModelException
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.ModeQuickAction
import org.canvasui.app.core.model.ModelGuidance
import org.canvasui.app.core.model.SamplerPreset
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.StyleReadinessStatus
import org.canvasui.app.core.model.UpscaleMode
import org.canvasui.app.core.model.WorkMode
import org.canvasui.app.data.StyleCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelGuidanceAndWorkflowFixesTest {

    @Test
    fun inpaintMaskedFillIncludesRequiredFalloffInput() {
        val models = ServerModels(
            checkpoints = listOf("dreamshaper_8.safetensors"),
            availableNodeClasses = setOf("INPAINT_MaskedFill")
        )
        val style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.INPAINT_FILL,
                prompt = "replace background",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset(sampler = "euler", scheduler = "normal", steps = 20, cfg = 7.0f),
                width = 512,
                height = 512,
                strength = 0.8f
            ),
            models = models,
            uploadedImageName = "canvas.png",
            uploadedMaskName = "mask.png"
        )
        val fillNode = graph.values
            .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "INPAINT_MaskedFill" }
            .jsonObject
        val inputs = fillNode["inputs"]!!.jsonObject
        assertTrue("image" in inputs)
        assertTrue("mask" in inputs)
        assertTrue("fill" in inputs)
        assertEquals(0, inputs["falloff"]!!.jsonPrimitive.int)
    }

    @Test
    fun resolveSchedulerMapsSyntheticKritaNamesAndRespectsServerList() {
        val serverModels = ServerModels(
            availableSchedulers = listOf("simple", "sgm_uniform", "karras", "exponential", "beta", "normal")
        )
        assertEquals("simple", ComfyWorkflowBuilder.resolveScheduler("flux2", serverModels))
        assertEquals("simple", ComfyWorkflowBuilder.resolveScheduler("qwen21_turbo", serverModels))
        assertEquals("simple", ComfyWorkflowBuilder.resolveScheduler("gits", serverModels))
        assertEquals("karras", ComfyWorkflowBuilder.resolveScheduler("karras", serverModels))
        assertEquals("simple", ComfyWorkflowBuilder.resolveScheduler("unknown_custom", serverModels))

        // Even with empty server list, synthetic names still map safely
        assertEquals("simple", ComfyWorkflowBuilder.resolveScheduler("flux2", ServerModels()))
        assertEquals("karras", ComfyWorkflowBuilder.resolveScheduler("karras", ServerModels()))
    }

    @Test
    fun flux2EulerWorkflowNeverEmitsFlux2Scheduler() {
        val models = ServerModels(
            diffusionModels = listOf("flux-2-klein-4b-fp8.safetensors"),
            textEncoders = listOf("qwen_3_4b.safetensors"),
            vaes = listOf("flux2-vae.safetensors"),
            availableSamplers = listOf("euler", "dpmpp_2m"),
            availableSchedulers = listOf("simple", "normal", "karras", "beta")
        )
        val style = StylePreset(
            name = "General Editing",
            architecture = DiffusionArch.AUTO,
            checkpoints = listOf("flux-2-klein-4b-fp8.safetensors"),
            sampler = "Flux 2 - Euler",
            samplerSteps = 4,
            cfgScale = 1.0f
        )
        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "turn into realistic photo",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset(sampler = "euler", scheduler = "flux2", steps = 4, cfg = 1.0f),
                width = 1024,
                height = 1024,
                strength = 0.7f
            ),
            models = models,
            uploadedImageName = "canvas.png"
        )
        val sampler = graph.values
            .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "KSampler" }
            .jsonObject
        val scheduler = sampler["inputs"]!!.jsonObject["scheduler"]!!.jsonPrimitive.content
        assertEquals("simple", scheduler)
    }

    @Test
    fun parseObjectInfoModelsExtractsKSamplerSamplersAndSchedulers() {
        val json = """
            {
              "KSampler": {
                "input": {
                  "required": {
                    "sampler_name": [["euler", "dpmpp_2m"]],
                    "scheduler": [["simple", "karras", "normal"]]
                  }
                }
              }
            }
        """.trimIndent()
        val models = ComfyApiClient().parseObjectInfoModels(json)
        assertEquals(listOf("euler", "dpmpp_2m"), models.availableSamplers)
        assertEquals(listOf("simple", "karras", "normal"), models.availableSchedulers)
    }

    @Test
    fun modelGuidanceReturnsActionableHintsForEditAndRefine() {
        // Edit model in Inpaint without mask -> suggests Instruction Edit
        val editNoMask = ModelGuidance.modeHint(
            workMode = WorkMode.EDIT,
            editSubMode = EditSubMode.INPAINT_FILL,
            upscaleMode = UpscaleMode.TILED_REFINE,
            arch = DiffusionArch.FLUX2_KLEIN_4B,
            hasActiveMask = false
        )
        assertTrue(editNoMask.isWarning)
        assertEquals(ModeQuickAction.SWITCH_TO_INSTRUCTION_EDIT, editNoMask.quickAction)

        // Standard SDXL in Instruction Edit -> suggests Refine
        val sdxlInstruction = ModelGuidance.modeHint(
            workMode = WorkMode.EDIT,
            editSubMode = EditSubMode.INSTRUCTION_EDIT,
            upscaleMode = UpscaleMode.TILED_REFINE,
            arch = DiffusionArch.SDXL,
            hasActiveMask = false
        )
        assertTrue(sdxlInstruction.isWarning)
        assertEquals(ModeQuickAction.SWITCH_TO_REFINE, sdxlInstruction.quickAction)

        // Mask ready -> no warning
        val withMask = ModelGuidance.modeHint(
            workMode = WorkMode.EDIT,
            editSubMode = EditSubMode.INPAINT_FILL,
            upscaleMode = UpscaleMode.TILED_REFINE,
            arch = DiffusionArch.SDXL,
            hasActiveMask = true
        )
        assertFalse(withMask.isWarning)
        assertEquals(ModeQuickAction.NONE, withMask.quickAction)
    }

    @Test
    fun flux2SelectsFlux2VaeOverAeAndUsesClipLoaderGgufAndFlux2Latent() {
        val models = ServerModels(
            diffusionModels = listOf("flux-2-klein-4b-fp8.safetensors"),
            textEncoders = listOf("Qwen3-4B-Q4_K_M.gguf"),
            vaes = listOf("ae.safetensors", "flux2-vae.safetensors"),
            availableSchedulers = listOf("simple", "normal")
        )
        val style = StylePreset(
            name = "General Editing",
            checkpoints = listOf("flux-2-klein-4b-fp8.safetensors"),
            sampler = "Flux 2 - Euler",
            samplerSteps = 4,
            cfgScale = 1.0f
        )

        val graph = ComfyWorkflowBuilder.build(
            request = GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "realistic photo",
                negativePrompt = "",
                style = style,
                samplerPreset = SamplerPreset(sampler = "euler", scheduler = "flux2", steps = 4, cfg = 1.0f),
                width = 1024,
                height = 1024,
                strength = 1.0f
            ),
            models = models
        )

        val vaeNode = graph.values
            .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "VAELoader" }
            .jsonObject
        assertEquals("flux2-vae.safetensors", vaeNode["inputs"]!!.jsonObject["vae_name"]!!.jsonPrimitive.content)

        val clipNode = graph.values
            .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "CLIPLoaderGGUF" }
            .jsonObject
        assertEquals("Qwen3-4B-Q4_K_M.gguf", clipNode["inputs"]!!.jsonObject["clip_name"]!!.jsonPrimitive.content)

        assertTrue(graph.values.any { it.jsonObject["class_type"]?.jsonPrimitive?.content == "EmptyFlux2LatentImage" })
    }

    @Test
    fun flux2RejectsMissingFlux2VaeInsteadOfUsingAe() {
        val models = ServerModels(
            diffusionModels = listOf("flux-2-klein-4b-fp8.safetensors"),
            textEncoders = listOf("Qwen3-4B-Q4_K_M.gguf"),
            vaes = listOf("ae.safetensors")
        )
        val style = StylePreset(
            name = "General Editing",
            checkpoints = listOf("flux-2-klein-4b-fp8.safetensors")
        )
        val thrown = try {
            ComfyWorkflowBuilder.build(
                request = GenerationRequest(
                    mode = WorkMode.EDIT,
                    editSubMode = EditSubMode.INSTRUCTION_EDIT,
                    prompt = "turn into photo",
                    negativePrompt = "",
                    style = style,
                    samplerPreset = SamplerPreset(sampler = "euler", scheduler = "simple", steps = 4, cfg = 1.0f),
                    width = 1024,
                    height = 1024
                ),
                models = models,
                uploadedImageName = "canvas.png"
            )
            null
        } catch (e: MissingModelException) {
            e
        }
        assertTrue(thrown != null)
        assertTrue(thrown!!.missingFiles.contains("flux2-vae.safetensors"))

        val readinessMissing = StyleCodec.evaluateReadinessForModels(style, models, emptyList())
        assertEquals(StyleReadinessStatus.MISSING_SUPPORT_MODELS, readinessMissing.status)
        assertTrue(readinessMissing.missingFiles.any { it.filename == "flux2-vae.safetensors" })

        val readyModels = models.copy(vaes = listOf("ae.safetensors", "flux2-vae.safetensors"))
        val readinessOk = StyleCodec.evaluateReadinessForModels(style, readyModels, emptyList())
        assertEquals(StyleReadinessStatus.READY, readinessOk.status)
    }

    @Test
    fun qwenEditReadinessResolvesDirectDownloadUrl() {
        val style = StylePreset(
            name = "Qwen Edit",
            architecture = DiffusionArch.AUTO,
            checkpoints = listOf(
                "qwen_image_edit_2511_fp8.safetensors",
                "qwen_image_edit_2511_fp8mixed.safetensors"
            )
        )
        val readiness = StyleCodec.evaluateReadinessForModels(style, ServerModels(), emptyList())
        assertEquals(StyleReadinessStatus.MISSING_CHECKPOINT, readiness.status)
        assertTrue(readiness.missingFiles.isNotEmpty())
        val spec = readiness.missingFiles.first()
        assertEquals("qwen_image_edit_2511_fp8mixed.safetensors", spec.filename)
        assertFalse(spec.isEstimated)
        assertTrue(spec.url.startsWith("https://huggingface.co/"))
    }

    @Test
    fun pickBestClipAndVaeMatchExactArchitectures() {
        val allVaes = listOf(
            "ae.safetensors",
            "flux2-vae.safetensors",
            "qwen_image_vae.safetensors",
            "qwen_image_2.1_vae_bf16.safetensors",
            "moss_image_vae_bf16.safetensors"
        )
        val allClips = listOf(
            "Qwen3-4B-Q4_K_M.gguf",
            "qwen3vl_4b_int8_convrot.safetensors",
            "qwen_2.5_vl_7b_fp8_scaled.safetensors",
            "qwen3vl_8b_int8_convrot.safetensors",
            "ministral-3-3b.safetensors",
            "qwen3.5_9b_moss_image_sft_w4a8_gptq.safetensors",
            "anima_baseV10_txt.safetensors"
        )

        // ERNIE -> flux2-vae + ministral
        assertEquals("flux2-vae.safetensors", ComfyWorkflowBuilder.pickBestVae(DiffusionArch.ERNIE, allVaes))
        assertEquals("ministral-3-3b.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.ERNIE, allClips))

        // MOSS -> moss vae + moss text encoder
        assertEquals("moss_image_vae_bf16.safetensors", ComfyWorkflowBuilder.pickBestVae(DiffusionArch.MOSS, allVaes))
        assertEquals("qwen3.5_9b_moss_image_sft_w4a8_gptq.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.MOSS, allClips))

        // QWEN / QWEN_EDIT -> qwen_image_vae + qwen_2.5_vl_7b
        assertEquals("qwen_image_vae.safetensors", ComfyWorkflowBuilder.pickBestVae(DiffusionArch.QWEN, allVaes))
        assertEquals("qwen_2.5_vl_7b_fp8_scaled.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.QWEN, allClips))
        assertEquals("qwen_2.5_vl_7b_fp8_scaled.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.QWEN_EDIT_PLUS, allClips))

        // QWEN2 -> qwen_image_2.1_vae + qwen3vl_8b
        assertEquals("qwen_image_2.1_vae_bf16.safetensors", ComfyWorkflowBuilder.pickBestVae(DiffusionArch.QWEN2, allVaes))
        assertEquals("qwen3vl_8b_int8_convrot.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.QWEN2, allClips))

        // ANIMA -> anima_baseV10_txt
        assertEquals("anima_baseV10_txt.safetensors", ComfyWorkflowBuilder.pickBestSingleClip(DiffusionArch.ANIMA, allClips))
    }
}
