package org.canvasui.app.backend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.WorkMode

data class CustomWorkflowInspection(
    val isValid: Boolean,
    val nodeCount: Int = 0,
    val classTypes: Set<String> = emptySet(),
    val detectedPromptNode: String? = null,
    val detectedNegativeNode: String? = null,
    val detectedSamplerNode: String? = null,
    val detectedLatentNode: String? = null,
    val detectedImageNode: String? = null,
    val detectedMaskNode: String? = null,
    val error: String? = null
)

/**
 * Inspects and binds CanvasUI generation parameters into arbitrary ComfyUI API-format
 * workflow JSONs (supporting both Acly's ETN_* nodes and standard ComfyUI nodes).
 */
object CustomWorkflowEngine {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun inspect(workflowJson: String): CustomWorkflowInspection {
        val root = runCatching { json.parseToJsonElement(workflowJson).jsonObject }.getOrElse { err ->
            return CustomWorkflowInspection(isValid = false, error = "Invalid JSON: ${err.message}")
        }

        // Detect default ComfyUI UI graph export (not API format)
        if (root.containsKey("nodes") && root["nodes"] is JsonArray) {
            return CustomWorkflowInspection(
                isValid = false,
                error = "This looks like a ComfyUI UI graph export. Export using ComfyUI's 'Save (API Format)' option."
            )
        }

        val nodeEntries = root.entries.filter { (_, v) ->
            v is JsonObject && v.containsKey("class_type") && v.containsKey("inputs")
        }
        if (nodeEntries.isEmpty()) {
            return CustomWorkflowInspection(
                isValid = false,
                error = "No ComfyUI API nodes found (expected {\"1\": {\"class_type\": ..., \"inputs\": ...}})."
            )
        }

        val classTypes = nodeEntries.mapNotNull { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull
        }.toSet()

        val samplerNode = nodeEntries.firstOrNull { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull in setOf("KSampler", "KSamplerAdvanced", "RandomNoise")
        }?.key

        var promptNode: String? = null
        var negativeNode: String? = null

        // 1. Prefer ETN_Parameter nodes named prompt / negative
        for ((id, v) in nodeEntries) {
            val obj = v.jsonObject
            if (obj["class_type"]?.jsonPrimitive?.contentOrNull == "ETN_Parameter") {
                val pName = obj["inputs"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                if ("negative" in pName && negativeNode == null) negativeNode = id
                else if ("prompt" in pName && promptNode == null) promptNode = id
            }
        }

        // 2. Follow KSampler positive / negative links to CLIPTextEncode
        if (samplerNode != null) {
            val samplerInputs = root[samplerNode]?.jsonObject?.get("inputs")?.jsonObject
            if (promptNode == null) {
                promptNode = linkTargetId(samplerInputs?.get("positive"))
                    ?.takeIf { isTextEncode(root, it) }
            }
            if (negativeNode == null) {
                negativeNode = linkTargetId(samplerInputs?.get("negative"))
                    ?.takeIf { isTextEncode(root, it) }
            }
        }

        // 3. Fallback to first/second CLIPTextEncode
        val clipEncodeIds = nodeEntries.filter { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull == "CLIPTextEncode"
        }.map { it.key }
        if (promptNode == null) promptNode = clipEncodeIds.firstOrNull()
        if (negativeNode == null) negativeNode = clipEncodeIds.firstOrNull { it != promptNode }

        val latentNode = nodeEntries.firstOrNull { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull in setOf("EmptyLatentImage", "EmptySD3LatentImage")
        }?.key

        val imageNode = nodeEntries.firstOrNull { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull in setOf("ETN_KritaImageLayer", "LoadImage")
        }?.key

        val maskNode = nodeEntries.firstOrNull { (_, v) ->
            v.jsonObject["class_type"]?.jsonPrimitive?.contentOrNull in setOf("ETN_KritaMaskLayer", "LoadImageMask")
        }?.key

        return CustomWorkflowInspection(
            isValid = true,
            nodeCount = nodeEntries.size,
            classTypes = classTypes,
            detectedPromptNode = promptNode,
            detectedNegativeNode = negativeNode,
            detectedSamplerNode = samplerNode,
            detectedLatentNode = latentNode,
            detectedImageNode = imageNode,
            detectedMaskNode = maskNode
        )
    }

    fun bindAndBuild(
        workflowJson: String,
        request: GenerationRequest,
        uploadedImageName: String? = null,
        uploadedMaskName: String? = null
    ): JsonObject {
        val inspection = inspect(workflowJson)
        require(inspection.isValid) { inspection.error ?: "Invalid custom workflow JSON" }

        val root = json.parseToJsonElement(workflowJson).jsonObject
        val mutableNodes = linkedMapOf<String, JsonObject>()
        for ((k, v) in root) {
            if (v is JsonObject && v.containsKey("class_type") && v.containsKey("inputs")) {
                mutableNodes[k] = v
            }
        }

        val effectivePrompt = request.style.applyPrompt(request.prompt)

        inspection.detectedPromptNode?.let { id ->
            patchNodeInput(mutableNodes, id) { classType, inputs ->
                when (classType) {
                    "ETN_Parameter" -> inputs["default"] = JsonPrimitive(effectivePrompt)
                    else -> inputs["text"] = JsonPrimitive(effectivePrompt)
                }
            }
        }

        inspection.detectedNegativeNode?.let { id ->
            patchNodeInput(mutableNodes, id) { classType, inputs ->
                when (classType) {
                    "ETN_Parameter" -> inputs["default"] = JsonPrimitive(request.negativePrompt)
                    else -> inputs["text"] = JsonPrimitive(request.negativePrompt)
                }
            }
        }

        inspection.detectedSamplerNode?.let { id ->
            patchNodeInput(mutableNodes, id) { classType, inputs ->
                when (classType) {
                    "RandomNoise" -> inputs["noise_seed"] = JsonPrimitive(request.seed)
                    "KSampler", "KSamplerAdvanced" -> {
                        inputs["seed"] = JsonPrimitive(request.seed)
                        if (inputs.containsKey("noise_seed")) inputs["noise_seed"] = JsonPrimitive(request.seed)
                        if (inputs.containsKey("steps")) inputs["steps"] = JsonPrimitive(request.style.samplerSteps.coerceAtLeast(1))
                        if (inputs.containsKey("cfg")) inputs["cfg"] = JsonPrimitive(request.style.cfgScale)
                        if (inputs.containsKey("denoise") && request.mode != WorkMode.GENERATE) {
                            inputs["denoise"] = JsonPrimitive(request.strength.coerceIn(0.05f, 1.0f))
                        }
                    }
                }
            }
        }

        inspection.detectedLatentNode?.let { id ->
            patchNodeInput(mutableNodes, id) { _, inputs ->
                if (inputs.containsKey("width")) inputs["width"] = JsonPrimitive(ComfyWorkflowBuilder.alignToMultipleOf8(request.width))
                if (inputs.containsKey("height")) inputs["height"] = JsonPrimitive(ComfyWorkflowBuilder.alignToMultipleOf8(request.height))
                if (inputs.containsKey("batch_size")) {
                    inputs["batch_size"] = JsonPrimitive(
                        request.batchSize.coerceIn(1, org.canvasui.app.core.model.BatchChunkPlanner.MAX_SINGLE_RUN_GPU_BATCH)
                    )
                }
            }
        }

        if (!uploadedImageName.isNullOrBlank()) {
            inspection.detectedImageNode?.let { id ->
                val node = mutableNodes[id] ?: return@let
                val inputs = node["inputs"]?.jsonObject?.toMutableMap() ?: mutableMapOf()
                inputs["image"] = JsonPrimitive(uploadedImageName)
                mutableNodes[id] = buildJsonObject {
                    put("class_type", JsonPrimitive("LoadImage"))
                    put("inputs", JsonObject(inputs))
                }
            }
        }

        if (!uploadedMaskName.isNullOrBlank()) {
            inspection.detectedMaskNode?.let { id ->
                val node = mutableNodes[id] ?: return@let
                val inputs = node["inputs"]?.jsonObject?.toMutableMap() ?: mutableMapOf()
                inputs["image"] = JsonPrimitive(uploadedMaskName)
                if (!inputs.containsKey("channel")) inputs["channel"] = JsonPrimitive("red")
                mutableNodes[id] = buildJsonObject {
                    put("class_type", JsonPrimitive("LoadImageMask"))
                    put("inputs", JsonObject(inputs))
                }
            }
        }

        return JsonObject(mutableNodes)
    }

    private fun patchNodeInput(
        nodes: MutableMap<String, JsonObject>,
        nodeId: String,
        mutator: (classType: String, inputs: MutableMap<String, JsonElement>) -> Unit
    ) {
        val node = nodes[nodeId] ?: return
        val classType = node["class_type"]?.jsonPrimitive?.contentOrNull ?: return
        val inputs = node["inputs"]?.jsonObject?.toMutableMap() ?: mutableMapOf()
        mutator(classType, inputs)
        nodes[nodeId] = buildJsonObject {
            put("class_type", JsonPrimitive(classType))
            put("inputs", JsonObject(inputs))
        }
    }

    private fun linkTargetId(element: JsonElement?): String? {
        val arr = element as? JsonArray ?: return null
        return arr.firstOrNull()?.jsonPrimitive?.contentOrNull
    }

    private fun isTextEncode(root: JsonObject, nodeId: String): Boolean {
        val node = root[nodeId]?.jsonObject ?: return false
        return node["class_type"]?.jsonPrimitive?.contentOrNull == "CLIPTextEncode"
    }
}
