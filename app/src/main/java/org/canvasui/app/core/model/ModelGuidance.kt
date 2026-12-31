package org.canvasui.app.core.model

data class RequirementItem(
    val label: String,
    val satisfied: Boolean,
    val optional: Boolean = false
)

data class ArchCapabilityGuide(
    val capabilities: List<String>,
    val summary: String,
    val bestForRestyleTip: String,
    val setupRequirements: List<String>
)

enum class ModeQuickAction {
    SWITCH_TO_INSTRUCTION_EDIT,
    SWITCH_TO_REFINE,
    NONE
}

data class ModeContextHint(
    val modeSummary: String,
    val warningOrTip: String? = null,
    val isWarning: Boolean = false,
    val quickAction: ModeQuickAction = ModeQuickAction.NONE,
    val quickActionLabel: String? = null
)

/**
 * Pure-Kotlin guidance describing what each model architecture supports,
 * what server components it requires, and how to use Generate vs Refine vs Edit.
 */
object ModelGuidance {

    fun archGuide(arch: DiffusionArch, isCustomWorkflow: Boolean = false): ArchCapabilityGuide {
        if (isCustomWorkflow) {
            return ArchCapabilityGuide(
                capabilities = listOf("Custom Graph"),
                summary = "Runs your imported ComfyUI API workflow JSON with automatic prompt, seed, size, and canvas bindings.",
                bestForRestyleTip = "Depends on the nodes inside your custom workflow JSON.",
                setupRequirements = listOf("All custom nodes & models referenced in the workflow JSON")
            )
        }
        if (arch.isEditModel) {
            val encoderReq = when (arch) {
                DiffusionArch.FLUX_KONTEXT -> "CLIP-L + T5 text encoders"
                DiffusionArch.FLUX2_KLEIN_4B -> "Qwen 3 4B text encoder"
                DiffusionArch.FLUX2_KLEIN_9B -> "Qwen 3 8B text encoder"
                DiffusionArch.QWEN_EDIT, DiffusionArch.QWEN_EDIT_PLUS -> "Qwen text encoder"
                else -> "Compatible text encoder"
            }
            val vaeReq = when (arch) {
                DiffusionArch.FLUX_KONTEXT -> "ae.safetensors VAE"
                DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.FLUX2_KLEIN_9B -> "flux2-vae.safetensors"
                else -> "Qwen VAE"
            }
            return ArchCapabilityGuide(
                capabilities = listOf("Instruction Edit", "Generate", "Refine"),
                summary = "Instruction-edit model — transform or restyle the whole canvas by text prompt with no mask needed (Edit → Instruction Edit).",
                bestForRestyleTip = "Use Edit → Instruction Edit with a prompt like \"turn this anime drawing into a realistic photograph\".",
                setupRequirements = listOf(
                    "${arch.displayName} base model",
                    encoderReq,
                    vaeReq,
                    "ComfyUI ReferenceLatent node"
                )
            )
        }
        return when (arch) {
            DiffusionArch.SD15, DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V ->
                ArchCapabilityGuide(
                    capabilities = listOf("Generate", "Refine / Restyle", "Inpaint", "Outpaint"),
                    summary = "All-purpose model — use Refine (Strength 55–80%) to turn sketches/anime into another style, or Edit → Inpaint with a painted mask.",
                    bestForRestyleTip = "Use Refine with Strength 55–80% and a realistic style to convert anime/drawings into photos without a mask.",
                    setupRequirements = listOf(
                        "${arch.displayName} checkpoint (CLIP & VAE built-in)",
                        "Optional: comfyui-inpaint-nodes (better masked fill)"
                    )
                )
            else -> {
                val encoderReq = when (arch) {
                    DiffusionArch.FLUX -> "CLIP-L + T5 text encoders"
                    DiffusionArch.ZIMAGE -> "Qwen 3 4B text encoder"
                    DiffusionArch.QWEN, DiffusionArch.QWEN2 -> "Qwen text encoder"
                    DiffusionArch.CHROMA -> "T5 text encoder"
                    DiffusionArch.ANIMA -> "Qwen 3 0.6B text encoder"
                    DiffusionArch.ERNIE -> "Ministral text encoder"
                    DiffusionArch.SD3 -> "CLIP-L + CLIP-G text encoders"
                    else -> "Compatible text encoder"
                }
                val vaeReq = when (arch) {
                    DiffusionArch.FLUX, DiffusionArch.CHROMA -> "ae.safetensors VAE"
                    DiffusionArch.QWEN, DiffusionArch.QWEN2 -> "Qwen VAE"
                    else -> "Compatible VAE"
                }
                ArchCapabilityGuide(
                    capabilities = listOf("Generate", "Refine / Restyle", "Inpaint", "Outpaint"),
                    summary = "Use Generate for new images, Refine (Strength 55–80%) for whole-image restyling, or Edit → Inpaint with a mask.",
                    bestForRestyleTip = "Use Refine with Strength 55–80% (no mask needed) to keep composition while changing style.",
                    setupRequirements = listOf(
                        "${arch.displayName} diffusion model",
                        encoderReq,
                        vaeReq
                    )
                )
            }
        }
    }

    fun evaluateRequirements(
        style: StylePreset,
        readiness: StyleReadiness,
        models: ServerModels
    ): List<RequirementItem> {
        if (style.isCustomWorkflow) {
            return listOf(RequirementItem("Custom workflow JSON loaded", satisfied = true))
        }
        val items = mutableListOf<RequirementItem>()
        val hasBase = readiness.matchedModel != null
        items.add(
            RequirementItem(
                label = if (hasBase) "Model: ${readiness.matchedModel!!.filename}" else "Base model (${readiness.resolvedArch.displayName})",
                satisfied = hasBase
            )
        )
        val hasMissingSupport = readiness.status == StyleReadinessStatus.MISSING_SUPPORT_MODELS
        val isDiffusionOnly = readiness.matchedModel?.isDiffusionOnly == true ||
            (!hasBase && readiness.resolvedArch !in listOf(DiffusionArch.SD15, DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V))
        if (isDiffusionOnly || hasMissingSupport) {
            items.add(
                RequirementItem(
                    label = if (hasMissingSupport) {
                        "Missing: ${readiness.missingFiles.joinToString { it.filename }}"
                    } else {
                        "Text encoder & VAE"
                    },
                    satisfied = !hasMissingSupport && hasBase
                )
            )
        }
        if (readiness.resolvedArch.isEditModel) {
            items.add(
                RequirementItem(
                    label = "ReferenceLatent node",
                    satisfied = models.hasReferenceLatent
                )
            )
        }
        items.add(
            RequirementItem(
                label = "Inpaint nodes",
                satisfied = models.hasInpaintNodes,
                optional = true
            )
        )
        return items
    }

    fun modeHint(
        workMode: WorkMode,
        editSubMode: EditSubMode,
        upscaleMode: UpscaleMode,
        arch: DiffusionArch,
        hasActiveMask: Boolean,
        isCustomWorkflow: Boolean = false
    ): ModeContextHint {
        return when (workMode) {
            WorkMode.GENERATE -> ModeContextHint(
                modeSummary = "100% Strength creates a brand-new image from your prompt. Lower Strength blends with the current canvas."
            )
            WorkMode.REFINE -> {
                if (arch.isEditModel) {
                    ModeContextHint(
                        modeSummary = "Restyles the whole canvas with no mask needed (55–80% Strength keeps the pose/layout).",
                        warningOrTip = "${arch.displayName} also supports Edit → Instruction Edit (no mask) for prompt-based restyling.",
                        isWarning = false,
                        quickAction = ModeQuickAction.SWITCH_TO_INSTRUCTION_EDIT,
                        quickActionLabel = "Use Instruction Edit"
                    )
                } else {
                    ModeContextHint(
                        modeSummary = "Restyles the whole canvas with no mask needed. Try 55–80% Strength to turn an anime drawing into a realistic photo."
                    )
                }
            }
            WorkMode.EDIT -> when (editSubMode) {
                EditSubMode.INPAINT_FILL, EditSubMode.INPAINT_REMOVE -> {
                    if (!hasActiveMask) {
                        if (arch.isEditModel) {
                            ModeContextHint(
                                modeSummary = "Regenerates only the painted mask region.",
                                warningOrTip = "Mask required for ${editSubMode.label}. Paint a region with AI Mark/Box Sel — or use Instruction Edit (no mask) with ${arch.displayName}.",
                                isWarning = true,
                                quickAction = ModeQuickAction.SWITCH_TO_INSTRUCTION_EDIT,
                                quickActionLabel = "Switch to Instruction Edit"
                            )
                        } else {
                            ModeContextHint(
                                modeSummary = "Regenerates only the painted mask region.",
                                warningOrTip = "Mask required for ${editSubMode.label}. Paint a region with AI Mark/Box Sel — or use Refine to restyle the whole image without a mask.",
                                isWarning = true,
                                quickAction = ModeQuickAction.SWITCH_TO_REFINE,
                                quickActionLabel = "Switch to Refine"
                            )
                        }
                    } else {
                        ModeContextHint(
                            modeSummary = "Mask ready — only the red masked region will regenerate."
                        )
                    }
                }
                EditSubMode.OUTPAINT_EXPAND -> ModeContextHint(
                    modeSummary = "Expands the canvas outward by the border pixel values below (no mask needed)."
                )
                EditSubMode.INSTRUCTION_EDIT -> {
                    if (!arch.isEditModel && !isCustomWorkflow) {
                        ModeContextHint(
                            modeSummary = "Whole-image prompt editing (no mask needed).",
                            warningOrTip = "${arch.displayName} is not a dedicated instruction-edit model. For anime → realistic restyling, use Refine (Strength 55–80%) or pick Flux 2 Klein / Flux Kontext / Qwen Edit.",
                            isWarning = true,
                            quickAction = ModeQuickAction.SWITCH_TO_REFINE,
                            quickActionLabel = "Switch to Refine"
                        )
                    } else {
                        ModeContextHint(
                            modeSummary = "Whole-image prompt editing with ${arch.displayName} — describe the change (e.g. \"turn into a realistic photo\"). No mask needed."
                        )
                    }
                }
            }
            WorkMode.UPSCALE -> ModeContextHint(
                modeSummary = if (upscaleMode == UpscaleMode.SIMPLE) {
                    "Fast upscaler resize — no diffusion model or prompt required."
                } else {
                    "Upscales and refines details across tiles using your active style."
                }
            )
        }
    }
}
