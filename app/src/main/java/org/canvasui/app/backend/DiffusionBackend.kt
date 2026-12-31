package org.canvasui.app.backend

import kotlinx.coroutines.flow.SharedFlow
import org.canvasui.app.core.model.GeneratedImageResult
import org.canvasui.app.core.model.GenerationRequest
import org.canvasui.app.core.model.ModelDownloadSpec
import org.canvasui.app.core.model.RequiredCustomNode
import org.canvasui.app.core.model.ServerDiagnostics
import org.canvasui.app.core.model.ServerDownloadJob
import org.canvasui.app.core.model.ServerProfile

sealed interface BackendEvent {
    data class JobStarted(val localJobId: String, val promptId: String) : BackendEvent
    data class JobProgress(
        val localJobId: String,
        val promptId: String,
        val progress: Float,
        val currentNode: String
    ) : BackendEvent
    data class JobPreviewFrame(
        val localJobId: String,
        val imageBytes: ByteArray,
        val isPng: Boolean
    ) : BackendEvent
    data class JobCompleted(
        val localJobId: String,
        val results: List<GeneratedImageResult>
    ) : BackendEvent
    data class JobFailed(
        val localJobId: String,
        val message: String
    ) : BackendEvent
    data class ConnectionChanged(val diagnostics: ServerDiagnostics) : BackendEvent
}

sealed interface InstallResult {
    data class Started(val jobId: String, val message: String) : InstallResult
    data class Queued(val message: String) : InstallResult
    data class Forbidden(val guidance: String) : InstallResult
    data class Unavailable(val reason: String) : InstallResult
    data class Failed(val error: String) : InstallResult
}

/**
 * Abstract backend interface so future cloud services (e.g., Interstice Cloud, RunPod, etc.)
 * can be added alongside custom ComfyUI servers without touching the UI/ViewModels.
 */
interface DiffusionBackend {
    val events: SharedFlow<BackendEvent>

    suspend fun connect(profile: ServerProfile): ServerDiagnostics
    suspend fun disconnect()
    suspend fun refreshDiagnostics(): ServerDiagnostics

    /** Enqueues a generation/refine/edit request and returns its local job ID. */
    suspend fun enqueue(request: GenerationRequest): String

    suspend fun cancelJob(localJobId: String, promptId: String?)
    suspend fun interrupt()

    suspend fun installModel(spec: ModelDownloadSpec): InstallResult
    suspend fun installCustomNode(node: RequiredCustomNode): InstallResult
    suspend fun fetchServerDownloads(): List<ServerDownloadJob> = emptyList()
    suspend fun cancelServerDownload(jobId: String): Boolean = false
}
