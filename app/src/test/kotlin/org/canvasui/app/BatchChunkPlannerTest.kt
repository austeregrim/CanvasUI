package org.canvasui.app

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.canvasui.app.backend.ComfyWorkflowBuilder
import org.canvasui.app.core.model.BatchChunkPlanner
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.SamplerPreset
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchChunkPlannerTest {

    private val defaultSampler = SamplerPreset(
        sampler = "euler",
        scheduler = "normal",
        steps = 20,
        cfg = 7.0f
    )

    @Test
    fun maxGpuBatchSizeScalesByResolutionAndMode() {
        assertEquals(8, BatchChunkPlanner.maxGpuBatchSize(512, 512, WorkMode.GENERATE))
        assertEquals(6, BatchChunkPlanner.maxGpuBatchSize(768, 768, WorkMode.GENERATE))
        assertEquals(4, BatchChunkPlanner.maxGpuBatchSize(1024, 1024, WorkMode.GENERATE))
        assertEquals(2, BatchChunkPlanner.maxGpuBatchSize(1536, 1024, WorkMode.GENERATE))
        assertEquals(1, BatchChunkPlanner.maxGpuBatchSize(2048, 2048, WorkMode.GENERATE))
        assertEquals(1, BatchChunkPlanner.maxGpuBatchSize(512, 512, WorkMode.UPSCALE))
    }

    @Test
    fun planSplitsExactCountsWithDistinctPositiveSeeds() {
        val cases = listOf(0 to 1, 1 to 1, 4 to 4, 10 to 10, 20 to 20, 64 to 64, 100 to 64)
        for ((requested, expectedTotal) in cases) {
            val plan = BatchChunkPlanner.plan(
                totalImages = requested,
                width = 1024,
                height = 1024,
                mode = WorkMode.GENERATE,
                baseSeed = 42L
            )
            assertEquals(expectedTotal, plan.totalImages)
            assertEquals(expectedTotal, plan.chunks.sumOf { it.count })
            val seeds = plan.chunks.map { it.seed }
            assertEquals(seeds.size, seeds.toSet().size)
            assertTrue(seeds.all { it > 0L })
        }
    }

    @Test
    fun summaryLabelFormatsUniformAndMixedChunksClearly() {
        assertEquals("1 image", BatchChunkPlanner.plan(1, 1024, 1024, WorkMode.GENERATE, 1L).summaryLabel())
        assertEquals("4 images", BatchChunkPlanner.plan(4, 1024, 1024, WorkMode.GENERATE, 1L).summaryLabel())
        assertEquals("16 images (4×4 GPU)", BatchChunkPlanner.plan(16, 1024, 1024, WorkMode.GENERATE, 1L).summaryLabel())
        assertEquals("10 images (3 GPU runs)", BatchChunkPlanner.plan(10, 1024, 1024, WorkMode.GENERATE, 1L).summaryLabel())
    }

    @Test
    fun txt2ImgSupportsBatchSize8OnSmallCanvas() {
        val models = ServerModels(checkpoints = listOf("dreamshaper_8.safetensors"))
        val style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors"))
        val graph = ComfyWorkflowBuilder.build(
            GenerationRequest(
                mode = WorkMode.GENERATE,
                prompt = "forest",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                batchSize = 8,
                seed = 7L
            ),
            models = models
        )
        val latent = graph.values.first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "EmptyLatentImage" }.jsonObject
        val batch = latent["inputs"]!!.jsonObject["batch_size"]!!.jsonPrimitive.content.toInt()
        assertEquals(8, batch)
    }

    @Test
    fun refineInpaintOutpaintAndInstructionEditEmitRepeatLatentBatch8() {
        val models = ServerModels(checkpoints = listOf("dreamshaper_8.safetensors"))
        val style = StylePreset(name = "SD15", checkpoints = listOf("dreamshaper_8.safetensors"))

        val requests = listOf(
            GenerationRequest(
                mode = WorkMode.REFINE,
                prompt = "refine",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                strength = 0.6f,
                batchSize = 8
            ),
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.INPAINT_FILL,
                prompt = "inpaint",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                strength = 0.8f,
                batchSize = 8
            ),
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.OUTPAINT_EXPAND,
                prompt = "outpaint",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                batchSize = 8
            ),
            GenerationRequest(
                mode = WorkMode.EDIT,
                editSubMode = EditSubMode.INSTRUCTION_EDIT,
                prompt = "make it sunny",
                negativePrompt = "",
                style = style,
                samplerPreset = defaultSampler,
                width = 512,
                height = 512,
                strength = 0.7f,
                batchSize = 8
            )
        )

        for (req in requests) {
            val graph = ComfyWorkflowBuilder.build(
                request = req,
                models = models,
                uploadedImageName = "canvas.png",
                uploadedMaskName = "mask.png"
            )
            val repeatNode = graph.values
                .first { it.jsonObject["class_type"]?.jsonPrimitive?.content == "RepeatLatentBatch" }
                .jsonObject
            val amount = repeatNode["inputs"]!!.jsonObject["amount"]!!.jsonPrimitive.content.toInt()
            assertEquals("Mode ${req.mode}/${req.editSubMode}", 8, amount)
        }
    }
}
