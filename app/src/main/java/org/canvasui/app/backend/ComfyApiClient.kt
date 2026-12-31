package org.canvasui.app.backend

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.canvasui.app.core.model.ConnectionStatus
import org.canvasui.app.core.model.CustomNodeStatus
import org.canvasui.app.core.model.GeneratedImageResult
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.GpuDeviceInfo
import org.canvasui.app.core.model.ManagerCapability
import org.canvasui.app.core.model.ModelCatalog
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.RequiredCustomNode
import org.canvasui.app.core.model.ServerDiagnostics
import org.canvasui.app.core.model.ServerDownloadJob
import org.canvasui.app.core.model.ServerModels
import org.canvasui.app.core.model.ServerProfile
import org.canvasui.app.core.model.SystemStats
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class OutputImageRef(
    val filename: String,
    val subfolder: String = "",
    val type: String = "output"
)

data class ParsedPreviewFrame(
    val isPng: Boolean,
    val imageBytes: ByteArray
)

class ComfyApiClient(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val clientFactory: (ServerProfile) -> OkHttpClient = OkHttpFactory::createClient
) : DiffusionBackend {

    private val _events = MutableSharedFlow<BackendEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<BackendEvent> = _events.asSharedFlow()

    private val clientId: String = UUID.randomUUID().toString()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val pngMediaType = "image/png".toMediaType()

    @Volatile
    private var activeProfile: ServerProfile? = null

    @Volatile
    private var httpClient: OkHttpClient? = null

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var currentDiagnostics: ServerDiagnostics = ServerDiagnostics()

    private var managerClient: ComfyManagerClient? = null

    private data class ActiveJobMeta(
        val localJobId: String,
        val promptId: String,
        val request: GenerationRequest,
        val nodeCount: Int,
        val nodesDone: Int = 0
    )

    private val jobsByPromptId = ConcurrentHashMap<String, ActiveJobMeta>()

    override suspend fun connect(profile: ServerProfile): ServerDiagnostics = withContext(Dispatchers.IO) {
        disconnect()
        activeProfile = profile
        val client = clientFactory(profile)
        httpClient = client
        managerClient = ComfyManagerClient(client, profile.normalizedBaseUrl(), json)

        val connecting = ServerDiagnostics(
            status = ConnectionStatus.CONNECTING,
            serverProfileId = profile.id,
            statusMessage = "Connecting to ${profile.normalizedBaseUrl()}..."
        )
        currentDiagnostics = connecting
        _events.emit(BackendEvent.ConnectionChanged(connecting))

        val diagnostics = refreshDiagnostics()
        if (diagnostics.status == ConnectionStatus.CONNECTED) {
            openWebSocket(profile, client)
        }
        diagnostics
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "Client disconnected")
        webSocket = null
        httpClient = null
        managerClient = null
        activeProfile = null
        jobsByPromptId.clear()
        currentDiagnostics = ServerDiagnostics(
            status = ConnectionStatus.DISCONNECTED,
            statusMessage = "Disconnected"
        )
        _events.tryEmit(BackendEvent.ConnectionChanged(currentDiagnostics))
    }

    override suspend fun refreshDiagnostics(): ServerDiagnostics = withContext(Dispatchers.IO) {
        val profile = activeProfile ?: return@withContext ServerDiagnostics(
            status = ConnectionStatus.DISCONNECTED,
            statusMessage = "No server configured"
        )
        val client = httpClient ?: return@withContext ServerDiagnostics(
            status = ConnectionStatus.DISCONNECTED,
            serverProfileId = profile.id,
            statusMessage = "Client not initialized"
        )
        val baseUrl = profile.normalizedBaseUrl()

        try {
            val stats = fetchSystemStats(client, baseUrl)
            val models = fetchObjectInfoModels(client, baseUrl)
            val nodeStatuses = ModelCatalog.knownCustomNodes.map { req ->
                val missing = req.requiredNodes.filter { it !in models.availableNodeClasses }
                CustomNodeStatus(
                    node = req,
                    installed = missing.isEmpty(),
                    missingNodeClasses = missing
                )
            }
            val helperProbe = managerClient?.probeHelper() ?: HelperProbeResult(false)
            val managerCap = managerClient?.probeCapability() ?: ManagerCapability.UNKNOWN

            val diag = ServerDiagnostics(
                status = ConnectionStatus.CONNECTED,
                serverProfileId = profile.id,
                statusMessage = "Connected (${models.allBaseModels.size} models)",
                systemStats = stats,
                models = models,
                customNodeStatuses = nodeStatuses,
                managerCapability = managerCap,
                hasCanvasUiHelper = helperProbe.available,
                helperVersion = helperProbe.version,
                lastRefreshedMs = System.currentTimeMillis()
            )
            currentDiagnostics = diag
            _events.emit(BackendEvent.ConnectionChanged(diag))
            diag
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val diag = ServerDiagnostics(
                status = ConnectionStatus.ERROR,
                serverProfileId = profile.id,
                statusMessage = e.message ?: "Failed to connect to ComfyUI",
                lastRefreshedMs = System.currentTimeMillis()
            )
            currentDiagnostics = diag
            _events.emit(BackendEvent.ConnectionChanged(diag))
            diag
        }
    }

    override suspend fun enqueue(request: GenerationRequest): String = withContext(Dispatchers.IO) {
        val profile = activeProfile ?: error("No ComfyUI server selected")
        val client = httpClient ?: error("Not connected to ComfyUI server")
        val baseUrl = profile.normalizedBaseUrl()
        val localJobId = UUID.randomUUID().toString()

        try {
            val uploadedImage = request.inputImageBytes?.let { bytes ->
                uploadImage(client, baseUrl, bytes, "canvasui_input_${System.currentTimeMillis()}.png")
            }
            val uploadedMask = request.maskImageBytes?.let { bytes ->
                uploadImage(client, baseUrl, bytes, "canvasui_mask_${System.currentTimeMillis()}.png")
            }
            val uploadedControls = mutableMapOf<String, String>()
            for (ctrl in request.controlLayers) {
                if (ctrl.enabled && ctrl.imageBytes != null) {
                    val name = uploadImage(
                        client,
                        baseUrl,
                        ctrl.imageBytes,
                        "canvasui_ctrl_${ctrl.mode.key}_${System.currentTimeMillis()}.png"
                    )
                    uploadedControls[ctrl.id] = name
                }
            }

            val graph = ComfyWorkflowBuilder.build(
                request = request,
                models = currentDiagnostics.models,
                uploadedImageName = uploadedImage,
                uploadedMaskName = uploadedMask,
                uploadedControlImages = uploadedControls
            )

            val promptId = submitPrompt(client, baseUrl, graph)
            val meta = ActiveJobMeta(
                localJobId = localJobId,
                promptId = promptId,
                request = request,
                nodeCount = graph.size.coerceAtLeast(1)
            )
            jobsByPromptId[promptId] = meta
            _events.emit(BackendEvent.JobStarted(localJobId, promptId))
            localJobId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _events.emit(BackendEvent.JobFailed(localJobId, e.message ?: "Generation failed"))
            throw e
        }
    }

    override suspend fun cancelJob(localJobId: String, promptId: String?) = withContext(Dispatchers.IO) {
        val profile = activeProfile ?: return@withContext
        val client = httpClient ?: return@withContext
        val baseUrl = profile.normalizedBaseUrl()
        if (promptId != null) {
            jobsByPromptId.remove(promptId)
            val payload = buildJsonObject {
                put("delete", buildJsonArray { add(JsonPrimitive(promptId)) })
            }
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/queue")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().close()
            }
        }
        interrupt()
    }

    override suspend fun interrupt(): Unit = withContext(Dispatchers.IO) {
        val profile = activeProfile ?: return@withContext
        val client = httpClient ?: return@withContext
        val baseUrl = profile.normalizedBaseUrl()
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/interrupt")
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().close()
        }
        Unit
    }

    override suspend fun installModel(spec: ModelDownloadSpec): InstallResult {
        val mgr = managerClient ?: return InstallResult.Unavailable("Not connected to a ComfyUI server")
        return mgr.installModel(
            spec = spec,
            useHelper = currentDiagnostics.hasCanvasUiHelper,
            hfToken = activeProfile?.hfToken.orEmpty(),
            civitaiToken = activeProfile?.civitaiToken.orEmpty()
        )
    }

    override suspend fun installCustomNode(node: RequiredCustomNode): InstallResult {
        val mgr = managerClient ?: return InstallResult.Unavailable("Not connected to a ComfyUI server")
        return mgr.installCustomNode(
            node = node,
            useHelper = currentDiagnostics.hasCanvasUiHelper
        )
    }

    override suspend fun fetchServerDownloads(): List<ServerDownloadJob> {
        return managerClient?.fetchDownloads().orEmpty()
    }

    override suspend fun cancelServerDownload(jobId: String): Boolean {
        return managerClient?.cancelDownload(jobId) ?: false
    }

    internal fun fetchSystemStats(client: OkHttpClient, baseUrl: String): SystemStats {
        val req = Request.Builder().url("$baseUrl/system_stats").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} from /system_stats: ${resp.message}")
            }
            val body = resp.body?.string().orEmpty()
            return parseSystemStats(body)
        }
    }

    internal fun parseSystemStats(body: String): SystemStats {
        val root = json.parseToJsonElement(body).jsonObject
        val system = root["system"]?.jsonObject
        val os = system?.get("os")?.jsonPrimitive?.contentOrNull.orEmpty()
        val comfyVersion = system?.get("comfyui_version")?.jsonPrimitive?.contentOrNull.orEmpty()
        val pythonVersion = system?.get("python_version")?.jsonPrimitive?.contentOrNull.orEmpty()
        val devices = root["devices"]?.jsonArray?.mapNotNull { el ->
            val obj = el.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            GpuDeviceInfo(
                name = name,
                type = obj["type"]?.jsonPrimitive?.contentOrNull ?: "cuda",
                vramTotalBytes = obj["vram_total"]?.jsonPrimitive?.longOrNull ?: 0L,
                vramFreeBytes = obj["vram_free"]?.jsonPrimitive?.longOrNull ?: 0L
            )
        }.orEmpty()
        return SystemStats(os, comfyVersion, pythonVersion, devices)
    }

    internal fun fetchObjectInfoModels(client: OkHttpClient, baseUrl: String): ServerModels {
        val req = Request.Builder().url("$baseUrl/object_info").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} from /object_info: ${resp.message}")
            }
            val body = resp.body?.string().orEmpty()
            return parseObjectInfoModels(body)
        }
    }

    internal fun parseObjectInfoModels(body: String): ServerModels {
        val root = json.parseToJsonElement(body).jsonObject
        val nodeClasses = root.keys.toSet()

        fun enumList(nodeName: String, inputKey: String): List<String> {
            val nodeObj = root[nodeName]?.jsonObject ?: return emptyList()
            val input = nodeObj["input"]?.jsonObject ?: return emptyList()
            val required = input["required"]?.jsonObject ?: return emptyList()
            val spec = required[inputKey] as? JsonArray ?: return emptyList()
            val first = spec.firstOrNull() as? JsonArray ?: return emptyList()
            return first.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        val checkpoints = enumList("CheckpointLoaderSimple", "ckpt_name")
        val diffusionModels = (
            enumList("UNETLoader", "unet_name") +
                enumList("UnetLoaderGGUF", "unet_name")
            ).distinct()
        val textEncoders = (
            enumList("CLIPLoader", "clip_name") +
                enumList("DualCLIPLoader", "clip_name1") +
                enumList("DualCLIPLoader", "clip_name2") +
                enumList("CLIPLoaderGGUF", "clip_name") +
                enumList("DualCLIPLoaderGGUF", "clip_name1") +
                enumList("DualCLIPLoaderGGUF", "clip_name2")
            ).distinct()
        val vaes = enumList("VAELoader", "vae_name")
        val loras = enumList("LoraLoader", "lora_name")
        val controlNets = enumList("ControlNetLoader", "control_net_name")
        val ipAdapters = enumList("IPAdapterModelLoader", "ipadapter_file")
        val upscalers = enumList("UpscaleModelLoader", "model_name")
        val clipVisions = enumList("CLIPVisionLoader", "clip_name")
        val inpaintModels = enumList("INPAINT_LoadFooocusInpaint", "head")
        val availableSamplers = enumList("KSampler", "sampler_name")
        val availableSchedulers = enumList("KSampler", "scheduler")

        return ServerModels(
            checkpoints = checkpoints,
            diffusionModels = diffusionModels,
            textEncoders = textEncoders,
            vaes = vaes,
            loras = loras,
            controlNets = controlNets,
            ipAdapters = ipAdapters,
            upscalers = upscalers,
            clipVisions = clipVisions,
            inpaintModels = inpaintModels,
            availableNodeClasses = nodeClasses,
            availableSamplers = availableSamplers,
            availableSchedulers = availableSchedulers
        )
    }

    internal fun uploadImage(
        client: OkHttpClient,
        baseUrl: String,
        pngBytes: ByteArray,
        filename: String
    ): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("image", filename, pngBytes.toRequestBody(pngMediaType))
            .addFormDataPart("overwrite", "true")
            .build()
        val req = Request.Builder().url("$baseUrl/upload/image").post(body).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Image upload failed (HTTP ${resp.code}): ${resp.message}")
            }
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: filename
            val subfolder = obj["subfolder"]?.jsonPrimitive?.contentOrNull.orEmpty()
            return if (subfolder.isNotEmpty()) "$subfolder/$name" else name
        }
    }

    internal fun submitPrompt(client: OkHttpClient, baseUrl: String, graph: JsonObject): String {
        val payload = buildJsonObject {
            put("prompt", graph)
            put("client_id", JsonPrimitive(clientId))
        }
        val req = Request.Builder()
            .url("$baseUrl/prompt")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("ComfyUI rejected workflow (HTTP ${resp.code}): $respBody")
            }
            val obj = json.parseToJsonElement(respBody).jsonObject
            val nodeErrors = obj["node_errors"]?.jsonObject
            if (nodeErrors != null && nodeErrors.isNotEmpty()) {
                val firstError = nodeErrors.entries.firstOrNull()?.let { "${it.key}: ${it.value}" }
                throw IOException("Workflow node error: $firstError")
            }
            return obj["prompt_id"]?.jsonPrimitive?.contentOrNull
                ?: throw IOException("No prompt_id returned by ComfyUI")
        }
    }

    internal fun fetchHistoryImages(
        client: OkHttpClient,
        baseUrl: String,
        promptId: String
    ): List<OutputImageRef> {
        val req = Request.Builder().url("$baseUrl/history/$promptId").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            return parseHistoryImages(body, promptId)
        }
    }

    internal fun parseHistoryImages(body: String, promptId: String): List<OutputImageRef> {
        val root = json.parseToJsonElement(body).jsonObject
        val promptObj = root[promptId]?.jsonObject ?: return emptyList()
        val outputs = promptObj["outputs"]?.jsonObject ?: return emptyList()
        val results = mutableListOf<OutputImageRef>()
        for ((_, nodeOutput) in outputs) {
            val images = (nodeOutput as? JsonObject)?.get("images") as? JsonArray ?: continue
            for (imgEl in images) {
                val imgObj = imgEl as? JsonObject ?: continue
                val filename = imgObj["filename"]?.jsonPrimitive?.contentOrNull ?: continue
                val subfolder = imgObj["subfolder"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val type = imgObj["type"]?.jsonPrimitive?.contentOrNull ?: "output"
                results.add(OutputImageRef(filename, subfolder, type))
            }
        }
        return results
    }

    internal fun downloadImageBytes(client: OkHttpClient, baseUrl: String, ref: OutputImageRef): ByteArray {
        val url = "$baseUrl/view".toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("filename", ref.filename)
            ?.addQueryParameter("subfolder", ref.subfolder)
            ?.addQueryParameter("type", ref.type)
            ?.build()
            ?: throw IOException("Invalid image view URL")
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Failed to download result image (HTTP ${resp.code})")
            }
            return resp.body?.bytes() ?: throw IOException("Empty image body")
        }
    }

    private fun openWebSocket(profile: ServerProfile, client: OkHttpClient) {
        val wsUrl = profile.webSocketUrl(clientId)
        val req = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                handleWsText(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val parsed = parseBinaryPreviewFrame(bytes.toByteArray()) ?: return
                val active = jobsByPromptId.values.firstOrNull() ?: return
                _events.tryEmit(
                    BackendEvent.JobPreviewFrame(
                        localJobId = active.localJobId,
                        imageBytes = parsed.imageBytes,
                        isPng = parsed.isPng
                    )
                )
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val current = currentDiagnostics
                if (current.status == ConnectionStatus.CONNECTED) {
                    val updated = current.copy(statusMessage = "WebSocket reconnecting...")
                    currentDiagnostics = updated
                    _events.tryEmit(BackendEvent.ConnectionChanged(updated))
                }
            }
        })
    }

    internal fun handleWsText(text: String) {
        val msg = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = msg["type"]?.jsonPrimitive?.contentOrNull ?: return
        val data = msg["data"]?.jsonObject ?: return
        val promptId = data["prompt_id"]?.jsonPrimitive?.contentOrNull

        when (type) {
            "progress" -> {
                val meta = promptId?.let { jobsByPromptId[it] } ?: jobsByPromptId.values.firstOrNull() ?: return
                val value = data["value"]?.jsonPrimitive?.intOrNull ?: 0
                val max = (data["max"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1)
                val stepProgress = value.toFloat() / max.toFloat()
                _events.tryEmit(
                    BackendEvent.JobProgress(
                        localJobId = meta.localJobId,
                        promptId = meta.promptId,
                        progress = stepProgress.coerceIn(0f, 0.99f),
                        currentNode = "Sampling $value/$max"
                    )
                )
            }

            "executing" -> {
                if (promptId == null) return
                val meta = jobsByPromptId[promptId] ?: return
                val nodeVal: JsonElement? = data["node"]
                val nodeId = (nodeVal as? JsonPrimitive)?.contentOrNull
                if (nodeId == null) {
                    // ComfyUI sends node: null when execution finishes for promptId
                    jobsByPromptId.remove(promptId)
                    scope.launch { completeJobFromHistory(meta) }
                } else {
                    val updated = meta.copy(nodesDone = meta.nodesDone + 1)
                    jobsByPromptId[promptId] = updated
                    val nodeFrac = (updated.nodesDone.toFloat() / (updated.nodeCount + 1)).coerceIn(0f, 0.95f)
                    _events.tryEmit(
                        BackendEvent.JobProgress(
                            localJobId = meta.localJobId,
                            promptId = meta.promptId,
                            progress = nodeFrac * 0.2f,
                            currentNode = "Node #$nodeId"
                        )
                    )
                }
            }

            "execution_error" -> {
                val meta = promptId?.let { jobsByPromptId.remove(it) } ?: return
                val exMsg = data["exception_message"]?.jsonPrimitive?.contentOrNull
                    ?: "ComfyUI execution error"
                _events.tryEmit(BackendEvent.JobFailed(meta.localJobId, exMsg))
            }
        }
    }

    private suspend fun completeJobFromHistory(meta: ActiveJobMeta) = withContext(Dispatchers.IO) {
        val profile = activeProfile ?: return@withContext
        val client = httpClient ?: return@withContext
        val baseUrl = profile.normalizedBaseUrl()
        try {
            val refs = fetchHistoryImages(client, baseUrl, meta.promptId)
            val results = refs.map { ref ->
                val bytes = downloadImageBytes(client, baseUrl, ref)
                val isOutpaint = meta.request.mode == org.canvasui.app.core.model.WorkMode.EDIT &&
                    meta.request.editSubMode == org.canvasui.app.core.model.EditSubMode.OUTPAINT_EXPAND
                val matchedModel = currentDiagnostics.models.findMatchingBaseModel(meta.request.style.checkpoints)
                val resolvedArch = meta.request.style.resolvedArchitecture(matchedModel?.filename)
                val genMeta = org.canvasui.app.core.model.GenerationMetadata(
                    prompt = meta.request.prompt,
                    negativePrompt = meta.request.negativePrompt,
                    styleId = meta.request.style.id,
                    styleName = meta.request.style.name,
                    modelFilename = matchedModel?.filename.orEmpty(),
                    architecture = resolvedArch.key,
                    workMode = meta.request.mode.name,
                    editSubMode = meta.request.editSubMode.name,
                    strength = meta.request.strength,
                    seed = meta.request.seed,
                    steps = meta.request.style.samplerSteps,
                    cfgScale = meta.request.style.cfgScale,
                    sampler = meta.request.samplerPreset.sampler,
                    scheduler = meta.request.samplerPreset.scheduler,
                    width = meta.request.width,
                    height = meta.request.height,
                    batchSize = meta.request.batchSize
                )
                GeneratedImageResult(
                    id = UUID.randomUUID().toString(),
                    jobId = meta.localJobId,
                    imageBytes = bytes,
                    seed = meta.request.seed,
                    prompt = meta.request.prompt,
                    styleName = meta.request.style.name,
                    mode = meta.request.mode,
                    isOutpaint = isOutpaint,
                    isResizedResult = isOutpaint || meta.request.mode == org.canvasui.app.core.model.WorkMode.UPSCALE,
                    metadata = genMeta
                )
            }
            if (results.isEmpty()) {
                _events.emit(BackendEvent.JobFailed(meta.localJobId, "No output images returned"))
            } else {
                _events.emit(BackendEvent.JobCompleted(meta.localJobId, results))
            }
        } catch (e: Exception) {
            _events.emit(BackendEvent.JobFailed(meta.localJobId, e.message ?: "Failed to fetch result image"))
        }
    }

    companion object {
        /**
         * Parses ComfyUI's binary WebSocket preview frame:
         * [0..3] int32 BE eventType (1 = preview image)
         * [4..7] int32 BE imageFormat (1 = JPEG, 2 = PNG)
         * [8..]  raw image bytes
         */
        fun parseBinaryPreviewFrame(data: ByteArray): ParsedPreviewFrame? {
            if (data.size <= 8) return null
            val buffer = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            val eventType = buffer.int
            val imageFormat = buffer.int
            if (eventType != 1) return null
            val payload = data.copyOfRange(8, data.size)
            return ParsedPreviewFrame(isPng = imageFormat == 2, imageBytes = payload)
        }
    }
}
