package org.canvasui.app.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class DiffusionArch(
    val key: String,
    val displayName: String,
    val preferredRes: Int,
    val usesSd3Latent: Boolean = false,
    val supportsClipSkip: Boolean = false,
    val usesFluxGuidance: Boolean = false,
    val isEditModel: Boolean = false,
    val filterGroup: ArchFilterGroup = ArchFilterGroup.OTHER
) {
    @SerialName("auto") AUTO("auto", "Automatic", 1024, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("sd15") SD15("sd15", "SD 1.5", 512, supportsClipSkip = true, filterGroup = ArchFilterGroup.SD15),
    @SerialName("sdxl") SDXL("sdxl", "SDXL", 1024, supportsClipSkip = true, filterGroup = ArchFilterGroup.SDXL),
    @SerialName("illu") ILLUSTRIOUS("illu", "Illustrious", 1024, supportsClipSkip = true, filterGroup = ArchFilterGroup.SDXL),
    @SerialName("illu_v") ILLUSTRIOUS_V("illu_v", "Illustrious v-pred", 1024, supportsClipSkip = true, filterGroup = ArchFilterGroup.SDXL),
    @SerialName("sd3") SD3("sd3", "SD 3", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("flux") FLUX("flux", "Flux", 1024, usesSd3Latent = true, usesFluxGuidance = true, filterGroup = ArchFilterGroup.FLUX),
    @SerialName("flux_k") FLUX_KONTEXT("flux_k", "Flux Kontext", 1024, usesSd3Latent = true, usesFluxGuidance = true, isEditModel = true, filterGroup = ArchFilterGroup.FLUX),
    @SerialName("flux2_4b") FLUX2_KLEIN_4B("flux2_4b", "Flux 2 Klein 4B", 1024, usesSd3Latent = true, isEditModel = true, filterGroup = ArchFilterGroup.FLUX),
    @SerialName("flux2_9b") FLUX2_KLEIN_9B("flux2_9b", "Flux 2 Klein 9B", 1024, usesSd3Latent = true, isEditModel = true, filterGroup = ArchFilterGroup.FLUX),
    @SerialName("chroma") CHROMA("chroma", "Chroma", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("qwen") QWEN("qwen", "Qwen Image", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.QWEN),
    @SerialName("qwen_e") QWEN_EDIT("qwen_e", "Qwen Edit", 1024, usesSd3Latent = true, isEditModel = true, filterGroup = ArchFilterGroup.QWEN),
    @SerialName("qwen_e_p") QWEN_EDIT_PLUS("qwen_e_p", "Qwen Edit Plus", 1024, usesSd3Latent = true, isEditModel = true, filterGroup = ArchFilterGroup.QWEN),
    @SerialName("qwen2") QWEN2("qwen2", "Qwen 2", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.QWEN),
    @SerialName("anima") ANIMA("anima", "Anima", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("zimage") ZIMAGE("zimage", "Z-Image", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("ernie") ERNIE("ernie", "ERNIE Image", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("krea2") KREA2("krea2", "Krea 2", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER),
    @SerialName("moss") MOSS("moss", "Moss", 1024, usesSd3Latent = true, filterGroup = ArchFilterGroup.OTHER);

    val clipType: String
        get() = when (this) {
            SD15 -> "stable_diffusion"
            SDXL, ILLUSTRIOUS, ILLUSTRIOUS_V -> "sdxl"
            SD3 -> "sd3"
            FLUX, FLUX_KONTEXT -> "flux"
            FLUX2_KLEIN_4B, FLUX2_KLEIN_9B, ERNIE -> "flux2"
            CHROMA -> "chroma"
            QWEN, QWEN_EDIT, QWEN_EDIT_PLUS, QWEN2 -> "qwen_image"
            ANIMA -> "omnigen2"
            ZIMAGE -> "lumina2"
            KREA2 -> "krea2"
            MOSS -> "moss_image"
            AUTO -> "stable_diffusion"
        }

    val requiresDualClip: Boolean
        get() = this == FLUX || this == FLUX_KONTEXT || this == SDXL || this == ILLUSTRIOUS || this == ILLUSTRIOUS_V

    companion object {
        fun fromKey(raw: String): DiffusionArch {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.key == normalized } ?: AUTO
        }

        fun detectFromFilename(filename: String): DiffusionArch {
            val f = filename.lowercase()
            return when {
                "kontext" in f -> FLUX_KONTEXT
                "flux-2-klein-9b" in f || "flux2-klein-9b" in f || "klein-9b" in f -> FLUX2_KLEIN_9B
                "flux-2-klein" in f || "flux2-klein" in f || "klein-4b" in f || "klein" in f -> FLUX2_KLEIN_4B
                "flux" in f -> FLUX
                "qwen" in f && "edit" in f && ("2509" in f || "2511" in f) -> QWEN_EDIT_PLUS
                "qwen" in f && "edit" in f -> QWEN_EDIT
                "qwen" in f && ("2.1" in f || "2_1" in f || "qwen2" in f || "qwen-2" in f) -> QWEN2
                "qwen" in f -> QWEN
                "z-image" in f || "zimage" in f || "z_image" in f -> ZIMAGE
                "chroma" in f && "xl" !in f && "zavy" !in f -> CHROMA
                "anima" in f -> ANIMA
                "ernie" in f -> ERNIE
                "krea2" in f || "krea-2" in f || "krea_2" in f -> KREA2
                "moss" in f -> MOSS
                "sd3" in f -> SD3
                "vpred" in f || "v-pred" in f || "v_pred" in f -> ILLUSTRIOUS_V
                "illustrious" in f || "noobai" in f || "novaanimexl" in f || "nova-anime-xl" in f -> ILLUSTRIOUS
                "sdxl" in f || "pony" in f || "juggernautxl" in f || "realvisxl" in f ||
                    "zavychroma" in f || "chromaxl" in f || "pixelwave" in f ||
                    "dreamshaperxl" in f || Regex("(^|[_\\-.])xl([_\\-.]|$)").containsMatchIn(f) -> SDXL
                else -> SD15
            }
        }
    }
}

enum class ArchFilterGroup(val label: String) {
    SDXL("SDXL / Illustrious"),
    FLUX("Flux"),
    QWEN("Qwen / Edit"),
    SD15("SD 1.5"),
    OTHER("Other")
}
