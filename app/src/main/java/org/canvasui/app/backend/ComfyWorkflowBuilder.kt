package org.canvasui.app.backend

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.canvasui.app.core.model.ControlLayerConfig
import org.canvasui.app.core.model.ControlMode
import org.canvasui.app.core.model.DiffusionArch
import org.canvasui.app.core.model.EditSubMode
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.StylePreset
import org.canvasui.app.core.model.UpscaleMode
import org.canvasui.app.core.model.WorkMode
import kotlin.math.roundToInt

class MissingModelException(
    message: String,
    val missingFiles: List<String> = emptyList()
) : IllegalStateException(message)

/**
 * Pure-Kotlin ComfyUI prompt graph builder implementing Krita AI Diffusion's
 * Generate, Refine, Inpaint/Fill/Remove, Outpaint, and Instruction Edit workflows.
 */
object ComfyWorkflowBuilder {

    private data class NodeRef(val nodeId: String, val slot: Int) {
        fun toJsonArray(): JsonArray = JsonArray(listOf(JsonPrimitive(nodeId), JsonPrimitive(slot)))
    }

    private class GraphBuilder {
        private var counter = 1
        private val nodes = linkedMapOf<String, JsonObject>()

        fun addNode(classType: String, inputs: Map<String, Any?>): String {
            val id = (counter++).toString()
            val inputsJson = buildJsonObject {
                for ((k, v) in inputs) {
                    if (v != null) put(k, toJsonElement(v))
                }
            }
            nodes[id] = buildJsonObject {
                put("class_type", classType)
                put("inputs", inputsJson)
            }
            return id
        }

        private fun toJsonElement(value: Any): JsonElement = when (value) {
            is JsonElement -> value
            is NodeRef -> value.toJsonArray()
            is String -> JsonPrimitive(value)
            is Int -> JsonPrimitive(value)
            is Long -> JsonPrimitive(value)
            is Float -> JsonPrimitive(value)
            is Double -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }

        fun build(): JsonObject = JsonObject(nodes)
    }

    private data class LoadedModel(
        val model: NodeRef,
        val clip: NodeRef,
        val vae: NodeRef,
        val arch: DiffusionArch
    )

    fun build(
        request: GenerationRequest,
        models: ServerModels,
        uploadedImageName: String? = null,
        uploadedMaskName: String? = null,
        uploadedControlImages: Map<String, String> = emptyMap()
    ): JsonObject {
        // Custom ComfyUI workflow JSON short-circuit
        if (request.style.isCustomWorkflow) {
            return CustomWorkflowEngine.bindAndBuild(
                workflowJson = request.style.customWorkflowJson.orEmpty(),
                request = request,
                uploadedImageName = uploadedImageName,
                uploadedMaskName = uploadedMaskName
            )
        }

        val g = GraphBuilder()

        // Fast Upscale short-circuit (no checkpoint/CLIP/VAE required!)
        if (request.mode == WorkMode.UPSCALE && request.upscaleConfig.mode == UpscaleMode.SIMPLE) {
            require(!uploadedImageName.isNullOrBlank()) { "Upscale requires an input image from the canvas." }
            val upscaled = buildUpscaledImageNode(g, request, models, uploadedImageName)
            g.addNode("SaveImage", mapOf("images" to upscaled, "filename_prefix" to "CanvasUI_Upscale"))
            return g.build()
        }

        val loaded = loadModelAndEncoders(g, request.style, models)
        val arch = loaded.arch
        var activeModel = loaded.model

        val width = alignToMultipleOf8(request.width.coerceAtLeast(256))
        val height = alignToMultipleOf8(request.height.coerceAtLeast(256))

        val effectivePrompt = buildEffectivePrompt(request)
        var positive = NodeRef(
            g.addNode("CLIPTextEncode", mapOf("text" to effectivePrompt, "clip" to loaded.clip)),
            0
        )

        if (arch.usesFluxGuidance) {
            val guidance = request.style.cfgScale.coerceAtLeast(1.0f)
            positive = NodeRef(
                g.addNode("FluxGuidance", mapOf("conditioning" to positive, "guidance" to guidance)),
                0
            )
        }

        val negText = if (arch.usesFluxGuidance) "" else request.negativePrompt.trim()
        var negative = if (negText.isEmpty() && (arch.usesFluxGuidance || arch.isEditModel)) {
            NodeRef(g.addNode("ConditioningZeroOut", mapOf("conditioning" to positive)), 0)
        } else {
            NodeRef(g.addNode("CLIPTextEncode", mapOf("text" to negText, "clip" to loaded.clip)), 0)
        }

        // Apply enabled Control Layers (ControlNet + IP-Adapter)
        val controlResult = applyControlLayers(
            g = g,
            controlLayers = request.controlLayers,
            uploadedControlImages = uploadedControlImages,
            models = models,
            arch = arch,
            vae = loaded.vae,
            resolution = minOf(width, height),
            model = activeModel,
            positive = positive,
            negative = negative
        )
        activeModel = controlResult.first
        positive = controlResult.second
        negative = controlResult.third

        val samplerCfg = if (arch.usesFluxGuidance) 1.0f else request.style.cfgScale
        val steps = request.style.samplerSteps.coerceAtLeast(1)
        val samplerName = resolveSampler(request.samplerPreset.sampler, models)
        val scheduler = resolveScheduler(request.samplerPreset.scheduler, models)
        val seed = request.seed

        val sampledLatent: NodeRef = when (request.mode) {
            WorkMode.GENERATE -> {
                val useImg2Img = request.strength < 0.995f && !uploadedImageName.isNullOrBlank()
                if (useImg2Img) {
                    val loadImg = NodeRef(g.addNode("LoadImage", mapOf("image" to uploadedImageName)), 0)
                    val encoded = NodeRef(g.addNode("VAEEncode", mapOf("pixels" to loadImg, "vae" to loaded.vae)), 0)
                    val latent = maybeRepeatLatent(g, encoded, request.batchSize)
                    val denoise = request.strength.coerceIn(0.05f, 1.0f)
                    NodeRef(
                        g.addNode(
                            "KSampler",
                            mapOf(
                                "model" to activeModel,
                                "positive" to positive,
                                "negative" to negative,
                                "latent_image" to latent,
                                "seed" to seed,
                                "steps" to steps,
                                "cfg" to samplerCfg,
                                "sampler_name" to samplerName,
                                "scheduler" to scheduler,
                                "denoise" to denoise
                            )
                        ),
                        0
                    )
                } else {
                    val latentClass = when {
                        arch == DiffusionArch.FLUX2_KLEIN_4B || arch == DiffusionArch.FLUX2_KLEIN_9B -> "EmptyFlux2LatentImage"
                        arch.usesSd3Latent -> "EmptySD3LatentImage"
                        else -> "EmptyLatentImage"
                    }
                    val emptyLatent = NodeRef(
                        g.addNode(
                            latentClass,
                            mapOf(
                                "width" to width,
                                "height" to height,
                                "batch_size" to request.batchSize.coerceIn(1, org.canvasui.app.core.model.BatchChunkPlanner.MAX_SINGLE_RUN_GPU_BATCH)
                            )
                        ),
                        0
                    )
                    NodeRef(
                        g.addNode(
                            "KSampler",
                            mapOf(
                                "model" to activeModel,
                                "positive" to positive,
                                "negative" to negative,
                                "latent_image" to emptyLatent,
                                "seed" to seed,
                                "steps" to steps,
                                "cfg" to samplerCfg,
                                "sampler_name" to samplerName,
                                "scheduler" to scheduler,
                                "denoise" to 1.0f
                            )
                        ),
                        0
                    )
                }
            }

            WorkMode.REFINE -> {
                require(!uploadedImageName.isNullOrBlank()) { "Refine requires an input image from the canvas." }
                val loadImg = NodeRef(g.addNode("LoadImage", mapOf("image" to uploadedImageName)), 0)
                val encoded = NodeRef(g.addNode("VAEEncode", mapOf("pixels" to loadImg, "vae" to loaded.vae)), 0)
                val latent = maybeRepeatLatent(g, encoded, request.batchSize)
                val denoise = request.strength.coerceIn(0.05f, 1.0f)
                NodeRef(
                    g.addNode(
                        "KSampler",
                        mapOf(
                            "model" to activeModel,
                            "positive" to positive,
                            "negative" to negative,
                            "latent_image" to latent,
                            "seed" to seed,
                            "steps" to steps,
                            "cfg" to samplerCfg,
                            "sampler_name" to samplerName,
                            "scheduler" to scheduler,
                            "denoise" to denoise
                        )
                    ),
                    0
                )
            }

            WorkMode.EDIT -> buildEditWorkflow(
                g = g,
                request = request,
                models = models,
                loaded = loaded.copy(model = activeModel),
                positive = positive,
                negative = negative,
                uploadedImageName = uploadedImageName,
                uploadedMaskName = uploadedMaskName,
                samplerCfg = samplerCfg,
                steps = steps,
                samplerName = samplerName,
                scheduler = scheduler,
                seed = seed
            )

            WorkMode.UPSCALE -> {
                require(!uploadedImageName.isNullOrBlank()) { "Upscale requires an input image from the canvas." }
                val upscaledImg = buildUpscaledImageNode(g, request, models, uploadedImageName)
                val tileSize = request.upscaleConfig.tileSize.coerceIn(256, 1024)
                val encodedUpscale = NodeRef(
                    g.addNode("VAEEncodeTiled", mapOf("pixels" to upscaledImg, "vae" to loaded.vae, "tile_size" to tileSize)),
                    0
                )
                val latent = maybeRepeatLatent(g, encodedUpscale, request.batchSize)
                val denoise = request.upscaleConfig.denoiseStrength.coerceIn(0.05f, 0.85f)
                NodeRef(
                    g.addNode(
                        "KSampler",
                        mapOf(
                            "model" to activeModel,
                            "positive" to positive,
                            "negative" to negative,
                            "latent_image" to latent,
                            "seed" to seed,
                            "steps" to steps,
                            "cfg" to samplerCfg,
                            "sampler_name" to samplerName,
                            "scheduler" to scheduler,
                            "denoise" to denoise
                        )
                    ),
                    0
                )
            }
        }

        val decoded = if (request.mode == WorkMode.UPSCALE) {
            NodeRef(
                g.addNode(
                    "VAEDecodeTiled",
                    mapOf("samples" to sampledLatent, "vae" to loaded.vae, "tile_size" to request.upscaleConfig.tileSize.coerceIn(256, 1024))
                ),
                0
            )
        } else {
            NodeRef(g.addNode("VAEDecode", mapOf("samples" to sampledLatent, "vae" to loaded.vae)), 0)
        }
        g.addNode(
            "SaveImage",
            mapOf("images" to decoded, "filename_prefix" to "CanvasUI")
        )

        return g.build()
    }

    private fun buildUpscaledImageNode(
        g: GraphBuilder,
        request: GenerationRequest,
        models: ServerModels,
        uploadedImageName: String
    ): NodeRef {
        val loadImg = NodeRef(g.addNode("LoadImage", mapOf("image" to uploadedImageName)), 0)
        val factor = request.upscaleConfig.factor.coerceIn(1.0f, 4.0f)
        val targetW = alignToMultipleOf8((request.width * factor).roundToInt().coerceAtLeast(64))
        val targetH = alignToMultipleOf8((request.height * factor).roundToInt().coerceAtLeast(64))

        val requested = request.upscaleConfig.upscalerModel.trim()
        val upscaler = when {
            requested.isNotEmpty() && models.upscalers.any { it.equals(requested, ignoreCase = true) } ->
                models.upscalers.first { it.equals(requested, ignoreCase = true) }
            models.upscalers.isNotEmpty() -> models.upscalers.first()
            else -> null
        }

        val sourceImg = if (upscaler != null) {
            val loader = NodeRef(g.addNode("UpscaleModelLoader", mapOf("model_name" to upscaler)), 0)
            NodeRef(g.addNode("ImageUpscaleWithModel", mapOf("upscale_model" to loader, "image" to loadImg)), 0)
        } else {
            loadImg
        }

        return NodeRef(
            g.addNode(
                "ImageScale",
                mapOf(
                    "image" to sourceImg,
                    "upscale_method" to "lanczos",
                    "width" to targetW,
                    "height" to targetH,
                    "crop" to "disabled"
                )
            ),
            0
        )
    }

    fun unionControlNetType(mode: ControlMode): String = when (mode) {
        ControlMode.POSE -> "openpose"
        ControlMode.DEPTH -> "depth"
        ControlMode.SOFT_EDGE, ControlMode.SCRIBBLE -> "hed/pidi/scribble/ted"
        ControlMode.CANNY, ControlMode.LINE_ART -> "canny/lineart/anime_lineart/mlsd"
        else -> "auto"
    }

    fun pickBestControlNet(
        arch: DiffusionArch,
        mode: ControlMode,
        controlNets: List<String>
    ): String? {
        if (controlNets.isEmpty()) return null

        data class Candidate(
            val name: String,
            val low: String,
            val isFlux: Boolean,
            val isSd3: Boolean,
            val isSdxl: Boolean,
            val isSd15: Boolean
        )

        val candidates = controlNets.mapNotNull { cn ->
            val low = cn.lowercase()
            val isSpecialized = "inpaint" in low || "upscal" in low || "qrcode" in low
            if (isSpecialized) return@mapNotNull null
            Candidate(
                name = cn,
                low = low,
                isFlux = "flux" in low,
                isSd3 = "sd3" in low,
                isSdxl = "sdxl" in low || "_xl" in low || "-xl" in low || "xl_" in low ||
                    "noob" in low || "illustrious" in low || "pony" in low,
                isSd15 = "sd15" in low || "sd1.5" in low || "v11" in low ||
                    "v1p_sd15" in low || "1.5" in low
            )
        }

        val compatible = when (arch) {
            DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V ->
                candidates.filter { it.isSdxl && !it.isFlux && !it.isSd15 && !it.isSd3 }
            DiffusionArch.SD15 ->
                candidates.filter { !it.isFlux && !it.isSdxl && !it.isSd3 }
            DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT ->
                candidates.filter { it.isFlux }
            DiffusionArch.SD3 ->
                candidates.filter { it.isSd3 }
            else -> {
                val archKey = arch.key.lowercase()
                candidates.filter { archKey.isNotEmpty() && archKey in it.low }
            }
        }
        if (compatible.isEmpty()) return null

        val tiers: List<List<Candidate>> = when (arch) {
            DiffusionArch.SDXL -> listOf(
                compatible.filter { "noob" !in it.low },
                compatible.filter { "noob" in it.low }
            )
            DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V -> listOf(
                compatible.filter { "noob" in it.low },
                compatible.filter { "noob" !in it.low }
            )
            DiffusionArch.SD15 -> listOf(
                compatible.filter { it.isSd15 },
                compatible.filter { !it.isSd15 }
            )
            else -> listOf(compatible)
        }.filter { it.isNotEmpty() }

        for (tier in tiers) {
            for (hint in mode.modelHints) {
                tier.firstOrNull { hint in it.low }?.let { return it.name }
            }
        }
        for (tier in tiers) {
            tier.firstOrNull { "union" in it.low }?.let { return it.name }
        }
        return null
    }

    fun pickBestIpAdapter(
        arch: DiffusionArch,
        mode: ControlMode,
        ipAdapters: List<String>
    ): String? {
        if (ipAdapters.isEmpty()) return null

        val archFiltered = when (arch) {
            DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V ->
                ipAdapters.filter {
                    val low = it.lowercase()
                    "sdxl" in low || "xl" in low
                }
            DiffusionArch.SD15 ->
                ipAdapters.filter {
                    val low = it.lowercase()
                    "sd15" in low || "1.5" in low || ("sdxl" !in low && "xl" !in low && "flux" !in low)
                }
            DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT ->
                ipAdapters.filter { "flux" in it.lowercase() }
            else -> emptyList()
        }
        val pool = archFiltered.ifEmpty { ipAdapters }
        for (hint in mode.modelHints) {
            pool.firstOrNull { hint in it.lowercase() }?.let { return it }
        }
        return pool.firstOrNull()
    }

    private fun buildPreprocessorInputs(
        preNode: String,
        imgRef: NodeRef,
        resolution: Int
    ): Map<String, Any> {
        val res = ((resolution / 64) * 64).coerceIn(512, 1024)
        return when (preNode) {
            "HEDPreprocessor" -> mapOf(
                "image" to imgRef,
                "safe" to "enable",
                "resolution" to res
            )
            "LineArtPreprocessor" -> mapOf(
                "image" to imgRef,
                "coarse" to "disable",
                "resolution" to res
            )
            "CannyEdgePreprocessor" -> mapOf(
                "image" to imgRef,
                "low_threshold" to 100,
                "high_threshold" to 200,
                "resolution" to res
            )
            "DepthAnythingV2Preprocessor" -> mapOf(
                "image" to imgRef,
                "ckpt_name" to "depth_anything_v2_vitl.pth",
                "resolution" to res
            )
            "DWPreprocessor" -> mapOf(
                "image" to imgRef,
                "detect_hand" to "enable",
                "detect_body" to "enable",
                "detect_face" to "enable",
                "resolution" to res,
                "bbox_detector" to "yolox_l.onnx",
                "pose_estimator" to "dw-ll_ucoco_384_bs5.torchscript.pt",
                "scale_stick_for_xinsr_cn" to "disable"
            )
            else -> mapOf("image" to imgRef)
        }
    }

    private fun applyControlLayers(
        g: GraphBuilder,
        controlLayers: List<ControlLayerConfig>,
        uploadedControlImages: Map<String, String>,
        models: ServerModels,
        arch: DiffusionArch,
        vae: NodeRef,
        resolution: Int,
        model: NodeRef,
        positive: NodeRef,
        negative: NodeRef
    ): Triple<NodeRef, NodeRef, NodeRef> {
        var curModel = model
        var curPos = positive
        var curNeg = negative

        for (ctrl in controlLayers) {
            if (!ctrl.enabled) continue
            val uploadedName = uploadedControlImages[ctrl.id] ?: continue
            var imgRef = NodeRef(g.addNode("LoadImage", mapOf("image" to uploadedName)), 0)

            val preNode = ctrl.mode.preprocessorNode
            if (ctrl.runPreprocessor && preNode != null && preNode in models.availableNodeClasses) {
                imgRef = NodeRef(
                    g.addNode(preNode, buildPreprocessorInputs(preNode, imgRef, resolution)),
                    0
                )
            }

            if (ctrl.mode.isIpAdapter) {
                val adapterFile = pickBestIpAdapter(arch, ctrl.mode, models.ipAdapters)
                    ?: throw MissingModelException("No IP-Adapter model found on server for ${ctrl.mode.label}.")
                val clipVision = models.clipVisions.firstOrNull()
                    ?: throw MissingModelException("No CLIP Vision model found on server for IP-Adapter.")
                val adapterRef = NodeRef(g.addNode("IPAdapterModelLoader", mapOf("ipadapter_file" to adapterFile)), 0)
                val cvRef = NodeRef(g.addNode("CLIPVisionLoader", mapOf("clip_name" to clipVision)), 0)
                val weightType = if (ctrl.mode == ControlMode.STYLE) "style transfer" else "linear"
                curModel = NodeRef(
                    g.addNode(
                        "IPAdapterApply",
                        mapOf(
                            "ipadapter" to adapterRef,
                            "clip_vision" to cvRef,
                            "image" to imgRef,
                            "model" to curModel,
                            "weight" to ctrl.strength.coerceIn(0f, 1.5f),
                            "noise" to 0.0f,
                            "weight_type" to weightType,
                            "start_at" to ctrl.startPercent.coerceIn(0f, 1f),
                            "end_at" to ctrl.endPercent.coerceIn(0f, 1f),
                            "unfold_batch" to false
                        )
                    ),
                    0
                )
            } else {
                val cnFile = pickBestControlNet(arch, ctrl.mode, models.controlNets)
                    ?: throw MissingModelException(
                        "No compatible ${arch.displayName} ControlNet found on server for ${ctrl.mode.label}. " +
                            "Remove/disable the Control Layer or switch to an SDXL / Flux 1 / SD 1.5 style."
                    )
                var cnRef = NodeRef(g.addNode("ControlNetLoader", mapOf("control_net_name" to cnFile)), 0)
                if ("union" in cnFile.lowercase() && "SetUnionControlNetType" in models.availableNodeClasses) {
                    cnRef = NodeRef(
                        g.addNode(
                            "SetUnionControlNetType",
                            mapOf(
                                "control_net" to cnRef,
                                "type" to unionControlNetType(ctrl.mode)
                            )
                        ),
                        0
                    )
                }
                val appliedId = g.addNode(
                    "ControlNetApplyAdvanced",
                    mapOf(
                        "positive" to curPos,
                        "negative" to curNeg,
                        "control_net" to cnRef,
                        "image" to imgRef,
                        "strength" to ctrl.strength.coerceIn(0f, 1.5f),
                        "start_percent" to ctrl.startPercent.coerceIn(0f, 1f),
                        "end_percent" to ctrl.endPercent.coerceIn(0f, 1f),
                        "vae" to vae
                    )
                )
                curPos = NodeRef(appliedId, 0)
                curNeg = NodeRef(appliedId, 1)
            }
        }

        return Triple(curModel, curPos, curNeg)
    }

    private fun buildEditWorkflow(
        g: GraphBuilder,
        request: GenerationRequest,
        models: ServerModels,
        loaded: LoadedModel,
        positive: NodeRef,
        negative: NodeRef,
        uploadedImageName: String?,
        uploadedMaskName: String?,
        samplerCfg: Float,
        steps: Int,
        samplerName: String,
        scheduler: String,
        seed: Long
    ): NodeRef {
        require(!uploadedImageName.isNullOrBlank()) { "Edit requires an input image from the canvas." }
        val loadImg = NodeRef(g.addNode("LoadImage", mapOf("image" to uploadedImageName)), 0)

        return when (request.editSubMode) {
            EditSubMode.INPAINT_FILL, EditSubMode.INPAINT_REMOVE -> {
                require(!uploadedMaskName.isNullOrBlank()) {
                    "Paint a mask or selection on the canvas before running ${request.editSubMode.label}."
                }
                val maskLoadId = g.addNode("LoadImage", mapOf("image" to uploadedMaskName))
                var mask = NodeRef(
                    g.addNode("ImageToMask", mapOf("image" to NodeRef(maskLoadId, 0), "channel" to "red")),
                    0
                )
                if (request.maskGrowPx > 0) {
                    mask = NodeRef(
                        g.addNode(
                            "GrowMask",
                            mapOf(
                                "mask" to mask,
                                "expand" to request.maskGrowPx,
                                "tapered_corners" to true
                            )
                        ),
                        0
                    )
                }

                val denoise = if (request.editSubMode == EditSubMode.INPAINT_REMOVE) {
                    1.0f
                } else {
                    request.strength.coerceIn(0.1f, 1.0f)
                }

                val inpaintLatent = if (models.hasInpaintNodes) {
                    val filledImg = NodeRef(
                        g.addNode(
                            "INPAINT_MaskedFill",
                            mapOf(
                                "image" to loadImg,
                                "mask" to mask,
                                "fill" to "neutral",
                                "falloff" to 0
                            )
                        ),
                        0
                    )
                    val encoded = NodeRef(
                        g.addNode("VAEEncode", mapOf("pixels" to filledImg, "vae" to loaded.vae)),
                        0
                    )
                    NodeRef(
                        g.addNode("SetLatentNoiseMask", mapOf("samples" to encoded, "mask" to mask)),
                        0
                    )
                } else if (denoise >= 0.99f) {
                    NodeRef(
                        g.addNode(
                            "VAEEncodeForInpaint",
                            mapOf(
                                "pixels" to loadImg,
                                "vae" to loaded.vae,
                                "mask" to mask,
                                "grow_mask_by" to request.maskGrowPx.coerceAtLeast(0)
                            )
                        ),
                        0
                    )
                } else {
                    val encoded = NodeRef(
                        g.addNode("VAEEncode", mapOf("pixels" to loadImg, "vae" to loaded.vae)),
                        0
                    )
                    NodeRef(
                        g.addNode("SetLatentNoiseMask", mapOf("samples" to encoded, "mask" to mask)),
                        0
                    )
                }

                val batchedInpaintLatent = maybeRepeatLatent(g, inpaintLatent, request.batchSize)
                NodeRef(
                    g.addNode(
                        "KSampler",
                        mapOf(
                            "model" to loaded.model,
                            "positive" to positive,
                            "negative" to negative,
                            "latent_image" to batchedInpaintLatent,
                            "seed" to seed,
                            "steps" to steps,
                            "cfg" to samplerCfg,
                            "sampler_name" to samplerName,
                            "scheduler" to scheduler,
                            "denoise" to denoise
                        )
                    ),
                    0
                )
            }

            EditSubMode.OUTPAINT_EXPAND -> {
                val pad = request.outpaintPadding
                val padNodeId = g.addNode(
                    "ImagePadForOutpaint",
                    mapOf(
                        "image" to loadImg,
                        "left" to pad.left.coerceAtLeast(0),
                        "top" to pad.top.coerceAtLeast(0),
                        "right" to pad.right.coerceAtLeast(0),
                        "bottom" to pad.bottom.coerceAtLeast(0),
                        "feathering" to pad.feathering.coerceAtLeast(0)
                    )
                )
                val paddedImage = NodeRef(padNodeId, 0)
                val outpaintMask = NodeRef(padNodeId, 1)
                val latent = NodeRef(
                    g.addNode(
                        "VAEEncodeForInpaint",
                        mapOf(
                            "pixels" to paddedImage,
                            "vae" to loaded.vae,
                            "mask" to outpaintMask,
                            "grow_mask_by" to 6
                        )
                    ),
                    0
                )
                val batchedOutpaintLatent = maybeRepeatLatent(g, latent, request.batchSize)
                NodeRef(
                    g.addNode(
                        "KSampler",
                        mapOf(
                            "model" to loaded.model,
                            "positive" to positive,
                            "negative" to negative,
                            "latent_image" to batchedOutpaintLatent,
                            "seed" to seed,
                            "steps" to steps,
                            "cfg" to samplerCfg,
                            "sampler_name" to samplerName,
                            "scheduler" to scheduler,
                            "denoise" to 1.0f
                        )
                    ),
                    0
                )
            }

            EditSubMode.INSTRUCTION_EDIT -> {
                val refLatent = NodeRef(g.addNode("VAEEncode", mapOf("pixels" to loadImg, "vae" to loaded.vae)), 0)
                val posWithRef = if (models.hasReferenceLatent) {
                    NodeRef(
                        g.addNode("ReferenceLatent", mapOf("conditioning" to positive, "latent" to refLatent)),
                        0
                    )
                } else {
                    positive
                }
                val denoise = if (models.hasReferenceLatent) 1.0f else request.strength.coerceIn(0.25f, 1.0f)
                val batchedRefLatent = maybeRepeatLatent(g, refLatent, request.batchSize)
                NodeRef(
                    g.addNode(
                        "KSampler",
                        mapOf(
                            "model" to loaded.model,
                            "positive" to posWithRef,
                            "negative" to negative,
                            "latent_image" to batchedRefLatent,
                            "seed" to seed,
                            "steps" to steps,
                            "cfg" to samplerCfg,
                            "sampler_name" to samplerName,
                            "scheduler" to scheduler,
                            "denoise" to denoise
                        )
                    ),
                    0
                )
            }
        }
    }

    private fun maybeRepeatLatent(g: GraphBuilder, latent: NodeRef, batchSize: Int): NodeRef {
        val clamped = batchSize.coerceIn(1, org.canvasui.app.core.model.BatchChunkPlanner.MAX_SINGLE_RUN_GPU_BATCH)
        return if (clamped > 1) {
            NodeRef(g.addNode("RepeatLatentBatch", mapOf("samples" to latent, "amount" to clamped)), 0)
        } else {
            latent
        }
    }

    private fun loadModelAndEncoders(
        g: GraphBuilder,
        style: StylePreset,
        models: ServerModels
    ): LoadedModel {
        val matched = models.findMatchingBaseModel(style.checkpoints)
            ?: throw MissingModelException(
                message = "Style '${style.name}' requires one of: ${style.checkpoints.joinToString()}",
                missingFiles = style.checkpoints
            )

        val arch = style.resolvedArchitecture(matched.filename)
        var modelRef: NodeRef
        var clipRef: NodeRef? = null
        var vaeRef: NodeRef? = null

        if (!matched.isDiffusionOnly) {
            val ckptId = g.addNode("CheckpointLoaderSimple", mapOf("ckpt_name" to matched.filename))
            modelRef = NodeRef(ckptId, 0)
            clipRef = NodeRef(ckptId, 1)
            vaeRef = NodeRef(ckptId, 2)
        } else {
            val loaderClass = if (matched.isGguf) "UnetLoaderGGUF" else "UNETLoader"
            val inputs = if (matched.isGguf) {
                mapOf("unet_name" to matched.filename)
            } else {
                mapOf("unet_name" to matched.filename, "weight_dtype" to "default")
            }
            modelRef = NodeRef(g.addNode(loaderClass, inputs), 0)
        }

        // Load external text encoder(s) when diffusion-only or SD3
        if (clipRef == null || arch == DiffusionArch.SD3) {
            clipRef = loadExternalClip(g, arch, models)
        }

        // Override or load external VAE
        val customVae = style.vae.takeIf { it.isNotBlank() && it != StylePreset.DEFAULT_VAE }
        if (customVae != null) {
            val matchedVae = models.vaes.firstOrNull { it.equals(customVae, ignoreCase = true) }
                ?: customVae
            vaeRef = NodeRef(g.addNode("VAELoader", mapOf("vae_name" to matchedVae)), 0)
        } else if (vaeRef == null) {
            val expectedVae = expectedVaeFilename(arch)
            val pickedVae = pickBestVae(arch, models.vaes)
                ?: throw MissingModelException(
                    message = "Missing required VAE for ${arch.displayName}: $expectedVae. Download it in Styles & Downloads.",
                    missingFiles = listOf(expectedVae)
                )
            vaeRef = NodeRef(g.addNode("VAELoader", mapOf("vae_name" to pickedVae)), 0)
        }

        // Apply active LoRAs
        for (lora in style.loras.filter { it.enabled && it.name.isNotBlank() }) {
            val matchedLora = models.loras.firstOrNull {
                it.equals(lora.name, ignoreCase = true) ||
                    it.substringAfterLast('/').equals(lora.name, ignoreCase = true)
            } ?: lora.name
            val loraId = g.addNode(
                "LoraLoader",
                mapOf(
                    "model" to modelRef,
                    "clip" to clipRef,
                    "lora_name" to matchedLora,
                    "strength_model" to lora.strength,
                    "strength_clip" to lora.strength
                )
            )
            modelRef = NodeRef(loraId, 0)
            clipRef = NodeRef(loraId, 1)
        }

        // Apply Clip Skip
        if (arch.supportsClipSkip && style.clipSkip != 0) {
            val stopAt = if (style.clipSkip > 0) -style.clipSkip else style.clipSkip
            clipRef = NodeRef(
                g.addNode("CLIPSetLastLayer", mapOf("clip" to clipRef, "stop_at_clip_layer" to stopAt)),
                0
            )
        }

        // Apply V-Prediction / Zero Terminal SNR
        if (style.vPredictionZsnr) {
            modelRef = NodeRef(
                g.addNode(
                    "ModelSamplingDiscrete",
                    mapOf("model" to modelRef, "sampling" to "v_prediction", "zsnr" to true)
                ),
                0
            )
        }

        // Apply Self-Attention Guidance
        if (style.selfAttentionGuidance) {
            modelRef = NodeRef(
                g.addNode(
                    "SelfAttentionGuidance",
                    mapOf("model" to modelRef, "scale" to 0.5f, "blur_sigma" to 2.0f)
                ),
                0
            )
        }

        return LoadedModel(modelRef, clipRef, vaeRef, arch)
    }

    private fun loadExternalClip(g: GraphBuilder, arch: DiffusionArch, models: ServerModels): NodeRef {
        val encoders = models.textEncoders
        if (arch.requiresDualClip) {
            val clip1 = encoders.firstOrNull {
                val f = it.substringAfterLast('/').substringAfterLast('\\').lowercase()
                f == "clip_l.safetensors"
            } ?: encoders.firstOrNull {
                val low = it.lowercase()
                ("clip_l" in low || "clip-l" in low) && "clip_g" !in low && "clip-g" !in low
            }
            val clip2 = when (arch) {
                DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT ->
                    encoders.firstOrNull { "t5" in it.lowercase() }
                else ->
                    encoders.firstOrNull {
                        val low = it.lowercase()
                        it != clip1 && ("clip_g" in low || "clip-g" in low)
                    }
            }
            if (clip1 == null || clip2 == null) {
                val missing = buildList {
                    if (clip1 == null) add("clip_l.safetensors")
                    if (clip2 == null) add(if (arch == DiffusionArch.FLUX || arch == DiffusionArch.FLUX_KONTEXT) "t5xxl_fp8_e4m3fn.safetensors" else "clip_g.safetensors")
                }
                throw MissingModelException(
                    message = "Missing text encoders for ${arch.displayName}: ${missing.joinToString()}",
                    missingFiles = missing
                )
            }
            val dualLoaderClass = if (clip1.lowercase().endsWith(".gguf") || clip2.lowercase().endsWith(".gguf")) {
                "DualCLIPLoaderGGUF"
            } else {
                "DualCLIPLoader"
            }
            return NodeRef(
                g.addNode(
                    dualLoaderClass,
                    mapOf("clip_name1" to clip1, "clip_name2" to clip2, "type" to arch.clipType)
                ),
                0
            )
        }

        val expectedClip = expectedSingleClipFilename(arch)
        val single = pickBestSingleClip(arch, encoders)
            ?: throw MissingModelException(
                message = "Missing required text encoder for ${arch.displayName}: $expectedClip. Download it in Styles & Downloads.",
                missingFiles = listOf(expectedClip)
            )
        val clipLoaderClass = if (single.lowercase().endsWith(".gguf")) "CLIPLoaderGGUF" else "CLIPLoader"

        return NodeRef(
            g.addNode(clipLoaderClass, mapOf("clip_name" to single, "type" to arch.clipType)),
            0
        )
    }

    private fun isFlux2Vae(low: String): Boolean =
        "flux2" in low || "flux-2" in low || "flux_2" in low

    fun expectedVaeFilename(arch: DiffusionArch): String = when (arch) {
        DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.FLUX2_KLEIN_9B, DiffusionArch.ERNIE -> "flux2-vae.safetensors"
        DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT, DiffusionArch.CHROMA, DiffusionArch.ZIMAGE -> "ae.safetensors"
        DiffusionArch.QWEN2 -> "qwen_image_2.1_vae_bf16.safetensors"
        DiffusionArch.MOSS -> "moss_image_vae_bf16.safetensors"
        DiffusionArch.QWEN, DiffusionArch.QWEN_EDIT, DiffusionArch.QWEN_EDIT_PLUS, DiffusionArch.KREA2 -> "qwen_image_vae.safetensors"
        else -> "vae.safetensors"
    }

    fun pickBestVae(arch: DiffusionArch, vaes: List<String>): String? {
        if (vaes.isEmpty()) return null
        val lower = vaes.map { it to it.lowercase() }
        return when (arch) {
            DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.FLUX2_KLEIN_9B, DiffusionArch.ERNIE ->
                lower.firstOrNull { isFlux2Vae(it.second) }?.first
            DiffusionArch.FLUX, DiffusionArch.FLUX_KONTEXT, DiffusionArch.CHROMA, DiffusionArch.ZIMAGE ->
                lower.firstOrNull { !isFlux2Vae(it.second) && ("ae.safetensors" in it.second || "flux" in it.second) }?.first
            DiffusionArch.MOSS ->
                lower.firstOrNull { "moss" in it.second }?.first
            DiffusionArch.QWEN2 ->
                lower.firstOrNull { "qwen_image_2.1_vae" in it.second || ("qwen" in it.second && "2.1" in it.second) }?.first
                    ?: lower.firstOrNull { "qwen" in it.second }?.first
            DiffusionArch.QWEN, DiffusionArch.QWEN_EDIT, DiffusionArch.QWEN_EDIT_PLUS, DiffusionArch.KREA2 ->
                lower.firstOrNull { "qwen" in it.second && "2.1" !in it.second }?.first
                    ?: lower.firstOrNull { "qwen" in it.second }?.first
            DiffusionArch.SDXL, DiffusionArch.ILLUSTRIOUS, DiffusionArch.ILLUSTRIOUS_V ->
                lower.firstOrNull { !isFlux2Vae(it.second) && "qwen" !in it.second && "moss" !in it.second && ("sdxl" in it.second || "vae" in it.second) }?.first
            else ->
                lower.firstOrNull { !isFlux2Vae(it.second) && "qwen" !in it.second && "moss" !in it.second }?.first ?: vaes.firstOrNull()
        }
    }

    fun expectedSingleClipFilename(arch: DiffusionArch): String = when (arch) {
        DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.ZIMAGE -> "Qwen3-4B-Q4_K_M.gguf"
        DiffusionArch.FLUX2_KLEIN_9B -> "qwen_3_8b.safetensors"
        DiffusionArch.QWEN, DiffusionArch.QWEN_EDIT, DiffusionArch.QWEN_EDIT_PLUS -> "qwen_2.5_vl_7b_fp8_scaled.safetensors"
        DiffusionArch.QWEN2 -> "qwen3vl_8b_int8_convrot.safetensors"
        DiffusionArch.CHROMA -> "t5xxl_fp8_e4m3fn.safetensors"
        DiffusionArch.KREA2 -> "qwen3vl_4b_int8_convrot.safetensors"
        DiffusionArch.ERNIE -> "ministral-3-3b.safetensors"
        DiffusionArch.MOSS -> "qwen3.5_9b_moss_image_sft_w4a8_gptq.safetensors"
        DiffusionArch.ANIMA -> "anima_baseV10_txt.safetensors"
        else -> "${arch.clipType}_text_encoder.safetensors"
    }

    fun pickBestSingleClip(arch: DiffusionArch, encoders: List<String>): String? {
        if (encoders.isEmpty()) return null
        val normalized = encoders.map { it to it.lowercase().replace('-', '_') }
        return when (arch) {
            DiffusionArch.FLUX2_KLEIN_4B, DiffusionArch.ZIMAGE ->
                normalized.firstOrNull { "qwen_3_4b" in it.second || "qwen3_4b" in it.second }?.first
            DiffusionArch.FLUX2_KLEIN_9B ->
                normalized.firstOrNull { "qwen_3_8b" in it.second || "qwen3_8b" in it.second }?.first
            DiffusionArch.QWEN, DiffusionArch.QWEN_EDIT, DiffusionArch.QWEN_EDIT_PLUS ->
                normalized.firstOrNull {
                    ("qwen_2.5" in it.second || "qwen2.5" in it.second) && "moss" !in it.second
                }?.first
                    ?: normalized.firstOrNull {
                        "qwen" in it.second &&
                            "qwen3vl_4b" !in it.second &&
                            "qwen3_4b" !in it.second &&
                            "qwen_3_4b" !in it.second &&
                            "moss" !in it.second
                    }?.first
            DiffusionArch.QWEN2 ->
                normalized.firstOrNull { "qwen3vl_8b" in it.second || "qwen_3_8b" in it.second }?.first
                    ?: normalized.firstOrNull { "qwen" in it.second && "moss" !in it.second }?.first
            DiffusionArch.CHROMA ->
                normalized.firstOrNull { "t5" in it.second }?.first
            DiffusionArch.ANIMA ->
                normalized.firstOrNull { "anima" in it.second || "qwen_3_06b" in it.second || "qwen3_06b" in it.second }?.first
            DiffusionArch.ERNIE ->
                normalized.firstOrNull { "ministral" in it.second }?.first
            DiffusionArch.MOSS ->
                normalized.firstOrNull { "moss" in it.second }?.first
            DiffusionArch.KREA2 ->
                normalized.firstOrNull { "qwen3vl_4b" in it.second || "qwen3vl" in it.second || "qwen_3vl" in it.second }?.first
                    ?: normalized.firstOrNull { "qwen" in it.second && "moss" !in it.second }?.first
            else -> encoders.firstOrNull()
        }
    }

    private fun buildEffectivePrompt(request: GenerationRequest): String {
        val base = when {
            request.mode == WorkMode.EDIT && request.editSubMode == EditSubMode.INPAINT_REMOVE && request.prompt.isBlank() ->
                "clean seamless background, remove object, matching surrounding texture and lighting"
            else -> request.prompt
        }
        return request.style.applyPrompt(base)
    }

    fun resolveSampler(requested: String, models: ServerModels): String {
        val clean = requested.trim()
        val available = models.availableSamplers
        if (available.isEmpty() || clean in available) return clean
        val fallbacks = listOf(clean.removeSuffix("_gpu"), "euler", "dpmpp_2m")
        return fallbacks.firstOrNull { it in available } ?: available.first()
    }

    fun resolveScheduler(requested: String, models: ServerModels): String {
        val clean = requested.trim()
        val available = models.availableSchedulers
        if (available.isNotEmpty() && clean in available) return clean
        val mapped = when (clean.lowercase()) {
            "flux2", "qwen21_turbo", "gits" -> "simple"
            else -> clean
        }
        if (available.isEmpty()) return mapped
        val fallbacks = listOf(mapped, "simple", "normal", "karras")
        return fallbacks.firstOrNull { it in available } ?: available.first()
    }

    fun alignToMultipleOf8(value: Int): Int {
        val rounded = (value / 8.0f).roundToInt() * 8
        return rounded.coerceAtLeast(8)
    }
}
