package org.canvasui.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ModelFileSpec(
    val id: String? = null,
    val path: String = "",
    val url: String = "",
    val sha256: String? = null
) {
    val filename: String
        get() = path.substringAfterLast('/')

    val folder: String
        get() = path.substringBeforeLast('/').removePrefix("models/")
}

@Serializable
data class ModelCatalogEntry(
    val name: String = "",
    val id: List<String> = emptyList(),
    val files: List<ModelFileSpec> = emptyList(),
    val alternatives: List<String> = emptyList()
)

data class ModelDownloadSpec(
    val name: String,
    val filename: String,
    val type: String,       // "checkpoint", "diffusion_model", "lora", "vae", "clip", "controlnet", "upscale"
    val base: String,       // e.g. "SDXL", "SD1.5", "Flux", "other"
    val savePath: String,   // relative inside ComfyUI/models/, e.g. "checkpoints"
    val url: String,
    val isEstimated: Boolean = false
) {
    val targetRelativePath: String
        get() = "models/$savePath/$filename"
}

data class RequiredCustomNode(
    val name: String,
    val folder: String,
    val url: String,
    val requiredNodes: List<String>,
    val isOptional: Boolean = false,
    val description: String = ""
)

object ModelCatalog {
    /**
     * Required and optional custom nodes matching Acly's `krita-ai-diffusion/backend/resources.py`.
     */
    val knownCustomNodes: List<RequiredCustomNode> = listOf(
        RequiredCustomNode(
            name = "External Tooling Nodes",
            folder = "comfyui-tooling-nodes",
            url = "https://github.com/Acly/comfyui-tooling-nodes",
            requiredNodes = listOf("ETN_LoadImageCache", "ETN_SaveImageCache"),
            isOptional = false,
            description = "Acly's image caching, translation, and utility nodes."
        ),
        RequiredCustomNode(
            name = "Inpaint Nodes",
            folder = "comfyui-inpaint-nodes",
            url = "https://github.com/Acly/comfyui-inpaint-nodes",
            requiredNodes = listOf("INPAINT_LoadFooocusInpaint", "INPAINT_MaskedFill", "INPAINT_ShrinkMask"),
            isOptional = false,
            description = "High-quality Fooocus inpaint patching & mask helpers by Acly."
        ),
        RequiredCustomNode(
            name = "ControlNet Preprocessors",
            folder = "comfyui_controlnet_aux",
            url = "https://github.com/Fannovel16/comfyui_controlnet_aux",
            requiredNodes = listOf("InpaintPreprocessor", "DepthAnythingV2Preprocessor"),
            isOptional = true,
            description = "Depth, line art, scribble, and pose preprocessors (Milestone 2)."
        ),
        RequiredCustomNode(
            name = "IP-Adapter Plus",
            folder = "ComfyUI_IPAdapter_plus",
            url = "https://github.com/cubiq/ComfyUI_IPAdapter_plus",
            requiredNodes = listOf("IPAdapterModelLoader", "IPAdapter"),
            isOptional = true,
            description = "Style and reference image transfer (Milestone 2)."
        ),
        RequiredCustomNode(
            name = "GGUF Loader",
            folder = "ComfyUI-GGUF",
            url = "https://github.com/city96/ComfyUI-GGUF",
            requiredNodes = listOf("UnetLoaderGGUF", "DualCLIPLoaderGGUF"),
            isOptional = true,
            description = "Load quantized .gguf diffusion models (e.g. Flux 2 Klein GGUF)."
        )
    )

    private val curatedCheckpoints: List<ModelDownloadSpec> = listOf(
        ModelDownloadSpec(
            name = "DreamShaper 8 (SD 1.5)",
            filename = "dreamshaper_8.safetensors",
            type = "checkpoint",
            base = "SD1.5",
            savePath = "checkpoints",
            url = "https://huggingface.co/Lykon/DreamShaper/resolve/main/DreamShaper_8_pruned.safetensors"
        ),
        ModelDownloadSpec(
            name = "Realistic Vision V5.1 (SD 1.5)",
            filename = "realisticVisionV51_v51VAE.safetensors",
            type = "checkpoint",
            base = "SD1.5",
            savePath = "checkpoints",
            url = "https://huggingface.co/SG161222/Realistic_Vision_V5.1_noVAE/resolve/main/Realistic_Vision_V5.1_fp16-no-ema.safetensors"
        ),
        ModelDownloadSpec(
            name = "Juggernaut XL v9 (SDXL)",
            filename = "juggernautXL_v9Rdphoto2Lightning.safetensors",
            type = "checkpoint",
            base = "SDXL",
            savePath = "checkpoints",
            url = "https://huggingface.co/RunDiffusion/Juggernaut-XL-v9/resolve/main/Juggernaut-XL_v9_RunDiffusionPhoto_v2.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux.1 Dev FP8",
            filename = "flux1-dev-fp8.safetensors",
            type = "diffusion_model",
            base = "Flux",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/flux1-dev/resolve/main/flux1-dev-fp8.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux.1 Schnell FP8",
            filename = "flux1-schnell-fp8.safetensors",
            type = "diffusion_model",
            base = "Flux",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/flux1-schnell/resolve/main/flux1-schnell-fp8.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux.1 Kontext Dev FP8",
            filename = "flux1-dev-kontext_fp8_scaled.safetensors",
            type = "diffusion_model",
            base = "Flux",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/flux1-kontext-dev_ComfyUI/resolve/main/split_files/diffusion_models/flux1-dev-kontext_fp8_scaled.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux 2 Klein 4B FP8",
            filename = "flux-2-klein-4b-fp8.safetensors",
            type = "diffusion_model",
            base = "Flux",
            savePath = "diffusion_models",
            url = "https://huggingface.co/black-forest-labs/FLUX.2-klein-4B/resolve/main/flux-2-klein-4b.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen Image Edit 2511 FP8",
            filename = "qwen_image_edit_2511_fp8mixed.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image-Edit_ComfyUI/resolve/main/split_files/diffusion_models/qwen_image_edit_2511_fp8mixed.safetensors"
        ),
        ModelDownloadSpec(
            name = "T5-XXL FP8 Text Encoder",
            filename = "t5xxl_fp8_e4m3fn.safetensors",
            type = "clip",
            base = "Flux",
            savePath = "text_encoders",
            url = "https://huggingface.co/comfyanonymous/flux_text_encoders/resolve/main/t5xxl_fp8_e4m3fn.safetensors"
        ),
        ModelDownloadSpec(
            name = "CLIP-L Text Encoder",
            filename = "clip_l.safetensors",
            type = "clip",
            base = "Flux",
            savePath = "text_encoders",
            url = "https://huggingface.co/comfyanonymous/flux_text_encoders/resolve/main/clip_l.safetensors"
        ),
        ModelDownloadSpec(
            name = "Chroma1-HD",
            filename = "Chroma1-HD.safetensors",
            type = "diffusion_model",
            base = "Flux",
            savePath = "diffusion_models",
            url = "https://huggingface.co/lodestones/Chroma1-HD/resolve/main/Chroma1-HD.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux VAE (ae.safetensors)",
            filename = "ae.safetensors",
            type = "vae",
            base = "Flux",
            savePath = "vae",
            url = "https://huggingface.co/Comfy-Org/Lumina_Image_2.0_Repackaged/resolve/main/split_files/vae/ae.safetensors"
        ),
        ModelDownloadSpec(
            name = "Flux 2 VAE (flux2-vae.safetensors)",
            filename = "flux2-vae.safetensors",
            type = "vae",
            base = "Flux",
            savePath = "vae",
            url = "https://huggingface.co/Comfy-Org/vae-text-encorder-for-flux-klein-4b/resolve/main/split_files/vae/flux2-vae.safetensors"
        ),
        ModelDownloadSpec(
            name = "2x DF2K Redux RealPLKSR FP16",
            filename = "2x_DF2K_Redux_RealPLKSRLayerNorm_450k_fp16.safetensors",
            type = "upscale",
            base = "other",
            savePath = "upscale_models",
            url = "https://huggingface.co/Acly/PLKSR/resolve/main/2x_DF2K_Redux_RealPLKSRLayerNorm_450k_fp16.safetensors"
        ),
        ModelDownloadSpec(
            name = "4x DF2K Redux RealPLKSR FP16",
            filename = "4x_DF2K_Redux_RealPLKSRLayerNorm_50k_fp16.safetensors",
            type = "upscale",
            base = "other",
            savePath = "upscale_models",
            url = "https://huggingface.co/Acly/PLKSR/resolve/main/4x_DF2K_Redux_RealPLKSRLayerNorm_50k_fp16.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen Image 2.1 VAE (BF16)",
            filename = "qwen_image_2.1_vae_bf16.safetensors",
            type = "vae",
            base = "other",
            savePath = "vae",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image-2.1/resolve/main/vae/qwen_image_2.1_vae_bf16.safetensors"
        ),
        ModelDownloadSpec(
            name = "MOSS Image VAE (BF16)",
            filename = "moss_image_vae_bf16.safetensors",
            type = "vae",
            base = "other",
            savePath = "vae",
            url = "https://huggingface.co/nif0/MOSS-Image-SFT-ComfyUI/resolve/main/vae/moss_image_vae_bf16.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen3-VL 4B INT8 (Krea 2 / Kroma)",
            filename = "qwen3vl_4b_int8_convrot.safetensors",
            type = "clip",
            base = "other",
            savePath = "text_encoders",
            url = "https://huggingface.co/Comfy-Org/Krea-2/resolve/main/text_encoders/qwen3vl_4b_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen 2.5 VL 7B FP8 (Qwen / Qwen Edit)",
            filename = "qwen_2.5_vl_7b_fp8_scaled.safetensors",
            type = "clip",
            base = "other",
            savePath = "text_encoders",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image_ComfyUI/resolve/main/split_files/text_encoders/qwen_2.5_vl_7b_fp8_scaled.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen3-VL 8B INT8 (Qwen 2.1 / Turbo)",
            filename = "qwen3vl_8b_int8_convrot.safetensors",
            type = "clip",
            base = "other",
            savePath = "text_encoders",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image-2.1/resolve/main/text_encoders/qwen3vl_8b_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Ministral 3 3B (ERNIE Image / Turbo)",
            filename = "ministral-3-3b.safetensors",
            type = "clip",
            base = "other",
            savePath = "text_encoders",
            url = "https://huggingface.co/Comfy-Org/ERNIE-Image/resolve/main/text_encoders/ministral-3-3b.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen 3.5 9B MOSS Image SFT W4A8",
            filename = "qwen3.5_9b_moss_image_sft_w4a8_gptq.safetensors",
            type = "clip",
            base = "other",
            savePath = "text_encoders",
            url = "https://huggingface.co/nif0/MOSS-Image-SFT-ComfyUI/resolve/main/text_encoders/qwen3.5_9b_moss_image_sft_w4a8_gptq.safetensors"
        ),
        ModelDownloadSpec(
            name = "MOSS Image SFT INT8",
            filename = "moss_image_sft_int8_convrot.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/nif0/MOSS-Image-SFT-ComfyUI/resolve/main/diffusion_models/moss_image_sft_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen Image 2.1 Turbo INT8",
            filename = "qwen_image_2.1_turbo_int8_convrot.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image-2.1/resolve/main/diffusion_models/qwen_image_2.1_turbo_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen Image 2.1 INT8",
            filename = "qwen_image_2.1_int8_convrot.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image-2.1/resolve/main/diffusion_models/qwen_image_2.1_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Krea 2 Turbo INT8",
            filename = "krea2_turbo_int8_convrot.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/Krea-2/resolve/main/diffusion_models/krea2_turbo_int8_convrot.safetensors"
        ),
        ModelDownloadSpec(
            name = "Kroma v0.3.1 Turbo OPD W8A8",
            filename = "kroma-v0.3.1-turbo-opd-W8A8.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Clybius/Kroma-Quantizations/resolve/main/kroma-v0.3.1-turbo-opd-W8A8.safetensors"
        ),
        ModelDownloadSpec(
            name = "ERNIE Image Turbo",
            filename = "ernie-image-turbo.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/ERNIE-Image/resolve/main/diffusion_models/ernie-image-turbo.safetensors"
        ),
        ModelDownloadSpec(
            name = "ERNIE Image",
            filename = "ernie-image.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/ERNIE-Image/resolve/main/diffusion_models/ernie-image.safetensors"
        ),
        ModelDownloadSpec(
            name = "Qwen Image FP8",
            filename = "qwen_image_fp8_e4m3fn.safetensors",
            type = "diffusion_model",
            base = "other",
            savePath = "diffusion_models",
            url = "https://huggingface.co/Comfy-Org/Qwen-Image_ComfyUI/resolve/main/split_files/diffusion_models/qwen_image_fp8_e4m3fn.safetensors"
        )
    )

    fun findDownloadSpec(
        filename: String,
        parsedCatalog: List<ModelCatalogEntry>,
        fallbackSavePath: String = "checkpoints"
    ): ModelDownloadSpec? {
        val target = filename.trim()
        if (target.isEmpty()) return null
        val lower = target.lowercase()

        // 1. Check parsed models.json from Krita AI Diffusion assets
        for (entry in parsedCatalog) {
            val file = entry.files.firstOrNull {
                it.filename.equals(target, ignoreCase = true) ||
                    it.filename.lowercase().contains(lower) ||
                    lower.contains(it.filename.substringBeforeLast('.').lowercase())
            }
            if (file != null && file.url.isNotBlank()) {
                val saveFolder = file.folder.ifBlank { fallbackSavePath }
                return ModelDownloadSpec(
                    name = entry.name.ifBlank { file.filename },
                    filename = file.filename,
                    type = folderToManagerType(saveFolder),
                    base = guessBase(file.filename),
                    savePath = saveFolder,
                    url = file.url
                )
            }
        }

        // 2. Check curated index (exact match first, then safe substring match >= 6 chars)
        curatedCheckpoints.firstOrNull {
            it.filename.equals(target, ignoreCase = true)
        }?.let { return it }
        curatedCheckpoints.firstOrNull {
            val prefix = it.filename.substringBeforeLast('.').lowercase().take(12)
            prefix.length >= 6 && lower.contains(prefix)
        }?.let { return it }

        // 3. Construct search link fallback spec
        return ModelDownloadSpec(
            name = target,
            filename = if ('.' in target) target else "$target.safetensors",
            type = folderToManagerType(fallbackSavePath),
            base = guessBase(target),
            savePath = fallbackSavePath,
            url = "https://huggingface.co/models?search=${target.substringBeforeLast('.').replace(' ', '+')}",
            isEstimated = true
        )
    }

    private fun folderToManagerType(folder: String): String = when (folder.lowercase()) {
        "checkpoints" -> "checkpoint"
        "diffusion_models", "unet" -> "diffusion_model"
        "loras" -> "lora"
        "vae" -> "vae"
        "text_encoders", "clip" -> "clip"
        "controlnet" -> "controlnet"
        "upscale_models" -> "upscale"
        else -> "checkpoint"
    }

    private fun guessBase(filename: String): String = when (DiffusionArch.detectFromFilename(filename)) {
        DiffusionArch.SD15 -> "SD1.5"
        DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V -> "SDXL"
        DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT, DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.FLUX2_KLEIN_9B -> "Flux"
        else -> "other"
    }
}
