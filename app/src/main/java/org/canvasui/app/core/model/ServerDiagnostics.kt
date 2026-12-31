package org.canvasui.app.core.model

enum class ConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class ManagerCapability(val label: String) {
    UNKNOWN("Not Checked"),
    AVAILABLE("Available"),
    FORBIDDEN_SECURITY_LEVEL("Blocked by security_level"),
    UNAVAILABLE("Not Installed")
}

data class GpuDeviceInfo(
    val name: String,
    val type: String = "cuda",
    val vramTotalBytes: Long = 0L,
    val vramFreeBytes: Long = 0L
) {
    val vramTotalGb: Float get() = vramTotalBytes / (1024f * 1024f * 1024f)
    val vramFreeGb: Float get() = vramFreeBytes / (1024f * 1024f * 1024f)
}

data class SystemStats(
    val os: String = "",
    val comfyVersion: String = "",
    val pythonVersion: String = "",
    val devices: List<GpuDeviceInfo> = emptyList()
)

data class ServerModels(
    val checkpoints: List<String> = emptyList(),
    val diffusionModels: List<String> = emptyList(),
    val textEncoders: List<String> = emptyList(),
    val vaes: List<String> = emptyList(),
    val loras: List<String> = emptyList(),
    val controlNets: List<String> = emptyList(),
    val ipAdapters: List<String> = emptyList(),
    val upscalers: List<String> = emptyList(),
    val clipVisions: List<String> = emptyList(),
    val inpaintModels: List<String> = emptyList(),
    val availableNodeClasses: Set<String> = emptySet(),
    val availableSamplers: List<String> = emptyList(),
    val availableSchedulers: List<String> = emptyList()
) {
    val hasInpaintNodes: Boolean
        get() = "INPAINT_MaskedFill" in availableNodeClasses ||
            "INPAINT_LoadFooocusInpaint" in availableNodeClasses

    val hasToolingNodes: Boolean
        get() = "ETN_LoadImageCache" in availableNodeClasses

    val hasReferenceLatent: Boolean
        get() = "ReferenceLatent" in availableNodeClasses

    val hasGgufLoader: Boolean
        get() = "UnetLoaderGGUF" in availableNodeClasses

    val allBaseModels: List<String>
        get() = (checkpoints + diffusionModels).distinct()

    fun findMatchingBaseModel(candidates: List<String>): MatchedModel? {
        for (candidate in candidates) {
            val cLower = candidate.trim().lowercase()
            if (cLower.isEmpty()) continue
            checkpoints.firstOrNull { matchName(it, cLower) }?.let {
                return MatchedModel(it, isDiffusionOnly = false, isGguf = false)
            }
            diffusionModels.firstOrNull { matchName(it, cLower) }?.let {
                return MatchedModel(it, isDiffusionOnly = true, isGguf = it.lowercase().endsWith(".gguf"))
            }
        }
        return null
    }

    private fun matchName(installed: String, candidateLower: String): Boolean {
        val instLower = installed.lowercase()
        val instFile = instLower.substringAfterLast('/').substringAfterLast('\\')
        return instLower == candidateLower ||
            instFile == candidateLower ||
            instFile.substringBeforeLast('.') == candidateLower.substringBeforeLast('.') ||
            (candidateLower.length >= 6 && candidateLower in instFile)
    }
}

data class MatchedModel(
    val filename: String,
    val isDiffusionOnly: Boolean,
    val isGguf: Boolean
)

data class CustomNodeStatus(
    val node: RequiredCustomNode,
    val installed: Boolean,
    val missingNodeClasses: List<String> = emptyList()
)

data class ServerDownloadJob(
    val jobId: String,
    val filename: String,
    val savePath: String,
    val status: String,
    val percent: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L,
    val error: String? = null
)

data class ServerDiagnostics(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val serverProfileId: String? = null,
    val statusMessage: String = "Not connected",
    val systemStats: SystemStats? = null,
    val models: ServerModels = ServerModels(),
    val customNodeStatuses: List<CustomNodeStatus> = emptyList(),
    val managerCapability: ManagerCapability = ManagerCapability.UNKNOWN,
    val hasCanvasUiHelper: Boolean = false,
    val helperVersion: String? = null,
    val lastRefreshedMs: Long = 0L
)

enum class StyleReadinessStatus(val label: String) {
    READY("Ready"),
    MISSING_CHECKPOINT("Missing Model"),
    MISSING_SUPPORT_MODELS("Missing Encoder/VAE"),
    DISCONNECTED("Server Offline")
}

data class StyleReadiness(
    val status: StyleReadinessStatus,
    val matchedModel: MatchedModel? = null,
    val resolvedArch: DiffusionArch = DiffusionArch.SD15,
    val missingFiles: List<ModelDownloadSpec> = emptyList()
)
