package org.canvasui.app.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class LoraEntry(
    val name: String,
    val strength: Float = 1.0f,
    val enabled: Boolean = true
)

/**
 * Compatible with Krita AI Diffusion v1 and v2 style JSON format.
 */
@Serializable
data class StylePreset(
    val name: String = "Default Style",
    val version: Int = 2,
    val architecture: DiffusionArch = DiffusionArch.AUTO,
    val checkpoints: List<String> = emptyList(),
    val loras: List<LoraEntry> = emptyList(),
    @SerialName("style_prompt")
    val stylePrompt: String = "best quality, highres",
    @SerialName("negative_prompt")
    val negativePrompt: String = "bad quality, low resolution, blurry",
    val vae: String = "Checkpoint Default",
    @SerialName("clip_skip")
    val clipSkip: Int = 0,
    @SerialName("v_prediction_zsnr")
    val vPredictionZsnr: Boolean = false,
    @SerialName("rescale_cfg")
    val rescaleCfg: Float = 0.7f,
    @SerialName("self_attention_guidance")
    val selfAttentionGuidance: Boolean = false,
    @SerialName("preferred_resolution")
    val preferredResolution: Int = 0,
    val sampler: String = "Default - DPM++ 2M",
    @SerialName("sampler_steps")
    val samplerSteps: Int = 20,
    @SerialName("cfg_scale")
    val cfgScale: Float = 7.0f,
    @SerialName("live_sampler")
    val liveSampler: String = "Realtime - Hyper",
    @SerialName("live_sampler_steps")
    val liveSamplerSteps: Int = 6,
    @SerialName("live_cfg_scale")
    val liveCfgScale: Float = 1.8f,
    @SerialName("custom_workflow_json")
    val customWorkflowJson: String? = null,
    @Transient
    val id: String = "",
    @Transient
    val fileName: String = "",
    @Transient
    val isBuiltIn: Boolean = false
) {
    val isCustomWorkflow: Boolean
        get() = !customWorkflowJson.isNullOrBlank()
    /**
     * Resolves the effective architecture from the style setting or first checkpoint name.
     */
    fun resolvedArchitecture(matchedCheckpoint: String? = null): DiffusionArch {
        if (architecture != DiffusionArch.AUTO) return architecture
        val hint = matchedCheckpoint ?: checkpoints.firstOrNull().orEmpty()
        if (hint.isBlank()) return DiffusionArch.SD15
        return DiffusionArch.detectFromFilename(hint)
    }

    /**
     * Wraps or appends the user's prompt with this style's `style_prompt` template.
     * Supports Krita AI Diffusion's `{prompt}` placeholder.
     */
    fun applyPrompt(userPrompt: String): String {
        val user = userPrompt.trim()
        val template = stylePrompt.trim()
        return when {
            template.isEmpty() -> user
            "{prompt}" in template -> template.replace("{prompt}", user).trim().trim(',').trim()
            user.isEmpty() -> template
            else -> "$user, $template"
        }
    }

    /** Returns a working resolution (multiple of 8) appropriate for the style's architecture. */
    fun effectiveResolution(matchedCheckpoint: String? = null): Int {
        if (preferredResolution > 0) return preferredResolution
        return resolvedArchitecture(matchedCheckpoint).preferredRes
    }

    companion object {
        const val DEFAULT_VAE = "Checkpoint Default"
    }
}

@Serializable
data class SamplerPreset(
    val sampler: String = "dpmpp_2m",
    val scheduler: String = "karras",
    val steps: Int = 20,
    @SerialName("minimum_steps")
    val minimumSteps: Int = 4,
    val cfg: Float = 7.0f,
    val lora: String? = null,
    val hidden: Boolean = false,
    @SerialName("fixed_step_count")
    val fixedStepCount: Boolean = false
)
