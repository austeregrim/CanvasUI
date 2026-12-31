package org.canvasui.app.core.model

import kotlinx.serialization.Serializable

enum class WorkMode(val label: String) {
    GENERATE("Generate"),
    REFINE("Refine"),
    EDIT("Edit"),
    UPSCALE("Upscale")
}

enum class UpscaleMode(val label: String) {
    SIMPLE("Simple (Fast)"),
    TILED_REFINE("Tiled Refine (AI)")
}

@Serializable
data class UpscaleConfig(
    val mode: UpscaleMode = UpscaleMode.TILED_REFINE,
    val factor: Float = 2.0f,
    val upscalerModel: String = "",
    val tileSize: Int = 512,
    val denoiseStrength: Float = 0.35f
)

enum class EditSubMode(val label: String, val hint: String) {
    INPAINT_FILL("Inpaint / Fill", "Regenerate inside the painted mask"),
    INPAINT_REMOVE("Remove Object", "Erase & seamlessly fill the masked area"),
    OUTPAINT_EXPAND("Expand Canvas", "Extend borders outward"),
    INSTRUCTION_EDIT("Instruction Edit", "Edit whole image by text (Kontext / Qwen Edit)")
}

@Serializable
data class OutpaintPadding(
    val left: Int = 128,
    val top: Int = 0,
    val right: Int = 128,
    val bottom: Int = 0,
    val feathering: Int = 40
) {
    val hasPadding: Boolean get() = left > 0 || top > 0 || right > 0 || bottom > 0
}

data class GenerationRequest(
    val mode: WorkMode,
    val editSubMode: EditSubMode = EditSubMode.INPAINT_FILL,
    val prompt: String,
    val negativePrompt: String,
    val style: StylePreset,
    val samplerPreset: SamplerPreset,
    val width: Int,
    val height: Int,
    val strength: Float = 0.7f,
    val batchSize: Int = 1,
    val seed: Long = 0L,
    val outpaintPadding: OutpaintPadding = OutpaintPadding(),
    val inputImageBytes: ByteArray? = null,
    val maskImageBytes: ByteArray? = null,
    val maskGrowPx: Int = 8,
    val maskFeatherPx: Int = 16,
    val controlLayers: List<ControlLayerConfig> = emptyList(),
    val upscaleConfig: UpscaleConfig = UpscaleConfig()
)

enum class JobStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class GenerationJob(
    val localId: String,
    val promptId: String? = null,
    val mode: WorkMode,
    val prompt: String,
    val styleName: String,
    val seed: Long,
    val status: JobStatus = JobStatus.QUEUED,
    val progress: Float = 0f,
    val currentNode: String = "",
    val errorMessage: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val completedImages: Int = 0,
    val totalImages: Int = 1,
    val currentChunkIndex: Int = 1,
    val totalChunks: Int = 1
)

data class GeneratedImageResult(
    val id: String,
    val jobId: String,
    val imageBytes: ByteArray,
    val seed: Long,
    val prompt: String,
    val styleName: String,
    val mode: WorkMode,
    val isOutpaint: Boolean = false,
    val isResizedResult: Boolean = isOutpaint,
    val createdAtMs: Long = System.currentTimeMillis(),
    val metadata: GenerationMetadata? = null
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is GeneratedImageResult && id == other.id)

    override fun hashCode(): Int = id.hashCode()
}
