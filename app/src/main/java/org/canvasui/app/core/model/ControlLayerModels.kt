package org.canvasui.app.core.model

import java.util.UUID

enum class ControlMode(
    val label: String,
    val key: String,
    val isIpAdapter: Boolean = false,
    val preprocessorNode: String? = null,
    val modelHints: List<String> = emptyList()
) {
    SCRIBBLE("Scribble", "scribble", preprocessorNode = null, modelHints = listOf("scribble", "union", "control-lora")),
    LINE_ART("Line Art", "line_art", preprocessorNode = "LineArtPreprocessor", modelHints = listOf("lineart", "canny", "union")),
    CANNY("Canny Edge", "canny", preprocessorNode = "CannyEdgePreprocessor", modelHints = listOf("canny", "union")),
    SOFT_EDGE("Soft Edge", "soft_edge", preprocessorNode = "HEDPreprocessor", modelHints = listOf("softedge", "hed", "union")),
    DEPTH("Depth", "depth", preprocessorNode = "DepthAnythingV2Preprocessor", modelHints = listOf("depth", "union")),
    POSE("Pose", "pose", preprocessorNode = "DWPreprocessor", modelHints = listOf("openpose", "pose", "union")),
    REFERENCE("Reference", "reference", isIpAdapter = true, modelHints = listOf("ip-adapter", "ipadapter")),
    STYLE("Style Transfer", "style", isIpAdapter = true, modelHints = listOf("ip-adapter", "ipadapter"))
}

data class ControlLayerConfig(
    val id: String = UUID.randomUUID().toString(),
    val mode: ControlMode,
    val sourceLayerId: String? = null, // null = canvas composite (unless imageBytes provided)
    val sourceName: String = "Canvas Composite",
    val imageBytes: ByteArray? = null,
    val strength: Float = 0.8f,
    val startPercent: Float = 0.0f,
    val endPercent: Float = 0.8f,
    val runPreprocessor: Boolean = false,
    val enabled: Boolean = true
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ControlLayerConfig &&
            id == other.id &&
            mode == other.mode &&
            sourceLayerId == other.sourceLayerId &&
            sourceName == other.sourceName &&
            strength == other.strength &&
            startPercent == other.startPercent &&
            endPercent == other.endPercent &&
            runPreprocessor == other.runPreprocessor &&
            enabled == other.enabled &&
            ((imageBytes == null && other.imageBytes == null) || (imageBytes != null && other.imageBytes != null && imageBytes.contentEquals(other.imageBytes))))

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + mode.hashCode()
        result = 31 * result + (sourceLayerId?.hashCode() ?: 0)
        result = 31 * result + sourceName.hashCode()
        result = 31 * result + strength.hashCode()
        result = 31 * result + startPercent.hashCode()
        result = 31 * result + endPercent.hashCode()
        result = 31 * result + runPreprocessor.hashCode()
        result = 31 * result + enabled.hashCode()
        return result
    }
}
