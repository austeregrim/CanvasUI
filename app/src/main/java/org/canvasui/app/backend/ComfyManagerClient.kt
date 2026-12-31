package org.canvasui.app.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.canvasui.app.core.model.ManagerCapability
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.RequiredCustomNode
import org.canvasui.app.core.model.ServerDownloadJob

data class HelperProbeResult(
    val available: Boolean,
    val version: String? = null
)

class ComfyManagerClient(
    private val client: OkHttpClient,
    private val baseUrl: String,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Checks for the optional `comfyui-canvasui-helper` extension.
     * Requires a genuine JSON body with `"ok": true` so ComfyUI's HTML SPA catch-all
     * cannot produce a false positive.
     */
    suspend fun probeHelper(): HelperProbeResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$baseUrl/canvasui/health").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext HelperProbeResult(false)
                val body = resp.body?.string().orEmpty().trim()
                if (!body.startsWith("{")) return@withContext HelperProbeResult(false)
                val obj = json.parseToJsonElement(body).jsonObject
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                val version = obj["version"]?.jsonPrimitive?.contentOrNull
                HelperProbeResult(available = ok, version = version)
            }
        }.getOrDefault(HelperProbeResult(false))
    }

    /**
     * Checks whether ComfyUI-Manager's REST queue API is actually reachable.
     * Requires a JSON response so ComfyUI's HTML 200 catch-all is never treated as available.
     */
    suspend fun probeCapability(): ManagerCapability = withContext(Dispatchers.IO) {
        val probePaths = listOf(
            "/manager/queue/status",
            "/api/manager/queue/status"
        )
        for (path in probePaths) {
            val result = runCatching {
                val req = Request.Builder().url("$baseUrl$path").get().build()
                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    val body = resp.body?.string().orEmpty().trim()
                    when {
                        code == 403 -> ManagerCapability.FORBIDDEN_SECURITY_LEVEL
                        code in 200..299 && isJsonObjectResponse(contentType, body) ->
                            ManagerCapability.AVAILABLE
                        else -> null
                    }
                }
            }.getOrNull()
            if (result != null) return@withContext result
        }
        ManagerCapability.UNAVAILABLE
    }

    suspend fun installModel(
        spec: ModelDownloadSpec,
        useHelper: Boolean = false,
        hfToken: String = "",
        civitaiToken: String = ""
    ): InstallResult = withContext(Dispatchers.IO) {
        if (spec.isEstimated) {
            return@withContext InstallResult.Unavailable(
                "No exact direct URL is bundled for '${spec.filename}'. Use the manual link to locate and download it."
            )
        }

        // 1. Prefer CanvasUI Helper when installed on the server (supports ANY model + live progress!)
        if (useHelper) {
            return@withContext startHelperModelDownload(spec, hfToken, civitaiToken)
        }

        // 2. Fallback: ComfyUI-Manager REST API (whitelist lookup + queue/install_model + queue/start)
        val matched = lookupManagerWhitelistEntry(spec.filename) ?: spec
        val payload = buildJsonObject {
            put("type", matched.type)
            put("base", matched.base)
            put("save_path", matched.savePath)
            put("filename", matched.filename)
            put("url", matched.url)
        }.toString()

        val routes = listOf(
            "/manager/queue/install_model",
            "/api/manager/queue/install_model"
        )
        var unsupportedRoute = false
        var lastError = ""
        for (route in routes) {
            try {
                val req = Request.Builder()
                    .url("$baseUrl$route")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    when (resp.code) {
                        in 200..299 -> {
                            triggerManagerQueueStart()
                            return@withContext InstallResult.Queued(
                                "Queued '${matched.filename}' in ComfyUI-Manager (models/${matched.savePath}/)."
                            )
                        }
                        403 -> return@withContext InstallResult.Forbidden(securityLevelGuidance())
                        400 -> return@withContext InstallResult.Unavailable(
                            "ComfyUI-Manager rejected '${spec.filename}' because it is not in Manager's built-in whitelist. " +
                                "Install the optional CanvasUI Helper node on your server for 1-tap downloads of any model, " +
                                "or use the copyable command below."
                        )
                        404, 405 -> {
                            unsupportedRoute = true
                            lastError = "HTTP ${resp.code} on $route"
                        }
                        else -> lastError = "HTTP ${resp.code}: ${body.ifBlank { resp.message }}"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
            }
        }

        if (unsupportedRoute && lastError.startsWith("HTTP 40")) {
            InstallResult.Unavailable(
                "ComfyUI-Manager download endpoint is not available on this server ($lastError). " +
                    "Install the optional CanvasUI Helper node on your server for 1-tap downloads, " +
                    "or use the copyable command below."
            )
        } else {
            InstallResult.Failed(lastError.ifBlank { "Unable to queue model download" })
        }
    }

    private fun startHelperModelDownload(
        spec: ModelDownloadSpec,
        hfToken: String,
        civitaiToken: String
    ): InstallResult {
        val payload = buildJsonObject {
            put("url", spec.url)
            put("save_path", spec.savePath)
            put("filename", spec.filename)
            if (hfToken.isNotBlank()) put("hf_token", hfToken)
            if (civitaiToken.isNotBlank()) put("civitai_token", civitaiToken)
        }.toString()

        return try {
            val req = Request.Builder()
                .url("$baseUrl/canvasui/download_model")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return InstallResult.Failed("Helper HTTP ${resp.code}: ${body.ifBlank { resp.message }}")
                }
                val obj = json.parseToJsonElement(body).jsonObject
                val jobId = obj["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                InstallResult.Started(
                    jobId = jobId,
                    message = "Downloading '${spec.filename}' to models/${spec.savePath}/..."
                )
            }
        } catch (e: Exception) {
            InstallResult.Failed(e.message ?: "Failed to contact CanvasUI Helper")
        }
    }

    suspend fun installCustomNode(
        node: RequiredCustomNode,
        useHelper: Boolean = false
    ): InstallResult = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("url", node.url)
        }.toString()

        if (useHelper) {
            return@withContext try {
                val req = Request.Builder()
                    .url("$baseUrl/canvasui/install_node")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext InstallResult.Failed("Helper HTTP ${resp.code}: $body")
                    }
                    val obj = json.parseToJsonElement(body).jsonObject
                    val jobId = obj["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    InstallResult.Started(jobId, "Installing '${node.name}' via CanvasUI Helper...")
                }
            } catch (e: Exception) {
                InstallResult.Failed(e.message ?: "Failed to contact CanvasUI Helper")
            }
        }

        val routes = listOf(
            "/customnode/install/git_url",
            "/api/customnode/install/git_url"
        )
        var unsupportedRoute = false
        var lastError = ""
        for (route in routes) {
            try {
                val req = Request.Builder()
                    .url("$baseUrl$route")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    when (resp.code) {
                        in 200..299 -> return@withContext InstallResult.Queued(
                            "Installing '${node.name}'. Restart ComfyUI after installation completes."
                        )
                        403 -> return@withContext InstallResult.Forbidden(securityLevelGuidance())
                        404, 405 -> {
                            unsupportedRoute = true
                            lastError = "HTTP ${resp.code} on $route"
                        }
                        else -> lastError = "HTTP ${resp.code}: ${body.ifBlank { resp.message }}"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
            }
        }
        if (unsupportedRoute) {
            InstallResult.Unavailable(
                "ComfyUI-Manager custom-node endpoint is not available ($lastError). Use the git clone command instead."
            )
        } else {
            InstallResult.Failed(lastError.ifBlank { "Unable to install custom node" })
        }
    }

    suspend fun fetchDownloads(): List<ServerDownloadJob> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$baseUrl/canvasui/downloads").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string().orEmpty().trim()
                if (!body.startsWith("{")) return@withContext emptyList()
                parseDownloadsResponse(body)
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseDownloadsResponse(body: String): List<ServerDownloadJob> {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["jobs"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val jobId = obj["job_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ServerDownloadJob(
                jobId = jobId,
                filename = obj["filename"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                savePath = obj["save_path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                status = obj["status"]?.jsonPrimitive?.contentOrNull ?: "queued",
                percent = obj["percent"]?.jsonPrimitive?.floatOrNull ?: 0f,
                downloadedBytes = obj["downloaded_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                totalBytes = obj["total_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                speedBps = obj["speed_bps"]?.jsonPrimitive?.longOrNull ?: 0L,
                error = obj["error"]?.jsonPrimitive?.contentOrNull
            )
        }
    }

    suspend fun cancelDownload(jobId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/canvasui/downloads/$jobId/cancel")
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun lookupManagerWhitelistEntry(targetFilename: String): ModelDownloadSpec? {
        val targetLower = targetFilename.lowercase()
        val paths = listOf("/externalmodel/getlist?mode=cache", "/api/externalmodel/getlist?mode=cache")
        for (path in paths) {
            val match = runCatching {
                val req = Request.Builder().url("$baseUrl$path").get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty().trim()
                    if (!body.startsWith("{")) return@use null
                    val models = json.parseToJsonElement(body).jsonObject["models"]?.jsonArray ?: return@use null
                    models.firstOrNull { el ->
                        val fn = (el as? JsonObject)?.get("filename")?.jsonPrimitive?.contentOrNull
                        fn != null && fn.equals(targetLower, ignoreCase = true)
                    }?.jsonObject?.let { obj ->
                        ModelDownloadSpec(
                            name = obj["name"]?.jsonPrimitive?.contentOrNull ?: targetFilename,
                            filename = obj["filename"]?.jsonPrimitive?.contentOrNull ?: targetFilename,
                            type = obj["type"]?.jsonPrimitive?.contentOrNull ?: "checkpoint",
                            base = obj["base"]?.jsonPrimitive?.contentOrNull ?: "other",
                            savePath = obj["save_path"]?.jsonPrimitive?.contentOrNull ?: "checkpoints",
                            url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        )
                    }
                }
            }.getOrNull()
            if (match != null && match.url.isNotBlank()) return match
        }
        return null
    }

    private fun triggerManagerQueueStart() {
        for (path in listOf("/manager/queue/start", "/api/manager/queue/start")) {
            val ok = runCatching {
                val req = Request.Builder()
                    .url("$baseUrl$path")
                    .post("{}".toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) return
        }
    }

    private fun isJsonObjectResponse(contentType: String, body: String): Boolean {
        if (!body.startsWith("{")) return false
        if (contentType.contains("text/html")) return false
        return runCatching { json.parseToJsonElement(body).jsonObject }.isSuccess
    }

    companion object {
        fun securityLevelGuidance(): String =
            "ComfyUI-Manager blocked remote installation (HTTP 403). " +
                "To enable remote installs from CanvasUI, set `security_level = weak` " +
                "(or `normal-` on trusted LAN/Tailscale) in ComfyUI-Manager's `config.ini` and restart ComfyUI — " +
                "or install the optional CanvasUI Helper node (`server-helper/comfyui-canvasui-helper`)."

        fun helperInstallInstructions(): String =
            "# Copy comfyui-canvasui-helper from the CanvasUI repo into ComfyUI:\n" +
                "cp -r server-helper/comfyui-canvasui-helper /path/to/ComfyUI/custom_nodes/\n\n" +
                "# Then restart ComfyUI and tap Refresh in Servers & Diagnostics."

        fun buildModelFallbackCommands(models: List<ModelDownloadSpec>): String =
            models.joinToString("\n\n") { spec ->
                val dir = "ComfyUI/models/${spec.savePath}"
                if (spec.isEstimated) {
                    "# Download '${spec.name}' manually and place it in $dir/\n# Search: ${spec.url}"
                } else {
                    "mkdir -p \"$dir\" && curl -L \"${spec.url}\" -o \"$dir/${spec.filename}\""
                }
            }

        fun buildCustomNodeFallbackCommands(nodes: List<RequiredCustomNode>): String =
            nodes.joinToString("\n\n") { node ->
                "cd ComfyUI/custom_nodes && git clone \"${node.url}\""
            }
    }
}
