package org.canvasui.app.core.model

import kotlinx.serialization.Serializable

/**
 * Full generation settings embedded into exported PNG/JPEG/WebP/ORA images,
 * saved projects, auto-save drafts, and local prompt history.
 */
@Serializable
data class GenerationMetadata(
    val prompt: String = "",
    val negativePrompt: String = "",
    val styleId: String? = null,
    val styleName: String = "",
    val modelFilename: String = "",
    val architecture: String = "",
    val workMode: String = WorkMode.GENERATE.name,
    val editSubMode: String = EditSubMode.INPAINT_FILL.name,
    val strength: Float = 1.0f,
    val seed: Long = 0L,
    val steps: Int = 20,
    val cfgScale: Float = 7.0f,
    val sampler: String = "",
    val scheduler: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val batchSize: Int = 1,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val hasContent: Boolean
        get() = prompt.isNotBlank() || styleName.isNotBlank() || modelFilename.isNotBlank() || seed > 0L

    /**
     * Formats metadata in Automatic1111/CivitAI-compatible `parameters` format so
     * other AI tools can also inspect it.
     */
    fun toA1111Parameters(): String = buildString {
        if (prompt.isNotBlank()) append(prompt.trim())
        if (negativePrompt.isNotBlank()) {
            if (isNotEmpty()) append('\n')
            append("Negative prompt: ")
            append(negativePrompt.trim())
        }
        val kv = buildList {
            if (steps > 0) add("Steps: $steps")
            if (sampler.isNotBlank()) {
                val sLabel = if (scheduler.isNotBlank()) "$sampler $scheduler" else sampler
                add("Sampler: $sLabel")
            }
            add("CFG scale: $cfgScale")
            if (seed > 0L) add("Seed: $seed")
            if (width > 0 && height > 0) add("Size: ${width}x${height}")
            if (modelFilename.isNotBlank()) add("Model: $modelFilename")
            if (strength < 0.995f) add("Denoising strength: ${"%.2f".format(strength)}")
            if (styleName.isNotBlank()) add("Style: $styleName")
            if (workMode.isNotBlank()) add("Mode: $workMode")
        }
        if (kv.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append(kv.joinToString(", "))
        }
    }
}
